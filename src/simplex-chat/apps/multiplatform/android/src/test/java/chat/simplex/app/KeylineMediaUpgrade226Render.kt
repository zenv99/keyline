package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import android.util.Base64
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.ChatInfoLayout
import chat.simplex.common.views.chat.SendReceipts
import chat.simplex.common.views.chat.ComposeImageView
import chat.simplex.common.views.chat.ComposePreview
import chat.simplex.common.views.chat.KeylineNotes
import chat.simplex.common.views.chat.KeylineStarred
import chat.simplex.common.views.chat.KeylineContactMedia
import chat.simplex.common.views.chat.KeylineStarredItems
import chat.simplex.common.views.chat.KeylineStarredMessagesView
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.UploadContent
import kotlinx.datetime.Clock
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.URI

/**
 * 2.2.6 media-survives-update RENDER (not a device). The contact screen after an app update: the chat list holds only the
 * last message (a text) as its preview; the photos, video and link are in the chat database.
 * "before" = 2.2.5 behaviour (list built from the preview only); "after" = 2.2.6 (list read from the database).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h3600dp-night-xxhdpi")
class KeylineMediaUpgrade226Render {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "/workspace/keyline-226-notes/screenshots").apply { mkdirs() }

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    val notes = File.createTempFile("kl-notes-render-", ".v1"); notes.writeText("")
    KeylineNotes.resetForTest(notes)
    val stars = File.createTempFile("kl-starred-render-", ".v1"); stars.writeText("")
    KeylineStarred.resetForTest(stars)
  }

  @org.junit.After fun tearDown() {
    KeylineContactMedia.dbFetchForTest = null; KeylineStarredItems.dbFetchForTest = null
  }

  private fun fixtureFile(name: String): File {
    val fromEnv = File("/workspace/keyline-224-renders/media-fixtures", name)
    if (fromEnv.isFile) return fromEnv
    val url = javaClass.classLoader.getResource("media-fixtures/$name")
      ?: error("missing test fixture media-fixtures/$name")
    val outFile = File(androidAppContext.cacheDir, name)
    url.openStream().use { input -> outFile.outputStream().use { input.copyTo(it) } }
    return outFile
  }


  private fun previewBase64(file: File): String =
    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)

  private fun installAppFile(src: File, name: String, sent: Boolean): CIFile {
    appFilesDir.mkdirs()
    val dest = File(appFilesDir, name)
    src.copyTo(dest, overwrite = true)
    return CIFile.getSample(
      fileId = name.hashCode().toLong() and 0x7fffffff,
      fileName = name,
      fileSize = dest.length(),
      filePath = name,
      fileStatus = if (sent) CIFileStatus.SndComplete else CIFileStatus.RcvComplete
    )
  }


  private fun shot(name: String, rounds: Int = 40, content: @Composable () -> Unit): Bitmap {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
          Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() }
        }
      }
    }
    // Real sleeps too: the media list is loaded on Dispatchers.IO and posted back to the main looper.
    repeat(rounds) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)); Thread.sleep(25) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return bmp
  }


  private fun crop(bmp: Bitmap, name: String) {
    val h = bmp.height; val w = bmp.width
    val top = (h * 0.12f).toInt(); val band = (h * 0.20f).toInt().coerceAtMost(h - top)
    val c = Bitmap.createBitmap(bmp, 0, top, w, band)
    File(out, "$name-crop.png").outputStream().use { c.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val z = Bitmap.createScaledBitmap(c, c.width * 2, c.height * 2, false)
    File(out, "$name-zoom.png").outputStream().use { z.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun render(name: String, afterFix: Boolean) {
    val contact = Contact.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "", shortDescr = null)
    )
    val trail = fixtureFile("ava-trail.jpg"); val sunset = fixtureFile("sam-sunset.jpg")
    val clip = fixtureFile("hike-clip.mp4"); val clipPreview = fixtureFile("hike-clip-preview.jpg")
    val now = Clock.System.now()
    fun at(s: Int) = kotlinx.datetime.Instant.fromEpochSeconds(now.epochSeconds - 600 + s)
    val trailItem = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(11L, at(1), "", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCImage("", previewBase64(trail))), reactions = listOf(), file = installAppFile(trail, "ava-trail.jpg", sent = false))
    val sunsetItem = ChatItem(CIDirection.DirectSnd(), CIMeta.getSample(13L, at(2), "", CIStatus.SndSent(SndCIStatusProgress.Complete)),
      CIContent.SndMsgContent(MsgContent.MCImage("", previewBase64(sunset))), reactions = listOf(), file = installAppFile(sunset, "sam-sunset.jpg", sent = true))
    val videoItem = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(14L, at(3), "", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCVideo("", previewBase64(clipPreview), 2)), reactions = listOf(), file = installAppFile(clip, "hike-clip.mp4", sent = false))
    val linkItem = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(15L, at(4), "https://example.com/hike", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCText("https://example.com/hike")), reactions = listOf())
    val lastText = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(16L, at(5), "See you at six", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCText("See you at six")), reactions = listOf())
    val db = listOf(trailItem, sunsetItem, videoItem, linkItem, lastText)
    // After a restart the chat list entry only carries the last message.
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = listOf(lastText))
    KeylineContactMedia.dbFetchForTest = { _, tag ->
      if (!afterFix) emptyList() else when (tag) {
        MsgContentTag.Image -> db.filter { it.content.msgContent is MsgContent.MCImage }
        MsgContentTag.Video -> db.filter { it.content.msgContent is MsgContent.MCVideo }
        null -> db
        else -> emptyList()
      }
    }
    // Robolectric does not reliably draw a frame after the screen's LaunchedEffect finishes, so the render runs the same
    // production loader first; the screen then opens with that list (KeylineContactMedia.cached), as on a reopen.
    kotlinx.coroutines.runBlocking { KeylineContactMedia.load(chat) }
    shot(name) {
      ChatInfoLayout(
        chat = chat, contact = contact, currentUser = User.sampleData,
        sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
        chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
        connStats = remember { mutableStateOf<ConnectionStats?>(null) }, customUserProfile = null, localAlias = "", connectionCode = "123",
        developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
        switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
        verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) }
      )
    }.also { crop(it, name) }
  }

  @Test fun before_225_after_update() = render("226-media-upgrade-before-225-RENDER", afterFix = false)
  @Test fun after_226_after_update() = render("226-media-upgrade-after-226-RENDER", afterFix = true)

  /** Starred messages after an update: the star list survives; the starred texts come from the database. */
  private fun renderStarred(name: String, afterFix: Boolean) {
    val contact = Contact.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "", shortDescr = null)
    )
    val now = Clock.System.now()
    fun at(s: Int) = kotlinx.datetime.Instant.fromEpochSeconds(now.epochSeconds - 600 + s)
    fun txt(id: Long, t: String, s: Int) = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(id, at(s), t, CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCText(t)), reactions = listOf())
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = listOf(txt(30L, "See you at six", 9)))
    // Starred before the update; message 21 was edited afterwards ("Meet at 6" -> "Meet at 7 at the trail head").
    KeylineStarred.toggle(chat.id, 20L, "Trail map is in the car")
    KeylineStarred.toggle(chat.id, 21L, "Meet at 6")
    val db = listOf(txt(20L, "Trail map is in the car", 1), txt(21L, "Meet at 7 at the trail head", 2), txt(30L, "See you at six", 9))
    KeylineStarredItems.dbFetchForTest = { _, _ -> if (afterFix) db else emptyList() }
    kotlinx.coroutines.runBlocking { KeylineStarredItems.load(chat, KeylineStarred.entries(chat.id)) } // same reason as in render()
    shot(name) { KeylineStarredMessagesView(chat) }.also { cropTop(it, name) }
  }

  private fun cropTop(bmp: Bitmap, name: String) {
    val c = Bitmap.createBitmap(bmp, 0, 0, bmp.width, (bmp.height * 0.45f).toInt())
    File(out, "$name-crop.png").outputStream().use { c.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val z = Bitmap.createScaledBitmap(c, c.width * 2, c.height * 2, false)
    File(out, "$name-zoom.png").outputStream().use { z.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
  @Test fun starred_before_225_after_update() = renderStarred("226-starred-upgrade-before-225-RENDER", afterFix = false)
  @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
  @Test fun starred_after_226_after_update() = renderStarred("226-starred-upgrade-after-226-RENDER", afterFix = true)
}
