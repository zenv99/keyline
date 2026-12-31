package pc.android.phonelinkentry

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import pc.android.home.KeylineTheme
import pc.android.phonelink.JmpCallScreen
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpRuntime
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelink.jmp.call.WebViewCallEngine
import pc.android.ui.PcTheme

/**
 * JMP call screen (outgoing, incoming over the lock screen, in call). Media runs in [WebViewCallEngine] (the system
 * WebView's WebRTC, as KeyLine calls). Needs only permissions KeyLine already has: RECORD_AUDIO (asked at first call) and
 * MODIFY_AUDIO_SETTINGS (speaker).
 */
class PhoneLinkCallActivity : ComponentActivity() {
    private var engine: WebViewCallEngine? = null
    private lateinit var audio: AudioManager
    private var ownsMode = false
    private var ringtone: Ringtone? = null
    /** 2.2.41: chosen ring (Default ringtone) played with its trim; null when the phone default ring is used. */
    private var chosenRing: android.media.MediaPlayer? = null
    private var chosenRingJob: kotlinx.coroutines.Job? = null
    private var afterMic: (() -> Unit)? = null
    private var localError by mutableStateOf<JmpCall?>(null)
    /** 2.2.38: the line this call screen belongs to (from the intent or the ringing line), not just the saved selected line. */
    private var boundLineId by mutableStateOf<String?>(null)
    private fun lineIdNow(): String = boundLineId ?: JmpRuntime.activeLineId(this)
    private val calls get() = JmpRuntime.clientFor(this, lineIdNow()).calls

