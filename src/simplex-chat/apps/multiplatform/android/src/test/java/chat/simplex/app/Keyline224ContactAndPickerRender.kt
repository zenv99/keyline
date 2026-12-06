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

/** Production ChatInfoLayout and view-once send picker. RENDER / UNTESTED on device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h2400dp-night-xxhdpi")
class Keyline224ContactAndPickerRender {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-224-renders").apply { mkdirs() }

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    val notes = File.createTempFile("kl-notes-render-", ".v1"); notes.writeText("")
    KeylineNotes.resetForTest(notes)
    val stars = File.createTempFile("kl-starred-render-", ".v1"); stars.writeText("")
    KeylineStarred.resetForTest(stars)
  }

  private fun fixtureFile(name: String): File {
    val fromEnv = File(System.getenv("KEYLINE_MEDIA_FIXTURES") ?: "media-fixtures", name)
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


  private fun shot(name: String, content: @Composable () -> Unit): Bitmap {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
          Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() }
        }
      }
    }
    repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    cropZoom(bmp, name)
    return bmp
  }

  private fun cropZoom(bmp: Bitmap, name: String) {
    val w = bmp.width
    val h = bmp.height
    if (w < 8 || h < 8) return
    val top = (h * 0.22f).toInt().coerceIn(0, h - 2)
    val band = (h * 0.42f).toInt().coerceAtLeast(200).coerceAtMost(h - top)
    val crop = Bitmap.createBitmap(bmp, 0, top, w, band)
    File(out, "$name-rows-crop.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val zoom = Bitmap.createScaledBitmap(crop, crop.width * 2, crop.height * 2, false)
    File(out, "$name-rows-zoom.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
    if (name.contains("contact-info")) {
      // Media strip sits under the call buttons / Notes on the tall board.
      val mTop = (h * 0.18f).toInt().coerceIn(0, h - 2)
      val mBand = (h * 0.22f).toInt().coerceAtLeast(180).coerceAtMost(h - mTop)
      val media = Bitmap.createBitmap(bmp, 0, mTop, w, mBand)
      File(out, "$name-notes-media-crop.png").outputStream().use { media.compress(Bitmap.CompressFormat.PNG, 100, it) }
      val mediaZ = Bitmap.createScaledBitmap(media, media.width * 2, media.height * 2, false)
      File(out, "$name-notes-media-zoom.png").outputStream().use { mediaZ.compress(Bitmap.CompressFormat.PNG, 100, it) }
      val bTop = (h * 0.82f).toInt().coerceIn(0, h - 2)
      val bBand = (h - bTop).coerceAtLeast(120)
      val bottom = Bitmap.createBitmap(bmp, 0, bTop, w, bBand)
      File(out, "$name-block-crop.png").outputStream().use { bottom.compress(Bitmap.CompressFormat.PNG, 100, it) }
      val bottomZ = Bitmap.createScaledBitmap(bottom, bottom.width * 2, bottom.height * 2, false)
      File(out, "$name-block-zoom.png").outputStream().use { bottomZ.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
  }

  @Config(qualifiers = "w411dp-h3600dp-night-xxhdpi")
  @Test fun production_contact_info_ava() {
    val contact = Contact.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "", shortDescr = null)
    )
    val trail = fixtureFile("ava-trail.jpg")
    val sunset = fixtureFile("sam-sunset.jpg")
    val clip = fixtureFile("hike-clip.mp4")
    val clipPreview = fixtureFile("hike-clip-preview.jpg")
    val trailItem = ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(11L, Clock.System.now(), "", CIStatus.RcvRead()),
      content = CIContent.RcvMsgContent(msgContent = MsgContent.MCImage("", previewBase64(trail))),
      reactions = listOf(),
      file = installAppFile(trail, "ava-trail.jpg", sent = false)
    )
    val sunsetItem = ChatItem(
      chatDir = CIDirection.DirectSnd(),
      meta = CIMeta.getSample(13L, Clock.System.now(), "", CIStatus.SndSent(SndCIStatusProgress.Complete)),
      content = CIContent.SndMsgContent(msgContent = MsgContent.MCImage("", previewBase64(sunset))),
      reactions = listOf(),
      file = installAppFile(sunset, "sam-sunset.jpg", sent = true)
    )
    val videoItem = ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(14L, Clock.System.now(), "", CIStatus.RcvRead()),
      content = CIContent.RcvMsgContent(msgContent = MsgContent.MCVideo("", previewBase64(clipPreview), 2)),
      reactions = listOf(),
      file = installAppFile(clip, "hike-clip.mp4", sent = false)
    )
    val linkItem = ChatItem(
      chatDir = CIDirection.DirectRcv(),
      meta = CIMeta.getSample(12L, Clock.System.now(), "https://example.com/hike", CIStatus.RcvRead()),
      content = CIContent.RcvMsgContent(msgContent = MsgContent.MCText("https://example.com/hike")),
      reactions = listOf()
    )
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = listOf(trailItem, sunsetItem, videoItem, linkItem))
    KeylineNotes.set(chat.id, "Prefers morning calls")
    KeylineStarred.toggle(chat.id, 11L, "Photo")
    val stats = ConnectionStats(
      connAgentVersion = 7,
      rcvQueuesInfo = listOf(RcvQueueInfo("smp://AAAA@relay-a.demo.invalid", QueueStatus.Active, null, false, SubscriptionStatus.Active)),
      sndQueuesInfo = listOf(SndQueueInfo("smp://BBBB@relay-b.demo.invalid", QueueStatus.Active, null)),
      ratchetSyncState = RatchetSyncState.Ok, ratchetSyncSupported = true, subStatus = SubscriptionStatus.Active
    )
    shot("2.2.4-contact-info-ava-production-RENDER") {
      ChatInfoLayout(
        chat = chat, contact = contact, currentUser = User.sampleData,
        sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
        chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
        connStats = remember { mutableStateOf(stats) }, customUserProfile = null, localAlias = "", connectionCode = "123",
        developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
        switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
        verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) }
      )
    }
  }

  @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
  @Test fun production_view_once_picker() {
    shot("2.2.4-view-once-picker-production-RENDER") {
      Column(Modifier.fillMaxWidth().background(Color(0xFF0B0E14))) {
        ComposeImageView(
          media = ComposePreview.MediaPreview(
            images = listOf(previewBase64(fixtureFile("ava-trail.jpg"))),
            content = listOf(UploadContent.SimpleImage(URI("file:///tmp/preview.png")))
          ),
          cancelImages = {},
          cancelEnabled = true,
          mediaTtl = remember { mutableStateOf(null) },
          timedAllowed = true
        )
      }
    }
  }
}
