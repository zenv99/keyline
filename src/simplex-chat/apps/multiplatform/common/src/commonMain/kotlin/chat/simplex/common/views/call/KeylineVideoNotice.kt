package chat.simplex.common.views.call

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.PcBranding

/**
 * Keyline 1.0.5 (Legal ruling): video calls that already use a relay must say that the relay can see the IP address.
 * 2.2.4: this is a brief non-blocking flash on the ringing screen (same exact sentence); it no longer blocks on a dialog.
 */
const val VIDEO_RELAY_NOTICE = "Video calls use a relay that can see your IP address."
const val HIDE_IP_FLASH = "Turn on a VPN or relay to hide your IP."
const val MOVED_TO_RELAY_FLASH = "Call moved to relay"

object KeylineCallFlash {
  var line by mutableStateOf<String?>(null)
    private set
  var thisCallRelay by mutableStateOf(false)
  var showSheet by mutableStateOf(false)
  /** 2.2.12: the small "what Trusted does" sheet, opened by tapping the Trusted label on the call screen. */
  var showTrustedInfo by mutableStateOf(false)
  /** Test/render only: force the call-screen VPN badge. Null in production uses [detectVpn]. */
  var previewVpnOn: Boolean? = null

  fun show(text: String) { line = text }
  fun clear() { line = null }
}

fun keylineVideoRelayNotice(media: CallMediaType, contactId: Long? = null, proceed: () -> Unit) {
  if (!PcBranding.KEYLINE || media != CallMediaType.Video) { proceed(); return }
  // Keyline 2.0: relay is off by default, so a video call only goes through a relay when Always use relay or Tor mode is on;
  // otherwise this sentence would be false (the no-VPN prompt before it covers the direct case).
  val relayed = if (contactId != null) chat.simplex.common.views.chat.KeylineTrusted.callRelay(contactId) // 2.2.10: Trusted = direct first
    else chat.simplex.common.model.ChatController.appPrefs.webrtcPolicyRelay.get() || PcCallHooks.forceRelay?.invoke() == true
  if (relayed) {
    KeylineCallFlash.show(VIDEO_RELAY_NOTICE)
  }
  proceed()
}
