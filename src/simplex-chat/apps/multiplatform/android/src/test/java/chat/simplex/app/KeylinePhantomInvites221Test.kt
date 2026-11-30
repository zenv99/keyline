package chat.simplex.app

import chat.simplex.common.KeylinePhantomInvites
import chat.simplex.common.KeylinePhantomInvites.Verdict
import chat.simplex.common.model.*
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 2.2.1: one-time cleanup of phantom pending invites. Never a contact, group, request or address; never a recent or used invite. */
class KeylinePhantomInvites221Test {
  private val hour = 60L * 60 * 1000
  private val upgradeAt = 1_800_000_000_000L          // first start of 2.2.1
  private val now = upgradeAt + 30 * hour

  private fun pcc(id: Long, createdMs: Long, status: ConnStatus = ConnStatus.New, viaContactUri: Boolean = false,
                  groupLinkId: String? = null, alias: String = "") =
    ChatInfo.ContactConnection(PendingContactConnection(pccConnId = id, pccAgentConnId = "a$id", pccConnStatus = status,
      viaContactUri = viaContactUri, groupLinkId = groupLinkId, customUserProfileId = null, connLinkInv = null,
      localAlias = alias, createdAt = Instant.fromEpochMilliseconds(createdMs), updatedAt = Instant.fromEpochMilliseconds(createdMs)))

  private fun chat(info: ChatInfo) = info

  @Test fun old_unused_invite_made_before_the_upgrade_is_deleted() {
    assertEquals(Verdict.DELETE, KeylinePhantomInvites.verdict(pcc(1, upgradeAt - 25 * hour), now, upgradeAt))
    assertEquals(Verdict.DELETE, KeylinePhantomInvites.verdict(pcc(1, upgradeAt - 2 * hour), now, upgradeAt)) // now 32 h old
  }

  @Test fun invite_younger_than_24_hours_is_kept_and_checked_later() {
    val young = pcc(2, upgradeAt - 2 * hour)
    assertEquals(Verdict.WAIT, KeylinePhantomInvites.verdict(young, upgradeAt + 1 * hour, upgradeAt))
    assertEquals(Verdict.DELETE, KeylinePhantomInvites.verdict(young, upgradeAt + 23 * hour, upgradeAt))
  }

  @Test fun invites_made_by_this_version_are_never_touched() {
    assertEquals(Verdict.KEEP, KeylinePhantomInvites.verdict(pcc(3, upgradeAt + hour), upgradeAt + 100 * hour, upgradeAt))
  }

  @Test fun used_joined_address_group_link_or_named_invites_are_kept() {
    val old = upgradeAt - 100 * hour
    for (s in listOf(ConnStatus.Joined, ConnStatus.Requested, ConnStatus.Accepted, ConnStatus.SndReady, ConnStatus.Ready, ConnStatus.Prepared))
      assertEquals(s.toString(), Verdict.KEEP, KeylinePhantomInvites.verdict(pcc(4, old, status = s), now, upgradeAt))
    assertEquals("connecting via someone's address", Verdict.KEEP, KeylinePhantomInvites.verdict(pcc(5, old, viaContactUri = true), now, upgradeAt))
    assertEquals("group link", Verdict.KEEP, KeylinePhantomInvites.verdict(pcc(6, old, groupLinkId = "g"), now, upgradeAt))
    assertEquals("user named it", Verdict.KEEP, KeylinePhantomInvites.verdict(pcc(7, old, alias = "Ava"), now, upgradeAt))
  }

  @Test fun contacts_groups_notes_and_requests_are_never_deleted() {
    for (info in listOf(ChatInfo.Direct.sampleData, ChatInfo.Group.sampleData, ChatInfo.Local.sampleData, ChatInfo.ContactRequest.sampleData))
      assertEquals(info.javaClass.simpleName, Verdict.KEEP, KeylinePhantomInvites.verdict(info, now, upgradeAt))
  }

  @Test fun plan_after_cleanup_leaves_no_phantom_rows() {
    val chats = listOf(chat(ChatInfo.Direct.sampleData), chat(pcc(10, upgradeAt - 40 * hour)), chat(pcc(11, upgradeAt - 30 * hour)),
      chat(ChatInfo.Group.sampleData), chat(pcc(12, upgradeAt - 40 * hour, status = ConnStatus.Joined)))
    val p = KeylinePhantomInvites.plan(chats, now, upgradeAt) { it }
    assertEquals(listOf(10L, 11L), p.delete.map { (it as ChatInfo.ContactConnection).contactConnection.pccConnId })
    assertTrue(p.done)
    val left = chats - p.delete.toSet()
    assertTrue(left.none { KeylinePhantomInvites.verdict(it, now, upgradeAt) == Verdict.DELETE })
    assertEquals(3, left.size)
  }

  @Test fun plan_is_not_done_while_a_young_pre_upgrade_invite_waits() {
    val p = KeylinePhantomInvites.plan(listOf(chat(pcc(20, upgradeAt - hour))), upgradeAt + hour, upgradeAt) { it }
    assertTrue(p.delete.isEmpty()); assertEquals(1, p.waiting); assertFalse(p.done)
  }

  @Test fun one_time_flag_and_upstream_delete_api_wiring() {
    val api = File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    assertTrue(api.contains("mkBoolPreference(\"KeylinePhantomInviteCleanup221Done\", false)"))
    val src = File("../common/src/commonMain/kotlin/chat/simplex/common/KeylinePhantomInvites.kt").readText()
    assertTrue(src.contains("if (appPrefs.keylinePhantomInviteCleanupDone.get()) return 0"))
    assertTrue(src.contains("deletePendingInCore"))
    assertTrue(src.contains("ChatController.deletePendingContactConnection"))
    // 2.2.4 still keeps the 2.2.1 helper; startChat now always calls migrateAndSweep (see KeylinePhantomInvites224Test).
    assertTrue(api.contains("KeylinePhantomInvites.migrateAndSweep("))
  }
}
