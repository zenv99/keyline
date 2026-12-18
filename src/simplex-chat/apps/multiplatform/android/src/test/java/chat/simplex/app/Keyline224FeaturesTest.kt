package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.KeylineStarred
import chat.simplex.common.views.chat.KeylineViewOnce
import chat.simplex.common.views.chat.KeylineBlocked
import chat.simplex.common.views.chat.KeylineBlockCopy
import chat.simplex.common.views.chat.isProtectedMediaTtl
import chat.simplex.common.views.chat.isViewOnceLocked
import chat.simplex.common.views.chat.isViewOnceOpenedState
import chat.simplex.common.views.chat.isFiveSecondViewOnce
import chat.simplex.common.views.chat.KeylineRingtoneChoice
import chat.simplex.common.views.chat.KeylineRingtones
import chat.simplex.common.views.chat.KeylineNotes
import chat.simplex.common.views.chat.MediaSendOption
import chat.simplex.common.views.chat.KeylineHoldPermission
import chat.simplex.common.views.chat.KeylineHoldPhase
import chat.simplex.common.views.chat.KeylineHoldRelease
import chat.simplex.common.views.chat.KeylineHoldToRecord
import chat.simplex.common.views.chat.decodeKeylinePreviewBitmap
import chat.simplex.common.views.chat.loadKeylineMediaThumb
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.views.chat.isPendingViewOnceMedia
import chat.simplex.common.views.chat.isViewOnceUntilClose
import chat.simplex.common.views.keyline.KeylineCallLog
import kotlinx.datetime.Clock
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.CallDir
import pc.android.home.CallRowUi
import pc.security.BadgeState
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline224FeaturesTest {
  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    KeylineCallLog.clearForTest()
    val tmp = File.createTempFile("kl-starred-", ".v1")
    tmp.writeText("")
    KeylineStarred.resetForTest(tmp)
  }

  @Test fun callLog_recordRecent_survivesAndDedupes() {
    val a = CallRowUi("u1", 11, "Ava", "Today 09:05", CallDir.OUT, false, BadgeState.SECURE, null)
    val b = CallRowUi("u2", 22, "Sam", "Today 10:00", CallDir.IN, true, BadgeState.CHECKING, null)
    KeylineCallLog.recordRecent(a)
    KeylineCallLog.recordRecent(b)
    val first = KeylineCallLog.recentCalls()
    assertEquals(listOf("u2", "u1"), first.map { it.id })
    assertEquals("Sam", first[0].name)
    assertTrue(first[0].video)
    KeylineCallLog.recordRecent(a.copy(time = "Today 11:00"))
    val next = KeylineCallLog.recentCalls()
    assertEquals(listOf("u1", "u2"), next.map { it.id })
    assertEquals("Today 11:00", next[0].time)
  }

  @Test fun starred_toggle_count_and_preview_are_local_only() {
    assertEquals(0, KeylineStarred.count("@ava"))
    assertFalse(KeylineStarred.isStarred("@ava", 7))
    assertTrue(KeylineStarred.toggle("@ava", 7, "Meet at six"))
    assertTrue(KeylineStarred.isStarred("@ava", 7))
    assertEquals(1, KeylineStarred.count("@ava"))
    assertEquals("Meet at six", KeylineStarred.entries("@ava").single().preview)
    assertEquals(0, KeylineStarred.count("@sam"))
    assertFalse(KeylineStarred.toggle("@ava", 7, "Meet at six"))
    assertEquals(0, KeylineStarred.count("@ava"))
  }

  private fun item(id: Long, pendingViewOnce: Boolean, text: Boolean = false): ChatItem {
    val status: CIStatus = if (pendingViewOnce) CIStatus.RcvNew() else CIStatus.RcvRead()
    val timed = if (pendingViewOnce || !text) CITimed(5, if (pendingViewOnce) null else Clock.System.now()) else null
    val mc: MsgContent = if (text) MsgContent.MCText("hi") else MsgContent.MCImage("", "img")
    return ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(id, Clock.System.now(), if (text) "hi" else "", status, itemTimed = timed),
      content = CIContent.RcvMsgContent(msgContent = mc),
      reactions = listOf()
    )
  }

  @Test fun viewOnce_pending_is_unread_timed_media_without_deleteAt() {
    val pending = item(1, pendingViewOnce = true)
    val opened = item(2, pendingViewOnce = false)
    val text = item(3, pendingViewOnce = true, text = true)
    assertTrue(pending.isPendingViewOnceMedia())
    assertFalse(opened.isPendingViewOnceMedia())
    assertFalse(text.isPendingViewOnceMedia())
    val ids = KeylineViewOnce.readableIds(listOf(pending, opened, text))
    assertEquals(listOf(3L), ids) // unread text (timed) is readable; pending media is skipped; opened is already read
    assertTrue(KeylineViewOnce.hasPending(listOf(pending, text)))
    assertFalse(KeylineViewOnce.hasPending(listOf(opened, text.copy(meta = text.meta.copy(itemStatus = CIStatus.RcvRead())))))
  }

  private fun timedMedia(id: Long, ttl: Int?, pending: Boolean = true, video: Boolean = false): ChatItem {
    val status: CIStatus = if (pending) CIStatus.RcvNew() else CIStatus.RcvRead()
    val timed = ttl?.let { CITimed(it, if (pending) null else Clock.System.now()) }
    val mc: MsgContent = if (video) MsgContent.MCVideo("", "img", 1) else MsgContent.MCImage("", "img")
    return ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(id, Clock.System.now(), "", status, itemTimed = timed),
      content = CIContent.RcvMsgContent(msgContent = mc),
      reactions = listOf()
    )
  }

  @Test fun viewOnce_send_options_and_shouldSecureViewer() {
    assertEquals(2, MediaSendOption.entries.size)
    assertEquals(KeylineViewOnce.FALLBACK_TTL_SECONDS, MediaSendOption.VIEW_ONCE.ttl)
    assertEquals(KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, MediaSendOption.FIVE.ttl)
    assertEquals(5, KeylineViewOnce.FIVE_SECONDS)
    assertEquals(43205, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS)
    assertEquals(43200, KeylineViewOnce.FALLBACK_TTL_SECONDS)
    assertNull(MediaSendOption.fromTtl(null))
    assertEquals(MediaSendOption.FIVE, MediaSendOption.fromTtl(5))
    assertEquals(MediaSendOption.FIVE, MediaSendOption.fromTtl(43205))
    assertEquals(MediaSendOption.VIEW_ONCE, MediaSendOption.fromTtl(43200))
    assertNull(MediaSendOption.fromTtl(30))
    assertNull(MediaSendOption.fromTtl(10))
    assertNull(MediaSendOption.fromTtl(60))
    assertTrue(KeylineViewOnce.shouldSecureViewer(timedMedia(1, 5)))
    assertTrue(KeylineViewOnce.shouldSecureViewer(timedMedia(2, 43200, video = true)))
    assertTrue(KeylineViewOnce.shouldSecureViewer(timedMedia(3, 43200, pending = false)))
    assertFalse(KeylineViewOnce.shouldSecureViewer(timedMedia(4, 10, video = true)))
    assertFalse(KeylineViewOnce.shouldSecureViewer(timedMedia(5, 30)))
    assertFalse(KeylineViewOnce.shouldSecureViewer(timedMedia(6, 60)))
    assertFalse(KeylineViewOnce.shouldSecureViewer(timedMedia(7, null)))
    assertFalse(KeylineViewOnce.shouldSecureViewer(null as ChatItem?))
    assertFalse(KeylineViewOnce.shouldSecureViewer(timedMedia(8, 86400)))
    assertFalse(item(9, pendingViewOnce = true, text = true).let { KeylineViewOnce.shouldSecureViewer(it) })
    assertTrue(KeylineViewOnce.shouldSecureViewer(5))
    assertTrue(KeylineViewOnce.shouldSecureViewer(43205))
    assertTrue(KeylineViewOnce.shouldSecureViewer(43200))
    assertTrue(KeylineViewOnce.shouldSecureViewer(timedMedia(12, 43205)))
    assertTrue(isProtectedMediaTtl(5) && isProtectedMediaTtl(43205) && isProtectedMediaTtl(43200))
    assertTrue(timedMedia(13, 43205).isFiveSecondViewOnce())
    assertTrue(timedMedia(14, 5).isFiveSecondViewOnce())
    assertFalse(KeylineViewOnce.shouldSecureViewer(30))
    assertFalse(KeylineViewOnce.shouldSecureViewer(null as Int?))
    assertTrue(timedMedia(10, 43200).isViewOnceUntilClose())
    assertFalse(timedMedia(11, 5).isViewOnceUntilClose())
  }

  @Test fun viewOnce_until_close_queues_received_item_and_clears() {
    KeylineViewOnce.resetForTest()
    assertEquals(0, KeylineViewOnce.queuedDeleteCountForTest())
    KeylineViewOnce.queuedDeleteOnCloseForTest("@ava", 42L)
    assertEquals(1, KeylineViewOnce.queuedDeleteCountForTest())
    KeylineViewOnce.resetForTest()
    assertEquals(0, KeylineViewOnce.queuedDeleteCountForTest())
  }

  @Test fun viewOnce_viewer_flag_secure_is_conditional_and_placeholder_hides_content() {
    val common = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item")
    val full = File(common, "ImageFullScreenView.kt").readText()
    assertTrue(full.contains("fun shouldSecurePage(index: Int): Boolean = false"))
    assertTrue(full.contains("provider.shouldSecurePage(pagerState.currentPage)"))
    assertFalse(full.contains("secureWindow?.invoke(true)\n    onDispose { chat.simplex.common.views.keyline.PcUiHooks.secureWindow?.invoke(false) }") && !full.contains("if (secure)"))
    val placeholder = File(common, "CIImageView.kt").readText()
    val fn = placeholder.substringAfter("fun ViewOnceMediaPlaceholder")
    assertFalse("placeholder must not take or draw a thumbnail", fn.contains("ImageBitmap") || fn.contains("base64ToBitmap") || fn.contains("previewBitmap"))
    assertTrue(fn.contains("ic_visibility_off"))
  }

  @Test fun notes_are_local_and_not_blank_cleared() {
    val tmp = File.createTempFile("kl-notes-", ".v1")
    tmp.writeText("")
    KeylineNotes.resetForTest(tmp)
    assertEquals("", KeylineNotes.get("@ava"))
    KeylineNotes.set("@ava", "Prefers morning calls")
    assertEquals("Prefers morning calls", KeylineNotes.get("@ava"))
    assertEquals("", KeylineNotes.get("@sam"))
    KeylineNotes.set("@ava", "  ")
    assertEquals("", KeylineNotes.get("@ava"))
  }

  @Test fun ringtones_resolve_per_contact_then_global() {
    val tmp = File.createTempFile("kl-ring-", ".v1")
    tmp.writeText("")
    KeylineRingtones.resetForTest(tmp)
    assertEquals(null, KeylineRingtones.resolved(11L).uri)
    KeylineRingtones.set(KeylineRingtones.GLOBAL_KEY, KeylineRingtoneChoice("content://global", 0, 8000, "Global song"))
    assertEquals("content://global", KeylineRingtones.resolved(11L).uri)
    KeylineRingtones.set("11", KeylineRingtoneChoice("content://ava", 1000, 12000, "Ava song"))
    val ava = KeylineRingtones.resolved(11L)
    assertEquals("content://ava", ava.uri)
    assertEquals(1000, ava.startMs)
    assertEquals(12000, ava.durationMs)
    assertEquals("content://global", KeylineRingtones.resolved(22L).uri)
  }

  @Test fun blocked_is_local_only() {
    val tmp = File.createTempFile("kl-block-", ".v1")
    tmp.writeText("")
    KeylineBlocked.resetForTest(tmp)
    assertFalse(KeylineBlocked.isBlocked("@ava"))
    KeylineBlocked.setBlocked("@ava", true)
    assertTrue(KeylineBlocked.isBlocked("@ava"))
    assertFalse(KeylineBlocked.isBlocked("@sam"))
    KeylineBlocked.setBlocked("@ava", false)
    assertFalse(KeylineBlocked.isBlocked("@ava"))
  }

  @Test fun hold_to_record_tap_hold_cancel_and_permissions() {
    assertEquals(KeylineHoldPhase.HOLDING, KeylineHoldToRecord.afterPointerDown(100))
    assertEquals(KeylineHoldPhase.RECORDING, KeylineHoldToRecord.afterPointerDown(KeylineHoldToRecord.LONG_PRESS_MS))
    assertEquals(KeylineHoldRelease.TAP_PHOTO, KeylineHoldToRecord.onRelease(KeylineHoldPhase.HOLDING, 200, false))
    assertEquals(KeylineHoldRelease.CANCEL, KeylineHoldToRecord.onRelease(KeylineHoldPhase.RECORDING, 2000, true))
    assertEquals(KeylineHoldRelease.TOO_SHORT, KeylineHoldToRecord.onRelease(KeylineHoldPhase.RECORDING, 200, false))
    assertEquals(KeylineHoldRelease.SEND, KeylineHoldToRecord.onRelease(KeylineHoldPhase.RECORDING, 800, false))
    assertTrue(KeylineHoldToRecord.cancelArmed(-80f, 1f))
    assertFalse(KeylineHoldToRecord.cancelArmed(-10f, 1f))
    assertEquals("0:00", KeylineHoldToRecord.formatTimer(0))
    assertEquals("0:03", KeylineHoldToRecord.formatTimer(3000))
    assertEquals("1:05", KeylineHoldToRecord.formatTimer(65_000))
    assertEquals(KeylineHoldPermission.NEED_REQUEST, KeylineHoldToRecord.decidePermission(false, false, false))
    assertEquals(KeylineHoldPermission.DENIED_CAMERA, KeylineHoldToRecord.decidePermission(false, true, true))
    assertEquals(KeylineHoldPermission.START_SILENT, KeylineHoldToRecord.decidePermission(true, false, false))
    assertEquals(KeylineHoldPermission.START_WITH_AUDIO, KeylineHoldToRecord.decidePermission(true, true, false))
  }

  @Test fun media_thumb_rejects_tiny_and_loads_real_file() {
    val tiny = "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAYAAADED76LAAAAH0lEQVR4nGNkYGD4z0AEYCJGwbO3/xkYGBgZGBhIBQAABwMBEQjC/wAAAABJRU5ErkJggg=="
    assertNull(decodeKeylinePreviewBitmap(tiny))
    assertNull(decodeKeylinePreviewBitmap(null))
    assertNull(decodeKeylinePreviewBitmap(""))
    val src = run {
      val env = File(System.getenv("KEYLINE_MEDIA_FIXTURES") ?: "media-fixtures", "ava-trail.jpg")
      if (env.isFile) env else {
        val url = javaClass.classLoader.getResource("media-fixtures/ava-trail.jpg")
        assertNotNull(url)
        val out = File(androidAppContext.cacheDir, "ava-trail.jpg")
        url!!.openStream().use { input -> out.outputStream().use { input.copyTo(it) } }
        out
      }
    }
    assertTrue(src.isFile)
    appFilesDir.mkdirs()
    val dest = File(appFilesDir, "ava-trail-test.jpg")
    src.copyTo(dest, overwrite = true)
    val item = ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(21L, Clock.System.now(), "", CIStatus.RcvRead()),
      content = CIContent.RcvMsgContent(msgContent = MsgContent.MCImage("", tiny)),
      reactions = listOf(),
      file = CIFile.getSample(fileId = 21L, fileName = "ava-trail-test.jpg", fileSize = dest.length(), filePath = "ava-trail-test.jpg", fileStatus = CIFileStatus.RcvComplete)
    )
    val bmp = kotlinx.coroutines.runBlocking { loadKeylineMediaThumb(item) }
    assertNotNull(bmp)
    assertTrue((bmp!!.width >= 24) && (bmp.height >= 24))
    assertTrue(bmp.width != bmp.height)
  }

  private fun sentTimedMedia(id: Long, ttl: Int, rcvd: Boolean = false): ChatItem {
    val status: CIStatus = if (rcvd) CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete) else CIStatus.SndSent(SndCIStatusProgress.Complete)
    return ChatItem(
      chatDir = CIDirection.DirectSnd(),
      meta = CIMeta.getSample(id, Clock.System.now(), "", status, itemTimed = CITimed(ttl, Clock.System.now())),
      content = CIContent.SndMsgContent(msgContent = MsgContent.MCImage("", "img")),
      reactions = listOf()
    )
  }

  @Test fun viewOnce_locks_thumbnail_on_sender_and_receiver_and_opened_only_after_receipt() {
    val pending = timedMedia(1, 43200, pending = true)
    val openedRcv = timedMedia(2, 43200, pending = false)
    val sentUnopened = sentTimedMedia(3, 43200, rcvd = false)
    val sentOpened = sentTimedMedia(4, 43200, rcvd = true)
    assertTrue(pending.isViewOnceLocked() && pending.isPendingViewOnceMedia())
    assertFalse(pending.isViewOnceOpenedState())
    assertTrue(openedRcv.isViewOnceLocked() && openedRcv.isViewOnceOpenedState())
    assertTrue(sentUnopened.isViewOnceLocked())
    assertFalse(sentUnopened.isPendingViewOnceMedia())
    assertFalse(sentUnopened.isViewOnceOpenedState())
    assertFalse(sentOpened.isViewOnceOpenedState()) // 2.2.21: SndRcvd is delivery, not opened
  }

  @Test fun block_copy_is_plain_true_and_has_no_bock_typo() {
    val src = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineContactProfile.kt").readText()
    assertFalse(src.contains("Bock"))
    assertEquals("Block Ava", KeylineBlockCopy.label(false, "Ava"))
    assertEquals("Unblock Ava", KeylineBlockCopy.label(true, "Ava"))
    assertEquals("Block Ava?", KeylineBlockCopy.confirmTitle(false, "Ava"))
    assertEquals("Unblock Ava?", KeylineBlockCopy.confirmTitle(true, "Ava"))
    assertEquals("Block", KeylineBlockCopy.confirmAction(false))
    assertEquals("Unblock", KeylineBlockCopy.confirmAction(true))
    val blockBody = "Calls from Ava are declined and their messages are hidden on this phone. KeyLine doesn't notify them."
    val unblockBody = "Ava can call you again and you'll see their messages again. KeyLine doesn't notify them."
    assertEquals(blockBody, KeylineBlockCopy.whatItDoes("Ava"))
    assertEquals(unblockBody, KeylineBlockCopy.unblockWhatItDoes("Ava"))
    assertEquals(blockBody, KeylineBlockCopy.confirmBody(false, "Ava"))
    assertEquals(unblockBody, KeylineBlockCopy.confirmBody(true, "Ava"))
    assertFalse(blockBody.contains("stops them contacting", ignoreCase = true))
    assertFalse(blockBody.contains("removes them", ignoreCase = true))
    assertFalse(blockBody.contains("deleted", ignoreCase = true))
    assertFalse(unblockBody.contains("their new messages"))
    assertTrue(src.contains("parseHtml = false"))
    assertTrue(src.contains("showAlertDialog"))
  }

  @Test fun call_js_mirrors_only_local_front_camera_self_view() {
    val js = File("../common/src/commonMain/resources/assets/www/call.js").readText()
    assertTrue(js.contains("function klApplySelfMirror()"))
    val fn = js.substringAfter("function klApplySelfMirror()").substringBefore("function togglePeerMedia")
    assertTrue(fn.contains("videos.local.style.transform = facing == \"user\" ? \"scaleX(-1)\" : \"\""))
    assertTrue(fn.contains("videos.remote.style.transform = \"\""))
    assertTrue(fn.contains("videos.remoteScreen.style.transform = \"\""))
    assertTrue(fn.contains("videos.localScreen.style.transform = \"\""))
    assertFalse("must not flip the WebRTC track", fn.contains("applyConstraints") || fn.contains("replaceTrack"))
    assertTrue(js.contains("klApplySelfMirror();"))
    val layout = js.substringAfter("function changeLayout(layout)").substringBefore("function getVideoElements")
    assertTrue("PiP/fullscreen must re-apply after class changes", layout.contains("klApplySelfMirror();"))
    assertTrue("klApplySelfMirror must be the last call in changeLayout", layout.trim().endsWith("klApplySelfMirror();\n}") || layout.trim().endsWith("klApplySelfMirror();}"))
    val css = File("../common/src/commonMain/resources/assets/www/android/style.css")
    if (css.exists()) {
      assertFalse("remote CSS must not default-mirror", css.readText().contains("scaleX"))
    }
  }

  @Test fun hold_to_record_does_not_flip_saved_video() {
    val src = File("../common/src/androidMain/kotlin/chat/simplex/common/views/chat/KeylineHoldToRecord.android.kt").readText()
    assertTrue(src.contains("DEFAULT_FRONT_CAMERA"))
    assertTrue(src.contains("DEFAULT_BACK_CAMERA"))
    assertTrue(src.contains("The saved/sent file is never flipped"))
    assertTrue(src.contains("do not set isReversedHorizontal"))
    assertFalse("must not flip the recorded file", src.contains("isReversedHorizontal =") || src.contains("preScale(-1") || src.contains("scaleX = -1"))
    val photo = File("../common/src/androidMain/kotlin/chat/simplex/common/views/helpers/GetImageView.android.kt").readText()
    assertTrue(photo.contains("ACTION_IMAGE_CAPTURE"))
    assertFalse(photo.contains("isReversedHorizontal =") || photo.contains("preScale(-1"))
  }

  @Test fun ip_visible_badge_uses_theme_amber_not_grey() {
    val badge = File("../common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallIpBadge.android.kt").readText()
    val block = badge.substringAfter("val (label, color, info)").substringBefore("// First direct call")
    assertTrue(block.contains("\"IP visible\""))
    assertTrue(block.contains("amber"))
    assertFalse("IP visible must not use grey", block.contains("grey"))
    assertTrue(badge.contains("Color(0xFFF5B942)"))
  }


  @Test fun receiver_tap_opens_viewer_and_does_not_mark_opened_before_file_is_ready() {
    fun file(status: CIFileStatus, id: Long = 7) = CIFile.getSample(fileId = id, fileStatus = status)
    assertEquals(KeylineViewOnce.TapAction.OPEN_VIEWER, KeylineViewOnce.decideTap(file(CIFileStatus.RcvComplete)))
    assertEquals(KeylineViewOnce.TapAction.START_RECEIVE, KeylineViewOnce.decideTap(file(CIFileStatus.RcvInvitation)))
    assertEquals(KeylineViewOnce.TapAction.START_RECEIVE, KeylineViewOnce.decideTap(file(CIFileStatus.RcvAborted)))
    assertEquals(KeylineViewOnce.TapAction.WAIT_FOR_FILE, KeylineViewOnce.decideTap(file(CIFileStatus.RcvAccepted))) // 2.2.22
    assertEquals(KeylineViewOnce.TapAction.WAIT_FOR_FILE, KeylineViewOnce.decideTap(file(CIFileStatus.RcvTransfer(1, 2))))
    assertEquals(KeylineViewOnce.TapAction.IGNORE, KeylineViewOnce.decideTap(null))

    data class TapLog(var opened: Int = 0, var receive: MutableList<Long> = mutableListOf(), var wait: MutableList<Long> = mutableListOf(), var notice: Int = 0, var error: Int = 0, var prohibited: Int = 0)
    fun run(f: CIFile?, already: Boolean = false): TapLog {
      val log = TapLog()
      KeylineViewOnce.applyTap(
        file = f,
        alreadyOpened = already,
        openViewer = { log.opened++ },
        startReceive = { log.receive.add(it) },
        waitForFile = { log.wait.add(it) },
        showWaitNotice = { log.notice++ },
        showError = { log.error++ },
        showProhibited = { log.prohibited++ },
      )
      return log
    }
    val complete = run(file(CIFileStatus.RcvComplete))
    assertEquals(1, complete.opened)
    assertTrue(complete.receive.isEmpty())

    val invitation = run(file(CIFileStatus.RcvInvitation, 11))
    assertEquals(0, invitation.opened)
    assertEquals(listOf(11L), invitation.receive)

    val wait = run(file(CIFileStatus.RcvAccepted, 12))
    assertEquals(0, wait.opened)
    assertEquals(listOf(12L), wait.wait)
    assertEquals(0, wait.notice) // 2.2.22: accepted is a plain wait, no notice

    val already = run(file(CIFileStatus.RcvComplete), already = true)
    assertEquals(0, already.opened)

    val image = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/CIImageView.kt").readText()
    val pending = image.substringAfter("fun openViewOnceViewer()").substringBefore("val blurred") // viewer helper + view-once branch
    assertTrue("placeholder must open the fullscreen viewer", pending.contains("ImageFullScreenView") && pending.contains("applyTap"))
    assertTrue("placeholder must start receive when the file is not downloaded", pending.contains("receiveFile") && pending.contains("openWhenReceived"))
    assertTrue("timer/markOpened must run only when the viewer opens", pending.contains("openViewOnceViewer") && pending.contains("onViewOnceOpen"))
    val video = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/CIVideoView.kt").readText()
    val vPending = video.substringAfter("fun openViewOnceViewer()").substringBefore("val blurred")
    assertTrue(vPending.contains("ImageFullScreenView") && vPending.contains("applyTap") && vPending.contains("receiveFile"))

    val api = File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    val hook = api.substringAfter("is CR.NewChatItems").substringBefore("is CR.ChatItemsStatusesUpdated")
    assertTrue("auto-receive must still download view-once images", hook.contains("privacyAcceptImages") && hook.contains("receiveFile"))
    assertFalse("view-once flag must not skip auto-receive", hook.contains("isProtectedTimedMedia") || hook.contains("isViewOnceLocked") || hook.contains("isPendingViewOnceMedia"))
  }

}
