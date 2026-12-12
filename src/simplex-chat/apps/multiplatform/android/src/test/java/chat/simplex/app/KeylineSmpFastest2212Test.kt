package chat.simplex.app

import chat.simplex.common.KeylineSmpFastest
import chat.simplex.common.KeylineXftpFastest
import chat.simplex.common.model.*
import org.junit.Assert.*
import org.junit.Test

/** KeyLine 2.2.12: new contacts go on the fastest messaging relays per operator; existing contacts keep theirs. */
class KeylineSmpFastest2212Test {
  private fun op(id: Long, enabled: Boolean = true) = ServerOperator(
    operatorId = id, operatorTag = null, tradeName = "op$id", legalName = null, serverDomains = emptyList(),
    conditionsAcceptance = ConditionsAcceptance.Accepted(null, autoAccepted = true), enabled = enabled,
    smpRoles = ServerRoles(true, true, false), xftpRoles = ServerRoles(true, true, false))
  private fun u(h: String) = "smp://fp=@$h,abc.onion"
  private fun srv(host: String, preset: Boolean = true, storage: Boolean? = null) =
    UserServer(remoteHostId = null, serverId = null, server = u(host), preset = preset, tested = null,
      enabled = true, deleted = false, roles = ServerRolesOverride(storage = storage))
  private fun ops(id: Long, vararg s: UserServer, enabled: Boolean = true) = UserOperatorServers(op(id, enabled), s.toList(), emptyList())
  private fun storage(out: List<UserOperatorServers>) = out.flatMap { it.smpServers }.associate { KeylineXftpFastest.hostOf(it.server)!!.host to it.roles.storage }

  @Test fun keeps_two_fastest_per_operator_for_new_contacts() {
    val servers = listOf(ops(1, srv("a"), srv("b"), srv("c"), srv("d")), ops(2, srv("f1"), srv("f2"), srv("f3")))
    val cands = KeylineSmpFastest.candidates(servers)!!
    val rtt = mapOf("a" to 300L, "b" to 80L, "c" to null, "d" to 120L, "f1" to 50L, "f2" to 400L, "f3" to 60L).mapKeys { u(it.key) }
    val picked = KeylineSmpFastest.pick(rtt, cands)
    assertEquals(setOf("b", "d", "f1", "f3").map(::u).toSet(), picked)
    val (out, ours) = KeylineSmpFastest.apply(servers, picked, emptySet())
    assertEquals(mapOf("a" to false, "b" to null, "c" to false, "d" to null, "f1" to null, "f2" to false, "f3" to null), storage(out))
    assertEquals(3, ours.size)
    // nobody is cut off: every relay stays enabled and private routing (proxy role) is untouched
    assertTrue(out.flatMap { it.smpServers }.all { it.enabled && it.roles.proxy == null })
    // Tor on: everything KeyLine took off gets new contacts back
    assertTrue(KeylineSmpFastest.restore(out, ours).flatMap { it.smpServers }.all { it.roles.storage == null })
  }

  @Test fun hands_off_user_choices_custom_relays_and_unreachable_operators() {
    // set by hand: stays
    val servers = listOf(ops(1, srv("a", storage = false), srv("b"), srv("c")))
    val (out, ours) = KeylineSmpFastest.apply(servers, setOf(u("b"), u("c")), emptySet())
    assertEquals(false, out[0].smpServers[0].roles.storage)
    assertFalse(u("a") in ours)
    // a custom relay on: hands off entirely
    assertNull(KeylineSmpFastest.candidates(listOf(ops(1, srv("a"), srv("x", preset = false)))))
    // operator 2 answered nothing: its relays are left alone
    val two = listOf(ops(1, srv("a"), srv("b"), srv("c")), ops(2, srv("f1"), srv("f2"), srv("f3")))
    val (out2, _) = KeylineSmpFastest.apply(two, setOf(u("a"), u("b")), emptySet())
    assertTrue(out2[1].smpServers.all { it.roles.storage == null })
  }
}
