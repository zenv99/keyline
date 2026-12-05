package chat.simplex.app

import chat.simplex.common.views.call.PcFasterCall
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Keyline 1.1.0 (spec): with Extra security: Tor on, Faster call (direct, shows your IP) is never offered,
 * for voice AND video, and every WebRTC start/accept path is relay-only (forceRelay).
 */
class KeylineFasterCallTor110Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  // keyline, connected, relayPolicy, reconnectSupported, onionCall, extraSecurityTor
  @Test fun torOn_blocksFasterCall_voiceAndVideo() {
    // the decision has no media-type input: the same answer for a voice and a video call
    for (media in listOf("audio", "video")) {
      assertFalse("$media: Tor on -> no Faster call", PcFasterCall.allowed(true, true, true, true, false, extraSecurityTor = true))
      assertTrue("$media: Tor off -> Faster call offered", PcFasterCall.allowed(true, true, true, true, false, extraSecurityTor = false))
    }
    assertFalse("onion call never", PcFasterCall.allowed(true, true, true, true, onionCall = true, extraSecurityTor = false))
  }

  @Test fun available_usesAllowed_withoutMediaGate() {
    val f = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcFasterCall.android.kt")
    val avail = f.substringAfter("fun available(call: Call): Boolean =").substringBefore("\n\n")
    assertTrue(avail.contains("allowed(") && avail.contains("PcCallFlow.torOnlyActive()"))
    assertFalse("no audio-only gate", avail.contains("initialCallType") || avail.contains("CallMediaType"))
    val confirm = f.substringAfter("fun confirm(call: Call) {").substringBefore("\n  }\n")
    assertTrue("re-checked on confirm", confirm.contains("available(c)") && confirm.contains("WCallCommand.KlDirect"))
    assertEquals("KlDirect is only sent from confirm", 1, Regex("WCallCommand\\.KlDirect").findAll(f).count())
  }

  @Test fun everyWebRtcStart_isRelayOnly_whenTorOn() {
    assertTrue(src("common/src/androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt").contains("PcCallHooks.forceRelay = { torOnly() || socksProxyOn() }"))
    val callee = src("common/src/commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt")
    // 2.2.10: relay flag comes from KeylineTrusted (Tor forces relay even for Trusted contacts).
    assertTrue("callee accept", callee.contains("KeylineTrusted.startCallRelay(invitation.contact.contactId)"))
    val caller = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue("caller offer", caller.contains("KeylineTrusted.startCallRelay(r.contact.contactId)"))
    val trusted = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt")
    assertTrue("tor wins", trusted.contains("torForcesRelay || (relayPref && !trusted)") && trusted.contains("fun forcesRelay(torOn: Boolean, useSocksProxy: Boolean): Boolean = torOn || useSocksProxy"))
    assertTrue(trusted.contains("relayPref = chat.simplex.common.model.ChatController.appPrefs.webrtcPolicyRelay.get()"))
    assertTrue(trusted.contains("torOn = chat.simplex.common.views.call.PcCallHooks.forceRelay?.invoke() == true"))
    // the only places that hand a relay flag to call.js
    val starts = listOf("common/src/commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt", "common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
      .sumOf { Regex("relay = useRelay").findAll(src(it)).count() }
    assertEquals(2, starts)
    // the WebView changes ICE to "all" only in goDirect (Faster call); an incoming restart keeps our own relay policy
    val js = src("common/src/commonMain/resources/assets/www/call.js")
    assertEquals(1, Regex("iceTransportPolicy: \"all\"").findAll(js).count())
  }
}
