package chat.simplex.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.openKeylineMediaFullSize
import chat.simplex.common.views.helpers.ModalManager
import chat.simplex.common.views.helpers.openProfilePhoto
import kotlinx.datetime.Instant
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

/**
 * 2.2.7 RENDER (Robolectric, not a device): what opens on Ava's phone when she taps Sam's photo under Contact > Media, or Sam's profile photo.
 * before = v2.2.6 (KL_RENDER_PHASE=before, ChatInfoImage.kt from aaf119b): a Media tap opened the message preview (core makes it about 14 KB: JPEG quality 20, about 0.35 bit per pixel;
 *          approximated here with Android's encoder, since the core library does not run under Robolectric).
 * after  = 2.2.7: a Media tap opens the received file in the upstream full-screen gallery; profile photos fill the screen width.
 * Both runs also open Sam's profile photo full screen (protocol limit 12,500 bytes as a data URI, so about 460 px).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineMediaFullSize227Render {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "build/keyline-renders-227").apply { mkdirs() }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext(); ModalManager.fullscreen.closeModals() }
  @After fun tearDown() { ModalManager.fullscreen.closeModals() }

  private fun fixture(name: String): File {
    val url = javaClass.classLoader.getResource("media-fixtures/$name") ?: error("missing media-fixtures/$name")
    val f = File(androidAppContext.cacheDir, name)
    url.openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
    return f
  }

  /** Like the core's data-URI fit: about [maxBytes] of base64 JPEG at quality 20 (0.35 bit per pixel target). */
  private fun corePreview(src: File, maxBytes: Int): String {
    val b = BitmapFactory.decodeFile(src.path)
    val target = 0.75 * (maxBytes - 23)
    var px = 8 * target / 0.35
    while (true) {
      val scale = sqrt(px / (b.width.toDouble() * b.height)).coerceAtMost(1.0)
      val s = Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
      val bo = ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 20, bo)
      val uri = "data:image/jpg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
      if (uri.length <= maxBytes) { println("preview ${s.width}x${s.height} ${uri.length} bytes"); return uri }
      px *= 0.85
    }
  }

  private fun shot(name: String): Bitmap {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) { Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { ModalManager.fullscreen.showInView() } } }
    repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)); Thread.sleep(20) }
    val v = act.window.decorView
    var bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    // v2.2.6 decoded the photo on Dispatchers.IO (Base64AsyncImage); give that decode time to land before drawing again.
    var tries = 0
    while (coveredWidth(bmp) == 0f && tries++ < 30) {
      Thread.sleep(100); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150))
      bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
      v.draw(android.graphics.Canvas(bmp))
    }
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    // 3x zoom of a 200 px square in the middle, to check sharpness by eye
    val c = Bitmap.createBitmap(bmp, bmp.width / 2 - 100, bmp.height / 2 - 100, 200, 200)
    File(out, "$name-zoom.png").outputStream().use { Bitmap.createScaledBitmap(c, 600, 600, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
    return bmp
  }

  /** "before" renders run with ChatInfoImage.kt from v2.2.6 (aaf119b) checked out; "after" with this branch. */
  private val phase = System.getenv("KL_RENDER_PHASE") ?: "after"

  /** On Ava's phone: Sam's chat with one photo Sam sent (received, file on the phone). */
  private fun samPhoto(): Triple<ChatItem, Chat, List<ChatItem>> {
    val src = fixture("sam-sunset.jpg")
    appFilesDir.mkdirs(); src.copyTo(File(appFilesDir, "sam-sunset.jpg"), overwrite = true)
    val file = CIFile.getSample(fileId = 11, fileName = "sam-sunset.jpg", fileSize = src.length(), filePath = "sam-sunset.jpg", fileStatus = CIFileStatus.RcvComplete)
    val ci = ChatItem(CIDirection.DirectRcv(), CIMeta.getSample(11L, Instant.fromEpochSeconds(1_764_000_000), "", CIStatus.RcvRead()),
      CIContent.RcvMsgContent(MsgContent.MCImage("", corePreview(src, 14000))), reactions = listOf(), file = file)
    val sam = Contact.sampleData.copy(localDisplayName = "Sam", profile = LocalProfile.sampleData.copy(displayName = "Sam", fullName = ""))
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(sam), chatItems = listOf(ci))
    return Triple(ci, chat, listOf(ci))
  }

  /** Sam's profile photo: cropped square, then fitted to the 12,500-byte limit. */
  private fun samProfilePhoto(): String {
    val b = BitmapFactory.decodeFile(fixture("sam-sunset.jpg").path); val side = minOf(b.width, b.height)
    val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
    val f = File(androidAppContext.cacheDir, "sam-square.jpg").also { f -> f.outputStream().use { sq.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    return corePreview(f, 12500)
  }

  /** Share of the screen width covered by picture pixels (non-black) on the middle row. */
  private fun coveredWidth(b: Bitmap): Float {
    val y = b.height / 2
    val lit = (0 until b.width).count { x -> val c = b.getPixel(x, y); (c shr 16 and 0xff) + (c shr 8 and 0xff) + (c and 0xff) > 30 }
    return lit.toFloat() / b.width
  }

  @Test fun c_profile_photo_full_screen() {
    openProfilePhoto(samProfilePhoto())
    val w = coveredWidth(shot("227-profile-photo-$phase-RENDER"))
    println("profile photo covers ${(w * 100).toInt()}% of the width ($phase)")
    if (phase == "after") assertTrue("profile photo must fill the screen width, got $w", w > 0.95f)
  }

  @Test fun b_contact_media_photo_tap() {
    val (ci, chat, media) = samPhoto()
    if (phase == "before") openProfilePhoto((ci.content.msgContent as MsgContent.MCImage).image) // what v2.2.6 did on a Media tap
    else assertTrue(openKeylineMediaFullSize(ci, chat, media))
    val b = shot("227-media-photo-$phase-RENDER")
    println("media photo covers ${(coveredWidth(b) * 100).toInt()}% of the width ($phase)")
  }
}
