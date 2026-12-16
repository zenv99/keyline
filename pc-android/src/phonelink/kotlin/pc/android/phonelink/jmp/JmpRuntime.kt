package pc.android.phonelink.jmp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.jmp.call.JmpCall
import java.io.File

/**
 * Process-wide JMP connection, owned by KeyLine's background service (SimplexService). Everything stays on the phone:
 * the sign-in and texts are Keystore-encrypted in noBackupFilesDir, the stream goes straight to the user's Jabber
 * server (through Tor when KeyLine's SOCKS proxy is on). No company server, proxy or push relay is involved.
 *
 * Keepalive (2.2.15 phase 2): an inexact AlarmManager alarm that is allowed in Doze (setAndAllowWhileIdle, no exact-alarm
 * permission) pings the server every [JmpKeepAlive.pingSec] seconds, and an SMP receive (the radio is up anyway) pings early
 * once half the interval has passed, so most JMP pings ride SMP's wakes instead of waking the radio on their own.
 */
object JmpRuntime {
    @Volatile private var client: JmpClient? = null
    @Volatile private var signup: JmpSignup? = null
    @Volatile private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var alarmReceiver: BroadcastReceiver? = null
    @Volatile private var lastRadioWakeMs = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val ACTION_PING = "pc.android.phonelink.jmp.KEEPALIVE"
    private const val ALARM_REQ = 0x4A4D50

    fun get(ctx: Context): JmpClient = client ?: synchronized(this) {
        client ?: run {
            val app = ctx.applicationContext
            val license = PhoneLinkStore(File(app.noBackupFilesDir, "phonelink"), KeystoreSeedWrapper(app, alias = "pc-phonelink-wrap-v1"))
            val vault = JmpVault(File(app.noBackupFilesDir, "jmp"), KeystoreSeedWrapper(app, alias = "pc-jmp-wrap-v1"))
            JmpClient(SmackJmpTransport(app), vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { license.isActive })
                .also { client = it }
        }
    }

    /** In-app sign-up: makes one Jabber account on a user tap, saves it in the same Keystore-encrypted vault and signs in. */
    fun signup(ctx: Context): JmpSignup = signup ?: synchronized(this) {
        signup ?: run {
            val app = ctx.applicationContext
            val c = get(app)
            val vault = JmpVault(File(app.noBackupFilesDir, "jmp"), KeystoreSeedWrapper(app, alias = "pc-jmp-wrap-v1"))
            JmpSignup(SmackJmpRegistrar(app), vault, signIn = { c.signIn(it) }, net = { c.net }).also { signup = it }
        }
    }

    /**
     * Service started: connect (if unlocked and signed in) with KeyLine's proxy and SMP keepalive, watch the network.
     * [ring] shows (number) or clears (null) the incoming-call notification on KeyLine's call channel.
     */
    fun onServiceStart(ctx: Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (String, String) -> Unit, ring: (String?) -> Unit = {}) {
        val c = get(ctx)
        c.notifier = JmpNotifier { thread, body -> notify(if (thread == JmpAddress.SERVICE_THREAD) "JMP" else JmpAddress.pretty(thread), body) }
        c.calls.listener = pc.android.phonelink.jmp.call.JmpCallListener { call, prev ->
            if (call != null && call.state == JmpCall.State.INCOMING && prev?.sid != call.sid) ring(call.number)
            else if (prev?.state == JmpCall.State.INCOMING && call?.state != JmpCall.State.INCOMING) {
                ring(null)
                if (call?.state == JmpCall.State.ENDED && call.error == "Missed call") notify(JmpAddress.pretty(call.number), "Missed call")
            }
        }
        c.externalKeepAlive = true
        c.start(JmpNet(socks?.first, socks?.second ?: 0, smpKeepIdleSec))
        if (netCallback == null) runCatching {
            val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { client?.onNetworkAvailable() } }
            cm.registerDefaultNetworkCallback(cb); netCallback = cb
        }
        startAlarm(ctx.applicationContext)
    }

    fun onServiceStop(ctx: Context) {
        client?.stop()
        netCallback?.let { cb -> runCatching { ctx.applicationContext.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        netCallback = null
        stopAlarm(ctx.applicationContext)
    }

    fun onForeground(fg: Boolean) { client?.setForeground(fg) }

    /** SMP traffic arrived (radio already up): ping JMP early if half the interval has passed. Cheap; throttled to once a minute. */
    fun onRadioWake() {
        val c = client ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRadioWakeMs < 60_000L) return
        lastRadioWakeMs = now
        scope.launch { runCatching { c.keepAliveTick(early = true) } }
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, ALARM_REQ, Intent(ACTION_PING).setPackage(ctx.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(ctx: Context) {
        val c = client ?: return
        val every = JmpKeepAlive.pingSec(c.net.smpKeepIdleSec)
        runCatching {
            ctx.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + every * 1000L, pending(ctx))
        }
    }

    private fun startAlarm(app: Context) {
        if (alarmReceiver == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val done = goAsync()
                    val wl = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "keyline:jmp-keepalive").apply { acquire(30_000L) } }.getOrNull()
                    scope.launch {
                        try { client?.keepAliveTick() } catch (_: Exception) {}
                        finally { schedule(app); runCatching { if (wl?.isHeld == true) wl.release() }; done.finish() }
                    }
                }
            }
            val f = IntentFilter(ACTION_PING)
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, f)
                alarmReceiver = r
            }
        }
        schedule(app)
    }

    private fun stopAlarm(app: Context) {
        runCatching { app.getSystemService(AlarmManager::class.java).cancel(pending(app)) }
        alarmReceiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        alarmReceiver = null
    }
}
