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
import chat.simplex.common.views.chat.ProviderMedia
import chat.simplex.common.views.chat.item.CIImageView
import chat.simplex.common.views.chat.item.CIVideoView
import chat.simplex.common.views.chat.item.ImageGalleryProvider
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

/** RENDER: view-once photo/video cards while the file is waiting for a tap, accepted, or downloading. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineViewOnce2222Render {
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

  private fun file(status: CIFileStatus, id: Long) = CIFile.getSample(fileId = id, fileStatus = status, filePath = null)

  @androidx.compose.runtime.Composable
  private fun row(label: String, content: @androidx.compose.runtime.Composable () -> Unit) {
    Column {
      Text(label, color = Color.White, fontSize = 14.sp)
      Spacer(Modifier.height(6.dp))
      content()
    }
  }

  @Test fun render_view_once_download_states() {
    Assume.assumeTrue(out != null)
    val img = preview()
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val act = controller.get()
    act.setContent {
      SimpleXTheme {
        Column(Modifier.fillMaxSize().background(Color(0xFF101418)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
          Text("KeyLine 2.2.22 test: view-once download", color = Color.White, fontSize = 18.sp)
          row("Video, not downloaded yet (tap to get)") {
            CIVideoView(img, 20, file(CIFileStatus.RcvInvitation, 1), { provider }, mutableStateOf(false), receiveFile = {}, viewOncePending = true, viewOnceLabel = "5 seconds")
          }
          row("Video, tapped, starting") {
            CIVideoView(img, 20, file(CIFileStatus.RcvAccepted, 2), { provider }, mutableStateOf(false), receiveFile = {}, viewOncePending = true, viewOnceLabel = "5 seconds")
          }
          row("Video, downloading 42%") {
            CIVideoView(img, 20, file(CIFileStatus.RcvTransfer(42, 100), 3), { provider }, mutableStateOf(false), receiveFile = {}, viewOncePending = true, viewOnceLabel = "5 seconds")
          }
          row("Photo, downloading 42%") {
            CIImageView(img, file(CIFileStatus.RcvTransfer(42, 100), 4), { provider }, mutableStateOf(false), smallView = false, receiveFile = {}, viewOncePending = true, viewOnceLabel = "View once")
          }
          row("Video, ready (tap to open)") {
            CIVideoView(img, 20, file(CIFileStatus.RcvComplete, 5), { provider }, mutableStateOf(false), receiveFile = {}, viewOncePending = true, viewOnceLabel = "5 seconds")
          }
        }
      }
    }
    repeat(400) { shadowOf(Looper.getMainLooper()).runOneTask() }
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(350))
    repeat(400) { shadowOf(Looper.getMainLooper()).runOneTask() }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "1-view-once-downloading.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
