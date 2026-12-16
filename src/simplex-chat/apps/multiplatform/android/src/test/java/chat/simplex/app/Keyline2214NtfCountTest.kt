package chat.simplex.app

import chat.simplex.common.views.chat.KeylineNtfCount
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** KeyLine 2.2.14: every message alerts, and the notification counts them. */
class Keyline2214NtfCountTest {
  private fun src(p: String) = File(p).readText()

  @Test fun first_message_is_new_message_then_it_counts_up() {
    val c = KeylineNtfCount()
    assertEquals(1, c.next(1, "@7", false, 1_000)); assertEquals("New message", KeylineNtfCount.text(1))
    assertEquals(2, c.next(1, "@7", true, 40_000)); assertEquals("2 new messages", KeylineNtfCount.text(2))
    assertEquals(3, c.next(1, "@7", true, 90_000)); assertEquals("3 new messages", KeylineNtfCount.text(3))
  }

  @Test fun chats_and_profiles_count_separately() {
    val c = KeylineNtfCount()
    c.next(1, "@7", false, 0); c.next(1, "@7", true, 10_000)
    assertEquals(1, c.next(1, "@8", false, 10_000))
    assertEquals(1, c.next(2, "@7", false, 10_000))
  }

  @Test fun reading_clearing_or_leaving_a_chat_resets_it() {
    val c = KeylineNtfCount()
    c.next(1, "@7", false, 0); c.next(1, "@7", true, 10_000)
    c.reset("@7")
    assertEquals(0, c.current(1, "@7"))
    assertEquals(1, c.next(1, "@7", true, 20_000)) // nothing kept, so a stale "shown" cannot resume the old count
  }

  @Test fun switching_profile_and_cancel_all_reset() {
    val c = KeylineNtfCount()
    c.next(1, "@7", false, 0); c.next(2, "@7", false, 0)
    c.resetUser(1); assertEquals(0, c.current(1, "@7")); assertEquals(1, c.current(2, "@7"))
    c.resetAll(); assertEquals(0, c.current(2, "@7"))
  }

  @Test fun swiped_away_notification_starts_again_at_one() {
    val c = KeylineNtfCount()
    c.next(1, "@7", false, 0); c.next(1, "@7", true, 10_000)
    assertEquals(1, c.next(1, "@7", false, 60_000)) // not active, not recent
  }

  @Test fun two_messages_a_few_ms_apart_still_count_when_the_system_list_lags() {
    val c = KeylineNtfCount()
    assertEquals(1, c.next(1, "@7", false, 1_000))
    assertEquals(2, c.next(1, "@7", false, 1_004)) // previous notify not in the active list yet
  }

  @Test fun parallel_posts_never_lose_a_count() {
    val c = KeylineNtfCount()
    val pool = Executors.newFixedThreadPool(8); val go = CountDownLatch(1); val n = 400
    val done = CountDownLatch(n)
    repeat(n) { pool.execute { go.await(); c.next(1, "@7", true, 5_000); done.countDown() } }
    c.next(1, "@7", false, 4_999)
    go.countDown(); done.await(); pool.shutdown()
    assertEquals(n + 1, c.current(1, "@7"))
  }

  @Test fun keyline_never_silences_a_follow_up_message_and_wires_the_counter() {
    val n = src("src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    assertTrue(n.contains(".setSilent(if (actions.isEmpty() && !chat.simplex.common.PcBranding.KEYLINE) recentNotification else false)"))
    assertTrue(n.contains("ntfCount.next(user.userId, chatId, shown, now)"))
    assertTrue(n.contains(".setNumber(count)"))
    assertTrue(n.substringAfter("fun cancelNotificationsForChat").substringBefore("fun cancelNotificationsForUser").contains("ntfCount.reset(chatId)"))
    assertTrue(n.substringAfter("fun cancelNotificationsForUser").substringBefore("fun cancelNotificationsForReadChats").contains("ntfCount.resetUser(userId)"))
    assertTrue(n.substringAfter("fun cancelNotificationsForReadChats").substringBefore("fun displayNotification").contains("ntfCount.reset(id)"))
    assertTrue(n.substringAfter("fun cancelAllNotifications").contains("ntfCount.resetAll()"))
    // lock-screen text counts too
    assertTrue(n.contains("pcPublicVersion(MessageChannel, if (chat.simplex.common.PcBranding.KEYLINE) newText"))
  }
}
