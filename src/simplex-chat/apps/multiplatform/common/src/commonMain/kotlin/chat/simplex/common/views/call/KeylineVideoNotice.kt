package chat.simplex.common.views.call

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Keyline call-screen IP copy (14.1 approved).
 *
 * The 1.0.5 always-on flash that said video calls use a relay which can see your IP is removed.
 * A yellow tip is shown only when this phone has no active VPN and this call is not already
 * going through a relay (ICE candidate type, this-call relay switch, Always use relay, or
 * Tor/forceRelay, which covers Tor-on video, one-sided Tor and TURN fallback).
 * With a VPN, or when this call is already relayed, the tip is hidden.
 * PrivacyStatus.Copy.TOR_VIDEO is unchanged.
 */
const val NO_VPN_RELAY_TIP = "No VPN detected. Turn on relay so the other person shouldn't see your IP address. The relay can still see it."
const val RELAYED_BADGE = "Relayed: IP hidden from contact"
const val HIDE_IP_FLASH = "Turn on a VPN or relay to hide your IP."
const val MOVED_TO_RELAY_FLASH = "Call moved to relay"
/** 14.1-approved (1 Dec 2026, 12:15 WITA). %s is the contact's display name. */
const val RELAYED_SHEET = "This call goes through a relay, so %s shouldn't see your IP address. The relay operator can still see it."

fun relayedSheetText(contactName: String): String = RELAYED_SHEET.format(contactName)

/** True if this call is already going through a relay. */
fun callIsRelayed(
  thisCallRelay: Boolean,
  relaySettingOn: Boolean,
  forceRelay: Boolean,
  localCandidate: RTCIceCandidateType? = null,
  remoteCandidate: RTCIceCandidateType? = null,
): Boolean =
  thisCallRelay || relaySettingOn || forceRelay ||
    localCandidate == RTCIceCandidateType.Relay ||
    remoteCandidate == RTCIceCandidateType.Relay

/** Yellow tip only when there is no active VPN and this call is not already relayed. */
fun showNoVpnRelayTip(vpnOn: Boolean, relayed: Boolean): Boolean = !vpnOn && !relayed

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
  // only when no VPN is active and this call is not already relayed (see [showNoVpnRelayTip] / [NO_VPN_RELAY_TIP]).
  proceed()
}
