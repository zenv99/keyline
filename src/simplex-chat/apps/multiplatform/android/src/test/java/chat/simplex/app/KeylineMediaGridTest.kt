package chat.simplex.app

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.ModalView
import kotlinx.datetime.Clock
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Contact profile Media screen: vertical 3-column grid of square thumbnails and the total media size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMediaGridTest {
  @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "build/keyline-screenshots").apply { mkdirs() }

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
  }

  private fun fixture(name: String): File {
    val url = javaClass.classLoader.getResource("media-fixtures/" + name) ?: error("missing fixture " + name)
    val f = File(androidAppContext.cacheDir, name)
    url.openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
    return f
  }

  private fun install(src: File, name: String): CIFile {
    appFilesDir.mkdirs()
    val dest = File(appFilesDir, name)
    src.copyTo(dest, overwrite = true)
    return CIFile.getSample(fileId = name.hashCode().toLong() and 0x7fffffff, fileName = name, fileSize = dest.length(), filePath = name, fileStatus = CIFileStatus.RcvComplete)
  }

  private fun b64(f: File) = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)

  private fun media(id: Long, file: CIFile?, mc: MsgContent, timed: CITimed? = null): ChatItem = ChatItem(
    CIDirection.DirectRcv(), CIMeta.getSample(id, kotlinx.datetime.Instant.fromEpochSeconds(1_764_000_000 + id), "", CIStatus.RcvRead(), itemTimed = timed),
    CIContent.RcvMsgContent(mc), reactions = listOf(), file = file)

  // ---- 2.2.50: all media, not only the 500 most recent of each type ----

  @Test fun total_includes_media_older_than_the_first_page() = kotlinx.coroutines.runBlocking {
    val mb = 1024L * 1024L
    val all = (1L..1234L).map { id ->
      media(id, CIFile.getSample(fileId = id, fileName = "p$id.jpg", fileSize = mb, filePath = null, fileStatus = CIFileStatus.RcvComplete), MsgContent.MCImage("", ""))
    }
    val newestFirst = all.sortedByDescending { it.id }
    var calls = 0
    val read = KeylineContactMedia.fetchAllPages(500) { pg ->
      calls++
      when (pg) {
        is ChatPagination.Last -> newestFirst.take(pg.count)
        is ChatPagination.Before -> newestFirst.filter { it.id < pg.chatItemId }.take(pg.count)
        else -> emptyList()
      }
    }
    assertEquals(1234, read.distinctBy { it.id }.size)
    assertEquals(3, calls)
    assertEquals("1.2 GB", keylineMediaSizeText(keylineMediaTotalBytes(read)))
    // The old single read stopped at 500.
    assertEquals(500, newestFirst.take(500).size)
  }

  // ---- size ----

  @Test fun size_text_uses_plain_units() {
    assertEquals("0 B", keylineMediaSizeText(0))
    assertEquals("512 B", keylineMediaSizeText(512))
    assertEquals("1 KB", keylineMediaSizeText(1024))
    assertEquals("1.5 KB", keylineMediaSizeText(1536))
    assertEquals("12.4 MB", keylineMediaSizeText((12.4 * 1024 * 1024).toLong()))
    assertEquals("404 MB", keylineMediaSizeText(404L * 1024 * 1024))
    assertEquals("1.5 GB", keylineMediaSizeText((1.5 * 1024 * 1024 * 1024).toLong()))
  }

  @Test fun total_uses_message_file_sizes_and_counts_each_item_once() {
    val a = media(1, CIFile.getSample(fileId = 1, fileName = "a.jpg", fileSize = 3L * 1024 * 1024, filePath = null, fileStatus = CIFileStatus.RcvComplete), MsgContent.MCImage("", ""))
    val b = media(2, CIFile.getSample(fileId = 2, fileName = "b.mp4", fileSize = 9L * 1024 * 1024, filePath = null, fileStatus = CIFileStatus.RcvComplete), MsgContent.MCVideo("", "", 3))
    val text = media(3, null, MsgContent.MCText("hi"))
    val total = keylineMediaTotalBytes(listOf(a, b, a, text)) { error("disk must not be read when the message has a size") }
    assertEquals(12L * 1024 * 1024, total)
    assertEquals("12 MB", keylineMediaSizeText(total))
  }

  @Test fun missing_message_size_falls_back_to_the_file_on_the_phone() {
    val f = install(fixture("ava-trail.jpg"), "fallback-trail.jpg")
    val noSize = f.copy(fileSize = 0L)
    val item = media(4, noSize, MsgContent.MCImage("", ""))
    assertEquals(File(appFilesDir, "fallback-trail.jpg").length(), keylineMediaBytes(item))
    val notHere = media(5, CIFile.getSample(fileId = 5, fileName = "x.jpg", fileSize = 0L, filePath = null, fileStatus = CIFileStatus.RcvInvitation), MsgContent.MCImage("", ""))
    assertEquals(0L, keylineMediaBytes(notHere))
  }

  // ---- grid ----

  private fun sampleMedia(): List<ChatItem> {
    val trail = fixture("ava-trail.jpg"); val sunset = fixture("sam-sunset.jpg")
    val clip = fixture("hike-clip.mp4"); val clipPreview = fixture("hike-clip-preview.jpg")
    val list = mutableListOf<ChatItem>()
    for (i in 0 until 11) {
      val id = 100L + i
      list += when (i % 3) {
        0 -> media(id, install(trail, "g-trail-" + i + ".jpg"), MsgContent.MCImage("", b64(trail)))
        1 -> media(id, install(sunset, "g-sunset-" + i + ".jpg"), MsgContent.MCImage("", b64(sunset)))
        else -> media(id, install(clip, "g-clip-" + i + ".mp4"), MsgContent.MCVideo("", b64(clipPreview), 2))
      }
    }
    // A view once photo: must stay a placeholder in the grid.
    list[4] = media(104L, install(sunset, "g-viewonce.jpg"), MsgContent.MCImage("", b64(sunset)), timed = CITimed(KeylineViewOnce.FALLBACK_TTL_SECONDS, null))
    return list.sortedByDescending { it.meta.itemTs }
  }

  @Test fun media_screen_shows_vertical_grid_and_total_size() {
    val items = sampleMedia()
    assertTrue("fixture must be view once", items.first { it.id == 104L }.isViewOnceLocked())
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(Contact.sampleData), chatItems = emptyList())
    rule.setContent {
      SimpleXTheme(darkTheme = true) {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          ModalView(close = {}) { KeylineMediaTabs(chat, items, emptyList(), emptyList()) }
        }
      }
    }
    rule.waitForIdle()
    rule.mainClock.advanceTimeBy(1500)
    rule.waitForIdle()
    Thread.sleep(800)
    rule.waitForIdle()

    val expected = keylineMediaSizeText(keylineMediaTotalBytes(items))
    rule.onNodeWithTag("kl-media-total-size").assertTextEquals(expected)
    rule.onNodeWithTag("kl-media-grid").assertIsDisplayed()

    fun b(id: Long) = rule.onNodeWithTag("kl-media-thumb-" + id, useUnmergedTree = true).getUnclippedBoundsInRoot()
    val ids = items.map { it.id }
    val first = b(ids[0]); val second = b(ids[1]); val third = b(ids[2]); val fourth = b(ids[3])
    val w = first.right - first.left; val h = first.bottom - first.top
    // Square and larger than the old 64 dp thumbnails; three columns fill the width.
    assertEquals("square", w.value, h.value, 1.5f)
    assertTrue("larger than 64 dp, was " + w, w > 100.dp)
    val screen = rule.onRoot().getUnclippedBoundsInRoot()
    val screenW = (screen.right - screen.left).value
    assertTrue("3 columns fill the width", w.value * 3 + 8f >= screenW)
    // Same row for the first three, next item starts a new row below.
    assertEquals(first.top.value, second.top.value, 1f)
    assertEquals(first.top.value, third.top.value, 1f)
    assertTrue(second.left > first.left && third.left > second.left)
    assertTrue("fourth item is below, not beside", fourth.top > first.bottom - 1.dp)
    assertEquals(first.left.value, fourth.left.value, 1f)
    // Grid starts below the status bar / app bar.
    assertTrue(first.top > 24.dp)

    rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
    val v = rule.activity.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
    File(out, "media-grid-RENDER.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    println("total size shown: " + expected)
  }
}
