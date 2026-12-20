package chat.simplex.app

import chat.simplex.common.KeylineXftpFastest
import chat.simplex.common.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Keyline 2.2.9: voice notes upload to the nearest file server; smaller voice files. */
class KeylineVoiceSpeed229Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  private fun op(id: Long, enabled: Boolean = true) = ServerOperator(
    operatorId = id, operatorTag = null, tradeName = "op$id", legalName = null, serverDomains = emptyList(),
    conditionsAcceptance = ConditionsAcceptance.Accepted(null, autoAccepted = true), enabled = enabled,
    smpRoles = ServerRoles(true, true, false), xftpRoles = ServerRoles(true, true, false))
  private fun srv(host: String, preset: Boolean = true, enabled: Boolean = true, storage: Boolean? = null) =
    UserServer(remoteHostId = null, serverId = null, server = "xftp://fp=@$host,abc.onion", preset = preset, tested = null,
      enabled = enabled, deleted = false, roles = ServerRolesOverride(storage = storage))
  private fun list(vararg ops: UserOperatorServers) = ops.toList()
  private fun ops(id: Long, vararg s: UserServer, enabled: Boolean = true) = UserOperatorServers(op(id, enabled), emptyList(), s.toList())

  @Test fun parses_host_and_port() {
    assertEquals(KeylineXftpFastest.Host("xftp1.simplex.im", 443), KeylineXftpFastest.hostOf("xftp://da1a=@xftp1.simplex.im,blisz.onion"))
    assertEquals(KeylineXftpFastest.Host("a.example", 5223), KeylineXftpFastest.hostOf("xftp://k=@a.example,b.onion:5223"))
    assertEquals(KeylineXftpFastest.Host("a.example", 443), KeylineXftpFastest.hostOf("xftp://k:pass@a.example"))
    assertNull(KeylineXftpFastest.hostOf("xftp://k=@only.onion"))
  }

  @Test fun picks_top_two_fastest_per_operator_for_upload_failover() {
    val servers = list(ops(1, srv("s1"), srv("s2"), srv("s3"), srv("s4")), ops(2, srv("f1"), srv("f2")))
    val cands = KeylineXftpFastest.candidates(servers)!!
    val rtt = mapOf("s1" to 300L, "s2" to 120L, "s3" to 180L, "s4" to null, "f1" to 200L, "f2" to 90L).mapKeys { "xftp://fp=@${it.key},abc.onion" }
    val picked = KeylineXftpFastest.pick(rtt, cands)
    // Top 2 reachable per operator stay active for failover: s2+s3 on op1, f1+f2 on op2
    assertEquals(setOf("s2", "s3", "f1", "f2").map { "xftp://fp=@$it,abc.onion" }.toSet(), picked)
    val (out, ours) = KeylineXftpFastest.apply(servers, picked, emptySet())
    val storage = out.flatMap { it.xftpServers }.associate { KeylineXftpFastest.hostOf(it.server)!!.host to it.roles.storage }
    assertEquals(mapOf("s1" to false, "s2" to null, "s3" to null, "s4" to false, "f1" to null, "f2" to null), storage)
    assertEquals(2, ours.size)
    // every server stays enabled (still "known", so files from it download without asking)
    assertTrue(out.flatMap { it.xftpServers }.all { it.enabled })
    // next network: s1+s2 are now top 2 on op1; KeyLine flips its own changes only
    val (out2, ours2) = KeylineXftpFastest.apply(out, setOf("xftp://fp=@s1,abc.onion", "xftp://fp=@s2,abc.onion", "xftp://fp=@f1,abc.onion", "xftp://fp=@f2,abc.onion"), ours)
    val st2 = out2.flatMap { it.xftpServers }.associate { KeylineXftpFastest.hostOf(it.server)!!.host to it.roles.storage }
    assertEquals(mapOf("s1" to null, "s2" to null, "s3" to false, "s4" to false, "f1" to null, "f2" to null), st2)
    assertEquals(2, ours2.size)
    // Tor on: everything KeyLine switched off gets upload back
    val back = KeylineXftpFastest.restore(out2, ours2).flatMap { it.xftpServers }
    assertTrue(back.all { it.roles.storage == null })
  }

  @Test fun file_transfer_errors_logged_without_pii() {
    val api = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("KeylineDeliveryLog.log(\"file\", \"rcv error"))
    assertTrue(api.contains("KeylineDeliveryLog.log(\"file\", \"snd error\")"))
  }

  @Test fun never_touches_user_choices() {
    // the user switched one preset off upload themselves: KeyLine keeps it that way
    val servers = list(ops(1, srv("s1", storage = false), srv("s2"), srv("s3")))
    val picked = setOf("xftp://fp=@s1,abc.onion")
    val (out, ours) = KeylineXftpFastest.apply(servers, picked, emptySet())
    assertEquals(false, out[0].xftpServers[0].roles.storage)
    assertFalse("xftp://fp=@s1,abc.onion" in ours)
    // a custom file server on: hands off entirely
    assertNull(KeylineXftpFastest.candidates(list(ops(1, srv("s1"), srv("mine", preset = false)))))
    // disabled operator / disabled server: not a candidate
    assertTrue(KeylineXftpFastest.candidates(list(ops(1, srv("s1"), enabled = false)))!!.isEmpty())
    assertTrue(KeylineXftpFastest.candidates(list(ops(1, srv("s1", enabled = false))))!!.isEmpty())
  }

  @Test fun nothing_answered_changes_nothing() {
    val servers = list(ops(1, srv("s1"), srv("s2")))
    val cands = KeylineXftpFastest.candidates(servers)!!
    assertTrue(KeylineXftpFastest.pick(cands.associate { it.second.server to null }, cands).isEmpty())
  }

  @Test fun wiring_and_voice_bitrate() {
    val rec = src("common/src/androidMain/kotlin/chat/simplex/common/platform/RecAndPlay.android.kt")
    assertTrue(rec.contains("rec.setAudioEncodingBitRate(24000)"))
    assertTrue(rec.contains("rec.setAudioSamplingRate(16000)"))
    assertTrue(rec.contains("MediaRecorder.AudioEncoder.AAC")) // same format: plays on every SimpleX-based app
    val obs = src("common/src/androidMain/kotlin/chat/simplex/common/helpers/NetworkObserver.kt")
    assertTrue(obs.contains("KeylineXftpFastest.refresh("))
    val api = src("common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue(api.contains("KeylineXftpFastest.refresh(null)"))
    val k = src("common/src/commonMain/kotlin/chat/simplex/common/KeylineXftpFastest.kt")
    assertTrue("no direct probes through Tor", k.contains("if (prefs.networkUseSocksProxy.get())"))
  }
}
