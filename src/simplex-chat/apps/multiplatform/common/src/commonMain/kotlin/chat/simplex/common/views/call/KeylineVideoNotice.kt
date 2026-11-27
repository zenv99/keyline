package chat.simplex.common.views.call

import chat.simplex.common.PcBranding
import chat.simplex.common.views.helpers.AlertManager

/**
 * Keyline 1.0.5 (Legal ruling): before a video call starts, say that video calls go through a relay that can see the
 * IP address (voice calls run only over Tor). Upstream AlertManager dialog, default OK / Cancel buttons, no theme change.
 * OK continues; Cancel does nothing (outgoing: no call is placed; incoming: the call keeps ringing).
 */
const val VIDEO_RELAY_NOTICE = "Video calls use a relay that can see your IP address."

fun keylineVideoRelayNotice(media: CallMediaType, proceed: () -> Unit) {
  if (!PcBranding.KEYLINE || media != CallMediaType.Video) { proceed(); return }
  // Keyline 2.0: relay is off by default, so a video call only goes through a relay when Always use relay or Tor mode is on;
  // otherwise this sentence would be false (the no-VPN prompt before it covers the direct case).
  val relayed = chat.simplex.common.model.ChatController.appPrefs.webrtcPolicyRelay.get() || PcCallHooks.forceRelay?.invoke() == true
  if (!relayed) { proceed(); return }
  AlertManager.shared.showAlertDialog(title = VIDEO_RELAY_NOTICE, onConfirm = proceed, parseHtml = false)
}
