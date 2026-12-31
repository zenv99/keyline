package pc.android.phonelinkentry

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import pc.android.phonelink.jmp.JmpRuntime
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelink.jmp.call.WebViewCallEngine

/**
 * Keeps a My Number call running when the call screen is left (Back, Home, another screen), like a normal phone call.
 *
 * Before, the call screen owned the WebView that runs the call audio. When the screen was destroyed (for example when
 * the system closed the finished-looking call task, or the screen was recreated), onDestroy hung up a live call or
 * destroyed the WebView, and the call dropped.
 *
 * Now the WebView belongs to this keeper (application context), stays attached to the call while it is live, and
 * [PhoneLinkCallService] (foreground, ongoing notification, tap to return) keeps the process in the foreground.
 * Same idea as KeyLine's own calls: a static WebView (CallView.android.kt) plus CallService.
 */
object PhoneLinkCallKeeper {
    @Volatile private var engine: WebViewCallEngine? = null
    @Volatile private var lineId: String? = null
    private var watcher: kotlinx.coroutines.Job? = null
    private val screens = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Any, Boolean>())
    /** Quiet-call fix: audio focus held for the whole live call, also after the call screen is gone (as SimpleX's ActiveCallState). */
    private var focus: android.media.AudioFocusRequest? = null

    fun screenCreated(screen: Any) { screens.add(screen) }
    init {
        // Mic fix: removing or signing out a line ends that line's call and frees its WebView, service and audio routing.
        JmpRuntime.onLineRemoved = { ctx, line -> releaseLine(ctx, line) }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** True while the call screen is in front. The in-app "Tap to return" bar hides while it is. */
    val screenShown = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** A live My Number call on any line (line id, call), or null. */
    fun liveCall(ctx: Context): Pair<String, JmpCall>? = JmpRuntime.loadedLiveCall()

    fun hangUpLive(ctx: Context, targetLine: String? = null, sid: String? = null) {
        val live = liveCall(ctx) ?: return
        val line = targetLine ?: live.first
        runCatching {
            val manager = JmpRuntime.clientFor(ctx, line).calls
            val c = manager.call.value
            if (c != null && c.live && (sid == null || c.sid == sid)) manager.hangUp()
        }
    }

    /** The engine for the call on [line]; the same one while that call lives, even across call screens. Main thread. */
    @Synchronized fun engineFor(ctx: Context, line: String): WebViewCallEngine {
        val e = engine
        if (e != null && lineId == line) return e
        if (e != null) release(ctx)
        val fresh = WebViewCallEngine(ctx.applicationContext)
        engine = fresh
        lineId = line
        JmpRuntime.clientFor(ctx, line).calls.attach(fresh)
        watch(ctx.applicationContext, line, fresh)
        return fresh
    }

    /** A call screen was destroyed. Keeps the engine while its call is live and frees it otherwise. */
    fun screenDestroyed(ctx: Context, screen: Any, e: WebViewCallEngine) {
        screens.remove(screen)
        if (engine !== e) return
        val line = lineId ?: return
        // Another call screen already took over this WebView.
        val others = screens.filterIsInstance<android.app.Activity>().any { !it.isDestroyed && !it.isFinishing }
        if (others) return
        detachView(e)
        if (!callLive(ctx, line)) release(ctx)
    }

    fun stopServiceAfterEnd(ctx: Context) {
        if (liveCall(ctx) == null) PhoneLinkCallService.stop(ctx)
    }

    /** Detaches the view from its screen without touching the call. Main thread. */
    fun detachView(e: WebViewCallEngine) {
        (e.view.parent as? ViewGroup)?.removeView(e.view)
    }

    /** True when the call on [line] is still going (not ended or failed). */
    fun callLive(ctx: Context, line: String): Boolean =
        JmpRuntime.clientFor(ctx, line).calls.call.value?.live == true

    private fun watch(app: Context, line: String, watched: WebViewCallEngine) {
        watcher?.cancel()
        watcher = scope.launch {
            // The screen creates the engine before dialing (and while asking for the microphone): wait for a live call.
            var seenLive = false
            JmpRuntime.clientFor(app, line).calls.call.collect { c ->
                if (engine !== watched) return@collect
                if (c != null && c.live) {
                    seenLive = true
                    if (c.state != JmpCall.State.INCOMING) holdAudio(app)
                } else if (seenLive) {
                    seenLive = false
                    PhoneLinkCallService.stop(app)
                    dropAudioFocus(app)
                    val hasScreen = screens.filterIsInstance<android.app.Activity>().any { !it.isDestroyed }
                    // The screen still shows the ended call; its WebView stays until the screen closes, as before.
                    if (!hasScreen) {
                        watcher = null
                        release(app)
                        throw kotlinx.coroutines.CancellationException("call over")
                    }
                }
            }
        }
    }

    /**
     * Quiet-call fix: while a call is live, keep MODE_IN_COMMUNICATION and hold audio focus for voice communication,
     * even when the call screen is minimized or destroyed (before, only the call screen set the mode, and nothing held
     * focus, so other apps' sound could play over the call). Main thread.
     */
    private fun holdAudio(app: Context) {
        runCatching {
            val audio = app.getSystemService(AudioManager::class.java)
            if (audio.mode != AudioManager.MODE_IN_COMMUNICATION) audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (focus == null && Build.VERSION.SDK_INT >= 26) {
                focus = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .build().also { audio.requestAudioFocus(it) }
            }
        }
    }

    private fun dropAudioFocus(ctx: Context) {
        val f = focus ?: return
        focus = null
        if (Build.VERSION.SDK_INT >= 26) runCatching { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(f) }
    }

    /** Mic fix: [line] was removed or signed out. Its call was already hung up; free its WebView, service and routing. */
    fun releaseLine(ctx: Context, line: String) {
        if (engine != null && lineId != line) return   // the kept engine belongs to another line's call
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) release(ctx, line)
        else android.os.Handler(main).post { release(ctx, line) }
    }

    /** Call over: free the WebView and stop the ongoing notification. */
    @Synchronized fun release(ctx: Context) = release(ctx, null)

    @Synchronized private fun release(ctx: Context, removedLine: String?) {
        val e = engine ?: run { PhoneLinkCallService.stop(ctx); dropAudioFocus(ctx); return }
        if (removedLine != null && lineId != removedLine) return
        val w = watcher; watcher = null; w?.cancel()
        val line = lineId
        engine = null; lineId = null
        // A removed line's client must not be recreated by clientFor just to detach.
        if (line != null && removedLine == null) runCatching { JmpRuntime.clientFor(ctx, line).calls.detach(e) }
        else if (line != null) runCatching { e.events = null }
        detachView(e)
        runCatching { e.destroy() }
        PhoneLinkCallService.stop(ctx)
        dropAudioFocus(ctx)
        runCatching {
            val audio = ctx.getSystemService(AudioManager::class.java)
            if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) audio.mode = AudioManager.MODE_NORMAL
            // Routing fix: the call screen may be gone, so clear the speaker / communication device here too.
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            else @Suppress("DEPRECATION") run { audio.isSpeakerphoneOn = false }
        }
    }
}

