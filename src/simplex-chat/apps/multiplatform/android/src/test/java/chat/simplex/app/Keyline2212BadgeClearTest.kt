package chat.simplex.app

import chat.simplex.common.views.chat.KeylineNtfSummary
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: the launcher dot clears when messages are read. */
class Keyline2212BadgeClearTest {
  private fun src(p: String) = File(p).readText()

  @Test fun summary_goes_when_only_the_cancelled_chat_was_left() {
    // active: the summary (0) and one chat still listed while the system applies the cancel
    assertEquals(0, KeylineNtfSummary.messagesLeft(listOf(0, 111), setOf(111)))
  }

  @Test fun count_keeps_other_chats_and_ignores_the_summary() {
    assertEquals(2, KeylineNtfSummary.messagesLeft(listOf(0, 111, 222, 333), setOf(111)))
    assertEquals(0, KeylineNtfSummary.messagesLeft(listOf(0), emptySet()))
    assertEquals(0, KeylineNtfSummary.messagesLeft(emptyList(), setOf(5)))
  }

  @Test fun reading_a_chat_or_a_profile_prunes_the_summary_by_id_not_by_list_size() {
    val n = src("src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    val chat = n.substringAfter("fun cancelNotificationsForChat").substringBefore("fun cancelNotificationsForUser")
    assertTrue(chat.contains("pruneSummary(setOf(chatId.hashCode()))"))
    assertFalse("old size check kept the dot", n.contains("msgNtfs.size <= 1"))
    assertTrue(n.substringAfter("fun cancelNotificationsForUser").substringBefore("fun cancelNotificationsForReadChats").contains("pruneSummary(cancelled)"))
    assertTrue(n.contains("fun cancelNotificationsForReadChats"))
  }

  @Test fun opening_the_app_clears_notifications_of_chats_with_nothing_unread() {
    val app = src("src/main/java/chat/simplex/app/SimplexApp.kt")
    assertTrue(app.contains("ntfManager.cancelNotificationsForReadChats("))
    assertTrue(app.contains("override fun cancelNotificationsForReadChats"))
  }

  @Test fun service_channel_has_no_badge_and_message_channel_has_it() {
    val svc = src("src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue(svc.contains("KeylineServiceChannels.background(this)"))
    assertTrue(src("src/main/java/chat/simplex/app/KeylineServiceChannels.kt").contains("setShowBadge(false)"))
    val n = src("src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    assertTrue(n.contains("it.setShowBadge(true)"))
  }
}
