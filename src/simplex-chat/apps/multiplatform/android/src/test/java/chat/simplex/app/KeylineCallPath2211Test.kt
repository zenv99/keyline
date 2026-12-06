package chat.simplex.app

import chat.simplex.common.views.chat.KeylineTrusted
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.11 calling change: Trusted calls go direct by default; relay when forced (relay setting for a
 * non-Trusted contact) or when Tor/SOCKS is on, including a mid-call switch; direct calls keep the TURN relay as
 * ICE fallback (policy "all", see packages/simplex-chat-webrtc/test/keyline-callpath.test.js).
 */
class KeylineCallPath2211Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, "common/src/$path").readText()
  private val T = KeylineTrusted

  @Test fun trustedIsDirectByDefault() {
    assertFalse(T.relayDecision(trusted = true, relayPref = false, torOn = false, useSocksProxy = false))
    // the relay setting does not override Trusted
    assertFalse(T.relayDecision(trusted = true, relayPref = true, torOn = false, useSocksProxy = false))
  }
  @Test fun relayWhenForcedForNonTrusted() {
    assertTrue(T.relayDecision(trusted = false, relayPref = true, torOn = false, useSocksProxy = false))
  }
  @Test fun relayWhenTorOrSocksForEveryone() {
    for (trusted in listOf(true, false)) for (pref in listOf(true, false)) {
      assertTrue(T.relayDecision(trusted, pref, torOn = true, useSocksProxy = false))
      assertTrue(T.relayDecision(trusted, pref, torOn = false, useSocksProxy = true))
      assertTrue(T.relayDecision(trusted, pref, torOn = true, useSocksProxy = true))
    }
  }
  @Test fun midCallSwitch_directCallEnds() {
    assertTrue(T.endForProxy(proxyOn = true, startedRelay = false, directOverride = false))  // Trusted direct call
    assertTrue(T.endForProxy(proxyOn = true, startedRelay = true, directOverride = true))    // relay call switched to Faster call
  }
  @Test fun midCallSwitch_relayCallContinues() {
    assertFalse(T.endForProxy(proxyOn = true, startedRelay = true, directOverride = false))
    assertFalse(T.endForProxy(proxyOn = true, startedRelay = null, directOverride = false))
  }
  @Test fun midCallSwitch_proxyOffChangesNothing() {
    for (r in listOf(true, false, null)) for (d in listOf(true, false)) assertFalse(T.endForProxy(false, r, d))
  }
  @Test fun midCallSwitch_hookedIntoBothSettingPaths() {
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("if (cfg.useSocksProxy) chat.simplex.common.views.chat.KeylineTrusted.onProxySetting(true)"))
    assertTrue(api.contains("chat.simplex.common.views.chat.KeylineTrusted.onProxySetting(cfg.useSocksProxy)"))
  }
  @Test fun bothCallDirectionsUseDecisionAndKeepTurnFallback() {
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    val cm = src("commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt")
    for (s in listOf(api.substringAfter("private fun processCallOffer("), cm.substringAfter("val startWebRtc: () -> Unit = {"))) {
      val body = s.take(900)
      assertTrue(body.contains("KeylineTrusted.startCallRelay("))
      assertTrue(body.contains("iceServers = iceServers") && body.contains("relay = useRelay"))
    }
    val js = src("commonMain/resources/assets/www/call.js")
    assertTrue(js.contains("iceTransportPolicy: relay ? \"relay\" : \"all\""))
    assertTrue(Regex("turns?:").containsMatchIn(js.substringAfter("const defaultIceServers = [").substringBefore("];")))
  }
}
