package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylineViewOnce
import chat.simplex.common.views.helpers.MAX_VIDEO_SIZE_AUTO_RCV
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 2.2.22 vc458: videos (regular and view-once) up to 50 MB download as soon as they arrive, and stay locked until tapped. */
class KeylineVideoPreload458Test {
  private val api = File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
  private val hook = api.substringAfter("is CR.NewChatItems").substringBefore("is CR.ChatItemsStatusesUpdated")

  private fun autoReceives(size: Long, acceptImages: Boolean = true) = acceptImages && size <= MAX_VIDEO_SIZE_AUTO_RCV

  @Test fun limit_is_50_mb() {
    assertEquals(50L * 1024 * 1024, MAX_VIDEO_SIZE_AUTO_RCV)
  }

  @Test fun videos_from_4_to_50_mb_qualify_on_receipt() {
    assertTrue(autoReceives(4L * 1024 * 1024))
    assertTrue(autoReceives(25L * 1024 * 1024))
    assertTrue(autoReceives(50L * 1024 * 1024))
    assertFalse(autoReceives(50L * 1024 * 1024 + 1))
    assertFalse("respects the auto-accept setting", autoReceives(4L * 1024 * 1024, acceptImages = false))
  }

  @Test fun receipt_hook_auto_receives_every_video_without_opening_it() {
    assertTrue(hook.contains("mc is MsgContent.MCVideo && file.fileSize <= MAX_VIDEO_SIZE_AUTO_RCV"))
    assertTrue(hook.contains("privacyAcceptImages.get()"))
    assertTrue(hook.contains("receiveFile(rhId, r.user, file.fileId, auto = true)"))
    // No view-once exclusion: view-once videos preload too.
    assertFalse(hook.contains("isViewOnceLocked") || hook.contains("isProtectedTimedMedia") || hook.contains("isPendingViewOnceMedia"))
    // Receiving never marks opened, sends a seen signal, opens the viewer or wipes.
    assertFalse(hook.contains("markOpened"))
    assertFalse(hook.contains("KeylineSeen.onViewOnceOpened"))
    assertFalse(hook.contains("openWhenReceived"))
    assertFalse(hook.contains("onViewerClosed"))
  }

  @Test fun preloaded_view_once_video_opens_only_on_tap() {
    var opened = 0; val receive = mutableListOf<Long>(); val wait = mutableListOf<Long>()
    val loaded = CIFile.getSample(fileId = 9, fileStatus = CIFileStatus.RcvComplete, filePath = "v.mp4")
    // Before the tap nothing calls applyTap; a tap on the downloaded file opens the viewer (which then marks opened).
    KeylineViewOnce.applyTap(
      file = loaded, alreadyOpened = false,
      openViewer = { opened++ }, startReceive = { receive.add(it) }, waitForFile = { wait.add(it) },
      showWaitNotice = {}, showError = {}, showProhibited = {},
    )
    assertEquals(1, opened)
    assertTrue(receive.isEmpty())
    val video = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/CIVideoView.kt").readText()
    assertTrue(video.contains("if (!viewOnceOpened) onViewOnceOpen?.invoke()"))
    val framed = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/FramedItemView.kt").readText()
    assertTrue(framed.contains("onViewOnceOpen = { if (ci.isPendingViewOnceMedia()) KeylineViewOnce.markOpened(chat, ci) }"))
    val vo = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineViewOnce.kt").readText()
    val closed = vo.substringAfter("fun onViewerClosed(").substringBefore("fun onSentItemUpdated(")
    assertTrue("wipe on close stays", closed.contains("deleteItemsForMe") || closed.contains("deleteOnClose"))
  }
}
