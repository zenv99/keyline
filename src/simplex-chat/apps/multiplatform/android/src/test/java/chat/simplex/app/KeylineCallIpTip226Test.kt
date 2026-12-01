package chat.simplex.app

import chat.simplex.common.views.call.NO_VPN_RELAY_TIP
import chat.simplex.common.views.call.keylineVideoRelayNotice
import chat.simplex.common.views.call.KeylineCallFlash
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.showNoVpnRelayTip
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Call-screen IP tip: the always-on "relay can see your IP" line is gone; a yellow tip
 * is shown only when this phone has no active VPN and relay is off.
 */
class KeylineCallIpTip226Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun tip_copy_and_visibility() {
    assertEquals("No VPN detected. Turn on relay to hide your IP address from the other person.", NO_VPN_RELAY_TIP)
    assertTrue(showNoVpnRelayTip(vpnOn = false, relayOn = false))
    assertFalse("VPN on: show nothing", showNoVpnRelayTip(vpnOn = true, relayOn = false))
    assertFalse("relay already on: don't ask to turn it on", showNoVpnRelayTip(vpnOn = false, relayOn = true))
    assertFalse(showNoVpnRelayTip(vpnOn = true, relayOn = true))
  }

  @Test fun video_notice_no_longer_flashes_relay_ip_line() {
    KeylineCallFlash.clear()
    var proceeded = false
    keylineVideoRelayNotice(CallMediaType.Video) { proceeded = true }
    assertTrue(proceeded)
    assertNull("no always-on flash", KeylineCallFlash.line)
    keylineVideoRelayNotice(CallMediaType.Audio) { }
    assertNull(KeylineCallFlash.line)
  }

  @Test fun vpn_check_uses_active_network_transport_vpn() {
    val host = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/PrivacyStatusHost.android.kt")
    assertTrue(host.contains("fun vpnOnActiveNetwork()"))
    val fn = host.substringAfter("fun vpnOnActiveNetwork()").substringBefore("\nfun ").substringBefore("\ninternal fun ").substringBefore("\nprivate fun ")
    assertTrue("uses active network", fn.contains("cm.getNetworkCapabilities(cm.activeNetwork)"))
    assertTrue(fn.contains("hasTransport(NetworkCapabilities.TRANSPORT_VPN)"))
    assertFalse("tip path must not scan allNetworks", fn.contains("allNetworks"))
  }

  @Test fun tip_uses_existing_warning_orange_style() {
    val badge = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt")
    assertTrue(badge.contains("showNoVpnRelayTip(vpnOn, relayOn)"))
    assertTrue(badge.contains("NO_VPN_RELAY_TIP"))
    assertTrue(badge.contains("vpnOnActiveNetwork()"))
    val tip = badge.substringAfter("if (showNoVpnRelayTip(vpnOn, relayOn))").substringBefore("val flash = KeylineCallFlash.line")
    assertTrue("existing WarningOrange pill", tip.contains("WarningOrange.copy(0.3f)"))
    assertTrue(tip.contains("color = WarningOrange"))
    assertTrue(tip.contains("RoundedCornerShape(50)"))
    assertTrue(tip.contains("kl-no-vpn-relay-tip"))
    assertFalse("no new colour literals on the tip", "Color(0x" in tip)
    val notice = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt")
    assertFalse(notice.contains("Video calls use a relay that can see your IP address."))
    assertFalse(notice.contains("KeylineCallFlash.show(VIDEO_RELAY_NOTICE)"))
  }
}
