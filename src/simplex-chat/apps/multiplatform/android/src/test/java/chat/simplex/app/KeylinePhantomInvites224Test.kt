package chat.simplex.app

import chat.simplex.common.KeylinePhantomInvites
import chat.simplex.common.KeylinePhantomInvites.Verdict
import chat.simplex.common.model.*
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 2.2.4: hide pending invites from home, delete stale ones with no upgrade-time cutoff, sweep on every start. */
class KeylinePhantomInvites224Test {
  private val hour = 60L * 60 * 1000
  private val now = 1_800_000_000_000L + 48 * hour

  private fun pcc(id: Long, createdMs: Long, status: ConnStatus = ConnStatus.New, viaContactUri: Boolean = false,
                  groupLinkId: String? = null, alias: String = "") =
    ChatInfo.ContactConnection(PendingContactConnection(pccConnId = id, pccAgentConnId = "a$id", pccConnStatus = status,
      viaContactUri = viaContactUri, groupLinkId = groupLinkId, customUserProfileId = null, connLinkInv = null,
      localAlias = alias, createdAt = Instant.fromEpochMilliseconds(createdMs), updatedAt = Instant.fromEpochMilliseconds(createdMs)))

  @Test fun pending_contact_connections_are_hidden_from_home() {
    assertTrue(KeylinePhantomInvites.hideFromHome(pcc(1, now)))
    assertTrue(KeylinePhantomInvites.hideFromHome(pcc(2, now, status = ConnStatus.Prepared, viaContactUri = true)))
    assertTrue(KeylinePhantomInvites.hideFromHome(pcc(3, now, status = ConnStatus.Joined, groupLinkId = "g")))
  }

  @Test fun real_chats_stay_on_home() {
    for (info in listOf(ChatInfo.Direct.sampleData, ChatInfo.Group.sampleData, ChatInfo.Local.sampleData, ChatInfo.ContactRequest.sampleData))
      assertFalse(info.javaClass.simpleName, KeylinePhantomInvites.hideFromHome(info))
  }

  @Test fun post_upgrade_stale_one_time_invite_is_deleted_by_224_but_kept_by_221() {
    val upgradeAt = now - 40 * hour // 2.2.1 first started 40 hours ago
    val leftover = pcc(9, now - 30 * hour) // made 10 hours after that start, now 30 hours old
    assertEquals("2.2.1 missed post-upgrade leftovers", Verdict.KEEP, KeylinePhantomInvites.verdict(leftover, now, upgradeAt))
    assertTrue("2.2.4 deletes them", KeylinePhantomInvites.isStaleOneTime(leftover, now))
  }

  @Test fun young_one_time_invite_is_hidden_but_not_deleted() {
    val young = pcc(2, now - 2 * hour)
    assertTrue(KeylinePhantomInvites.hideFromHome(young))
    assertFalse(KeylinePhantomInvites.isStaleOneTime(young, now))
    assertTrue(KeylinePhantomInvites.isStaleOneTime(young, now + 22 * hour))
  }

  @Test fun used_address_group_named_or_in_progress_invites_are_not_auto_deleted() {
    val old = now - 100 * hour
    for (s in listOf(ConnStatus.Joined, ConnStatus.Requested, ConnStatus.Accepted, ConnStatus.SndReady, ConnStatus.Ready, ConnStatus.Prepared))
      assertFalse(s.toString(), KeylinePhantomInvites.isStaleOneTime(pcc(4, old, status = s), now))
    assertFalse("address", KeylinePhantomInvites.isStaleOneTime(pcc(5, old, viaContactUri = true), now))
    assertFalse("group link", KeylinePhantomInvites.isStaleOneTime(pcc(6, old, groupLinkId = "g"), now))
    assertFalse("named", KeylinePhantomInvites.isStaleOneTime(pcc(7, old, alias = "Ava"), now))
    for (info in listOf(ChatInfo.Direct.sampleData, ChatInfo.Group.sampleData, ChatInfo.Local.sampleData, ChatInfo.ContactRequest.sampleData))
      assertFalse(info.javaClass.simpleName, KeylinePhantomInvites.isStaleOneTime(info, now))
  }

  @Test fun stale_plan_selects_only_old_unused_one_time_invites() {
    val items = listOf(
      ChatInfo.Direct.sampleData,
      pcc(10, now - 40 * hour),
      pcc(11, now - 2 * hour),
      pcc(12, now - 40 * hour, status = ConnStatus.Joined),
      ChatInfo.Group.sampleData,
      pcc(13, now - 30 * hour),
    )
    val gone = KeylinePhantomInvites.stale(items, now) { it }
    assertEquals(listOf(10L, 13L), gone.map { (it as ChatInfo.ContactConnection).contactConnection.pccConnId })
    assertTrue(gone.all { KeylinePhantomInvites.hideFromHome(it) })
  }

  @Test fun startChat_always_sweeps_and_records_the_224_migration() {
    val api = File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    assertTrue(api.contains("mkBoolPreference(\"KeylinePhantomInviteCleanup224Done\", false)"))
    assertTrue(api.contains("KeylinePhantomInvites.migrateAndSweep("))
    assertFalse("must not skip the sweep once the 2.2.1 flag is set",
      api.contains("!appPrefs.keylinePhantomInviteCleanupDone.get()) withLongRunningApi"))
    val src = File("../common/src/commonMain/kotlin/chat/simplex/common/KeylinePhantomInvites.kt").readText()
    assertTrue(src.contains("fun sweep("))
    assertTrue(src.contains("fun migrateAndSweep("))
    assertTrue(src.contains("deletePendingInCore"))
    assertTrue(src.contains("ChatController.deletePendingContactConnection"))
    assertFalse("pending invites must not use raw apiDeleteChat alerts", src.contains("ChatController.deleteChat(it)"))

    val ui = File("../common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
    assertTrue(ui.contains("KeylinePhantomInvites.hideFromHome(it.chatInfo)"))
  }
}
