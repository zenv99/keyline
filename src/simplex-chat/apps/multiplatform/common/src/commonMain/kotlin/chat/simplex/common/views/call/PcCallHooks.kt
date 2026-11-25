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
}
