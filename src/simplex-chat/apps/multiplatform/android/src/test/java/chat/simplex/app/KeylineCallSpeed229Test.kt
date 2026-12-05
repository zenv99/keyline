package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.9 (calls took 15-20 s after Accept with Tor off): the onion attempt (and its relay redial) runs only
 * while Tor is really on; call.js sends the first ICE batch sooner and late candidates faster. Interop: same messages as upstream.
 */
class KeylineCallSpeed229Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val flow get() = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")

  @Test fun onionPath_gatedOnTorReallyOn() {
    val f = flow
    assertTrue(f.contains("private fun onionOn() = pc.security.OnionCallGate.useOnion(engine.available(), torOnly())"))
    // every former engine.available() decision in the call flow goes through onionOn()
    assertEquals("no raw engine.available() left except inside onionOn", 1, Regex("engine\\.available\\(\\)").findAll(f).count())
    assertTrue("no Tor hold for a Tor-off call", f.contains("private fun holdTorForCall(contactId: Long) {\n    if (!onionOn()) return"))
    assertTrue("no onion host prepared on ring with Tor off", f.contains("inv.callType.media == CallMediaType.Audio && onionOn()"))
    assertTrue("caller with Tor off falls back at once on an onion offer", f.contains("if (offer == null || !onionOn()) {"))
  }

  @Test fun pureGate() {
    assertFalse(pc.security.OnionCallGate.useOnion(privateCallsAvailable = true, torOnForMessages = false))
    assertTrue(pc.security.OnionCallGate.useOnion(privateCallsAvailable = true, torOnForMessages = true))
  }

  @Test fun callJs_fasterIceBatches_sameProtocol() {
    val js = src("common/src/commonMain/resources/assets/www/call.js")
    // KeyLine 2.2.10: 600 ms is only the cap; the first batch goes 60 ms after the first srflx/relay candidate
    assertTrue(js.contains("delay: 600,"))
    assertTrue(js.contains("settle: 60,"))
    assertTrue("first batch waits for a STUN/relay candidate", js.contains("function isReachableCandidate(c)"))
    assertTrue(js.contains("extrasInterval: 500,"))
    assertTrue(js.contains("extrasTimeout: 12000,"))
    assertTrue("relay candidate flushed at once", js.contains("function isRelayCandidate(c)"))
    // still the upstream "ice" response (x.call.extra), no new message types
    assertTrue(js.contains("sendMessageToNative({ resp: { type: \"ice\", iceCandidates } });"))
    // ICE candidate pool stays 0 (upstream: Chrome gathers no candidates on ICE restart with a pool), so reconnect is untouched
    assertTrue(js.contains("iceCandidatePoolSize: 0,"))
  }
}
