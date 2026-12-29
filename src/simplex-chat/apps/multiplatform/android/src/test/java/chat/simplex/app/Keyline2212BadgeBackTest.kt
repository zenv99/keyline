package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: message notifications use a channel created with the launcher dot on; Back from a Settings screen keeps the Settings tab. */
class Keyline2212BadgeBackTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val ntf get() = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")

  @Test fun message_channel_is_new_with_the_dot_on_and_the_old_one_is_removed() {
    val s = ntf
    assertTrue(s.contains("const val MessageChannel: String = \"chat.simplex.app.MESSAGE_NOTIFICATION_V2\""))
    assertTrue(s.contains("private const val OldMessageChannel: String = \"chat.simplex.app.MESSAGE_NOTIFICATION\""))
    assertTrue(s.contains("NotificationManager.IMPORTANCE_HIGH).also { it.setShowBadge(true) }"))
    assertTrue(s.contains("manager.createNotificationChannel(messageNotificationChannel())"))
    assertTrue(s.contains("manager.deleteNotificationChannel(OldMessageChannel)"))
  }

  @Test fun hidden_preview_and_normal_messages_share_one_channel_and_summary_has_a_count() {
    val s = ntf
    // every message builder, the public version and the cancel filters use the same (new) channel constant
    assertEquals(0, Regex("Builder\\(context, \"chat\\.simplex").findAll(s).count())
    assertTrue(s.contains("pcPublicVersion(msgChannel,"))
    assertEquals(1, Regex("fun messageSummary\\(count: Int, target:").findAll(s).count())   // 2.2.38: the summary also takes its tap target
    // the summary and (2.2.14) each message notification carry the count
    assertEquals(2, Regex("\\.setNumber\\(count\\)").findAll(s).count())
    // 2.2.15: built-in JMP texts (displayJmpText) update the same summary: message, showMessage, JMP text
    // 2.2.38: all three go through postSummary, which counts what is on screen and sets the stack's tap target
    // Bridge texts (WhatsApp, Signal, iMessage and the later bridges) update the same summary.
    assertEquals(4, Regex("postSummary\\(pc\\.android\\.phonelinkentry\\.PhoneLineTaps\\.Live\\(").findAll(s).count())
    assertTrue(s.contains("keylinePost(\"bridge text\")"))
    assertEquals(1, Regex("manager\\.notify\\(0, messageSummary\\(live\\.size\\.coerceAtLeast\\(1\\), ").findAll(s).count())
    // the channel is restored if it is missing when a message arrives
    assertTrue(s.contains("ensureMessageChannel()"))
    // the foreground-service channel is the only one with the dot off
    assertTrue(src("android/src/main/java/chat/simplex/app/SimplexService.kt").contains("KeylineServiceChannels.background(this)"))
    assertTrue(src("android/src/main/java/chat/simplex/app/KeylineServiceChannels.kt").contains("setShowBadge(false)"))
  }

  @Test fun profile_sheet_tab_is_held_by_the_caller_so_back_returns_to_settings() {
    val ui = src("common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt")
    assertTrue(ui.contains("val sheetTab = mutableStateOf(t)"))
    assertTrue(ui.contains("tabState = sheetTab"))
    val tabs = File(mp, "../../../../pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
    assertTrue(tabs.contains("var tab by (tabState ?: ownTab)"))
  }
}
