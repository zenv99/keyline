package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.VoicePeaks
import chat.simplex.common.views.chat.VoiceWaveform
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** Same-clip before (blob: min height = bar width, linear normalize) vs after (thin floor + perceptual contrast). RENDER/UNTESTED. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineVoiceWaveform224Render {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun rawSpeech(n: Int, seed: Float): FloatArray = FloatArray(n) { i ->
    val t = i / (n - 1f)
    val env = sin(Math.PI * t).toFloat()
    val syl = abs(sin(t * 23f + seed)) * (0.45f + 0.55f * abs(sin(t * 5.3f + seed * 2)))
    val pause = if (t in 0.44f..0.50f) 0.15f else 1f
    (0.06f + 0.92f * env * syl * pause).coerceIn(0.06f, 1f)
  }

  private fun linearNorm(levels: FloatArray): FloatArray {
    val min = 0.06f
    val top = levels.maxOrNull() ?: return levels
    if (top <= min) return FloatArray(levels.size) { min }
    return FloatArray(levels.size) { i ->
      val t = ((levels[i] - min) / (top - min)).coerceIn(0f, 1f)
      (min + (1f - min) * t).coerceIn(min, 1f)
    }
  }

  @Composable private fun LegacyBlobWaveform(bars: FloatArray, modifier: Modifier) {
    val color = Color(0xFF2EFF9A)
    Canvas(modifier) {
      val barW = 3.dp.toPx()
      val gap = 2.dp.toPx()
      val count = VoicePeaks.barsThatFit(size.width, barW, gap).coerceAtMost(bars.size)
      if (count <= 0) return@Canvas
      val used = count * barW + (count - 1) * gap
      val x0 = (size.width - used) / 2f
      val r = CornerRadius(barW / 2f, barW / 2f)
      for (i in 0 until count) {
        val x = x0 + i * (barW + gap)
        val h = max(barW, size.height * bars[i])
        drawRoundRect(color, Offset(x, (size.height - h) / 2f), Size(barW, h), r)
      }
    }
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent { SimpleXTheme(darkTheme = true) {
      Column(Modifier.fillMaxSize().background(Color(0xFF0B0E14))) { content() }
    } }
    repeat(16) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun same_clip_before_after() {
    val raw = rawSpeech(96, 0.3f)
    val before = linearNorm(raw)
    val after = VoicePeaks.normalize(raw)
    shot("2.2.4-voice-waveform-before-after-RENDER") {
      Text("RENDER · same clip · before (blob) vs after (per-bar) · UNTESTED on device",
        color = Color(0xFFECF2FF), fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(12.dp))
      Text("Before — min bar = bar width, linear levels", color = Color(0xFF9AA0A6), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
      Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Color(0xFF141923), RoundedCornerShape(16.dp)).padding(16.dp)) {
        LegacyBlobWaveform(before, Modifier.fillMaxWidth().height(36.dp))
      }
      Spacer(Modifier.height(24.dp))
      Text("After — thin floor + contrast, same clip", color = Color(0xFF9AA0A6), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
      Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Color(0xFF141923), RoundedCornerShape(16.dp)).padding(16.dp)) {
        VoiceWaveform(
          peaks = after,
          progress = 0f,
          playedColor = Color(0xFF2EFF9A),
          unplayedColor = Color(0xFF2EFF9A),
          playheadColor = Color(0xFFECF2FF),
          showPlayhead = false,
          contentDescription = "after",
          modifier = Modifier.fillMaxWidth().height(36.dp)
        )
      }
    }
  }
}
