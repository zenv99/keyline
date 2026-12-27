package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylinePq
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineTrusted
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.11 host upgrade proof. Runs only with KL_C2_HOST=<dir> (skipped in normal suites).
 * Input: real data made by the official SimpleX Chat 7.1.6 CLI (the core version in 2.2.10 vc440), exported as the
 * core's own JSON (/user, /contacts), plus the 2.2.10 Trusted list file. Uses the app's own model parsing, the 2.2.11
 * migration functions and the app's own command builders (CC.*.cmdString), and writes the commands the app would send
 * on first launch to migration-cmds.json, for the driver to run against a copy of the database.
 */
class KeylineHostUpgrade2211Test {
  private val dir = System.getenv("KL_C2_HOST")?.let(::File)
  private fun obj(f: File) = Json.parseToJsonElement(f.readText()).jsonObject
  private fun user(f: File): User = json.decodeFromJsonElement(User.serializer(), obj(f)["user"]!!)
  private fun contacts(f: File): List<Contact> = obj(f)["contacts"]!!.jsonArray.map { json.decodeFromJsonElement(Contact.serializer(), it) }


  /** Reset generated first-launch markers in this test fixture only, so a repeated run starts like the first launch. */
  private fun resetUpgradeFixture(d: File) {
    val before = File(d, "before/files")
    val after = File(d, "after/files")
    if (!before.isDirectory || !after.isDirectory) return
    for (name in listOf("keyline_seen_hello.v1", "keyline_seen_ids.v1", "keyline_seen_peers.v1")) {
      val src = File(before, name)
      val dst = File(after, name)
      if (src.isFile) src.copyTo(dst, overwrite = true)
      else if (dst.isFile) dst.delete()
    }
    val trustedBefore = File(before, "keyline_trusted_contacts.v1")
    val trustedAfter = File(after, "keyline_trusted_contacts.v1")
    if (trustedBefore.isFile) trustedBefore.copyTo(trustedAfter, overwrite = true)
  }

  /** First 2.2.11 launch: KeylineSeen.syncTrusted -> stripOwnMark + maybeHello for each Trusted contact. */
  @Test fun firstLaunchMigration() {
    assumeTrue(dir != null)
    val d = dir!!
    resetUpgradeFixture(d)
    val trustedFile = File(d, "after/files/keyline_trusted_contacts.v1")
    val trustedBefore = trustedFile.readText()
    KeylineTrusted.resetForTest(trustedFile)
    KeylineSeen.resetForTest(File(d, "after/files/keyline_seen_ids.v1"))
    KeylineSeen.helloSent.resetForTest(File(d, "after/files/keyline_seen_hello.v1"))
    KeylineSeen.peers.resetForTest(File(d, "after/files/keyline_seen_peers.v1"))
    val u = user(File(d, "fixtures/before-user.json"))
    val cts = contacts(File(d, "fixtures/before-contacts.json"))
    val out = mutableListOf<List<String>>()

    // stripOwnMark
    assertTrue("2.2.10 bio carries the mark", KeylineSeen.hasMark(u.profile.shortDescr))
    val (bio, changed) = KeylineSeen.bioChange(u.profile.shortDescr)
    assertTrue(changed)
    assertFalse(KeylineSeen.hasMark(bio))
    assertEquals("Flying today.", bio)
    val p = u.profile.toProfile().copy(shortDescr = bio)
    out += listOf("PROFILE", "", CC.ApiUpdateProfile(u.userId, p).cmdString)

    // maybeHello for each Trusted contact (never for anyone else)
    val hellos = mutableListOf<Long>()
    for (ct in cts) {
      val chatId = "@${ct.contactId}"
      val trusted = KeylineTrusted.isTrusted(chatId)
      if (!KeylineSeen.shouldHello(trusted, KeylineSeen.helloSent.contains(chatId))) continue
      if (!ct.ready || !ct.active) continue
      assertTrue(KeylineSeen.helloSent.add(chatId))
      hellos += ct.contactId
      val mc = KeylineSeen.helloContent()
      val cmd = CC.ApiSendMessages(ChatType.Direct, ct.contactId, null, false, false, null, false,
        listOf(ComposedMessage(fileSource = null, quotedItemId = null, msgContent = mc, mentions = emptyMap()))).cmdString
      out += listOf("HELLO", "${ct.contactId}", cmd)
      out += listOf("DELETE_TEMPLATE", "${ct.contactId}", CC.ApiDeleteChatItem(ChatType.Direct, ct.contactId, null, listOf(-1L), CIDeleteMode.cidmInternal).cmdString.replace("-1", "{ID}"))
    }
    val ben = cts.first { it.localDisplayName == "Ben" }
    val cy = cts.first { it.localDisplayName == "Cy" }
    assertEquals("hello only to the Trusted contact", listOf(ben.contactId), hellos)
    assertFalse("non-Trusted contact gets nothing", KeylineTrusted.isTrusted("@${cy.contactId}"))
    assertFalse(KeylineSeen.shouldSend(false, false, KeylineSeen.peerCapable(false, KeylineSeen.hasMark(cy.profile.shortDescr))))
    assertTrue("2.2.10 Trusted contact still recognised by its own old mark", KeylineSeen.peerCapable(false, KeylineSeen.hasMark(ben.profile.shortDescr)))
    assertEquals("Trusted list unchanged by the upgrade", trustedBefore, trustedFile.readText())
    File(d, "migration-cmds.json").writeText(JsonArray(out.map { r -> JsonArray(r.map { JsonPrimitive(it) }) }).toString())
  }

