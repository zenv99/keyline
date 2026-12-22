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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.jmp.call.JmpCall
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide JMP connections (multi-number capable as of 2.2.23), owned by KeyLine's background service.
 * Everything stays on the phone: sign-ins and texts are Keystore-encrypted in noBackupFilesDir, streams go straight
 * to each line's Jabber server (through Tor when KeyLine's SOCKS proxy is on).
 */
object JmpRuntime {
    private val clients = ConcurrentHashMap<String, JmpClient>()
    @Volatile private var multiVault: JmpMultiVault? = null
    @Volatile private var activeId: String = JmpMultiVault.PRIMARY_ID
    @Volatile private var signup: JmpSignup? = null
    @Volatile private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var alarmReceiver: BroadcastReceiver? = null
    @Volatile private var lastRadioWakeMs = 0L
    @Volatile private var lastNet: JmpNet = JmpNet()
    @Volatile private var lastNotify: ((String, String) -> Unit)? = null
    @Volatile private var lastRing: ((String?) -> Unit)? = null
    @Volatile private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val ACTION_PING = "pc.android.phonelink.jmp.KEEPALIVE"
    private const val ALARM_REQ = 0x4A4D50

    private fun vault(ctx: Context): JmpMultiVault = multiVault ?: synchronized(this) {
        multiVault ?: run {
            val app = ctx.applicationContext
            JmpMultiVault(File(app.noBackupFilesDir, "jmp"), KeystoreSeedWrapper(app, alias = "pc-jmp-wrap-v1"))
                .also { v ->
                    multiVault = v
                    v.activeLineId()?.let { activeId = it }
                }
        }
    }

    private fun buildClient(ctx: Context, lineId: String): JmpClient {
        val app = ctx.applicationContext
        val license = PhoneLinkStore(File(app.noBackupFilesDir, "phonelink"), KeystoreSeedWrapper(app, alias = "pc-phonelink-wrap-v1"))
        val v = vault(app).vaultFor(lineId)
        return JmpClient(SmackJmpTransport(app), v, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { license.isActive }).also { c ->
            // 2.2.32: refuse SMS from a line with no phone number (never a fake "sent").
            c.phoneNumberOk = { hasPhoneNumber(app, lineId) }
            // 2.2.32 HOSS B2: probe JMP in the background whenever this line comes online (not only on the Phone Link screen).
            if (license.isActive) scope.launch { c.status.collect { st -> if (st == JmpClient.Status.ONLINE) runCatching { probeLineOnConnect(app, lineId) } } }
        }
    }

    /** Active line's [JmpClient] (backward-compatible default entry point). */
    fun get(ctx: Context): JmpClient = clientFor(ctx, activeLineId(ctx))

    /** Dedicated [JmpClient] for a specific [lineId]. */
    fun clientFor(ctx: Context, lineId: String): JmpClient =
        clients.computeIfAbsent(lineId) { id -> buildClient(ctx, id) }

    fun lines(ctx: Context): List<JmpLine> = vault(ctx).lines()

    fun lineFor(ctx: Context, lineId: String): JmpLine? = vault(ctx).lines().firstOrNull { it.id == lineId }

    fun activeLineId(ctx: Context): String {
        val v = vault(ctx)
        val saved = v.activeLineId()
        if (saved != null) { activeId = saved; return saved }
        val first = v.lines().firstOrNull()?.id
        if (first != null) { activeId = first; v.setActiveLine(first); return first }
        return activeId
    }

    fun selectLine(ctx: Context, lineId: String): JmpClient {
        activeId = lineId
        vault(ctx).setActiveLine(lineId)
        val c = clientFor(ctx, lineId)
        wireClient(c, lineId)
        return c
    }

    fun addLine(ctx: Context, account: JmpAccount, number: String = "", label: String = "", replaceExisting: Boolean = true, pendingSignup: Boolean = false): JmpLine {
        if (!replaceExisting) {
            // 2.2.31 HOSS B1: refuse to replace a saved line's sign-in; keep its stored credentials and do not re-login it.
            val existing = vault(ctx).lines().firstOrNull { it.account.bareJid.equals(account.bareJid, ignoreCase = true) }
            if (existing != null) return existing
        }
        val line = vault(ctx).addLine(account, number, label, replaceExisting)
        // 2.2.32: a brand-new account from in-app sign-up has no phone number until one is claimed: mark it pending ("P").
        if (pendingSignup && JmpLinePhone.validNumber(line.number) == null && vault(ctx).phoneMarks()[line.id] != JmpMultiVault.MARK_ACTIVE) {
            vault(ctx).setPhoneMark(line.id, JmpMultiVault.MARK_PENDING)
            phoneStateVersion.value = phoneStateVersion.value + 1
        }
        val c = selectLine(ctx, line.id)
        c.signIn(account)
        c.start(lastNet)
        return line
    }

