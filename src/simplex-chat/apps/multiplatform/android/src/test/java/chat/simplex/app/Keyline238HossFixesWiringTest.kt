package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.38 review fixes: the entry-on code (compiled only in this module) is wired the way the pc-android tests assume.
 * Source checks only; the logic is tested in pc-android's Keyline238HossFixesTest.
 */
class Keyline238HossFixesWiringTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun pc(path: String) = File(mp, "../../../../pc-android/$path").readText()
  private val entry get() = pc("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")

  @Test fun a_working_line_opens_the_tabs_and_a_pending_order_is_kept_on_setup() {
    val e = entry
    assertTrue(e.contains("PhoneLinkLanding.startScreen(valid, runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false), PhoneLinkLanding.hasPendingOrder(gn))"))
    assertTrue(e.contains("pc.android.phonelink.PendingOrderUi(gn.pretty, gn.step == GetNumberStep.DONE) { screen = 10 }"))
    assertTrue(e.contains("onAddNumber = { openAddNumber { if (!PhoneLinkLanding.hasPendingOrder(gn)) clearGn(); screen = 10 } }"))
  }

  @Test fun calls_viewed_marks_only_the_shown_line() {
    val e = entry
    assertFalse(e.contains("markAllCallsViewed")); assertTrue(e.contains("JmpRuntime.markCallsViewed(ctx, id)"))
  }

  @Test fun the_call_screen_falls_back_to_a_line_with_a_live_call_once_the_ring_marker_is_cleared() {
    val a = pc("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    assertTrue(a.contains("JmpRuntime.ringingLineId ?: known.firstOrNull { JmpRuntime.clientFor(this, it).calls.call.value?.live == true }"))
  }
}
