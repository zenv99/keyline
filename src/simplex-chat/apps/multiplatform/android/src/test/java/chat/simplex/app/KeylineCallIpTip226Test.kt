package chat.simplex.app

import chat.simplex.common.views.call.NO_VPN_RELAY_TIP
import chat.simplex.common.views.call.RELAYED_BADGE
import chat.simplex.common.views.call.RELAYED_SHEET
import chat.simplex.common.views.call.relayedSheetText
import chat.simplex.common.views.call.callIsRelayed
import chat.simplex.common.views.call.keylineVideoRelayNotice
import chat.simplex.common.views.call.KeylineCallFlash
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.RTCIceCandidateType
import chat.simplex.common.views.call.showNoVpnRelayTip
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Call-screen IP tip (14.1 approved): yellow tip only when this phone has no active VPN
 * and this call is not already going through a relay (ICE / this-call / setting / Tor).
 */
class KeylineCallIpTip226Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun tip_copy_and_visibility() {
    assertEquals("No VPN detected. Turn on relay so the other person shouldn't see your IP address. The relay can still see it.", NO_VPN_RELAY_TIP)
    assertTrue(showNoVpnRelayTip(vpnOn = false, relayed = false))
    assertFalse("VPN on: show nothing", showNoVpnRelayTip(vpnOn = true, relayed = false))
    assertFalse("already relayed: don't ask to turn it on", showNoVpnRelayTip(vpnOn = false, relayed = true))
    assertFalse(showNoVpnRelayTip(vpnOn = true, relayed = true))
  }

  @Test fun call_is_relayed_uses_ice_or_relay_state() {
    fun relayed(
      thisCall: Boolean = false,
      setting: Boolean = false,
      force: Boolean = false,
      local: RTCIceCandidateType? = null,
      remote: RTCIceCandidateType? = null,
    ) = callIsRelayed(thisCall, setting, force, local, remote)

    assertFalse("direct Host/Host", relayed(local = RTCIceCandidateType.Host, remote = RTCIceCandidateType.Host))
    assertFalse("no ICE yet, nothing on", relayed())
    assertTrue("this-call switch", relayed(thisCall = true))
    assertTrue("Always use relay setting", relayed(setting = true))
    assertTrue("Tor / forceRelay (Tor-on video, one-sided Tor)", relayed(force = true))
    assertTrue("TURN: both ICE relay", relayed(local = RTCIceCandidateType.Relay, remote = RTCIceCandidateType.Relay))
    assertTrue("TURN fallback: local relay only", relayed(local = RTCIceCandidateType.Relay, remote = RTCIceCandidateType.Host))
    assertTrue("TURN fallback: remote relay only", relayed(local = RTCIceCandidateType.Host, remote = RTCIceCandidateType.Relay))
    assertFalse("STUN srflx is not a relay", relayed(local = RTCIceCandidateType.ServerReflexive, remote = RTCIceCandidateType.ServerReflexive))
    // ICE relay hides the tip even when the setting is off
    assertFalse(showNoVpnRelayTip(vpnOn = false, relayed = relayed(setting = false, local = RTCIceCandidateType.Relay, remote = RTCIceCandidateType.Relay)))
    assertTrue(showNoVpnRelayTip(vpnOn = false, relayed = relayed(local = RTCIceCandidateType.Host, remote = RTCIceCandidateType.Host)))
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
    assertTrue(badge.contains("showNoVpnRelayTip(vpnOn, relayed)"))
    assertTrue(badge.contains("callIsRelayed("))
    assertTrue(badge.contains("localCandidate = call.connectionInfo?.localCandidateType"))
    assertTrue(badge.contains("remoteCandidate = call.connectionInfo?.remoteCandidateType"))
    assertTrue(badge.contains("NO_VPN_RELAY_TIP"))
    assertTrue(badge.contains("vpnOnActiveNetwork()"))
    val tip = badge.substringAfter("if (showNoVpnRelayTip(vpnOn, relayed))").substringBefore("val flash = KeylineCallFlash.line")
    assertTrue("existing WarningOrange pill", tip.contains("WarningOrange.copy(0.3f)"))
    assertTrue(tip.contains("color = WarningOrange"))
    assertTrue(tip.contains("RoundedCornerShape(50)"))
    assertTrue(tip.contains("kl-no-vpn-relay-tip"))
    assertFalse("no new colour literals on the tip", "Color(0x" in tip)
    val notice = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt")
    assertFalse(notice.contains("Video calls use a relay that can see your IP address."))
    assertFalse(notice.contains("KeylineCallFlash.show(VIDEO_RELAY_NOTICE)"))
  }

  @Test fun relayed_badge_uses_same_detection_and_vpn_on_green() {
    assertEquals("Relayed: IP hidden from contact", RELAYED_BADGE)
    val badge = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt")
    assertTrue("same callIsRelayed as the tip", badge.contains("val relayed = callIsRelayed("))
    assertTrue(badge.contains("localCandidate = call.connectionInfo?.localCandidateType"))
    val labels = badge.substringAfter("val (label, color, info)").substringBefore("Column(Modifier.fillMaxWidth()")
    assertTrue(labels.contains("RELAYED_BADGE"))
    assertTrue("green, same as VPN on", labels.contains("\"relay\" -> Triple(RELAYED_BADGE, green, false)"))
    assertFalse("no (i) on relayed: sheet text is for the IP-visible case", labels.contains("\"relay\" -> Triple(RELAYED_BADGE, green, true)"))
    assertTrue("IP-visible still has (i)", labels.contains("\"IP visible\", amber, true)"))
    assertFalse("old Relay on label is gone from the live badge", labels.contains("\"Relay on\""))
  }

  @Test fun relayed_sheet_uses_contact_display_name_and_omits_this_call_switch() {
    assertEquals(
      "This call goes through a relay, so %s shouldn't see your IP address. The relay operator can still see it.",
      RELAYED_SHEET,
    )
    assertEquals(
      "This call goes through a relay, so Ava shouldn't see your IP address. The relay operator can still see it.",
      relayedSheetText("Ava"),
    )
    val badge = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt")
    val sheet = badge.substringAfter("if (KeylineCallFlash.showSheet)")
    assertTrue("relayed sheet uses the contact display name", sheet.contains("relayedSheetText(call.contact.displayName)"))
    assertTrue(sheet.contains("if (relayed) relayedSheetText(call.contact.displayName) else HIDE_IP_FLASH"))
    assertTrue("this-call relay action is hidden when already relayed", sheet.contains("if (!relayed)"))
    val whenRelayedOff = sheet.substringAfter("if (!relayed)")
    assertTrue(whenRelayedOff.contains("Use relay on this call"))
    val beforeSwitch = sheet.substringBefore("if (!relayed)")
      .lineSequence().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
    assertFalse("do not show Use relay on this call in the relayed branch", beforeSwitch.contains("Use relay on this call"))
  }

  @Test fun tor_video_explainer_unchanged() {

    val ps = File(mp, "../../../../pc-identity/src/main/kotlin/pc/security/PrivacyStatus.kt").canonicalFile
    assertTrue(ps.isFile)
    assertTrue(ps.readText().contains("const val TOR_VIDEO = \"Video calls still use a relay that can see your IP address.\""))
  }
}
