package chat.simplex.app

import chat.simplex.common.KeylineRelayPick
import chat.simplex.common.KeylineRelayPick.State
import chat.simplex.common.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.11: prefer the fastest preset relays (app side only; chat core and cryptography unchanged). */
class KeylineRelayPick2211Test {
  private fun srv(host: String, enabled: Boolean = true, preset: Boolean = true, proto: String = "smp") =
    UserServer(remoteHostId = null, serverId = null, server = "$proto://hash=@$host,abcdefgh.onion", preset = preset, tested = null, enabled = enabled, deleted = false)
  private val simplex = ServerOperator.sampleData1
  private val flux = ServerOperator.sampleData1.copy(operatorId = 2, operatorTag = OperatorTag.Flux, tradeName = "Flux")
  private fun ops(op: ServerOperator?, smp: List<UserServer>, xftp: List<UserServer> = emptyList()) = UserOperatorServers(op, smp, xftp)
  private fun lat(vararg p: Pair<String, Long?>) = p.associate { (h, ms) -> "smp://hash=@$h,abcdefgh.onion" to ms }
  private fun enabledHosts(l: List<UserOperatorServers>) = l.flatMap { it.smpServers + it.xftpServers }.filter { it.enabled }.map { KeylineRelayPick.endpoint(it.server)!!.host }.toSet()

  @Test fun endpointParsing() {
    assertEquals(KeylineRelayPick.Endpoint("smp8.simplex.im", null), KeylineRelayPick.endpoint("smp://k=@smp8.simplex.im,beccx.onion"))
    assertEquals(KeylineRelayPick.Endpoint("a.example", 5223), KeylineRelayPick.endpoint("smp://k:pass@a.example,b.onion:5223"))
    assertEquals(KeylineRelayPick.Endpoint("x.example", 443), KeylineRelayPick.endpoint("xftp://k@x.example:443"))
    assertNull("onion-only is never probed directly", KeylineRelayPick.endpoint("smp://k@only.onion"))
    assertNull(KeylineRelayPick.endpoint("garbage"))
    assertEquals(listOf(443, 5223), KeylineRelayPick.probePorts(ServerProtocol.SMP, null))
    assertEquals(listOf(443), KeylineRelayPick.probePorts(ServerProtocol.XFTP, null))
  }

  @Test fun keepSet_bandMinMax() {
    val g = (1..6).map { "s$it" }
    // fastest 100, band = max(150, 180) = 180
    assertEquals(setOf("s1", "s2"), KeylineRelayPick.keepSet(g, mapOf("s1" to 100L, "s2" to 170L, "s3" to 300L, "s4" to 400L, "s5" to null, "s6" to 900L)))
    // at least MIN_KEEP even if the second is far
    assertEquals(setOf("s1", "s3"), KeylineRelayPick.keepSet(g, mapOf("s1" to 50L, "s3" to 900L)))
    // all similar: at most MAX_KEEP
    assertEquals(KeylineRelayPick.MAX_KEEP, KeylineRelayPick.keepSet(g, g.associateWith { 330L }).size)
    // nothing measured: keep all; tiny group: keep all
    assertEquals(g.toSet(), KeylineRelayPick.keepSet(g, emptyMap()))
    assertEquals(setOf("a", "b"), KeylineRelayPick.keepSet(listOf("a", "b"), mapOf("a" to 1L)))
    // one reachable: it plus one more, so the core always has a second choice
    assertEquals(2, KeylineRelayPick.keepSet(g, mapOf("s4" to 200L)).size)
  }

  @Test fun plan_onlyTouchesPresetEnabledServersOfEnabledOperators() {
    val custom = srv("my.own", preset = false)
    val userOff = srv("h9", enabled = false)
    val servers = listOf(
      ops(simplex, listOf(srv("h1"), srv("h2"), srv("h3"), srv("h4"), userOff)),
      ops(flux.copy(enabled = false), listOf(srv("f1"), srv("f2"), srv("f3"))),
      ops(null, listOf(custom)),
    )
    val p = KeylineRelayPick.plan(servers, lat("h1" to 400, "h2" to 90, "h3" to 120, "h4" to 800, "h9" to 1, "f1" to 1), emptySet(), emptySet())
    assertTrue(p.changed)
    assertEquals(setOf("h2", "h3", "f1", "f2", "f3", "my.own"), enabledHosts(p.servers))
    assertEquals(lat("h1" to 0, "h4" to 0).keys, p.autoOff)
    // nothing deleted, same servers in the same order
    assertEquals(servers.map { o -> o.smpServers.map { it.server } }, p.servers.map { o -> o.smpServers.map { it.server } })
    assertTrue(p.servers.flatMap { it.smpServers }.none { it.deleted })
  }