    fun updateLineNumber(ctx: Context, lineId: String, number: String) {
        vault(ctx).updateNumber(lineId, number)
    }

    // ---- 2.2.32: does a line have a real phone number? ----

    /** Bumped whenever a line's phone-number state changes, so screens reload. */
    val phoneStateVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val discovering = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The line with its discovered number filled in (stored number wins). */
    fun lineWithNumber(ctx: Context, line: JmpLine): JmpLine {
        if (JmpLinePhone.validNumber(line.number) != null) return line
        val d = vault(ctx).discoveredNumbers()[line.id] ?: return line
        return line.copy(number = d)
    }

    fun linesWithNumbers(ctx: Context): List<JmpLine> = lines(ctx).map { lineWithNumber(ctx, it) }

    /** See [JmpLinePhone.hasPhoneNumber]. */
    fun hasPhoneNumber(ctx: Context, lineId: String): Boolean {
        val v = vault(ctx)
        val line = v.lines().firstOrNull { it.id == lineId } ?: return false
        val l = lineWithNumber(ctx, line)
        return JmpLinePhone.hasPhoneNumber(l, v.phoneMarks()[lineId], v.vaultFor(lineId).texts())
    }

    /** True if any saved line has a real phone number. */
    fun anyPhoneNumber(ctx: Context): Boolean = lines(ctx).any { hasPhoneNumber(ctx, it.id) }

    /** Saved lines that have a real phone number (the active lines shown on Phone Link). */
    fun activePhoneLines(ctx: Context): List<JmpLine> = linesWithNumbers(ctx).filter { hasPhoneNumber(ctx, it.id) }

    /** Signed-in lines confirmed to have no phone number (mark "P": new in-app sign-up, or JMP said so). */
    fun pendingLines(ctx: Context): List<JmpLine> = lines(ctx).filter { confirmedNoNumber(ctx, it.id) }

    /** See [JmpLinePhone.confirmedNoNumber]. */
    fun confirmedNoNumber(ctx: Context, lineId: String): Boolean {
        val v = vault(ctx)
        val line = v.lines().firstOrNull { it.id == lineId } ?: return false
        return JmpLinePhone.confirmedNoNumber(lineWithNumber(ctx, line), v.phoneMarks()[lineId], v.vaultFor(lineId).texts())
    }

    /**
     * 2.2.32 HOSS B2: setup "Sign out" removes only confirmed-numberless ("P") lines, and only after the user confirmed.
     * Unprobed or unknown lines (possibly paid legacy lines) are never removed here. Returns how many lines were removed.
     */
    fun signOutPendingLines(ctx: Context, confirmed: Boolean): Int {
        val v = vault(ctx)
        val pend = JmpLinePhone.linesRemovableBySetupSignOut(linesWithNumbers(ctx), v.phoneMarks(), confirmed) { v.vaultFor(it).texts() }
        pend.forEach { removeLine(ctx, it.id) }
        return pend.size
    }

    /** Background probe of one line after it connects, if its number isn't stored yet. */
    private suspend fun probeLineOnConnect(ctx: Context, lineId: String) {
        val line = vault(ctx).lines().firstOrNull { it.id == lineId } ?: return
        if (JmpLinePhone.validNumber(lineWithNumber(ctx, line).number) != null) return
        probeLine(ctx, lineId)
    }

