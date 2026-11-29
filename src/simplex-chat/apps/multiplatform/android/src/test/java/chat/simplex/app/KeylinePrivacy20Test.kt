package chat.simplex.app

import chat.simplex.common.platform.keylineRelayMigrationValue
import chat.simplex.common.views.call.KeylineNoVpnPrompt
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.0: relay default, the no-VPN call prompt, the privacy chip wiring, consent before any server contact. */
class KeylinePrivacy20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
  private val ui get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
  private val strings get() = src("common/src/commonMain/moko-resources/base/strings.xml")
  private fun str(name: String) = Regex("<string name=\"$name\">(.*?)</string>").find(strings)!!.groupValues[1]

  @Test fun relay_default_off_for_new_installs_true_once_for_existing() {
    assertTrue(api.contains("val webrtcPolicyRelay = mkBoolPreference(SHARED_PREFS_WEBRTC_POLICY_RELAY, false)"))
    assertEquals(true, keylineRelayMigrationValue(appRanBefore = true, relayStored = false))
    assertNull("existing user choice kept", keylineRelayMigrationValue(appRanBefore = true, relayStored = true))
    assertNull("fresh install keeps the new default", keylineRelayMigrationValue(appRanBefore = false, relayStored = false))
    val common = src("common/src/commonMain/kotlin/chat/simplex/common/platform/AppCommon.kt")
    assertTrue(common.contains("runCatching { keylineMigrateRelayDefault() }"))
    assertTrue("one-time", common.contains("if (prefs.keylineRelayDefaultMigrated.get()) return"))
  }

  @Test fun prompt_rules() {
    assertTrue(KeylineNoVpnPrompt.shouldPrompt(keyline = true, relayOn = false, torMode = false, vpnOn = false, dismissed = false))
    assertTrue("unknown = no VPN", KeylineNoVpnPrompt.shouldPrompt(true, false, false, null, false))
    assertFalse("VPN on", KeylineNoVpnPrompt.shouldPrompt(true, false, false, true, false))
    assertFalse("relay on", KeylineNoVpnPrompt.shouldPrompt(true, true, false, false, false))
    assertFalse("never over Tor", KeylineNoVpnPrompt.shouldPrompt(true, false, true, false, false))
    assertFalse("once per VPN-off state", KeylineNoVpnPrompt.shouldPrompt(true, false, false, false, true))
    val p = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineNoVpnPrompt.kt")
    assertTrue("VPN seen on re-arms it", p.contains("if (vpnOn == true && appPrefs.keylineNoVpnPromptDismissed.get()) appPrefs.keylineNoVpnPromptDismissed.set(false)"))
    assertTrue("Always use relay = the persistent setting", p.contains("appPrefs.webrtcPolicyRelay.set(true)"))
  }

  @Test fun legal_copy_exact() {
    assertEquals("No VPN detected", str("keyline_novpn_title"))
    assertEquals("The other person on this call may see your IP address. Always use relay hides it from them. The relay server sees both IP addresses and call times, but not the call, which is end-to-end encrypted.", str("keyline_novpn_body"))
    assertEquals("Always use relay", str("keyline_novpn_always_relay"))
    assertEquals("Not now", str("keyline_novpn_not_now"))
    assertEquals("The relay is run by SimpleX Chat Ltd. It can see both IP addresses and call times, not the audio or video.", str("keyline_relay_help"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/CallSettings.kt").contains("SectionTextFooter(generalGetString(MR.strings.keyline_relay_help))"))
  }

  @Test fun every_place_or_answer_goes_through_the_prompt_before_ice() {
    val files = listOf("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt", "common/src/commonMain/kotlin/chat/simplex/common/views/call/IncomingCallAlertView.kt",
      "common/src/commonMain/kotlin/chat/simplex/common/platform/NtfManager.kt", "android/src/main/java/chat/simplex/app/views/call/CallActivity.kt")
    files.forEach { assertFalse(it, src(it).contains("keylineVideoRelayNotice(")); assertTrue(it, src(it).contains("keylineCallPrivacyGate(")) }
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt").contains("keylineCallPrivacyGate(media) { startChatCallNow(remoteHostId, chatInfo, media) }"))
    // the video "relay can see your IP" notice is only true when the call is relayed
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt").contains("if (relayed)"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt").contains("KeylineCallFlash.show(VIDEO_RELAY_NOTICE)"))
    assertFalse(src("common/src/commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt").contains("showAlertDialog"))
  }

  @Test fun chip_and_rows_wired() {
    val host = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/PrivacyStatusHost.android.kt")
    assertTrue(host.contains("relayOn = relayOn,"))
    assertTrue(host.contains("if (snapshotCallIpExposed) chat.simplex.common.views.call.KeylineNoVpnPrompt.show() else openPrivacySheet()"))
    assertTrue(ui.contains("privacyChip = { PrivacyStatusTitleControl() }"))
    assertTrue(ui.contains("PcCallHooks.vpnOn = {"))
  }

  @Test fun consent_before_any_server_contact() {
    val core = src("common/src/commonMain/kotlin/chat/simplex/common/platform/Core.kt")
    // fresh install: no user -> the engine is never started (Android), so nothing connects before a profile exists
    val noUser = core.substring(core.indexOf("if (user == null) {"), core.indexOf("} else if (keylineConsentBlocksStart())"))
    assertFalse(noUser.substringAfter("} else {").contains("startChat"))
    // existing install without a record: the engine waits
    assertTrue(core.indexOf("} else if (keylineConsentBlocksStart())") < core.indexOf("} else if (startChat().await())"))
    // every start path checks it first
    assertTrue(api.contains("if (keylineConsentBlocksStart()) { keylineChatWaitingForConsent.value = true"))
    // the profile (and so the first start) is created only after Agree
    val welcome = ui.substring(ui.indexOf("private fun WelcomeHost()"))
    assertTrue(welcome.indexOf("ConsentHost(consent") in 0 until welcome.indexOf("createProfileOnboarding("))
    assertTrue("upgrade: acceptConditions, record, then start", ui.contains("chatController.acceptConditions(chatModel.remoteHostId(), currentId, ids)") && ui.contains("keylineStartAfterConsent()"))
    assertTrue("record stays on the device", api.contains("mkStrPreference(\"KeylineConsent20\", null)"))
  }
}
