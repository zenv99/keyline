package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineTrusted
import chat.simplex.common.views.chat.KeylineTrustedCopy
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.11: no profile mark; a private hello only to Trusted contacts; deleted contacts are forgotten;
 * Tor/SOCKS switched on mid-call ends a direct call (no IP leak).
 */
class KeylineHandshake2211Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, "common/src/$path").readText()
  private fun tmp(name: String) = File.createTempFile(name, ".v1").also { it.delete(); it.deleteOnExit() }
  private fun json(s: String): MsgContent = Json { ignoreUnknownKeys = true }.decodeFromString(MsgContent.serializer(), s)

  // ---- hello wire format and 2.2.10 compatibility ----
  @Test fun helloIsASeenSignalWithNoIds() {
    val mc = KeylineSeen.helloContent()
    assertEquals("keyline.seen", mc.type)
    assertEquals("", mc.text)
    assertTrue(KeylineSeen.isSignalContent(mc))
    assertTrue(KeylineSeen.isHello(mc))
    assertTrue("no ids: a 2.2.10 app marks nothing seen", KeylineSeen.decode(mc).isEmpty())
    assertEquals(1, mc.json.jsonObject["hi"]!!.jsonPrimitive.int)
  }
  @Test fun helloViaCoreJson_hiddenBy2210Rule() {
    // 2.2.10 hides any content with type keyline.seen (isSignalContent checks only the type) and marks decode(ids) seen.
    val mc = json("""{"type":"keyline.seen","text":"","v":1,"ids":[],"hi":1}""")
    assertTrue(mc is MsgContent.MCUnknown && mc.type == "keyline.seen")
    assertTrue(KeylineSeen.isSignalContent(mc))
    assertTrue(KeylineSeen.decode(mc).isEmpty())
    assertTrue(KeylineSeen.isHello(mc))
  }
  @Test fun normalTicksAreNotHello() {
    assertFalse(KeylineSeen.isHello(KeylineSeen.content(listOf("a1"))))
    assertFalse(KeylineSeen.isHello(MsgContent.MCText("hi")))
    assertFalse(KeylineSeen.isHello(json("""{"type":"keyline.seen","text":"","ids":[],"hi":"1"}""")))
  }
  @Test fun helloOnlyToTrusted_once() {
    assertTrue(KeylineSeen.shouldHello(trusted = true, helloAlreadySent = false))
    assertFalse(KeylineSeen.shouldHello(trusted = true, helloAlreadySent = true))
    assertFalse("not Trusted: nothing", KeylineSeen.shouldHello(trusted = false, helloAlreadySent = false))
    assertFalse(KeylineSeen.shouldHello(trusted = false, helloAlreadySent = true))
  }
  @Test fun ticksNeedAKnownKeylineContact() {
    assertFalse(KeylineSeen.shouldSend(trusted = true, everyone = false, peerCapable = KeylineSeen.peerCapable(false, false)))
    assertTrue(KeylineSeen.shouldSend(trusted = true, everyone = false, peerCapable = KeylineSeen.peerCapable(true, false)))
    assertTrue("2.2.10 contact (old mark)", KeylineSeen.shouldSend(true, false, KeylineSeen.peerCapable(false, true)))
    assertFalse("not Trusted, everyone off", KeylineSeen.shouldSend(false, false, true))
  }

  // ---- stores ----
  @Test fun peersAndHelloPersist_andForgetOnDelete() {
    val f = tmp("seen2211")
    KeylineSeen.resetForTest(f)
    KeylineTrusted.resetForTest(tmp("trusted2211"))
    chat.simplex.common.views.chat.KeylinePq.everOn.resetForTest(tmp("pq2211"))
    KeylineTrusted.setTrusted("@9", true)
    KeylineSeen.peers.add("@9"); KeylineSeen.helloSent.add("@9")
    KeylineSeen.resetForTest(f) // reload from disk
    assertTrue(KeylineSeen.peers.contains("@9") && KeylineSeen.helloSent.contains("@9"))
    KeylineTrusted.onContactDeleted("@9")
    assertFalse(KeylineTrusted.isTrusted("@9"))
    assertFalse(KeylineSeen.peers.contains("@9"))
    assertFalse(KeylineSeen.helloSent.contains("@9"))
    KeylineSeen.resetForTest(f)
    assertFalse("gone after reload too", KeylineSeen.peers.contains("@9") || KeylineSeen.helloSent.contains("@9"))
  }
  @Test fun helloClaimIsAtomic() {
    KeylineSeen.resetForTest(tmp("claim"))
    assertTrue(KeylineSeen.helloSent.add("@3"))
    assertFalse("second trigger sends nothing", KeylineSeen.helloSent.add("@3"))
  }

  // ---- wiring ----
  @Test fun wiring() {
    val seen = src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineSeen.kt")
    assertTrue(seen.contains("peers.add(cInfo.id)"))
    assertTrue(seen.contains("if (KeylineTrusted.isTrusted(chat.id)) maybeHello(rh, ct)"))
    assertTrue(seen.contains("shouldHello(KeylineTrusted.isTrusted(chatId), helloSent.contains(chatId))"))
    assertTrue(seen.contains("peerCapable(peers.contains(chatId), hasMark(contact.profile.shortDescr))"))
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue("delete contact", api.contains("KeylineTrusted.onContactDeleted(\"@\$id\") // KeyLine 2.2.11\n      r.res.contact"))
    assertTrue("delete chat", api.contains("res is CR.ContactDeleted && type == ChatType.Direct -> { chat.simplex.common.views.chat.KeylineTrusted.onContactDeleted(\"@\$id\"); true }"))
  }
  @Test fun untrustStopsSending() {
    // Sending checks the stored Trusted value at send time (onRead / maybeHello), so un-trusting stops it at once.
    KeylineTrusted.resetForTest(tmp("untrust"))
    KeylineTrusted.setTrusted("@4", true)
    assertTrue(KeylineSeen.shouldSend(KeylineTrusted.isTrusted("@4"), false, true))
    KeylineTrusted.setTrusted("@4", false)
    assertFalse(KeylineSeen.shouldSend(KeylineTrusted.isTrusted("@4"), false, true))
    assertFalse(KeylineSeen.shouldHello(KeylineTrusted.isTrusted("@4"), false))
  }

  // ---- Tor / SOCKS switched on mid-call ----
  private data class Net(val name: String, val torOn: Boolean, val socks: Boolean)
  private val nets = listOf(
    Net("Tor on", true, true), Net("non-local SOCKS", false, true), Net("local SOCKS", false, true),
    Net("hook only (Tor)", true, false), Net("neither", false, false),
  )
  @Test fun midCall_directCallEnds_whenTorOrSocksTurnsOn() {
    for (n in nets) for (fast in listOf(true, false)) {
      val proxyOn = KeylineTrusted.forcesRelay(n.torOn, n.socks)
      val direct = KeylineTrusted.endForProxy(proxyOn, startedRelay = false, directOverride = fast)
      assertEquals("${n.name}: direct Trusted call", proxyOn, direct)
      val faster = KeylineTrusted.endForProxy(proxyOn, startedRelay = true, directOverride = true)
      assertEquals("${n.name}: Faster call (switched direct)", proxyOn, faster)
    }
  }
  @Test fun midCall_relayCallKeepsGoing() {
    for (n in nets) assertFalse(n.name, KeylineTrusted.endForProxy(KeylineTrusted.forcesRelay(n.torOn, n.socks), startedRelay = true, directOverride = false))
  }
  @Test fun midCall_notStartedYet_usesNewSettingAtStart() {
    // WebRTC not started: startCallRelay reads the new setting, so the call starts on the relay.
    assertFalse(KeylineTrusted.endForProxy(true, startedRelay = null, directOverride = false))
    assertTrue(KeylineTrusted.relayDecision(trusted = true, relayPref = false, torOn = false, useSocksProxy = true))
  }
  @Test fun midCall_proxyOff_neverEnds() {
    assertFalse(KeylineTrusted.endForProxy(false, false, true))
    assertFalse(KeylineTrusted.endForProxy(false, false, false))
  }
  @Test fun midCall_wiredToEveryNetworkChange() {
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue("before the core switches", api.contains("if (cfg.useSocksProxy) chat.simplex.common.views.chat.KeylineTrusted.onProxySetting(true)"))
    assertTrue("when the setting is saved", api.contains("appPrefs.networkUseSocksProxy.set(cfg.useSocksProxy)\n    chat.simplex.common.views.chat.KeylineTrusted.onProxySetting(cfg.useSocksProxy)"))
    // the only writer of networkUseSocksProxy is setNetCfg
    val writers = File(mp, "common/src").walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { it.readText().contains("networkUseSocksProxy.set(") }.map { it.name }.toList()
    assertEquals(listOf("SimpleXAPI.kt"), writers)
    val t = src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt")
    assertTrue(t.contains("if (!endForProxy(on, startedRelay[id], direct)) return"))
    assertTrue(t.contains("callManager.endCall(call)"))
    assertTrue(src("androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt").contains("PcCallHooks.directOverride = { c -> PcFasterCall.phase(c) != PcFasterCall.Phase.IDLE }"))
  }
  @Test fun midCall_copyIsShort() {
    assertEquals("Call ended", KeylineTrustedCopy.CALL_ENDED)
    assertTrue(KeylineTrustedCopy.CALL_ENDED_TOR.split(" ").size <= 5)
  }
}