    /** Asks JMP about one line and saves the answer. Returns true if the saved state changed. */
    private suspend fun probeLine(ctx: Context, lineId: String): Boolean {
        if (!discovering.add(lineId)) return false
        try {
            val c = clientFor(ctx, lineId)
            val before = vault(ctx).phoneMarks()[lineId]
            return when (val f = JmpLinePhone.discover(c)) {
                is JmpLinePhone.Found.Number -> { vault(ctx).saveDiscoveredNumber(lineId, f.e164); vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_ACTIVE); true }
                JmpLinePhone.Found.HasNumber -> { if (before != JmpMultiVault.MARK_ACTIVE) { vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_ACTIVE); true } else false }
                // A line already confirmed to have a number is never downgraded by a later "register" answer.
                JmpLinePhone.Found.NoNumber -> { if (before != JmpMultiVault.MARK_PENDING && before != JmpMultiVault.MARK_ACTIVE) { vault(ctx).setPhoneMark(lineId, JmpMultiVault.MARK_PENDING); true } else false }
                JmpLinePhone.Found.Unknown -> false
            }
        } finally { discovering.remove(lineId) }
    }

    /**
     * Asks JMP about every saved line whose number isn't stored yet and saves the answer (encrypted).
     * Lines already confirmed by JMP as having a number are skipped. Runs off the main thread; never throws.
     */
    suspend fun refreshPhoneNumbers(ctx: Context) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        var changed = false
        for (line in lines(ctx)) {
            if (JmpLinePhone.validNumber(lineWithNumber(ctx, line).number) != null) continue
            if (probeLine(ctx, line.id)) changed = true
        }
        if (changed) phoneStateVersion.value = phoneStateVersion.value + 1
    }

    fun removeLine(ctx: Context, lineId: String) {
        clients.remove(lineId)?.signOut()
        vault(ctx).removeLine(lineId)
        val next = vault(ctx).lines().firstOrNull()?.id ?: JmpMultiVault.PRIMARY_ID
        activeId = next
    }

    fun totalUnreadCount(ctx: Context): Int {
        val ls = lines(ctx)
        if (ls.isEmpty()) return clients[activeId]?.unreadCount ?: 0
        return ls.sumOf { clientFor(ctx, it.id).unreadCount }
    }

    /** In-app sign-up: makes one Jabber account on a user tap, saves it in the active or new line vault and signs in. */
    fun signup(ctx: Context): JmpSignup = signup ?: synchronized(this) {
        signup ?: run {
            val app = ctx.applicationContext
            val c = get(app)
            val v = vault(app).vaultFor(activeLineId(app))
            JmpSignup(SmackJmpRegistrar(app), v, signIn = { a -> addLine(app, a, pendingSignup = true) }, net = { c.net }).also { signup = it }
        }
    }

    private fun wireClient(c: JmpClient, lineId: String) {
        val notify = lastNotify
        val ring = lastRing
        if (notify != null) {
            c.notifier = JmpNotifier { thread, body ->
                notify(if (thread == JmpAddress.SERVICE_THREAD) "JMP" else JmpAddress.pretty(thread), body)
            }
        }
        if (ring != null) {
            c.calls.listener = pc.android.phonelink.jmp.call.JmpCallListener { call, prev ->
                if (call != null && call.state == JmpCall.State.INCOMING && prev?.sid != call.sid) {
                    activeId = lineId
                    // 2.2.31 (PC-181): brief partial wake lock so Doze cannot suspend CPU before ring/full-screen alert starts.
                    runCatching {
                        appCtx?.getSystemService(PowerManager::class.java)
                            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "keyline:jmp-ring")
                            ?.acquire(pc.android.phonelink.PhoneLinkRingPolicy.WAKE_LOCK_RING_MS)
                    }
                    ring(call.number)
                } else if (prev?.state == JmpCall.State.INCOMING && call?.state != JmpCall.State.INCOMING) {
                    ring(null)
                    if (call?.state == JmpCall.State.ENDED && call.error == "Missed call") notify?.invoke(JmpAddress.pretty(call.number), "Missed call")
                }
            }
        }
        c.externalKeepAlive = true
    }

    /**
     * Service started: connect all saved lines (if unlocked) with KeyLine's proxy and SMP keepalive, watch the network.
     */
    fun onServiceStart(ctx: Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (String, String) -> Unit, ring: (String?) -> Unit = {}) {
        appCtx = ctx.applicationContext
        lastNotify = notify
        lastRing = ring
        lastNet = JmpNet(socks?.first, socks?.second ?: 0, smpKeepIdleSec)
        val ls = lines(ctx)
        if (ls.isEmpty()) {
            val c = get(ctx)
            wireClient(c, activeLineId(ctx))
            c.start(lastNet)
        } else {
            ls.forEach { line ->
                val c = clientFor(ctx, line.id)
                wireClient(c, line.id)
                c.start(lastNet)
            }
        }
        if (netCallback == null) runCatching {
            val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { clients.values.forEach { it.onNetworkAvailable() } }
            }
            cm.registerDefaultNetworkCallback(cb); netCallback = cb
        }
        startAlarm(ctx.applicationContext)
    }

    fun onServiceStop(ctx: Context) {
        clients.values.forEach { it.stop() }
        netCallback?.let { cb -> runCatching { ctx.applicationContext.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        netCallback = null
        stopAlarm(ctx.applicationContext)
    }

    fun onForeground(fg: Boolean) { clients.values.forEach { it.setForeground(fg) } }

    /** SMP traffic arrived (radio already up): ping active JMP lines early if half the interval has passed. */
    fun onRadioWake() {
        if (clients.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRadioWakeMs < 60_000L) return
        lastRadioWakeMs = now
        scope.launch { clients.values.forEach { c -> runCatching { c.keepAliveTick(early = true) } } }
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, ALARM_REQ, Intent(ACTION_PING).setPackage(ctx.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(ctx: Context) {
        if (clients.isEmpty()) return
        val every = JmpKeepAlive.pingSec(lastNet.smpKeepIdleSec)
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
                        try { clients.values.forEach { c -> runCatching { c.keepAliveTick() } } }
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
