package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.38: badges and notifications for phone lines. Source wiring checks (the pure logic is tested in pc-android's
 * Keyline238SharedLineTest): per-line notification ids, receiving line named, tap opens the right line, clear on read,
 * the app lock gates opening, and the call screen binds to the ringing line.
 */
class Keyline238NotificationWiringTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private fun pc(path: String) = File(mp, "../../../../pc-android/$path").readText()
  private val ntf get() = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")

  @Test fun a_text_notification_is_per_line_and_thread_and_names_the_receiving_line() {
    val s = ntf
    assertTrue(s.contains("fun displayJmpText(note: pc.android.phonelinkentry.PhoneLineNote)"))
    assertTrue(s.contains("PhoneLineNoteIds.textId(note.lineId, note.thread)"))
    assertTrue(s.contains("PhoneLineNoteIds.lineSubtext(note, hidden)"))
    assertFalse("the old id from the thread alone is gone", s.contains("(\"jmp:\" + thread).hashCode()"))
  }

  @Test fun hidden_preview_and_lock_screen_rules_still_apply() {
    val s = ntf
    assertTrue(s.contains("PhoneLineNoteIds.title(note, hidden)")); assertTrue(s.contains("PhoneLineNoteIds.body(note, hidden, previewMode == NotificationPreviewMode.MESSAGE.name)"))
    assertTrue(s.contains(".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)"))
    assertTrue(s.contains("setPublicVersion(pcPublicVersion(msgChannel,"))
    assertTrue(s.contains("keylinePost(\"jmp text\", msgChannel)"))
  }

  @Test fun tapping_opens_the_thread_or_calls_tab_on_that_line_not_just_the_chat_list() {
    val s = ntf
    assertTrue(s.contains(".setContentIntent(phoneLinePendingIntent(target, pc.android.phonelinkentry.PhoneLineNoteIds.tapCode(note.lineId, note.thread, note.missedCall)))"))
    assertTrue("the intent is built by PhoneLineTaps (ids only), the same code the behaviour tests fire", s.contains("PhoneLineTaps.pendingIntent(context, MainActivity::class.java, target, requestCode)"))
    val taps = pc("src/main/kotlin/pc/android/phonelinkentry/PhoneLineNote.kt")
    assertTrue(taps.contains(".putExtra(LINE, t.lineId)") && taps.contains(".putExtra(THREAD, t.thread.orEmpty())") && taps.contains(".putExtra(CALLS, t.calls)"))
    val jmp = s.substringAfter("fun displayJmpText(").substringBefore("fun cancelJmpText")
    assertFalse("no longer the chat-list shortcut", jmp.contains("chatPendingIntent(ShowChatsAction"))
  }

  @Test fun the_tap_opens_only_after_the_app_lock_is_unlocked() {
    val m = src("android/src/main/java/chat/simplex/app/MainActivity.kt").substringAfter("NtfManager.OpenPhoneLineAction ->").substringBefore("NtfManager.AcceptCallAction")
    assertTrue(m.contains("AppLock.userAuthorized.value == true"))
    assertTrue(m.contains("snapshotFlow { AppLock.userAuthorized.value }"))
    assertTrue(m.contains("PhoneLinkEntry.openFromNotification(line, thread, calls)"))
    assertFalse("ids only in the intent, no text", m.contains("getStringExtra(\"body\")"))
  }

  @Test fun reading_a_thread_clears_its_notification() {
    assertTrue(ntf.contains("fun cancelJmpText(lineId: String, thread: String)"))
    assertTrue(ntf.contains("runCatching { manager.cancel(id) }") && ntf.contains("pruneSummary(setOf(id))"))
    val svc = src("android/src/main/java/chat/simplex/app/SimplexService.kt")
    assertTrue(svc.contains("read = { lineId, thread -> NtfManager.cancelJmpText(lineId, thread) }"))
    assertTrue(svc.contains("notify = { note -> NtfManager.displayJmpText(note) }"))
  }

  @Test fun a_ring_names_its_line_on_every_action() {
    val s = ntf
    assertTrue(s.contains("fun notifyJmpCall(number: String?, lineId: String)"))
    assertTrue(s.contains(".putExtra(\"lineId\", lineId)"))
    assertTrue(src("android/src/main/java/chat/simplex/app/SimplexService.kt").contains("ring = { number, lineId -> NtfManager.notifyJmpCall(number, lineId) }"))
  }

  @Test fun the_call_screen_binds_to_the_ringing_line_and_never_to_the_saved_line_alone() {
    val a = pc("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    assertFalse("no more saved-line-only call manager", a.contains("JmpRuntime.get(this)"))
    assertTrue(a.contains("JmpRuntime.clientFor(this, lineIdNow()).calls"))
    assertTrue(a.contains("PhoneLinkCallLine.resolve(i?.getStringExtra(EXTRA_LINE_ID), ring, JmpRuntime.activeLineId(this), known)"))
    assertTrue(a.contains("const val EXTRA_LINE_ID = \"lineId\""))
    val rt = pc("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
    assertFalse("a ring no longer changes the saved selected line", Regex("activeId = lineId").containsMatchIn(rt.substringAfter("ringingLineId = lineId").take(200)))
  }

  @Test fun the_home_badge_and_the_tab_badges_use_the_same_counts_for_all_lines() {
    val e = pc("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
    assertTrue(e.contains("fun phoneBadge(): Int = lineCounts().values.sumOf { it.total }"))
    assertTrue(e.contains("badgeCalls = counts.values.sumOf { it.missed }, badgeTexts = counts.values.sumOf { it.texts }"))
    assertTrue(pc("src/main/kotlin/pc/android/home/KeylineHome.kt").contains("PhoneLinkEntry.phoneBadge()"))
    val rt = pc("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
    assertTrue(rt.contains("fun lineCounts(ctx: Context): kotlinx.coroutines.flow.Flow<Map<String, LineCounts>>"))
  }

  @Test fun the_old_texts_and_calls_notification_strings_are_kept() {
    val s = ntf
    assertTrue(s.contains("PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground, keyguardLocked, screenOff)"))
    assertTrue(s.contains("keylinePost(\"jmp call\", callChannel)"))
  }
}
