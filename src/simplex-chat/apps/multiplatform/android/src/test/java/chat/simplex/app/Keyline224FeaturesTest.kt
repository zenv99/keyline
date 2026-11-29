package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.KeylineStarred
import chat.simplex.common.views.chat.KeylineViewOnce
import chat.simplex.common.views.chat.KeylineBlocked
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
    assertEquals(KeylineViewOnce.FIVE_SECONDS, MediaSendOption.FIVE.ttl)
    assertEquals(43200, KeylineViewOnce.FALLBACK_TTL_SECONDS)
    assertNull(MediaSendOption.fromTtl(null))
    assertEquals(MediaSendOption.FIVE, MediaSendOption.fromTtl(5))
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
    assertTrue(KeylineViewOnce.shouldSecureViewer(43200))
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
      val env = File("/workspace/keyline-224-renders/media-fixtures/ava-trail.jpg")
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
}
