package chat.simplex.app

import chat.simplex.common.model.NetCfg
import chat.simplex.common.model.SMPProxyMode
import chat.simplex.common.model.SocksMode
import chat.simplex.common.model.OnionHosts
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.6 (Zen, 1 Dec): relay off by default, messages straight over the internet (E2E encrypted), Tor optional.
 */
class KeylineRelayOffTorOptional226Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val api get() = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
  private val tor get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineTor.android.kt")
  private val ui get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")

  @Test fun private_routing_off_by_default_in_keyline() {
    assertEquals(SMPProxyMode.Never, SMPProxyMode.default)
    assertEquals(SMPProxyMode.Never, NetCfg.defaults.smpProxyMode)
    // the preference default is the enum default, so new installs and never-saved upgrades get Never
    assertTrue(api.contains("mkSafeEnumPreference(SHARED_PREFS_NETWORK_SMP_PROXY_MODE, SMPProxyMode.default)"))
  }

  @Test fun tor_and_onion_off_by_default_and_fail_closed_when_on() {
    assertTrue(api.contains("val networkUseSocksProxy = mkBoolPreference(SHARED_PREFS_NETWORK_USE_SOCKS_PROXY, false)"))
    assertNull(NetCfg.defaults.socksProxy)
    assertEquals(OnionHosts.PREFER, NetCfg.defaults.onionHosts) // onion only when a SOCKS proxy is on; never "required"
    assertFalse(NetCfg.defaults.requiredHostMode)
    assertEquals(SocksMode.Always, NetCfg.proxyDefaults.socksMode) // Tor on: every connection through the proxy, no direct path
  }

  @Test fun call_relay_off_by_default() {
    assertTrue(api.contains("val webrtcPolicyRelay = mkBoolPreference(SHARED_PREFS_WEBRTC_POLICY_RELAY, false)"))
  }

  @Test fun settings_switch_shows_real_routing_and_status() {
    assertTrue(tor.contains("fun extraSecurityOn(ctx: Context): Boolean = isOn()"))
    assertTrue(ui.contains("extraTorStatus = extraTorStatus"))
    assertTrue(ui.contains("pc.security.TorRouteStatus.line(KeylineTor.routeInputs(ctx))"))
  }

  @Test fun tor_off_checks_the_core_took_the_config_before_stopping_tor() {
    assertTrue(tor.contains("coreApplied = applyToCore(conf)"))
    assertTrue(tor.contains("if (!on && coreApplied) chat.simplex.common.views.call.PcCallFlow.torDemand()?.stopNowIfIdle()"))
    assertFalse("result of apiSetNetworkConfig must not be ignored on the toggle path",
      tor.substringAfter("suspend fun setExtraSecurity").substringBefore("object TorApplyCopy")
        .contains("runCatching { ChatController.apiSetNetworkConfig(conf, showAlertOnError = false) }\n"))
  }

  @Test fun update_check_makes_no_network_call_so_nothing_leaks_with_tor_off_or_on() {
    // 2.2.12: Check for updates opens the releases page in the browser; the app fetches nothing itself.
    assertTrue(!ui.contains("HttpLatestJsonFetcher"))
    assertTrue(!ui.contains("updateFetcher"))
  }
}
