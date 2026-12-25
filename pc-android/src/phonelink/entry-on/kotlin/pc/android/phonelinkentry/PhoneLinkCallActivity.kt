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
            val e = engine
            if (e != null && cur != null) calls.detach(e)
            boundLineId = target
            if (e != null) calls.attach(e)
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
        val e = WebViewCallEngine(this); engine = e
        bindFor(intent)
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
                Box(Modifier.fillMaxSize()) { androidx.compose.runtime.CompositionLocalProvider(pc.android.phonelink.LocalContactNames provides pc.android.phonelink.rememberContactNames()) {
                    AndroidView(factory = { e.view }, modifier = Modifier.size(1.dp))
                    if (c != null) JmpCallScreen(c,
                        onAccept = { if (!torBlocksAnswer()) withMic { calls.accept() } },
                        onDecline = { calls.decline() },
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
            ACTION_DECLINE -> { i.action = null; calls.decline(); finish() }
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
        if (ringing && ringtone == null && pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(audio.ringerMode)) runCatching {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.also {
                it.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) it.isLooping = true
                it.play()
            }
        } else if (!ringing) { runCatching { ringtone?.stop() }; ringtone = null }
        val inCall = c != null && c.live && !ringing && c.sid == calls.call.value?.sid
        if (inCall && !ownsMode) { audio.mode = AudioManager.MODE_IN_COMMUNICATION; ownsMode = true }
        speaker(inCall && c?.speaker == true)
        if (!inCall && ownsMode) { audio.mode = AudioManager.MODE_NORMAL; ownsMode = false }
    }

    private fun speaker(on: Boolean) = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            if (on) audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { audio.setCommunicationDevice(it) }
            else audio.clearCommunicationDevice()
        } else legacySpeaker(on)
    }

    @Suppress("DEPRECATION")
    private fun legacySpeaker(on: Boolean) { audio.isSpeakerphoneOn = on }

    override fun onDestroy() {
        runCatching { ringtone?.stop() }; ringtone = null
        engine?.let { e -> calls.detach(e); if (isFinishing && calls.call.value?.live == true) calls.hangUp(); e.destroy() }
        engine = null
        if (ownsMode) { speaker(false); audio.mode = AudioManager.MODE_NORMAL; ownsMode = false }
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
