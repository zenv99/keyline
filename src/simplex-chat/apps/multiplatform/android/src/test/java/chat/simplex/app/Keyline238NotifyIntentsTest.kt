package chat.simplex.app

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import chat.simplex.app.model.NtfManager
import chat.simplex.common.AppLock
import chat.simplex.common.model.UserLike
import chat.simplex.common.platform.NotificationAction
import chat.simplex.common.platform.ntfManager
import chat.simplex.common.views.call.RcvCallInvitation
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.phonelinkentry.PhoneLineTaps
import pc.android.phonelinkentry.PhoneLinkEntry

/**
 * KeyLine 2.2.38: what a tap does. The intents here are the ones the notifications really carry (built by the same
 * PhoneLineTaps code the notification manager uses) and they go through the real processNotificationIntent, the same function
 * MainActivity runs on a cold start and when the activity is made again from a tap. Covered: a text, a missed call, and the
 * stack summary; on a cold start, with the app already open, and with the app locked.
 * Only the "show the chat list" step is a stand-in (it needs the chat core); it is counted so a stack that should open My Number
 * can be told apart from one that opens the chat list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline238NotifyIntentsTest {
  private class FakeNtf : chat.simplex.common.platform.NtfManager() {
    val chatListShown = mutableListOf<Long?>()
    override fun showChatsAction(userId: Long?) { chatListShown += userId }
    override fun notifyCallInvitation(invitation: RcvCallInvitation) = false
    override fun hasNotificationsForChat(chatId: String) = false
    override fun cancelNotificationsForChat(chatId: String) {}
    override fun cancelNotificationsForUser(userId: Long) {}
    override fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String?, actions: List<Pair<NotificationAction, () -> Unit>>) {}
    override fun cancelCallNotification() {}
    override fun cancelAllNotifications() {}
    override fun showMessage(title: String, text: String) {}
    override fun androidCreateNtfChannelsMaybeShowAlert() {}
  }

  private val ctx: Context get() = ApplicationProvider.getApplicationContext()
  private lateinit var ntf: FakeNtf
  private val lineA = "line-a"; private val lineB = "line-b"
  private val threadOne = "+15555550142"; private val threadTwo = "+15555550177"

  @Before fun setUp() {
    chat.simplex.common.platform.androidAppContext = ctx
    ntf = FakeNtf(); ntfManager = ntf
    AppLock.userAuthorized.value = true
    PhoneLinkEntry.pendingOpen.value = null; PhoneLinkEntry.openRequest.value = false
  }
  @After fun tearDown() { AppLock.userAuthorized.value = null; PhoneLinkEntry.pendingOpen.value = null; PhoneLinkEntry.openRequest.value = false }

  /** The intent MainActivity gets when the user taps [t]'s PendingIntent (the last intent of the task stack). */
  private fun tap(t: PhoneLineTaps.Target, code: Int = 1): Intent {
    val pi = PhoneLineTaps.pendingIntent(ctx, MainActivity::class.java, t, code)
    val saved = shadowOf(pi).savedIntents
    return saved.last { it.action == PhoneLineTaps.ACTION }
  }
  private fun fire(i: Intent) = processNotificationIntent(i) { null }
  private fun idle() { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idle() }
  private fun opened() = PhoneLinkEntry.pendingOpen.value
  private fun assertOpens(line: String, thread: String?, calls: Boolean) {
    val o = opened() ?: fail("nothing is waiting to open").let { return }
    assertEquals(line, o.lineId); assertEquals(thread, o.thread); assertEquals(calls, o.calls); assertTrue(PhoneLinkEntry.openRequest.value)
  }
  private fun live(id: Int, at: Long, t: PhoneLineTaps.Target?) = PhoneLineTaps.Live(id, at, t)

  // ---- a text, a missed call ----

  @Test fun a_text_tap_on_a_cold_start_opens_that_thread_on_that_line() {
    assertNull(opened()); assertFalse(PhoneLinkEntry.openRequest.value)   // nothing pending: the process has just started
    fire(tap(PhoneLineTaps.Target(lineB, threadOne, false)))
    assertEquals("home is shown first", 1, ntf.chatListShown.size)
    assertOpens(lineB, threadOne, false)
  }

  @Test fun a_missed_call_tap_opens_the_calls_tab_on_that_line() {
    fire(tap(PhoneLineTaps.Target(lineA, null, true)))
    assertOpens(lineA, null, true)
  }

  @Test fun the_intent_carries_ids_only_never_a_message() {
    val i = tap(PhoneLineTaps.Target(lineA, threadOne, false))
    assertEquals(setOf(PhoneLineTaps.LINE, PhoneLineTaps.THREAD, PhoneLineTaps.CALLS), i.extras!!.keySet())
    assertEquals(PhoneLineTaps.Target(lineA, threadOne, false), PhoneLineTaps.targetOf(i))
  }

  // ---- the stack summary ----

  @Test fun a_stack_of_one_text_thread_opens_that_thread() {
    val one = PhoneLineTaps.Target(lineA, threadOne, false)
    val t = PhoneLineTaps.summaryTarget(listOf(live(11, 100, one), live(0, 200, null)))!!
    fire(tap(t, PhoneLineTaps.summaryCode(t)))
    assertEquals("not the chat list", 1, ntf.chatListShown.size); assertOpens(lineA, threadOne, false)
  }

  @Test fun a_stack_of_one_missed_call_opens_the_calls_tab() {
    val t = PhoneLineTaps.summaryTarget(listOf(live(12, 100, PhoneLineTaps.Target(lineA, null, true))))!!
    fire(tap(t, PhoneLineTaps.summaryCode(t))); assertOpens(lineA, null, true)
  }

  @Test fun a_stack_of_several_phone_notes_opens_texts_on_the_newest_line() {
    val t = PhoneLineTaps.summaryTarget(listOf(
      live(21, 100, PhoneLineTaps.Target(lineA, threadOne, false)),
      live(22, 300, PhoneLineTaps.Target(lineB, threadTwo, false)),
      live(23, 200, PhoneLineTaps.Target(lineA, null, true))))!!
    assertEquals(PhoneLineTaps.Target(lineB, null, false), t)
    fire(tap(t, PhoneLineTaps.summaryCode(t))); assertOpens(lineB, null, false)
  }

  @Test fun two_threads_on_one_line_open_texts_on_that_line() {
    val t = PhoneLineTaps.summaryTarget(listOf(live(1, 1, PhoneLineTaps.Target(lineA, threadOne, false)), live(2, 2, PhoneLineTaps.Target(lineA, threadTwo, false))))!!
    assertEquals(PhoneLineTaps.Target(lineA, null, false), t)
  }

  @Test fun a_mixed_or_keyline_only_stack_keeps_the_chat_list() {
    val phone = live(31, 100, PhoneLineTaps.Target(lineA, threadOne, false))
    assertNull(PhoneLineTaps.summaryTarget(listOf(phone, live(32, 200, null))))   // phone + KeyLine chat
    assertNull(PhoneLineTaps.summaryTarget(listOf(live(33, 100, null), live(34, 200, null))))
    assertNull(PhoneLineTaps.summaryTarget(emptyList())); assertNull(PhoneLineTaps.summaryTarget(listOf(live(0, 1, null))))
    // and the chat-list tap opens the list and no phone line
    fire(Intent(NtfManager.ShowChatsAction))
    assertEquals(1, ntf.chatListShown.size); assertNull(opened()); assertFalse(PhoneLinkEntry.openRequest.value)
  }

  @Test fun when_a_note_is_read_the_summary_follows_what_is_left() {
    val a = live(41, 100, PhoneLineTaps.Target(lineA, threadOne, false)); val chat = live(42, 200, null); val b = live(43, 300, PhoneLineTaps.Target(lineB, threadTwo, false))
    assertNull(PhoneLineTaps.summaryTarget(listOf(a, chat, b)))
    // the KeyLine chat is read: only phone notes left, so the stack now opens My Number
    assertEquals(PhoneLineTaps.Target(lineB, null, false), PhoneLineTaps.summaryTarget(listOf(a, b)))
    // one more is read: the thread that is left
    assertEquals(PhoneLineTaps.Target(lineB, threadTwo, false), PhoneLineTaps.summaryTarget(listOf(b)))
  }

  @Test fun notification_extras_round_trip_so_the_summary_can_tell_phone_notes_from_chats() {
    val t = PhoneLineTaps.Target(lineA, threadOne, true)
    val n = androidx.core.app.NotificationCompat.Builder(ctx, "c").addExtras(PhoneLineTaps.extras(t)).build()
    assertEquals(t, PhoneLineTaps.fromExtras(n.extras))
    assertNull(PhoneLineTaps.fromExtras(androidx.core.app.NotificationCompat.Builder(ctx, "c").build().extras))
  }

  // ---- app already open ----

  @Test fun with_the_app_already_open_each_tap_opens_its_own_target() {
    fire(tap(PhoneLineTaps.Target(lineA, threadOne, false))); assertOpens(lineA, threadOne, false)
    // home and Phone Link took the request (they reset both flags)
    PhoneLinkEntry.pendingOpen.value = null; PhoneLinkEntry.openRequest.value = false
    fire(tap(PhoneLineTaps.Target(lineB, null, true))); assertOpens(lineB, null, true)
    assertEquals(2, ntf.chatListShown.size)
  }

  @Test fun a_second_tap_before_the_first_was_taken_replaces_it() {
    fire(tap(PhoneLineTaps.Target(lineA, threadOne, false)))
    fire(tap(PhoneLineTaps.Target(lineB, threadTwo, false)))
    assertOpens(lineB, threadTwo, false)
  }

  // ---- app locked ----

  @Test fun while_the_app_is_locked_home_is_shown_and_nothing_opens_until_it_is_unlocked() {
    AppLock.userAuthorized.value = false
    fire(tap(PhoneLineTaps.Target(lineA, threadOne, false)))
    assertEquals(1, ntf.chatListShown.size); idle()
    assertNull("a locked app opens nothing", opened()); assertFalse(PhoneLinkEntry.openRequest.value)
    AppLock.userAuthorized.value = true; idle()
    assertOpens(lineA, threadOne, false)
  }

  @Test fun a_cold_start_that_is_not_yet_unlocked_opens_after_the_unlock() {
    AppLock.userAuthorized.value = null
    fire(tap(PhoneLineTaps.Target(lineA, null, true))); idle()
    assertNull(opened())
    AppLock.userAuthorized.value = true; idle()
    assertOpens(lineA, null, true)
  }

  @Test fun a_locked_summary_tap_also_waits_and_still_lands_on_my_number() {
    AppLock.userAuthorized.value = false
    val t = PhoneLineTaps.summaryTarget(listOf(live(1, 1, PhoneLineTaps.Target(lineA, threadOne, false)), live(2, 2, PhoneLineTaps.Target(lineB, threadTwo, false))))!!
    fire(tap(t, PhoneLineTaps.summaryCode(t))); idle(); assertNull(opened())
    AppLock.userAuthorized.value = true; idle(); assertOpens(lineB, null, false)
  }

  // ---- the manager really uses these rules ----

  @Test fun the_notification_manager_builds_the_summary_and_the_prune_from_the_same_rules() {
    val mp = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "settings.gradle.kts").exists() && java.io.File(it, "common").isDirectory }
    val s = java.io.File(mp, "android/src/main/java/chat/simplex/app/model/NtfManager.android.kt").readText()
    val summary = s.substringAfter("private fun messageSummary(").substringBefore("  /**\n   * 2.2.12")
    assertTrue(summary.contains("phoneLinePendingIntent(target, pc.android.phonelinkentry.PhoneLineTaps.summaryCode(target))"))
    assertTrue("a stack that is not phone-line only keeps the chat list", summary.contains("chatPendingIntent(ShowChatsAction, null)"))
    val prune = s.substringAfter("private fun pruneSummary(").substringBefore("cancelNotificationsForChat")
    assertTrue("the refreshed summary keeps its target", prune.contains("messageSummary(left, pc.android.phonelinkentry.PhoneLineTaps.summaryTarget(liveMessages(cancelling)))"))
    assertTrue("every post refreshes the summary from what is on screen", s.split("postSummary(").size - 1 >= 4)
    assertFalse("no post uses the old count-only summary", s.contains("notify(0, messageSummary(activeMessageCount()"))
    assertTrue("reading a phone thread prunes the stack", s.substringAfter("fun cancelJmpText(").substringBefore("/** 2.2.38: tap target").contains("pruneSummary(setOf(id))"))
    assertTrue("a phone note carries its target for the summary", s.contains(".addExtras(pc.android.phonelinkentry.PhoneLineTaps.extras(target))"))
  }
}
