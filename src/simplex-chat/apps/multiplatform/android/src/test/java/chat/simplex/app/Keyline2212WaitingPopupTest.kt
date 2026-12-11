package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: tapping an image or video that is still on its way shows no "Waiting for ..." popup. */
class Keyline2212WaitingPopupTest {
  private val item = "../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/"

  @Test fun no_waiting_popup_for_images_and_videos_still_on_their_way() {
    for (name in listOf("CIImageView.kt", "CIVideoView.kt")) {
      val s = File(item + name).readText()
      assertFalse("$name must not show the waiting popup", s.contains("waiting_for_image") || s.contains("waiting_for_video"))
      assertFalse("$name must not show the waiting popup text", s.contains("_will_be_received_when_"))
      // real errors and the accept flow are unchanged
      assertTrue("$name still shows file errors", s.contains("showFileErrorAlert"))
      assertTrue("$name still starts the download on the accept tap", s.contains("receiveFile"))
    }
  }

  @Test fun view_once_tap_still_waits_for_the_file_without_a_popup() {
    for (name in listOf("CIImageView.kt", "CIVideoView.kt")) {
      val s = File(item + name).readText()
      assertTrue(s.contains("showWaitNotice = { },"))
      assertTrue(s.contains("waitForFile = { if (file != null) chatModel.openWhenReceived(file, smallView) }"))
    }
  }
  @Test fun accepted_but_not_started_shows_the_spinner_not_the_waiting_dots() {
    for (name in listOf("CIImageView.kt", "CIVideoView.kt")) {
      val s = File(item + name).readText()
      assertFalse("$name must not show the waiting dots for an accepted file", s.contains("is CIFileStatus.RcvAccepted -> fileIcon(painterResource(MR.images.ic_more_horiz)"))
      assertTrue("$name shows the spinner for an accepted file", s.contains("is CIFileStatus.RcvAccepted -> progressIndicator()"))
      assertTrue("$name still shows progress while transferring", s.contains("is CIFileStatus.RcvTransfer ->"))
    }
  }
}
