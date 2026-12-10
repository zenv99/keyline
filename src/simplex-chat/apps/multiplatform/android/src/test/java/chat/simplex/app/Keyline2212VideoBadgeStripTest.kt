package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.12: a video call shows only icons and one chip, in its own top strip, and the video starts below that strip.
 * Audio calls keep the old badge, Trusted chip, E2E line and Tor note.
 */
class Keyline2212VideoBadgeStripTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(p: String) = File(mp, p).readText()
  private val view = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
  private val badge = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt")

  @Test fun audio_call_block_is_unchanged() {
    val audio = view.substringAfter("if (!videoCall) {").substringBefore("Box(Modifier.weight(1f).fillMaxWidth()")
    listOf("KeylineCallIpBadge(call)", "KeylineCallTrustedChip(call)", "End-to-end encrypted", "KeylineTorLateNote(muted").forEach { assertTrue(it, audio.contains(it)) }
  }

  @Test fun video_call_has_no_text_blocks_only_the_icon_row_in_the_top_strip() {
    val strip = view.substringAfter("// 2.2.12: on a video call this is its own strip").substringBefore("// Video calls: no text over the picture.")
    assertTrue(strip.contains("if (call.hasVideo) Box(Modifier.align(Alignment.Center)) { KeylineCallVideoBadgeRow(call) }"))
    assertTrue("strip is solid and sits under the status bar", strip.indexOf("Modifier.background(callBg)") in 0 until strip.indexOf(".statusBarsPadding()"))
    assertTrue(strip.contains(".height(KEYLINE_TOP_STRIP_HEIGHT)"))
    // nothing of the badge row is outside the strip or the audio block
    assertEquals(1, Regex("KeylineCallVideoBadgeRow\\(").findAll(view).count())
    val audio = view.substringAfter("if (!videoCall) {").substringBefore("Box(Modifier.weight(1f).fillMaxWidth()")
    assertFalse(audio.contains("KeylineCallVideoBadgeRow"))
  }

  @Test fun badge_row_is_icons_plus_the_trusted_chip_no_sentences() {
    val row = badge.substringAfter("fun KeylineCallVideoBadgeRow(call: Call) {").substringBefore("@Composable\nfun KeylineCallFlashAndSheet(")
    assertFalse("no Text in the row", row.contains("Text("))
    listOf("kl-video-e2e", "kl-video-ip", "KeylineCallTrustedChip(call)", "MR.images.ic_warning_filled").forEach { assertTrue(it, row.contains(it)) }
    assertTrue(row.contains("\"IP visible\"") && row.contains("\"End-to-end encrypted\""))
    assertTrue(badge.substringAfter("private fun KeylineBadgeIcon(").substringBefore("/**").contains("Icon(painterResource(icon), description"))
  }

  @Test fun video_starts_below_the_strip_only_while_the_overlay_shows() {
    assertTrue(view.contains("val videoTop = keylineVideoTop(call?.hasVideo == true && showOverlay)"))
    assertTrue(view.contains("Box(Modifier.fillMaxSize().padding(top = videoTop)) {\n    WebRTCView("))
    assertTrue(view.contains("WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + KEYLINE_TOP_STRIP_HEIGHT"))
    // the overlay itself is not pushed down: it is a sibling of the padded video box
    val after = view.substringAfter("Box(Modifier.fillMaxSize().padding(top = videoTop)) {")
    assertTrue(after.indexOf("ActiveCallOverlay(call, chatModel, callState.callAudioDeviceManager)") > after.indexOf("    }\n    }\n    if (call != null && showOverlay"))
  }

  @Test fun ip_state_and_flash_logic_is_shared_between_badge_and_row() {
    assertEquals(2, Regex("keylineCallIpKind\\(call\\)").findAll(badge).count())
    assertEquals(1, Regex("KeylineCallFlash.show\\(HIDE_IP_FLASH\\)").findAll(badge).count())
  }
}
