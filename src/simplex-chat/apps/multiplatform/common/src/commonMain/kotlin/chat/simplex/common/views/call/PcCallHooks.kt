package chat.simplex.common.views.call

import chat.simplex.common.model.CR

/**
 * Private calling (pc) hooks, installed by the Android app (PcCallFlow). All null on desktop = stock SimpleX behavior.
 * Each returns true when it has handled the event (the stock path is then skipped).
 */
object PcCallHooks {
  /** Incoming invitation (ringing). */
  var onInvitation: ((RcvCallInvitation) -> Boolean)? = null
  /** User accepted: may send an onion offer instead of starting WebRTC. [startWebRtc] = the stock path, for fallback. */
  var calleeAccept: ((RcvCallInvitation, startWebRtc: () -> Unit) -> Boolean)? = null
  /** Caller received the offer (onion offer = "pc-onion-v1:..."). */
  var onOffer: ((CR.CallOffer) -> Boolean)? = null
  /** Callee received the answer ("pc-onion-ok"). */
  var onAnswer: ((CR.CallAnswer) -> Boolean)? = null
  /** Call ended locally or remotely. */
  var onEnded: ((Call) -> Unit)? = null
  /** Keyline 1.1.0: the user placed a call (contactId, media). Lets private calls start Tor while the other phone rings. */
  var onOutgoing: ((Long, CallMediaType) -> Unit)? = null
  /** Keyline 1.0.5: the other side ended the call (CR.CallEnded), called before onEnded. contactId. */
  var onRemoteEnded: ((Long) -> Unit)? = null
  /** Keyline 1.1.0: true = WebRTC calls must use the relay (Extra security: Tor on), whatever the relay preference says. */
  var forceRelay: (() -> Boolean)? = null
  /** KeyLine 2.2.12: Extra security: Tor is on (messaging uses the Tor proxy on this phone). For the call-screen note. */
  var torOn: (() -> Boolean)? = null
  /** KeyLine 2.2.11: true = this WebRTC call was switched to direct mid-call (Faster call). */
  var directOverride: ((Call) -> Boolean)? = null
  /** Keyline 2.0: VPN on the active network (TRANSPORT_VPN): true / false, or null when Android can't tell. */
  var vpnOn: (() -> Boolean?)? = null
  /** Keyline 2.0: Settings → Calls status line under Always use relay (the privacy VPN row, same tone as the home chip). */
  var relayStatusLine: (@androidx.compose.runtime.Composable () -> Unit)? = null
}