    /** Bind to the intent's line (or the ringing line). Returns true when the screen is on the line the intent asked for. */
    private fun bindFor(i: Intent?): Boolean {
        val known = JmpRuntime.lines(this).map { it.id }
        // The ringing line, else a line with a live call (the ring marker is cleared as soon as a call stops ringing).
        val ring = if (i?.action == ACTION_DIAL) null else JmpRuntime.ringingLineId ?: known.firstOrNull { JmpRuntime.clientFor(this, it).calls.call.value?.live == true }
        val target = pc.android.phonelink.PhoneLinkCallLine.resolve(i?.getStringExtra(EXTRA_LINE_ID), ring, JmpRuntime.activeLineId(this), known) ?: return true
        val cur = boundLineId
        val curLive = cur != null && JmpRuntime.clientFor(this, cur).calls.call.value?.live == true
        val targetRinging = JmpRuntime.clientFor(this, target).calls.call.value?.state == JmpCall.State.INCOMING
        if (pc.android.phonelink.PhoneLinkCallLine.shouldRebind(cur, target, curLive, targetRinging)) {
            boundLineId = target
            // The keeper owns the engine and attaches it to this line's call.
            if (engine != null) engine = PhoneLinkCallKeeper.engineFor(this, target)
        }
        return boundLineId == target
    }
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val run = afterMic; afterMic = null
        if (ok) { jlog("mic permission granted"); run?.invoke() } else {
            jlog("mic permission denied")
            val c = calls.call.value
            if (c?.state == JmpCall.State.INCOMING) calls.decline()
            localError = JmpCall("mic", c?.number ?: intent.getStringExtra(EXTRA_NUMBER) ?: "", true, JmpCall.State.FAILED, error = PhoneLinkCopy.CALL_MIC_OFF)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = getSystemService(AudioManager::class.java)
        // Quiet-call fix: the volume keys change the call volume (STREAM_VOICE_CALL), as on SimpleX's own call screen.
        volumeControlStream = AudioManager.STREAM_VOICE_CALL
        bindFor(intent)
        engine = PhoneLinkCallKeeper.engineFor(this, lineIdNow())
        PhoneLinkCallKeeper.screenCreated(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (calls.call.value?.live == true) moveTaskToBack(true) else finish() }
        })
        handle(intent)
        setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                val live by calls.call.collectAsState()
                val c = localError ?: live
                LaunchedEffect(c?.sid, c?.state, c?.speaker, live?.state) {
                    // A refused answer leaves the incoming call ringing underneath the message.
                    route(if (live?.state == JmpCall.State.INCOMING) live else c)
                    if (c == null) { if (localError == null) { delay(300); if (calls.call.value == null) finish() } }
                    else if (c.state == JmpCall.State.ENDED) { delay(2500); calls.dismiss(); finish() }
                }
                // Swipe down on a live call minimizes it (like WhatsApp): the call goes on, KeyLine shows a "Tap to return" bar.
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    var dy = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dy = 0f },
                        onVerticalDrag = { _, d -> dy += d },
                        onDragEnd = { if (dy > 80.dp.toPx() && calls.call.value?.live == true) minimize() },
                    )
                }) { androidx.compose.runtime.CompositionLocalProvider(pc.android.phonelink.LocalContactNames provides pc.android.phonelink.rememberContactNames()) {
                    AndroidView(factory = { val ev = engine!!; PhoneLinkCallKeeper.detachView(ev); ev.view }, modifier = Modifier.size(1.dp))
                    if (c != null) JmpCallScreen(c,
                        onAccept = { if (!torBlocksAnswer()) withMic { calls.accept() } },
                        onDecline = {
                            val wasRinging = calls.call.value?.state == JmpCall.State.INCOMING
                            calls.decline()
                            if (!wasRinging) declineStale()
                            if (!wasRinging) finish()
                        },
                        onHangUp = { calls.hangUp() },
                        onMute = { calls.setMuted(it) },
                        onSpeaker = { calls.setSpeaker(it) },
                        onDigit = { calls.dtmf(it) },
                        onClose = { val ringing = calls.call.value?.state == JmpCall.State.INCOMING; localError = null; if (!ringing) { calls.dismiss(); finish() } },
                        onCallAgain = if (c?.sid == "offline") ({ localError = null; handle(Intent(this@PhoneLinkCallActivity, PhoneLinkCallActivity::class.java).setAction(ACTION_DIAL).putExtra(EXTRA_NUMBER, c.number).putExtra(EXTRA_LINE_ID, lineIdNow())) }) else null)
                } }
            } } }
        }
    }

    /** Decline with no live incoming call behind it: remove the incoming-call notification and stop any ring. */
    private fun declineStale() {
        runCatching { getSystemService(android.app.NotificationManager::class.java).cancel(0x4A4D43) }
        // Drop the saved ring marker (KeylineIncomingCallGuard), so a later start or resume does not turn this
        // declined call into a missed-call notification and bring the badge back.
        runCatching { applicationContext.getSharedPreferences("keyline_incoming_call_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("jmp_pending", false).commit() }
        runCatching { ringtone?.stop() }; ringtone = null
        runCatching { JmpRuntime.endRingingCalls() }
        jlog("decline: no incoming call behind it, notification cleared")
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); bindFor(intent); handle(intent) }

    private fun handle(i: Intent?) {
        when (i?.action) {
            ACTION_DIAL -> {
                val n = i.getStringExtra(EXTRA_NUMBER) ?: return
                i.action = null
                // Dialling never takes the screen off a live call on another line.
                if (boundLineId != null && JmpRuntime.lines(this).any { it.id == i.getStringExtra(EXTRA_LINE_ID) } && boundLineId != i.getStringExtra(EXTRA_LINE_ID)) return
                val lineId = lineIdNow()
                val client = JmpRuntime.clientFor(this, lineId)
                // 2.2.32: no phone number on this line: refuse the call instead of pretending to call.
                if (!JmpRuntime.hasPhoneNumber(this, lineId)) { jlog("dial refused: no phone number on this line"); localError = JmpCall("nonumber", n, true, JmpCall.State.FAILED, error = PhoneLinkCopy.NEED_NUMBER); return }
                if (torBlocks(client, n)) return
                if (client.status.value != JmpClient.Status.ONLINE) {
                    // 2.2.33 HOSS P0-5.4: show "Connecting…" and wait up to 15 s instead of failing at once.
                    localError = JmpCall("connecting", n, true, JmpCall.State.CONNECTING, error = PhoneLinkCopy.CALL_WAIT_CONNECTING)
                    client.ensureConnecting()
                    lifecycleScope.launch {
                        var waited = 0L
                        while (waited < 15_000L && client.status.value != JmpClient.Status.ONLINE) { delay(250); waited += 250 }
                        if (localError?.sid != "connecting") return@launch
                        if (client.status.value == JmpClient.Status.ONLINE) {
                            localError = null
                            withMic { if (calls.dial(n) == null && calls.call.value?.live != true) localError = JmpCall("bad", n, true, JmpCall.State.FAILED, error = PhoneLinkCopy.BAD_NUMBER) }
                        } else {
                            localError = JmpCall("offline", n, true, JmpCall.State.FAILED, error = PhoneLinkCopy.CALL_OFFLINE)
                        }
                    }
                    return
                }
                withMic { if (calls.dial(n) == null && calls.call.value?.live != true) localError = JmpCall("bad", n, true, JmpCall.State.FAILED, error = PhoneLinkCopy.BAD_NUMBER) }
            }
            ACTION_ANSWER -> { i.action = null; if (!torBlocksAnswer()) withMic { calls.accept() } }
            ACTION_DECLINE -> {
                i.action = null
                val wasRinging = calls.call.value?.state == JmpCall.State.INCOMING
                calls.decline()
                // A stale incoming call (no call behind the notification any more) must still go away.
                if (!wasRinging) declineStale()
                finish()
            }
        }
    }

    private fun withMic(f: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { jlog("mic permission already on"); f() }
        else { jlog("mic permission asked"); afterMic = f; mic.launch(Manifest.permission.RECORD_AUDIO) }
    }

    private fun jlog(s: String) { runCatching { pc.android.phonelink.jmp.JmpConnect.log("jmp_call " + s) } }

    /** Call audio (WebRTC) does not go through Tor, so a call is not started while Tor is on. */
    private fun torBlocks(client: JmpClient, n: String): Boolean {
        if (!client.net.viaTor) return false
        jlog("dial refused: Tor is on")
        localError = JmpCall("tor", n, true, JmpCall.State.FAILED, error = CALL_TOR_ON)
        return true
    }

    /** Answering while Tor is on is refused the same way; the incoming call keeps ringing and can still be declined. */
    private fun torBlocksAnswer(): Boolean {
        val client = JmpRuntime.clientFor(this, lineIdNow())
        if (!client.net.viaTor) return false
        jlog("answer refused: Tor is on")
        localError = JmpCall("tor", calls.call.value?.number ?: "", false, JmpCall.State.FAILED, error = CALL_TOR_ON)
        return true
    }

    /** Ring while incoming (the notification rings when KeyLine is in the background); call audio mode and speaker while in a call. */
    private fun route(c: JmpCall?) {
        val ringing = c?.state == JmpCall.State.INCOMING
        // 2.2.41: the chosen ring, unless it is missing or unreadable; then the phone default ring as before.
        val chosen = if (ringing && ringtone == null && chosenRing == null) chosenRingToPlay() else null
        if (chosen != null) startChosenRing(chosen)
        else if (ringing && ringtone == null && chosenRing == null && pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(audio.ringerMode)) runCatching {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also {
                it.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) it.isLooping = true
                it.play()
            }
        } else if (!ringing) { runCatching { ringtone?.stop() }; ringtone = null; stopChosenRing() }
        val inCall = c != null && c.live && !ringing && c.sid == calls.call.value?.sid
        if (inCall) PhoneLinkCallService.start(this, lineIdNow())
        if (inCall && !ownsMode) { audio.mode = AudioManager.MODE_IN_COMMUNICATION; ownsMode = true }
        speaker(inCall && c?.speaker == true)
        if (!inCall && ownsMode) { audio.mode = AudioManager.MODE_NORMAL; ownsMode = false }
    }

    /** The saved global ring when one is chosen and can be opened, else null (phone default ring). */
    private fun chosenRingToPlay(): pc.android.sounds.KeylineSoundChoice? {
        val c = runCatching { pc.android.sounds.KeylineSoundChoices.globalRing(this) }.getOrNull() ?: return null
        val uri = c.uri?.takeIf { it.isNotBlank() && it != pc.android.sounds.KeylineSoundChoices.SILENT } ?: return null
        val readable = runCatching { contentResolver.openAssetFileDescriptor(android.net.Uri.parse(uri), "r")?.use { true } ?: false }.getOrDefault(false)
        return if (readable) c else null
    }

    /**
     * Plays the chosen ring in the trim saved with it, repeating. Silent or vibrate: no sound, like the phone default ring.
     * Do Not Disturb: no sound unless calls may ring (repeat callers, starred contacts), as the system decides for calls.
     */
    private fun startChosenRing(c: pc.android.sounds.KeylineSoundChoice) {
        val normal = pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(audio.ringerMode)
        val dndAllows = runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            when (nm.currentInterruptionFilter) {
                android.app.NotificationManager.INTERRUPTION_FILTER_ALL, android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> true
                android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
                    nm.notificationPolicy.priorityCategories and android.app.NotificationManager.Policy.PRIORITY_CATEGORY_CALLS != 0
                else -> false
            }
        }.getOrDefault(true)
        val player = runCatching {
            android.media.MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@PhoneLinkCallActivity, android.net.Uri.parse(c.uri))
                prepare()
            }
        }.getOrNull()
        if (player == null) {
            // Could not open it after all: phone default ring.
            if (normal) runCatching {
                ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also {
                    it.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    if (Build.VERSION.SDK_INT >= 28) it.isLooping = true
                    it.play()
                }
            }
            return
        }
        chosenRing = player
        val clip = c.durationMs.coerceIn(500, 30_000).toLong()
        chosenRingJob = lifecycleScope.launch {
            while (chosenRing === player) {
                if (normal && dndAllows) runCatching { player.seekTo(c.startMs); player.start() }
                delay(clip)
                runCatching { if (player.isPlaying) player.pause() }
            }
        }
    }

    private fun stopChosenRing() {
        chosenRingJob?.cancel(); chosenRingJob = null
        chosenRing?.let { p -> runCatching { p.stop() }; runCatching { p.release() } }
        chosenRing = null
    }

    private fun speaker(on: Boolean) = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            if (on) audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { audio.setCommunicationDevice(it) }
            else audio.clearCommunicationDevice()
        } else legacySpeaker(on)
    }

    @Suppress("DEPRECATION")
    private fun legacySpeaker(on: Boolean) { audio.isSpeakerphoneOn = on }

    /** Minimize: leave the call screen without ending the call, and show KeyLine. */
    private fun minimize() {
        jlog("call screen minimized")
        moveTaskToBack(true)
        runCatching { startActivity(Intent().setClassName(packageName, "chat.simplex.app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
    }

    override fun onResume() {
        super.onResume()
        runCatching { JmpRuntime.noteCallScreen(this, lineIdNow(), true) }
        PhoneLinkCallKeeper.screenShown.value = true
    }

    override fun onPause() {
        runCatching { JmpRuntime.noteCallScreen(this, lineIdNow(), false) }
        PhoneLinkCallKeeper.screenShown.value = false
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { ringtone?.stop() }; ringtone = null
        stopChosenRing()
        // Leaving the call screen (Back, Home, another screen) must not end a live call: the keeper holds the
        // WebView and the ongoing-call service keeps it running. Only an ended call frees it.
        engine?.let { e ->
            PhoneLinkCallKeeper.screenDestroyed(applicationContext, this, e)
        }
        engine = null
        if (ownsMode && !PhoneLinkCallKeeper.callLive(applicationContext, lineIdNow())) { speaker(false); audio.mode = AudioManager.MODE_NORMAL; ownsMode = false }
        super.onDestroy()
    }

    companion object {
        const val CALL_TOR_ON = "Calls can't use Tor. Turn off Tor to call."
        const val ACTION_DIAL = "pc.android.phonelink.jmp.DIAL"
        const val ACTION_ANSWER = "pc.android.phonelink.jmp.ANSWER"
        const val ACTION_DECLINE = "pc.android.phonelink.jmp.DECLINE"
        const val ACTION_SHOW = "pc.android.phonelink.jmp.SHOW"
        const val EXTRA_NUMBER = "number"
        const val EXTRA_LINE_ID = "lineId"
        /** [lineId] = the line the user is calling from; null = the saved selected line. */
        fun dialIntent(ctx: Context, number: String, lineId: String? = null) = Intent(ctx, PhoneLinkCallActivity::class.java).setAction(ACTION_DIAL).putExtra(EXTRA_NUMBER, number)
            .also { if (!lineId.isNullOrEmpty()) it.putExtra(EXTRA_LINE_ID, lineId) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