  /** Lock / refusal exactly as the chat screen asks for it (KeylinePq.lineFor / lockFor / blocked) on each core export. */
  @Test fun pqStateOnRealExports() {
    assumeTrue(dir != null)
    val d = dir!!
    KeylineTrusted.resetForTest(File(d, "after/files/keyline_trusted_contacts.v1"))
    val report = StringBuilder("fixture\tcontact\ttrusted\tpqSnd\tpqRcv\tstate\tblocked(send/call)\tlock\tline\n")
    val fixtures = File(d, "fixtures").listFiles { f -> f.name.endsWith("-contacts.json") }!!.sortedBy { it.name }
    for (f in fixtures) {
      KeylinePq.everOn.resetForTest(File.createTempFile("pqon", ".v1").also { it.delete(); it.deleteOnExit() }) // fresh after upgrade
      for (ct in contacts(f)) {
        val ci = ChatInfo.Direct(ct)
        val trusted = KeylineTrusted.isTrustedContact(ct.contactId)
        val st = KeylinePq.stateOf(ct)
        val blocked = KeylinePq.blocked(ct.contactId, ct)
        val lock = KeylinePq.lockFor(ci)
        val line = KeylinePq.lineFor(ci)
        report.append("${f.name}\t${ct.localDisplayName}\t$trusted\t${ct.activeConn?.pqSndEnabled}\t${ct.activeConn?.pqRcvEnabled}\t$st\t$blocked\t$lock\t${line ?: "-"}\n")
        if (!trusted) { assertFalse(blocked); assertFalse(lock); assertNull(line) }
        else if (ct.activeConn?.connPQEnabled == true) { assertFalse(blocked); assertTrue(lock); assertNull(line) }
        else { assertTrue(blocked); assertFalse(lock); assertEquals(KeylinePq.NOT_YET_LINE, line) }
      }
    }
    File(d, "pq-states.tsv").writeText(report.toString())
  }

  /** One upgraded Trusted contact over time (core exports in order): refused, refused, on; then a later PQ-off is a downgrade. */
  @Test fun pqSequenceTurnsOnThenDowngradeRefused() {
    assumeTrue(dir != null && File(dir, "fixtures/pqoff3-ben1-contacts.json").exists())
    val d = dir!!
    KeylineTrusted.resetForTest(File(d, "after/files/keyline_trusted_contacts.v1"))
    KeylinePq.everOn.resetForTest(File.createTempFile("pqseq", ".v1").also { it.delete(); it.deleteOnExit() })
    fun ben(name: String) = contacts(File(d, "fixtures/$name-contacts.json")).first { it.localDisplayName == "Ben" }
    val seq = listOf("pqoff1", "pqoff2-nudge1", "pqoff3-ben1", "pqoff1")
    val got = seq.map { val b = ben(it); Triple(KeylinePq.stateOf(b), KeylinePq.blocked(b.contactId, b), KeylinePq.lineFor(ChatInfo.Direct(b))) }
    File(d, "pq-sequence.tsv").writeText(seq.zip(got).joinToString("\n", "export\tstate\tblocked\tline\n") { (n, g) -> "$n\t${g.first}\t${g.second}\t${g.third ?: "-"}" } + "\n")
    assertEquals(listOf(KeylinePq.State.NOT_YET, KeylinePq.State.NOT_YET, KeylinePq.State.SAFE, KeylinePq.State.DOWNGRADED), got.map { it.first })
    assertEquals(listOf(true, true, false, true), got.map { it.second })
    assertEquals(KeylinePq.DOWNGRADED_LINE, got[3].third)
  }
}
