package chat.simplex.common.views.call

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import chat.simplex.common.model.ChatModel.controller
import kotlinx.coroutines.*
import pc.android.CodePinStore
import pc.android.DeviceAlertSignal
import pc.android.ui.PcCallSecurityOverlay
import pc.android.ui.WebRtcCallMapping
import pc.security.Anomaly
import pc.security.BadgeEngine
import pc.security.BadgeState
import pc.voice.PrivateCallState
import pc.voice.CallQualityMonitor
import pc.android.ui.PoorConnectionPrompt
import chat.simplex.common.platform.showToast
import chat.simplex.common.views.chatlist.openDirectChat
import chat.simplex.common.views.helpers.withBGApi
import chat.simplex.common.views.helpers.AlertManager
import java.io.File

/**
 * Private calling glue for SimpleX's real call screen:
 *  - one badge (nothing extra when fine);
 *  - TOFU on SimpleX's contact connection code: a changed code turns the badge red with the banner + beep + vibration;
 *  - "I know, they got a new phone" re-pins; "End call" ends the call;
 *  - onion-first (M5): while PcCallFlow runs the call over an onion stream the badge reads its state (Secure: Tor confirmed,
 *    no ICE sockets); a relay call that followed a failed/dropped onion attempt carries "Tor couldn't connect" / DOWNGRADE.
 */
@Composable
fun PcCallSecurity(call: Call, endCall: () -> Unit) {
  val ctx = LocalContext.current
  val pins = remember { CodePinStore(File(ctx.filesDir, "pc/codepins.v1")) }
  val alert = remember { DeviceAlertSignal(ctx) }
  val pinId = "${call.remoteHostId ?: 0}:${call.contact.contactId}"
  var code by remember(pinId) { mutableStateOf<String?>(null) }
  var keyChanged by remember(pinId) { mutableStateOf<Boolean?>(null) }
  LaunchedEffect(pinId) {
    val c = withContext(Dispatchers.IO) { runCatching { controller.apiGetContactCode(call.remoteHostId, call.contact.contactId)?.second }.getOrNull() } ?: return@LaunchedEffect
    code = c
    keyChanged = withContext(Dispatchers.IO) { pins.observe(pinId, c) } == CodePinStore.Observation.CHANGED
  }
  val start = remember(pinId) { System.currentTimeMillis() }
  var now by remember { mutableStateOf(start) }
  LaunchedEffect(pinId) { while (isActive) { delay(1000); now = System.currentTimeMillis() } }
  val connected = call.callState == CallState.Connected
  val base = WebRtcCallMapping.inputs(connected, cand(call.connectionInfo?.localCandidateType), cand(call.connectionInfo?.remoteCandidateType),
    e2eFrames = call.encrypted, keyChanged = keyChanged, millis = now - start)
  // E2E was offered locally but the call connected without it: an anomaly, not just "not secure".
  val encFailed = connected && (call.localCapabilities?.encryption == true) && !call.encrypted && !(PcCallFlow.installed && PcCallFlow.isOnion(call.contact.contactId))
  val relay = base.copy(anomalies = base.anomalies + (if (encFailed) setOf(Anomaly.ENCRYPTION_FAILED) else emptySet()))
  val pc = if (PcCallFlow.installed) PcCallFlow.stateFor(call.contact.contactId) else null
  val inputs = when {
    pc == null -> relay
    pc.phase == PrivateCallState.Phase.RELAY -> pc.inputs(keyChanged, now - start, relayInputs = relay)
    else -> pc.inputs(keyChanged, now - start)
  }
  val badgeNow = BadgeEngine.evaluate(inputs).state
  LaunchedEffect(badgeNow, connected) { if (connected && badgeNow != BadgeState.CHECKING) chat.simplex.common.views.keyline.KeylineCallLog.record(call.contact.contactId, badgeNow) }
  LaunchedEffect(pinId, call.localMediaSources.mic) { if (PcCallFlow.installed) PcCallFlow.setMuted(call.contact.contactId, !call.localMediaSources.mic) }
  PcCallSecurityOverlay(inputs, call.contact.chatViewName, alert, onEndCall = endCall,
    onAcceptNewKey = { code?.let { c -> CoroutineScope(Dispatchers.IO).launch { pins.accept(pinId, c) } }; keyChanged = false })
  PoorConnectionFallback(call, pc?.phase, endCall)
}

/**
 * "Poor connection? Switch to encrypted voice notes". Signals: WebRTC relay call -> reconnects (the WebView call exposes no
 * loss/jitter stats to Kotlin); onion call -> jitter-buffer concealment/late-frame ratio every second + onion reconnects.
 * 1.0.2: message only ("Weak signal. Send a voice message or text until it improves."), no button.
 */
@Composable
private fun PoorConnectionFallback(call: Call, onionPhase: PrivateCallState.Phase?, endCall: () -> Unit) {
  val id = call.contact.contactId
  val monitor = remember(id) { CallQualityMonitor() }
  var show by remember(id) { mutableStateOf(false) }
  var reason by remember(id) { mutableStateOf<CallQualityMonitor.Reason?>(null) }
  var dismissed by remember(id) { mutableStateOf(false) }
  LaunchedEffect(id, call.callState) { if (call.callState == CallState.Reconnecting) monitor.reconnect(System.currentTimeMillis()) }
  LaunchedEffect(id, onionPhase) { if (onionPhase == PrivateCallState.Phase.RECONNECTING_ONION) monitor.reconnect(System.currentTimeMillis()) }
  LaunchedEffect(id) {
    var last: Triple<Int, Int, Int>? = null
    while (isActive) {
      delay(1000)
      val t = System.currentTimeMillis()
      val cur = if (PcCallFlow.installed) PcCallFlow.jitterCounters(id) else null
      val loss = if (cur != null && last != null) CallQualityMonitor.lossPct(cur.first - last.first, cur.second - last.second, cur.third - last.third) else null
      last = cur
      monitor.sample(t, lossPct = loss)
      show = call.callState == CallState.Connected || call.callState == CallState.Reconnecting
      // 1.0.2: a reconnecting call is poor quality right now: say so at once (unless dismissed), not only after the monitor's window.
      show = show && (monitor.shouldPrompt(t) || (call.callState == CallState.Reconnecting && !dismissed)); reason = monitor.reason ?: if (call.callState == CallState.Reconnecting) CallQualityMonitor.Reason.RECONNECTS else null
    }
  }
  if (show) PoorConnectionPrompt(reason,
    onDismiss = { monitor.dismiss(System.currentTimeMillis()); dismissed = true; show = false })
}

/**
 * 1.0.2: the call dropped because the connection failed (call.js sends "ended" only for a failed / disconnected peer
 * connection; hanging up goes through End). Message only, no action button (Zen 11:11): the user switches manually.
 */
fun showCallFailedFallback(call: Call) {
  AlertManager.shared.showAlertMsg(title = pc.android.ui.CALL_FAILED_TITLE, text = pc.android.ui.POOR_CONNECTION_TITLE)
}

private fun cand(t: RTCIceCandidateType?): WebRtcCallMapping.Candidate? = when (t) {
  RTCIceCandidateType.Host -> WebRtcCallMapping.Candidate.HOST
  RTCIceCandidateType.ServerReflexive -> WebRtcCallMapping.Candidate.SRFLX
  RTCIceCandidateType.PeerReflexive -> WebRtcCallMapping.Candidate.PRFLX
  RTCIceCandidateType.Relay -> WebRtcCallMapping.Candidate.RELAY
  null -> null
}
