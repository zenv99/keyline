package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylinePq
import chat.simplex.common.views.chat.KeylinePq.State
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineTrusted
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.11: Trusted contacts need SimpleX's PQ ratchet to be active (core status), fail closed, no downgrade. */
class KeylinePq2211Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, "common/src/$path").readText()
  private fun tmp(name: String) = File.createTempFile(name, ".v1").also { it.delete(); it.deleteOnExit() }
  private fun conn(snd: Boolean?, rcv: Boolean?) = Connection.sampleData.copy(pqSupport = true, pqEncryption = true, pqSndEnabled = snd, pqRcvEnabled = rcv)

  // ---- block ----
  @Test fun trustedBlockedUnlessPqActive() {
    assertFalse(KeylinePq.blocks(true, State.SAFE))
    assertTrue(KeylinePq.blocks(true, State.NOT_YET))
    assertTrue(KeylinePq.blocks(true, State.DOWNGRADED))
  }
  @Test fun untrustedNeverBlocked() {
    for (s in State.values()) { assertFalse(KeylinePq.blocks(false, s)); assertNull(KeylinePq.line(false, s)); assertFalse(KeylinePq.showLock(false, s)) }
  }
  @Test fun usesCoreConnectionStatus_bothDirections() {
    // connPQEnabled = pqSndEnabled && pqRcvEnabled (core-reported), the value upstream shows as "Quantum resistant".
    assertTrue(conn(true, true).connPQEnabled)
    assertFalse(conn(true, false).connPQEnabled)
    assertFalse(conn(false, true).connPQEnabled)
    assertFalse("not reported yet = off (fail closed)", conn(null, null).connPQEnabled)
    assertFalse("no contact info = off", KeylinePq.pqActive(null))
  }
  @Test fun pqSettingAloneIsNotEnough() {
    // pqSupport/pqEncryption are what the connection is allowed to do, not what it does.
    assertFalse(conn(null, null).copy(pqSupport = true, pqEncryption = true).connPQEnabled)
  }

  // ---- downgrade ----
  @Test fun downgradeRefused() {
    assertEquals(State.SAFE, KeylinePq.state(pqActive = true, wasActive = false))
    assertEquals(State.SAFE, KeylinePq.state(pqActive = true, wasActive = true))
    assertEquals(State.NOT_YET, KeylinePq.state(pqActive = false, wasActive = false))
    assertEquals("PQ was on, now off", State.DOWNGRADED, KeylinePq.state(pqActive = false, wasActive = true))
    assertTrue(KeylinePq.blocks(true, KeylinePq.state(false, true)))
  }
  @Test fun everOnPersists_andForgottenOnDelete() {
    val f = tmp("pqon")
    KeylinePq.everOn.resetForTest(f)
    KeylinePq.everOn.add("@5")
    KeylinePq.everOn.resetForTest(f)
    assertTrue(KeylinePq.everOn.contains("@5"))
    KeylineSeen.resetForTest(tmp("pqseen")); KeylineTrusted.resetForTest(tmp("pqtr"))
    KeylinePq.everOn.resetForTest(f)
    KeylineTrusted.onContactDeleted("@5")
    assertFalse(KeylinePq.everOn.contains("@5"))
  }

  // ---- icon / line ----
  @Test fun lockOnlyWhenTrustedAndSafe() {
    assertTrue(KeylinePq.showLock(true, State.SAFE))
    assertFalse(KeylinePq.showLock(true, State.NOT_YET))
    assertFalse(KeylinePq.showLock(true, State.DOWNGRADED))
  }
  @Test fun shortLines() {
    assertNull(KeylinePq.line(true, State.SAFE))
    assertEquals("Not quantum-resistant yet.", KeylinePq.line(true, State.NOT_YET))
    assertEquals("Not quantum-resistant.", KeylinePq.line(true, State.DOWNGRADED))
  }

  // HOSS C3: non-absolute wording, the upstream term ("quantum resistant"), never "quantum-safe" in the UI
  @Test fun wordingIsQuantumResistant() {
    val ui = listOf("commonMain/kotlin/chat/simplex/common/views/chat/KeylinePq.kt", "commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt",
      "commonMain/kotlin/chat/simplex/common/views/chat/KeylineSeen.kt", "commonMain/kotlin/chat/simplex/common/views/chat/KeylineTrusted.kt")
    for (f in ui) assertFalse(f, Regex("quantum[- ]safe", RegexOption.IGNORE_CASE).containsMatchIn(src(f)))
    assertTrue(src(ui[1]).contains("ic_lock), \"Quantum-resistant\""))
  }

  // ---- PQ bootstrap nudges ----
  @Test fun nudgeBounded_andOnlyToTrustedKeylineContacts() {
    assertTrue(KeylineSeen.shouldNudge(trusted = true, pqBlocked = true, peerCapable = true, sentThisRun = 0))
    assertFalse(KeylineSeen.shouldNudge(true, true, true, KeylineSeen.MAX_PQ_NUDGES))
    assertFalse("not Trusted", KeylineSeen.shouldNudge(false, true, true, 0))
    assertFalse("already safe", KeylineSeen.shouldNudge(true, false, true, 0))
    assertFalse("stock SimpleX / unknown", KeylineSeen.shouldNudge(true, true, false, 0))
  }

  // ---- wiring: every send and call path ----
  @Test fun gatesOnEveryPath() {
    val api = src("commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt")
    assertTrue("messages and files", api.contains("composedMessages.any { !chat.simplex.common.views.chat.KeylineSeen.isSignalContent(it.msgContent) } &&\n      chat.simplex.common.views.chat.KeylinePq.refuse(id)) return null"))
    assertTrue("forward", api.contains("if (toChatType == ChatType.Direct && chat.simplex.common.views.chat.KeylinePq.refuse(toChatId)) return null"))
    assertTrue("edit", api.contains("if (type == ChatType.Direct && chat.simplex.common.views.chat.KeylinePq.refuse(id)) return null"))
    assertTrue("call out", api.contains("if (chat.simplex.common.views.chat.KeylinePq.refuse(contact.contactId, contact)) return false"))
    assertTrue("call in: never rings", api.contains("if (chat.simplex.common.views.chat.KeylinePq.blocked(inv.contact.contactId, inv.contact)) {\n          apiRejectCall(rhId, inv.contact)"))
    assertTrue("call accept", src("commonMain/kotlin/chat/simplex/common/views/call/CallManager.kt").contains("KeylinePq.refuse(invitation.contact.contactId, invitation.contact)) { endCall(invitation)"))
    val chat = src("commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt")
    assertTrue("call buttons", chat.contains("KeylinePq.refuse(ct.contactId, ct)) return"))
    assertTrue("composer line", chat.contains("KeylinePq.lineFor(chatInfo)"))
    assertTrue("lock icon", chat.contains("KeylinePq.lockFor(cInfo)) KeylinePqLock()"))
    assertTrue("no ticks before PQ", src("commonMain/kotlin/chat/simplex/common/views/chat/KeylineSeen.kt").contains("if (trusted && KeylinePq.blocked(contact.contactId, contact)) return"))
    assertTrue("status from the core, not a setting", src("commonMain/kotlin/chat/simplex/common/views/chat/KeylinePq.kt").contains("contact?.activeConn?.connPQEnabled == true"))
  }
}
