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
import chat.simplex.common.views.keyline.PrivacyCallBridge
import chat.simplex.common.views.keyline.detectVpn
import chat.simplex.common.views.keyline.openVpnExplainer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import pc.android.ui.PrivacyCallUnverifiedLabel
import pc.android.ui.PrivacyCallTorNote
import pc.android.home.CallRoute
import pc.android.ui.PrivacyVpnChip
import pc.security.PrivacyStatus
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
  val relay = base.copy(anomalies = base.anomalies + (if (encFailed) setOf(Anomaly.ENCRYPTION_FAILED) else emptySet()),
    ipSharedWithPeer = PcFasterCall.ipShared(call)) // Keyline 1.0.5: "Faster call" sent our candidates to the peer
  // Keyline 1.0.5: with the user's own ICE servers the relay isn't SimpleX Chat's: the badge says "a relay"
  BadgeEngine.Copy.customRelayServers = getIceServers() != null
  // KeyLine 2.2: IP lines say "your VPN's IP address" when this phone's VPN is on (the other person's VPN can't be seen)
  BadgeEngine.Copy.localVpnOn = detectVpn() == pc.security.PrivacyStatus.Vpn.ON
  val pc = (if (PcCallFlow.installed) PcCallFlow.stateFor(call.contact.contactId) else null)
    // Keyline 1.0.5, Tor only: before the onion attempt starts (caller waiting for the offer), say "Connecting over Tor…"
    ?: if (PcCallFlow.torOnlyActive() && call.initialCallType == CallMediaType.Audio && !connected && !PcCallFlow.mixedRelayNote(call.contact.contactId)) PcCallFlow.connectingOverTor else null
  val inputs = when {
    pc == null -> relay
    pc.phase == PrivateCallState.Phase.RELAY -> pc.inputs(keyChanged, now - start, relayInputs = relay)
    else -> pc.inputs(keyChanged, now - start)
  }
  val badgeNow = BadgeEngine.evaluate(inputs)
  LaunchedEffect(badgeNow.state, connected) { if (connected && badgeNow.state != BadgeState.CHECKING) chat.simplex.common.views.keyline.KeylineCallLog.record(call.contact.contactId, badgeNow.state) }
  LaunchedEffect(pinId, call.localMediaSources.mic) { if (PcCallFlow.installed) PcCallFlow.setMuted(call.contact.contactId, !call.localMediaSources.mic) }
  val callPath = PrivacyStatus.callPathOf(badgeNow)
  LaunchedEffect(callPath, connected) { if (connected) chat.simplex.common.views.keyline.KeylineCallLog.recordRoute(call.contact.contactId, when (callPath) {
    PrivacyStatus.CallPath.SECURE_TOR -> CallRoute.TOR
    PrivacyStatus.CallPath.RELAYED, PrivacyStatus.CallPath.RELAYED_IP_VISIBLE -> CallRoute.RELAY
    PrivacyStatus.CallPath.DIRECT_IP_VISIBLE -> CallRoute.DIRECT
    else -> null }) }
  val codeAlert = keyChanged == true
  DisposableEffect(pinId) {
    PrivacyCallBridge.path = callPath
    PrivacyCallBridge.codeChanged = codeAlert
    onDispose { PrivacyCallBridge.path = PrivacyStatus.CallPath.NONE; PrivacyCallBridge.codeChanged = false }
  }
  LaunchedEffect(callPath, codeAlert) { PrivacyCallBridge.path = callPath; PrivacyCallBridge.codeChanged = codeAlert }
  val verified = when {
    codeAlert -> PrivacyStatus.Verified.CODE_CHANGED
    call.contact.verified -> PrivacyStatus.Verified.VERIFIED
    else -> PrivacyStatus.Verified.NOT_YET
  }
  val callSnap = PrivacyStatus.evaluate(PrivacyStatus.Inputs(vpn = detectVpn(), call = callPath, verified = verified, securityCodeChanged = codeAlert, contactName = call.contact.displayName))
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      PcCallSecurityOverlay(inputs, call.contact.chatViewName, alert, onEndCall = endCall,
        onAcceptNewKey = { code?.let { c -> CoroutineScope(Dispatchers.IO).launch { pins.accept(pinId, c) } }; keyChanged = false })
      Spacer(Modifier.width(8.dp))
      PrivacyVpnChip(callSnap, onOpen = { openVpnExplainer() })
    }
    PrivacyCallUnverifiedLabel(callSnap)
    // Keyline 1.1.0: only one side has Extra security: Tor on, so this call is on the relay (still end-to-end encrypted)
    PrivacyCallTorNote(PcCallFlow.mixedRelayNote(call.contact.contactId))
  }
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
 * connection; hanging up goes through End). Message only, no action button (11:11): the user switches manually.
 */
fun showCallFailedFallback(call: Call) {
  AlertManager.shared.showAlertMsg(title = pc.android.ui.CALL_FAILED_TITLE, text = pc.android.ui.POOR_CONNECTION_TITLE)
}

/**
 * Keyline 1.0.5, Tor only: the private path couldn't be set up (or restored mid-call), so the call ended instead of moving to
 * a relay. Offer a voice message: it goes as a normal SimpleX message, over Tor. Strings: Legal review.
 */
const val TOR_ONLY_FAILED_TITLE = "Couldn't connect over Tor"
const val TOR_ONLY_DROPPED_TITLE = "Call dropped"
const val TOR_ONLY_FAILED_TEXT = "This call couldn't connect. You both have Extra security: Tor on, so calls only go through Tor, and Tor can be slow or blocked on some networks. Try again, or send a voice message. It's also sent over Tor." // 1.1.0: shown only when both sides have it on
const val TOR_ONLY_VOICE_BUTTON = "Send voice message"
const val TOR_ONLY_CLOSE_BUTTON = "Close"

fun showTorOnlyFallback(rh: Long?, contact: chat.simplex.common.model.Contact, midCall: Boolean) {
  AlertManager.shared.showAlertDialog(
    title = if (midCall) TOR_ONLY_DROPPED_TITLE else TOR_ONLY_FAILED_TITLE,
    text = TOR_ONLY_FAILED_TEXT,
    confirmText = TOR_ONLY_VOICE_BUTTON,
    onConfirm = { withBGApi { openDirectChat(rh, contact.contactId) } },
    dismissText = TOR_ONLY_CLOSE_BUTTON,
    parseHtml = false,
  )
}

private fun cand(t: RTCIceCandidateType?): WebRtcCallMapping.Candidate? = when (t) {
  RTCIceCandidateType.Host -> WebRtcCallMapping.Candidate.HOST
  RTCIceCandidateType.ServerReflexive -> WebRtcCallMapping.Candidate.SRFLX
  RTCIceCandidateType.PeerReflexive -> WebRtcCallMapping.Candidate.PRFLX
  RTCIceCandidateType.Relay -> WebRtcCallMapping.Candidate.RELAY
  null -> null
}
