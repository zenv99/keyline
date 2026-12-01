package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.views.chat.keylineCanOpenFullSize
import chat.simplex.common.views.chat.keylineGalleryItems
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.2.7: a photo tapped under Contact > Media opens the received file at full size in the upstream gallery
 * (ImageFullScreenView + providerForGallery), not the ~14 KB preview that travels inside the message.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineMediaFullSize227Test {
  private val t0 = Instant.fromEpochSeconds(1_764_000_000)

  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
  }

  private fun item(id: Long, mc: MsgContent, file: CIFile? = null) = ChatItem(
    chatDir = CIDirection.DirectRcv(),
    meta = CIMeta.getSample(id, Instant.fromEpochSeconds(t0.epochSeconds + id), "", CIStatus.RcvRead()),
    content = CIContent.RcvMsgContent(msgContent = mc),
    reactions = listOf(),
    file = file
  )

  private fun onDisk(name: String, status: CIFileStatus = CIFileStatus.RcvComplete): CIFile {
    appFilesDir.mkdirs()
    val f = File(appFilesDir, name)
    f.writeBytes(ByteArray(2048) { (it % 251).toByte() })
    return CIFile.getSample(fileId = name.hashCode().toLong(), fileName = name, fileSize = f.length(), filePath = name, fileStatus = status)
  }

  @Test fun received_photo_opens_full_size_not_the_preview() {
    val photo = item(1, MsgContent.MCImage("", "preview"), file = onDisk("IMG_sam_1.jpg"))
    assertTrue(photo.keylineCanOpenFullSize())
    val notYet = item(2, MsgContent.MCImage("", "preview"), file = CIFile.getSample(fileId = 2, fileName = "IMG_sam_2.jpg", fileStatus = CIFileStatus.RcvInvitation))
    assertFalse("a photo that has not arrived can only show its preview", notYet.keylineCanOpenFullSize())
    val text = item(3, MsgContent.MCText("hi"))
    assertFalse(text.keylineCanOpenFullSize())
  }

  @Test fun gallery_is_oldest_first_like_the_chat() {
    val a = item(1, MsgContent.MCImage("", "p"), file = onDisk("IMG_a.jpg"))
    val b = item(2, MsgContent.MCImage("", "p"), file = onDisk("IMG_b.jpg"))
    val c = item(3, MsgContent.MCVideo("", "p", 4), file = onDisk("VID_c.mp4"))
    // The contact screen keeps media newest first.
    assertEquals(listOf(1L, 2L, 3L), keylineGalleryItems(listOf(c, b, a)).map { it.id })
  }

  @Test fun thumbnail_tap_tries_the_full_size_file_first() {
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val src = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineContactProfile.kt").readText()
    assertTrue(src.contains("if (!openKeylineMediaFullSize(ci, chat, media) && canOpen && preview != null) openProfilePhoto(preview)"))
    assertTrue(src.contains("ImageFullScreenView({ providerForGallery(items, ci.id, chat) {} }, close)"))
  }

  @Test fun profile_photo_viewer_fills_the_screen_like_the_gallery() {
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val src = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/helpers/ChatInfoImage.kt").readText()
    val viewer = src.substringAfter("fun openProfilePhoto(")
    assertTrue(viewer.contains(".imageZoomable(zoom, bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).fillMaxSize()"))
    assertFalse(viewer.substringBefore("\n}\n").contains("fillMaxWidth().imageZoomable"))
  }
}