/** Foreground service with the ongoing "Call in progress" notification while a My Number call is live. */
class PhoneLinkCallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            PhoneLinkCallKeeper.hangUpLive(this, intent.getStringExtra(PhoneLinkCallActivity.EXTRA_LINE_ID), intent.getStringExtra(EXTRA_SID))
            PhoneLinkCallKeeper.stopServiceAfterEnd(this)
            return START_NOT_STICKY
        }
        val line = intent?.getStringExtra(PhoneLinkCallActivity.EXTRA_LINE_ID)
        val n = notification(line)
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(NTF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NTF_ID, n)
        } catch (e: Exception) {
            runCatching { startForeground(NTF_ID, n) }
        }
        if (PhoneLinkCallKeeper.liveCall(this)?.second?.state.let { it == null || it == JmpCall.State.INCOMING }) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else holdWakeLock()
        return START_NOT_STICKY
    }

    /** Dropped-call fix: keep the CPU awake for the live call, as SimpleX's CallService does. Released in onDestroy. */
    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            wakeLock = getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "keyline:jmp-call").apply { setReferenceCounted(false); acquire(4 * 60 * 60_000L) }
        }
    }

    override fun onDestroy() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        super.onDestroy()
    }

    /** Swiping KeyLine away in Recents must not end the call: only End (or the other side) hangs up. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (PhoneLinkCallKeeper.liveCall(this) == null) { stopSelf() }
        super.onTaskRemoved(rootIntent)
    }

    private fun notification(line: String?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Calls", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }
        val open = Intent(this, PhoneLinkCallActivity::class.java).setAction(PhoneLinkCallActivity.ACTION_SHOW)
            .also { if (!line.isNullOrEmpty()) it.putExtra(PhoneLinkCallActivity.EXTRA_LINE_ID, line) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, NTF_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        fun action(a: String, req: Int): PendingIntent = PendingIntent.getService(this, req,
            Intent(this, PhoneLinkCallService::class.java).setAction(a)
                .putExtra(PhoneLinkCallActivity.EXTRA_LINE_ID, line)
                .putExtra(EXTRA_SID, line?.let { runCatching { JmpRuntime.clientFor(this, it).calls.call.value?.sid }.getOrNull() }), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return b.setSmallIcon(android.R.drawable.sym_action_call)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Return", pi).build())
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "End", action(ACTION_END, NTF_ID + 1)).build())
            .setContentTitle("Call in progress")
            .setContentText("Tap to return")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_CALL)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        const val CHANNEL = "keyline_jmp_ongoing_call"
        const val NTF_ID = 0x4A4D44
        const val ACTION_END = "pc.android.phonelink.jmp.END_CALL"

        const val EXTRA_SID = "sid"

        fun start(ctx: Context, line: String?) {
            if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val i = Intent(ctx, PhoneLinkCallService::class.java).also { if (!line.isNullOrEmpty()) it.putExtra(PhoneLinkCallActivity.EXTRA_LINE_ID, line) }
            runCatching { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.applicationContext.stopService(Intent(ctx.applicationContext, PhoneLinkCallService::class.java)) }
        }
    }
}
