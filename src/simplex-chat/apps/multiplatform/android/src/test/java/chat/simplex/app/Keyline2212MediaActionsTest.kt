package chat.simplex.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.core.view.ContentInfoCompat
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.views.chat.*
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** KeyLine 2.2.12: Contact media Copy / Save / Share / Forward, and pasting an image into the message box. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline2212MediaActionsTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    chat.simplex.common.helpers.APPLICATION_ID = "tech.keyline.app"
  }

  private val A = KeylineMediaAction.entries

  @Test fun normal_photo_gets_all_four_one_word_each() {
    assertEquals(A.toList(), keylineMediaActions(isImage = true, fileOnPhone = true, viewOnce = false, disappearing = false, forwardingAllowed = true, deleted = false))
    assertEquals(listOf("Copy", "Save", "Share", "Forward"), A.map { it.label })
    A.forEach { assertFalse(it.label.contains(" ")) }
  }

  @Test fun video_has_no_copy() {
    assertEquals(listOf(KeylineMediaAction.SAVE, KeylineMediaAction.SHARE, KeylineMediaAction.FORWARD),
      keylineMediaActions(false, true, false, false, true, false))
  }

  @Test fun view_once_and_disappearing_block_copy_save_share() {
    assertTrue(keylineMediaActions(true, true, viewOnce = true, disappearing = true, forwardingAllowed = true, deleted = false).isEmpty())
    val timed = keylineMediaActions(true, true, viewOnce = false, disappearing = true, forwardingAllowed = true, deleted = false)
    assertFalse(timed.contains(KeylineMediaAction.COPY)); assertFalse(timed.contains(KeylineMediaAction.SAVE)); assertFalse(timed.contains(KeylineMediaAction.SHARE))
  }

  @Test fun nothing_without_the_file_or_when_deleted_and_upstream_forward_rule() {
    assertTrue(keylineMediaActions(true, fileOnPhone = false, viewOnce = false, disappearing = false, forwardingAllowed = true, deleted = false).isEmpty())
    assertTrue(keylineMediaActions(true, true, false, false, true, deleted = true).isEmpty())
    assertFalse(keylineMediaActions(true, true, false, false, forwardingAllowed = false, deleted = false).contains(KeylineMediaAction.FORWARD))
  }

  // Own SDK so this test gets a fresh Robolectric sandbox: the app's folder paths and FileProvider roots are
  // cached once per sandbox, and every test has a new data folder, so a shared sandbox points them at another test's folder.
  @Config(sdk = [33], application = android.app.Application::class)
  @Test fun copy_puts_a_provider_content_uri_with_image_type_on_the_clipboard() {
    appFilesDir.mkdirs()
    val f = File(appFilesDir, "kl-copy-test.jpg").also { it.writeBytes(ByteArray(2048) { i -> i.toByte() }) }
    val file = CIFile.getSample(fileId = 7, fileName = f.name, fileSize = f.length(), filePath = f.name, fileStatus = CIFileStatus.RcvComplete)
    val ci = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(7L, Instant.fromEpochSeconds(1_764_000_000), "", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCImage("", "")), reactions = listOf(), file = file)
    assertEquals(A.toList(), ci.keylineMediaActions())
    keylineCopyImage(ci)
    val clip = (androidAppContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!
    assertTrue(clip.description.hasMimeType("image/jpeg"))
    val uri = clip.getItemAt(0).uri
    assertEquals("content", uri.scheme)
    assertEquals("tech.keyline.app.provider", uri.authority)
  }

  @Test fun pasted_image_is_split_off_text_stays() {
    val img = ContentInfoCompat.Builder(ClipData(ClipDescription("Image", arrayOf("image/png")), ClipData.Item(Uri.parse("content://x/1.png"))), ContentInfoCompat.SOURCE_CLIPBOARD).build()
    val (uris, rest) = keylineSplitPastedImages(img)
    assertEquals(listOf(Uri.parse("content://x/1.png")), uris); assertNull(rest)
    val text = ContentInfoCompat.Builder(ClipData.newPlainText("t", "hello"), ContentInfoCompat.SOURCE_CLIPBOARD).build()
    val (none, same) = keylineSplitPastedImages(text)
    assertTrue(none.isEmpty()); assertSame(text, same)
  }

  @Test fun clip_file_name_has_no_folder_part() {
    assertEquals("a.jpg", keylineClipFileName("../../a.jpg"))
    assertEquals("image", keylineClipFileName(".."))
    assertEquals("image", keylineClipFileName(""))
  }

  @Test fun pasted_file_uri_is_dropped() {
    val f = ContentInfoCompat.Builder(ClipData(ClipDescription("Image", arrayOf("image/png")), ClipData.Item(Uri.parse("file:///data/data/tech.keyline.app/files/x.png"))), ContentInfoCompat.SOURCE_CLIPBOARD).build()
    val (uris, _) = keylineSplitPastedImages(f)
    assertTrue(uris.isEmpty())
  }

  @Test fun wired_in_gallery_viewer_thumb_and_message_box() {
    val p = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineContactProfile.kt")
    assertTrue(p.contains("{ item, show -> KeylineMediaActionItems(item, chat, show) }"))
    assertTrue(p.contains("DefaultDropdownMenu(showMenu) { KeylineMediaActionItems(ci, chat, showMenu) }"))
    val v = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/item/ImageFullScreenView.kt")
    assertTrue(v.contains("kl-media-more")); assertTrue(v.contains("onLongClick = if (actions != null)"))
    val a = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/KeylineMediaActions.kt")
    assertTrue(a.contains("SaveContentItemAction(ci, saveFileLauncher, showMenu)")) // upstream Save
    assertTrue(a.contains("shareFile(ci.text, it)")) // upstream Share
    assertTrue(a.contains("SharedContent.Forward(listOf(ci), chat.chatInfo)")) // upstream Forward
    val t = src("common/src/androidMain/kotlin/chat/simplex/common/platform/PlatformTextField.android.kt")
    assertTrue(t.contains("ViewCompat.setOnReceiveContentListener(editText, arrayOf(\"image/*\"))"))
    assertTrue(t.contains("ViewCompat.performReceiveContent(this, ContentInfoCompat.Builder(clip, ContentInfoCompat.SOURCE_CLIPBOARD).build())"))
  }
}
