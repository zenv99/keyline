package chat.simplex.common.views.call

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import chat.simplex.common.PcBranding
import chat.simplex.common.model.ChatModel.controller
import chat.simplex.common.platform.chatModel
import chat.simplex.common.views.helpers.AlertManager

/**
 * Keyline 1.0.5 "Faster call (shows your IP)" (26 Nov). For THIS call only, after a one-tap confirm, the WebView
 * allows all ICE candidates (iceTransportPolicy "all") and renegotiates with an ICE restart over upstream's own restart
 * signalling (x.call.extra with a session, the reconnect path). The global "Always use relay" setting stays on. The other
 * person's app answers with its own policy, so their IP stays as hidden as before. ICE keeps the relay candidates, so a
 * call that can't connect directly stays on a relay; no answer in 15 s rolls the change back (call.js goDirect).
 * Offered only on WebRTC calls with the relay policy on and a peer that supports call reconnect (restart signalling):
 * never on Tor-only voice calls (onion path, no WebRTC), which are unchanged.
 */
object PcFasterCall {
  const val BUTTON = "Faster call (shows your IP)"
  const val CONFIRM_TEXT = "This can make the call faster and clearer, but the person you're calling can see your IP address. It's fastest when they tap Faster call too. A trusted VPN hides your IP from the other person, but your VPN provider can see it, and a VPN may not stop WebRTC from leaking your real IP."
  const val STILL_RELAY = "Couldn't connect directly, so this call stays on a relay. The other person may need to tap Faster call too."

  enum class Phase { IDLE, SWITCHING, SWITCHED }
  private class State(val owner: Any?) { val phase = mutableStateOf(Phase.IDLE); val ipShared = mutableStateOf(false) }
  @Volatile private var state = State(null)
  /** Per call: the state belongs to the call's ActiveCallState object (a new one per call), so a new call starts fresh. */
  private fun of(call: Call): State = state.takeIf { it.owner === call.androidCallState } ?: State(call.androidCallState).also { state = it }

  fun phase(call: Call) = of(call).phase.value
  /** Our candidates went to the peer (even if the call is still relayed): the badge adds "<name>'s device can see your IP address." */
  fun ipShared(call: Call) = of(call).ipShared.value

  fun available(call: Call): Boolean =
    allowed(PcBranding.KEYLINE, call.callState == CallState.Connected, chat.simplex.common.views.chat.KeylineTrusted.currentCallRelay(call.contact.contactId),
      call.contact.callReconnectSupported, PcCallFlow.installed && PcCallFlow.isOnion(call.contact.contactId), PcCallFlow.torOnlyActive() || chat.simplex.common.views.chat.KeylineTrusted.socksOn())

  /**
   * Keyline 1.1.0 (spec): while Extra security: Tor is on, Faster call (direct, shows your IP) is never offered,
   * for voice AND video (forceRelay keeps every WebRTC call relay-only). Media type is deliberately not an input.
   */
  fun allowed(keyline: Boolean, connected: Boolean, relayPolicy: Boolean, reconnectSupported: Boolean, onionCall: Boolean, extraSecurityTor: Boolean): Boolean =
    keyline && connected && relayPolicy && reconnectSupported && !onionCall && !extraSecurityTor

  fun confirm(call: Call) {
    AlertManager.shared.showAlertDialog(title = BUTTON, text = CONFIRM_TEXT, parseHtml = false, onConfirm = {
      val c = chatModel.activeCall.value
      // re-check on confirm: Extra security: Tor may have been turned on while the dialog was open
      if (c != null && c.androidCallState === call.androidCallState && phase(c) == Phase.IDLE && available(c)) {
        of(c).phase.value = Phase.SWITCHING
        chatModel.callCommand.add(WCallCommand.KlDirect)
      }
    })
  }

  fun onResult(call: Call, r: WCallResponse.KlDirect) {
    val s = of(call)
    if (r.sent) s.ipShared.value = true
    s.phase.value = if (r.ok) Phase.SWITCHED else Phase.IDLE
    if (!r.ok || r.relay == true) AlertManager.shared.showAlertMsg(title = STILL_RELAY)
  }
}

/** Same look as the call screen's existing pill control (DisabledBackgroundCallsButton) in the call-control colors. */
@Composable
fun PcFasterCallButton(call: Call) {
  if (!PcFasterCall.available(call) || PcFasterCall.phase(call) != PcFasterCall.Phase.IDLE) return
  Row(
    Modifier
      .padding(bottom = 24.dp)
      .clickable { PcFasterCall.confirm(call) }
      .background(controlButtonsBackground(), RoundedCornerShape(50))
      .padding(start = 14.dp, top = 4.dp, end = 14.dp, bottom = 4.dp)
      .testTag("kl-faster-call"),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(PcFasterCall.BUTTON, color = Color(0xFFFFFFD8))
  }
}
