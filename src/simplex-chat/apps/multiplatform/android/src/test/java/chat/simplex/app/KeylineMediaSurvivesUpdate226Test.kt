package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.platform.coreTmpDir
import chat.simplex.common.platform.getLoadedFilePath
import chat.simplex.common.platform.tmpDir
import chat.simplex.common.views.chat.KeylineContactMedia
import chat.simplex.common.views.chat.isKeylineMedia
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.2.6: media under a contact must survive an app update.
 *
 * Simulates the state an update leaves behind: the media files are on disk in app_files and the chat items are in
 * the database, but the process restarted, so the chat list holds only one preview item per chat (here a text).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineMediaSurvivesUpdate226Test {
  private val t0 = Instant.fromEpochSeconds(1_764_000_000)

  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
  }

  private fun item(id: Long, mc: MsgContent, text: String = "", file: CIFile? = null) = ChatItem(
    chatDir = CIDirection.DirectRcv(),
    meta = CIMeta.getSample(id, Instant.fromEpochSeconds(t0.epochSeconds + id), text, CIStatus.RcvRead()),
    content = CIContent.RcvMsgContent(msgContent = mc),
    reactions = listOf(),
    file = file
  )

  private fun onDisk(name: String): CIFile {
    appFilesDir.mkdirs()
    val f = File(appFilesDir, name)
    f.writeBytes(ByteArray(2048) { (it % 251).toByte() })
    return CIFile.getSample(fileId = name.hashCode().toLong(), fileName = name, fileSize = f.length(), filePath = name, fileStatus = CIFileStatus.RcvComplete)
  }

  /** What the old (2.2.0-2.2.5) contact screen did: filter the chat-list entry's chatItems. */
  private fun oldMediaList(chatListItems: List<ChatItem>) = chatListItems.filter { it.isKeylineMedia() }.asReversed()

  @Test fun media_files_are_not_in_any_folder_the_app_or_android_clears_on_update() {
    val ava = onDisk("IMG_ava_beach.jpg")
    val path = File(appFilesDir, "IMG_ava_beach.jpg")
    assertTrue(path.isFile)
    // What SimplexApp.onCreate does on every start (and so after every update), plus what Android may clear (cache).
    tmpDir.deleteRecursively(); tmpDir.mkdir()
    coreTmpDir.deleteRecursively()
    androidAppContext.cacheDir.deleteRecursively()
    assertTrue("app_files must survive the start-up cleanup", path.isFile)
    assertEquals(2048L, path.length())
    val canonical = appFilesDir.canonicalPath
    listOf(tmpDir, coreTmpDir, androidAppContext.cacheDir).forEach {
      assertFalse("app_files must not live under ${it.name}", canonical.startsWith(it.canonicalPath + File.separator))
    }
    assertNotNull(getLoadedFilePath(ava))
  }

  @Test fun contact_media_list_survives_restart_after_update() = runBlocking {
    // Database contents for Ava after the update: two photos, a video, a document, a link, then a text.
    val photo1 = item(1, MsgContent.MCImage("", "img"), file = onDisk("IMG_ava_1.jpg"))
    val photo2 = item(2, MsgContent.MCImage("", "img"), file = onDisk("IMG_ava_2.jpg"))
    val video = item(3, MsgContent.MCVideo("", "img", 4), file = onDisk("VID_ava_3.mp4"))
    val doc = item(4, MsgContent.MCFile("plan.pdf"), file = onDisk("plan.pdf"))
    val link = item(5, MsgContent.MCText("https://keyline.tech"), text = "https://keyline.tech")
    val lastText = item(6, MsgContent.MCText("see you at six"), text = "see you at six")
    val db = listOf(photo1, photo2, video, doc, link, lastText)

    // After the restart the chat list only has the last item as its preview.
    val chatListPreview = listOf(lastText)
    assertEquals("old screen: media looked deleted after the update", 0, oldMediaList(chatListPreview).size)

    val sets = KeylineContactMedia.collect(chatListPreview) { tag ->
      when (tag) {
        MsgContentTag.Image -> db.filter { it.content.msgContent is MsgContent.MCImage }
        MsgContentTag.Video -> db.filter { it.content.msgContent is MsgContent.MCVideo }
        MsgContentTag.File -> db.filter { it.content.msgContent is MsgContent.MCFile }
        MsgContentTag.Link -> emptyList()
        null -> db
        else -> emptyList()
      }
    }
    assertEquals(listOf(3L, 2L, 1L), sets.media.map { it.id })
    assertEquals(listOf(4L), sets.docs.map { it.id })
    assertEquals(listOf(5L), sets.links.map { it.id })
    // Each chat item still points at its file on disk.
    sets.media.forEach { assertNotNull("file for item ${it.id}", getLoadedFilePath(it.file)) }
    assertNotNull(getLoadedFilePath(sets.docs.single().file))
  }

  @Test fun database_failure_falls_back_to_memory_without_losing_items() = runBlocking {
    val photo = item(7, MsgContent.MCImage("", "img"), file = onDisk("IMG_sam_7.jpg"))
    val sets = KeylineContactMedia.collect(listOf(photo)) { emptyList() }
    assertEquals(listOf(7L), sets.media.map { it.id })
  }

  @Test fun merge_dedupes_and_sorts_newest_first() {
    val a = item(1, MsgContent.MCImage("", "img"))
    val b = item(2, MsgContent.MCImage("", "img"))
    assertEquals(listOf(2L, 1L), KeylineContactMedia.merge(listOf(a, b), listOf(b, a)).map { it.id })
  }
}
