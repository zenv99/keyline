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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.KeylineHoldToRecordPanel
import chat.simplex.common.views.helpers.AttachmentOption
import chat.simplex.common.views.helpers.ChooseAttachmentView
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Production attach-sheet camera idle, and hold-to-record recording / cancel panels. RENDER / UNTESTED on device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline224CameraHoldRender {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-224-renders").apply { mkdirs() }

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
  }

  private fun shot(name: String, content: @Composable () -> Unit): Bitmap {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() }
      }
    }
    repeat(16) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(80)) }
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
    val top = if (name.contains("idle")) (h * 0.55f).toInt() else (h * 0.18f).toInt()
    val band = (h - top).coerceAtLeast(160).coerceAtMost(h - 2)
    val t = top.coerceIn(0, h - 2)
    val crop = Bitmap.createBitmap(bmp, 0, t, w, (band).coerceAtMost(h - t))
    File(out, "$name-crop.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val zoom = Bitmap.createScaledBitmap(crop, crop.width * 2, crop.height * 2, false)
    File(out, "$name-zoom.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun camera_hold_idle() {
    shot("2.2.4-camera-hold-idle-RENDER") {
      Column(Modifier.fillMaxWidth().background(Color(0xFF0B0E14))) {
        ChooseAttachmentView(
          attachmentOption = remember { mutableStateOf<AttachmentOption?>(null) },
          hide = {},
          applySystemInsets = false
        )
      }
    }
  }

  @Test fun camera_hold_recording() {
    shot("2.2.4-camera-hold-recording-RENDER") {
      Box(Modifier.fillMaxWidth().background(Color(0xFF0B0E14))) {
        KeylineHoldToRecordPanel(elapsedMs = 3_200, cancelArmed = false)
      }
    }
  }

  @Test fun camera_hold_cancel() {
    shot("2.2.4-camera-hold-cancel-RENDER") {
      Box(Modifier.fillMaxWidth().background(Color(0xFF0B0E14))) {
        KeylineHoldToRecordPanel(elapsedMs = 1_800, cancelArmed = true)
      }
    }
  }
}
