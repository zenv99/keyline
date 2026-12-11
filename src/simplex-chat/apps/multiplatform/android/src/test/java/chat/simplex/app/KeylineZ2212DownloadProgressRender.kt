package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.simplex.common.model.*
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.ChatView
import chat.simplex.common.views.chat.item.CIImageView
import chat.simplex.common.views.chat.item.CIVideoView
import chat.simplex.common.views.chat.item.ImageGalleryProvider
import chat.simplex.common.views.chat.ProviderMedia
import org.junit.Assume
import org.junit.Before
import chat.simplex.common.platform.androidAppContext
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/** RENDER: image and video bubbles while the file is accepted (not started) or downloading. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineZ2212DownloadProgressRender {
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  private fun preview(): String {
    val b = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
    b.eraseColor(android.graphics.Color.rgb(60, 90, 80))
    val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, o)
    return android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
  }

  private val provider = object : ImageGalleryProvider {
    override val initialIndex: Int get() = 0
    override val totalMediaSize = mutableStateOf(0)
    override fun getMedia(index: Int): ProviderMedia? = null
    override fun currentPageChanged(index: Int) {}
    override fun scrollToStart() {}
    override fun onDismiss(index: Int) {}
  }

  private fun file(status: CIFileStatus) = CIFile.getSample(fileId = 5, fileStatus = status, filePath = null)

  @Test fun render_downloading_bubbles() {
    Assume.assumeTrue(out != null)
    val img = preview()
    val states = listOf(
      "accepted, not started" to CIFileStatus.RcvAccepted,
      "downloading 40%" to CIFileStatus.RcvTransfer(4, 10),
    )
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val act = controller.get()
    act.setContent {
      SimpleXTheme {
        Column(Modifier.fillMaxSize().background(Color(0xFF101418)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          for ((label, st) in states) {
            Text("Video, $label", color = Color.White, fontSize = 14.sp)
            Box(Modifier.width(260.dp)) { CIVideoView(img, 12, file(st), { provider }, mutableStateOf(false), receiveFile = {}) }
            Text("Image, $label", color = Color.White, fontSize = 14.sp)
            Box(Modifier.width(260.dp)) { CIImageView(img, file(st), { provider }, mutableStateOf(false), smallView = false, receiveFile = {}) }
          }
        }
      }
    }
    // run a fixed number of queued tasks: the progress spinners animate forever, so idle()/idleFor() never finish
    repeat(400) { shadowOf(Looper.getMainLooper()).runOneTask() }
    // advance the clock so the indeterminate spinners are drawn as visible arcs, not their tiny start dot
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(350))
    repeat(400) { shadowOf(Looper.getMainLooper()).runOneTask() }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    controller.pause().stop().destroy() // stop the endless progress spinners so later tests are not held up
    File(out, "2.2.12-download-progress-bubbles.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
