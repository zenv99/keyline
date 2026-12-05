package chat.simplex.app

import chat.simplex.common.views.call.PcFasterCall
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineTrusted
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10 IP-leak gate (HOSS F1): Tor or ANY SOCKS proxy forces relay for every contact, Trusted included,
 * on the outgoing and the incoming call path. Also: the capability mark leaves the bio when nothing needs it.
 */
class KeylineTrustedSocks2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, "common/src/$path").readText()

  private data class Net(val name: String, val torOn: Boolean, val socks: Boolean)
  // local Tor = SOCKS on localhost (KeylineTor.isOn, also networkUseSocksProxy); local SOCKS (e.g. Orbot) and a remote/LAN SOCKS are socks=true.
  private val nets = listOf(
    Net("Tor on", torOn = true, socks = true),
    Net("non-local SOCKS", torOn = false, socks = true),
    Net("local SOCKS", torOn = false, socks = true),
    Net("hook only (Tor)", torOn = true, socks = false),
    Net("neither", torOn = false, socks = false),
  )

  // The outgoing path (SimpleXAPI.processCallOffer) and the incoming path (CallManager.startWebRtc) both call
  // KeylineTrusted.startCallRelay -> callRelay -> relayDecision. So the decision table covers both paths.
  @Test fun outgoingAndIncoming_useTheSameDecision() {
    val out = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    val inc = src("commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt")
    assertTrue(out.contains("KeylineTrusted.startCallRelay(r.contact.contactId)"))
    assertTrue(inc.contains("KeylineTrusted.startCallRelay(invitation.contact.contactId)"))
    val t = src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt")
    assertTrue(t.contains("fun startCallRelay(contactId: Long): Boolean = callRelay(contactId)"))
    assertTrue(t.contains("useSocksProxy = socksOn()"))
    assertTrue(t.contains("torOn = chat.simplex.common.views.call.PcCallHooks.forceRelay?.invoke() == true"))
  }

  @Test fun torOrAnySocks_forcesRelay_forEveryContact_bothDirections() {
    for (n in nets) for (trusted in listOf(true, false)) for (pref in listOf(true, false)) {
      val r = KeylineTrusted.relayDecision(trusted, pref, n.torOn, n.socks)
      if (n.torOn || n.socks) assertTrue("${n.name} trusted=$trusted pref=$pref must force relay", r)
    }
  }
  @Test fun neither_trustedGoesDirect_untrustedKeepsSetting() {
    assertFalse(KeylineTrusted.relayDecision(trusted = true, relayPref = true, torOn = false, useSocksProxy = false))
    assertFalse(KeylineTrusted.relayDecision(trusted = true, relayPref = false, torOn = false, useSocksProxy = false))
    assertTrue(KeylineTrusted.relayDecision(trusted = false, relayPref = true, torOn = false, useSocksProxy = false))
    assertFalse(KeylineTrusted.relayDecision(trusted = false, relayPref = false, torOn = false, useSocksProxy = false))
  }
  @Test fun userOff_staysOff_withoutSocks() = assertFalse(KeylineTrusted.relayDecision(false, false, false, false))

  @Test fun forceRelayHook_includesSocks() {
    val f = src("androidMain/kotlin/chat/simplex/common/views/call/PcCallFlow.android.kt")
    assertTrue(f.contains("PcCallHooks.forceRelay = { torOnly() || socksProxyOn() }"))
    assertTrue(f.contains("private fun socksProxyOn() = chat.simplex.common.views.chat.KeylineTrusted.socksOn()"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt").contains("appPrefs.networkUseSocksProxy.get()"))
  }

  // ---- "Faster call" (direct override) ----
  @Test fun fasterCall_neverUnderTorOrSocks() {
    // allowed(keyline, connected, relayPolicy, reconnectSupported, onionCall, extraSecurity)
    assertTrue("relay on, no Tor/SOCKS: offered", PcFasterCall.allowed(true, true, true, true, false, false))
    assertFalse("Tor/SOCKS on: hidden", PcFasterCall.allowed(true, true, true, true, false, true))
    assertFalse("Trusted call already direct (relay=false): nothing to upgrade", PcFasterCall.allowed(true, true, false, true, false, false))
    val s = src("androidMain/kotlin/chat/simplex/common/views/call/PcFasterCall.android.kt")
    assertTrue(s.contains("PcCallFlow.torOnlyActive() || chat.simplex.common.views.chat.KeylineTrusted.socksOn()"))
  }
  @Test fun trustedUiPaths_useTheSocksAwareRule() {
    assertTrue(src("androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt").contains("KeylineTrusted.currentCallRelay(call.contact.contactId)"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/call/KeylineVideoNotice.kt").contains("KeylineTrusted.callRelay(contactId)"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt").contains("fun currentCallRelay(contactId: Long): Boolean = startedRelay[contactId] ?: callRelay(contactId)"))
  }

  // ---- 2.2.11: the capability mark is gone for good ----
  @Test fun ownMarkAlwaysStripped() {
    val withMark = KeylineSeen.withMark("pilot")
    assertEquals("old mark -> removed, text kept", "pilot" to true, KeylineSeen.bioChange(withMark))
    assertEquals("no mark -> untouched", "pilot" to false, KeylineSeen.bioChange("pilot"))
    assertEquals("no bio -> untouched", null to false, KeylineSeen.bioChange(null))
  }
  @Test fun markOnlyBio_becomesEmpty_neverABlankLine() {
    val onlyMark = KeylineSeen.withMark(null)
    assertEquals(null to true, KeylineSeen.bioChange(onlyMark))
    assertNull(KeylineSeen.bioWithoutMark(onlyMark))
    assertNull(KeylineSeen.bioWithoutMark("   "))
    assertNull(KeylineSeen.bioWithoutMark(null))
    assertEquals("pilot", KeylineSeen.bioWithoutMark(" pilot" + KeylineSeen.MARK))
  }
  @Test fun noCodePathAddsTheMark() {
    val seen = src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineSeen.kt")
    assertFalse(seen.contains("fun syncMark(") || seen.contains("fun wantMark(") || seen.contains("fun bioFor("))
    assertFalse(seen.contains("withMark(clean)"))
    // withMark is only a test fixture: nothing in the app calls it
    val common = File(mp, "common/src/commonMain/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }
    common.forEach { f -> if (f.name != "KeylineSeen.kt") assertFalse(f.path, f.readText().contains("KeylineSeen.withMark(")) }
  }
  @Test fun stripWiredToStartToggleSettingsAndEditor() {
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt").contains("KeylineSeen.syncTrusted(rh)"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/views/usersettings/PrivacySettings.kt").contains("KeylineSeen.stripOwnMark(chatModel.remoteHostId())"))
    assertTrue(src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").contains("KeylineSeen.syncTrusted(null)"))
    val u = src("commonMain/kotlin/chat/simplex/common/views/usersettings/UserProfileView.kt")
    assertTrue("editor hides the mark and never re-adds it", u.contains("KeylineSeen.stripMark(profile.shortDescr)") && u.contains("KeylineSeen.bioWithoutMark(shortDescr)"))
  }
}