  @Test fun plan_reEnablesWhenFasterAndRespectsPinned() {
    val servers = listOf(ops(simplex, listOf(srv("h1", enabled = false), srv("h2"), srv("h3"), srv("h4", enabled = false))))
    val autoOff = lat("h1" to 0).keys // h4 was turned off by the user, not by KeyLine
    val p = KeylineRelayPick.plan(servers, lat("h1" to 50, "h2" to 60, "h3" to 900, "h4" to 1), autoOff, emptySet())
    assertEquals(setOf("h1", "h2"), enabledHosts(p.servers))
    assertEquals(lat("h3" to 0).keys, p.autoOff)
    // pinned h3 is never turned off; the others still choose (h2 and the pinned h3 stay; h1 too)
    val pinned = lat("h3" to 0).keys
    val p2 = KeylineRelayPick.plan(servers, lat("h1" to 50, "h2" to 60, "h3" to 900), autoOff, pinned)
    assertTrue("h3" in enabledHosts(p2.servers))
  }

  @Test fun plan_noChangeWithoutMeasurement_andTinyGroups() {
    val servers = listOf(ops(simplex, listOf(srv("h1"), srv("h2"), srv("h3"))), ops(flux, listOf(srv("f1"), srv("f2"))))
    assertFalse(KeylineRelayPick.plan(servers, emptyMap(), emptySet(), emptySet()).changed)
    assertTrue(KeylineRelayPick.targets(servers, emptySet(), emptySet()).none { it.endpoint.host.startsWith("f") })
  }

  @Test fun xftpGroupsChosenSeparately() {
    val x = (1..6).map { srv("x$it", proto = "xftp") }
    val servers = listOf(ops(simplex, listOf(srv("h1"), srv("h2")), x))
    val l = x.associate { it.server to (if (it.server.contains("x5")) 100L else 500L) }
    val p = KeylineRelayPick.plan(servers, l, emptySet(), emptySet())
    // SMP group of 2 untouched; XFTP keeps the fastest plus one more (MIN_KEEP; ties broken by address)
    assertEquals(setOf("h1", "h2", "x5", "x1"), enabledHosts(p.servers))
  }

  @Test fun restore_turnsBackOnOnlyOurs() {
    val servers = listOf(ops(simplex, listOf(srv("h1", enabled = false), srv("h2"), srv("h9", enabled = false))))
    val p = KeylineRelayPick.restorePlan(servers, lat("h1" to 0).keys)
    assertEquals(setOf("h1", "h2"), enabledHosts(p.servers))
    assertTrue(p.autoOff.isEmpty())
  }

  @Test fun userSave_pinsWhatTheUserTurnedBackOn() {
    val before = listOf(ops(simplex, listOf(srv("h1", enabled = false), srv("h2"), srv("h3", enabled = false))))
    val after = listOf(ops(simplex, listOf(srv("h1"), srv("h2", enabled = false), srv("h3", enabled = false))))
    val st = State(autoOff = lat("h1" to 0, "h3" to 0).keys, pinned = lat("h2" to 0).keys)
    val r = KeylineRelayPick.afterUserSave(st, before, after)
    assertEquals(lat("h1" to 0).keys, r.pinned) // h2 turned off by the user: no longer pinned (and not ours)
    assertEquals(lat("h3" to 0).keys, r.autoOff)
  }

  @Test fun stateRoundTrip() {
    val m = mapOf(1L to State(setOf("smp://a@x"), setOf("xftp://b@y")), 7L to State(setOf("smp://c@z,q.onion:5223")))
    assertEquals(m, KeylineRelayPick.decode(KeylineRelayPick.encode(m)))
    assertTrue(KeylineRelayPick.decode(null).isEmpty())
  }

  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Test fun wiring_safeDefaults() {
    val k = src("common/src/commonMain/kotlin/chat/simplex/common/KeylineRelayPick.kt")
    assertTrue("skipped with Tor/SOCKS", k.contains("if (prefs.networkUseSocksProxy.get()) return"))
    assertTrue("core validation before saving", k.contains("m.controller.validateServers(null, p.servers)"))
    assertTrue("no alerts from background", k.contains("setUserServers(null, p.servers, quiet = true)"))
    assertFalse("no trust-all TLS", k.contains("X509TrustManager") || k.contains("HostnameVerifier"))
    val api = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("KeylineRelayPick.onChatStarted()"))
    assertTrue(api.contains("mkBoolPreference(\"KeylineRelayPickAuto2211\", true)"))
    assertTrue(src("common/src/androidMain/kotlin/chat/simplex/common/helpers/NetworkObserver.kt").contains("KeylineRelayPick.onNetworkOnline(info.networkType)"))
    assertTrue(src("common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/networkAndServers/NetworkAndServers.kt").contains("KeylineRelayPick.onUserSavedServers(currUserServers.value, userServersToSave)"))
  }
}
