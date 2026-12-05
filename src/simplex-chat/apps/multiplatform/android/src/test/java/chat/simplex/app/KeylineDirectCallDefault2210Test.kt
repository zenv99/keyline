package chat.simplex.app

import chat.simplex.common.platform.keylineDirectCallDefaultMigrationValue
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: calls default to direct P2P (ICE policy "all", then existing SimpleX TURN).
 * Existing installs that never explicitly chose "Always use relay" (the 2.2.6 VPN prompt) are
 * flipped to direct once. Tor or any SOCKS proxy still force relay-only at call time.
 */
class KeylineDirectCallDefault2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
  private val common get() = src("common/src/commonMain/kotlin/chat/simplex/common/platform/AppCommon.kt")
  private val flow get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")

  @Test fun prefDefault_isDirect_icePolicyAll() {
    assertTrue(api.contains("val webrtcPolicyRelay = mkBoolPreference(SHARED_PREFS_WEBRTC_POLICY_RELAY, false)"))
    val js = src("common/src/commonMain/resources/assets/www/call.js")
    assertTrue(js.contains("iceTransportPolicy: relay ? \"relay\" : \"all\""))
  }

  @Test fun migration_flipsImplicitRelay_keepsExplicitPromptChoice() {
    assertNull("already direct", keylineDirectCallDefaultMigrationValue(relayOn = false, hideIpPromptShown = false))
    assertNull("already direct after prompt 'I use a VPN'", keylineDirectCallDefaultMigrationValue(relayOn = false, hideIpPromptShown = true))
    assertEquals("2.0 silent write / Settings toggle we cannot tell apart → direct", false,
      keylineDirectCallDefaultMigrationValue(relayOn = true, hideIpPromptShown = false))
    assertNull("explicit 'Turn on relay' on the 2.2.6 prompt is kept",
      keylineDirectCallDefaultMigrationValue(relayOn = true, hideIpPromptShown = true))
    assertTrue(common.contains("runCatching { keylineMigrateDirectCallDefault2210() }"))
    assertTrue("one-time", common.contains("if (prefs.keylineDirectCallDefault2210Migrated.get()) return"))
    assertTrue(api.contains("val keylineDirectCallDefault2210Migrated = mkBoolPreference(\"KeylineDirectCallDefault2210Migrated\", false)"))
  }

  @Test fun torOrSocks_stillForcesRelayOnly() {
    assertTrue(flow.contains("private fun socksProxyOn()"))
    assertTrue(flow.contains("PcCallHooks.forceRelay = { torOnly() || socksProxyOn() }"))
    val callee = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt")
    assertTrue(callee.contains("webrtcPolicyRelay.get() || PcCallHooks.forceRelay?.invoke() == true"))
    assertTrue(api.contains("webrtcPolicyRelay.get() || chat.simplex.common.views.call.PcCallHooks.forceRelay?.invoke() == true"))
  }
}
