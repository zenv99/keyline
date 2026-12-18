package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.chatModel
import chat.simplex.common.platform.VideoCompatPolicy
import chat.simplex.common.platform.VideoSourceInfo
import chat.simplex.common.views.chat.KeylineViewOnce
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 2.2.22: view-once media shows download progress, a tap while it downloads opens it when it arrives, and videos are sent smaller. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class KeylineViewOnce2222Test {
  private val item = "../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/"
  private fun file(status: CIFileStatus, id: Long = 7) = CIFile.getSample(fileId = id, fileStatus = status, filePath = null)

  private class Log {
    var opened = 0; val receive = mutableListOf<Long>(); val wait = mutableListOf<Long>(); var notice = 0
  }

  private fun tap(f: CIFile, already: Boolean = false): Log {
    val log = Log()
    KeylineViewOnce.applyTap(
      file = f, alreadyOpened = already,
      openViewer = { log.opened++ },
      startReceive = { log.receive.add(it) },
      waitForFile = { log.wait.add(it) },
      showWaitNotice = { log.notice++ },
      showError = {}, showProhibited = {},
    )
    return log
  }

  @Test fun tap_while_accepted_or_downloading_waits_for_the_file_and_never_opens_or_starts_the_timer() {
    chatModel.fileToOpen = null
    for ((st, id) in listOf(CIFileStatus.RcvAccepted to 21L, CIFileStatus.RcvTransfer(42, 100) to 22L)) {
      val f = file(st, id)
      assertEquals(KeylineViewOnce.TapAction.WAIT_FOR_FILE, KeylineViewOnce.decideTap(f))
      val log = tap(f)
      assertEquals("viewer must not open before the file is here", 0, log.opened)
      assertEquals(listOf(id), log.wait)
      assertTrue(log.receive.isEmpty())
      assertEquals(0, log.notice)
      // what the views do in waitForFile: register open-when-received (same call as the image/video views)
      chatModel.openWhenReceived(f, false)
      assertEquals(id, chatModel.fileToOpen?.fileId)
      // not loaded yet: nothing opens
      assertFalse(chatModel.receivedFileToOpen(f, false))
    }
    chatModel.fileToOpen = null
  }

  @Test fun tap_on_not_yet_accepted_view_once_starts_the_download_without_opening() {
    val log = tap(file(CIFileStatus.RcvInvitation, 23))
    assertEquals(0, log.opened)
    assertEquals(listOf(23L), log.receive)
  }

  @Test fun views_register_open_when_received_for_accepted_and_transfer_and_mark_opened_only_in_the_viewer() {
    for (name in listOf("CIImageView.kt", "CIVideoView.kt")) {
      val s = File(item + name).readText()
      val pending = s.substringAfter("fun openViewOnceViewer()").substringBefore("val blurred")
      assertTrue(name, pending.contains("waitForFile = { if (file != null) chatModel.openWhenReceived(file, smallView) }"))
      assertTrue(name, pending.contains("OpenWhenReceivedEffect(file, smallView) { openViewOnceViewer() }"))
      assertTrue(name, pending.contains("ViewOnceMediaPlaceholder(smallView, opened = viewOnceOpened, label = viewOnceLabel, file = file)"))
      // markOpened is only reached through onViewOnceOpen, which runs after the fullscreen viewer is shown
      val viewer = s.substringBefore("fun openViewOnceViewer()").substringAfterLast("fun openViewOnceViewer()")
      assertTrue(name, s.contains("if (!viewOnceOpened) onViewOnceOpen?.invoke()"))
    }
    val framed = File(item + "FramedItemView.kt").readText()
    assertTrue(framed.contains("onViewOnceOpen = { if (ci.isPendingViewOnceMedia()) KeylineViewOnce.markOpened(chat, ci) }"))
  }

  @Test fun download_label_formatting() {
    assertEquals("Downloading…", KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvAccepted)))
    assertEquals("Downloading… 42%", KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvTransfer(42, 100))))
    assertEquals("Downloading… 0%", KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvTransfer(0, 100))))
    assertEquals("Downloading… 100%", KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvTransfer(120, 100))))
    assertEquals("Downloading…", KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvTransfer(5, 0))))
    assertEquals(42, KeylineViewOnce.downloadPercent(file(CIFileStatus.RcvTransfer(4200, 10000))))
    assertNull(KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvInvitation)))
    assertNull(KeylineViewOnce.downloadLabel(file(CIFileStatus.RcvComplete)))
    assertNull(KeylineViewOnce.downloadLabel(null))
    assertEquals("Downloading… 42%", KeylineViewOnce.cardLabel(file(CIFileStatus.RcvTransfer(42, 100)), "5 seconds", opened = false))
    assertEquals("5 seconds", KeylineViewOnce.cardLabel(file(CIFileStatus.RcvComplete), "5 seconds", opened = false))
    assertEquals("View once", KeylineViewOnce.cardLabel(file(CIFileStatus.RcvInvitation), "View once", opened = false))
    assertEquals("Opened", KeylineViewOnce.cardLabel(file(CIFileStatus.RcvTransfer(42, 100)), "Opened", opened = true))
  }

  @Test fun placeholder_draws_spinner_and_progress_bar() {
    val s = File(item + "CIImageView.kt").readText()
    val ph = s.substringAfter("fun ViewOnceMediaPlaceholder(")
    assertTrue(ph.contains("CircularProgressIndicator("))
    assertTrue(ph.contains("LinearProgressIndicator(progress = pct / 100f"))
  }

  @Test fun video_compression_config_keeps_a_20s_clip_small() {
    assertEquals(1_600_000, VideoCompatPolicy.VIDEO_BPS)
    assertEquals(96_000, VideoCompatPolicy.AUDIO_BPS)
    assertTrue(VideoCompatPolicy.KEEP_MAX_BPS <= 2_000_000L)
    val mb20 = VideoCompatPolicy.estimateBytes(20_000) / 1_000_000.0
    assertTrue("20 s estimate " + mb20 + " MB", mb20 in 3.0..5.0)
    // old hold-to-record (3 Mbps) and old keep limit (up to 5 Mbps) clips are now re-encoded smaller
    val old = VideoSourceInfo("video/avc", 1280, 720, 30f, 3_000_000, false, 20_000)
    assertTrue(VideoCompatPolicy.needsTranscode(old))
    assertTrue(VideoCompatPolicy.needsTranscode(old.copy(bitrate = 4_900_000)))
    // already small: sent as is
    assertFalse(VideoCompatPolicy.needsTranscode(old.copy(bitrate = 1_600_000)))
    val cam = File("../common/src/androidMain/kotlin/chat/simplex/common/views/chat/KeylineHoldToRecord.android.kt").readText()
    assertTrue(cam.contains(".setTargetVideoEncodingBitRate(1_600_000)"))
    val conv = File("../common/src/androidMain/kotlin/chat/simplex/common/platform/VideoCompat.android.kt").readText()
    assertTrue("audio is kept (AAC)", conv.contains("MimeTypes.AUDIO_AAC"))
    assertTrue("fallback to original on failure", conv.contains("sending original"))
  }
}
