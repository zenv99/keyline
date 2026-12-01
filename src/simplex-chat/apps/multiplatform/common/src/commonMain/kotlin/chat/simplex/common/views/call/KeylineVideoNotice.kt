package chat.simplex.common.views.call

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Keyline call-screen IP copy.
 *
 * The 1.0.5 always-on flash that said video calls use a relay which can see your IP is removed.
 * A yellow tip is shown only when this phone has no active VPN and relay is not already on.
 * The tip tells the user to turn on relay to hide their IP from the other person. It does not
 * claim the relay cannot see the IP: the relay (or, with a VPN, the VPN's IP) is still visible
 * to the relay server. With a VPN, the tip is hidden.
 */
const val NO_VPN_RELAY_TIP = "No VPN detected. Turn on relay to hide your IP address from the other person."
const val HIDE_IP_FLASH = "Turn on a VPN or relay to hide your IP."
const val MOVED_TO_RELAY_FLASH = "Call moved to relay"

/** Yellow tip only when there is no active VPN and relay is not already on. */
fun showNoVpnRelayTip(vpnOn: Boolean, relayOn: Boolean): Boolean = !vpnOn && !relayOn

object KeylineCallFlash {
  var line by mutableStateOf<String?>(null)
    private set
  var thisCallRelay by mutableStateOf(false)
  var showSheet by mutableStateOf(false)
  /** Test/render only: force the call-screen VPN badge. Null in production uses [detectVpn] / active-network TRANSPORT_VPN. */
  var previewVpnOn: Boolean? = null

  fun show(text: String) { line = text }
  fun clear() { line = null }
}

@Suppress("UNUSED_PARAMETER")
fun keylineVideoRelayNotice(media: CallMediaType, proceed: () -> Unit) {
  // 2.2.6+: no always-on "relay can see your IP" flash. The call screen shows a yellow tip
  // only when no VPN is active (see [showNoVpnRelayTip] / [NO_VPN_RELAY_TIP]).
  proceed()
}
