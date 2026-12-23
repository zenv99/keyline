package chat.simplex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.test.core.app.ApplicationProvider
import chat.simplex.app.WaHarness.Cfg
import chat.simplex.app.WaHarness.Preset
import chat.simplex.common.platform.RecorderInterface
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.*
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Pictures of the new voice states, drawn by the app's real SendMsgView and ComposeVoiceView under Robolectric on the computer
 * (NOT a phone: fonts, haptics and the real window system differ). Written only when KEYLINE_SCREENSHOT_DIR is set, so the normal suite skips it.
 * Each picture is the bottom of the screen with a label. The swipe-up lock hint is a separate window; it is added to the picture when the
 * window list can be read.
 */
abstract class Keyline2237WaRenderBase(private val widthLabel: String, private val fontScale: Float) {
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }
  @After fun tearDown() { WaHarness.disarm(); VoiceCapture.active.value = null; RecorderInterface.stopRecording = null }

  private val states: List<Pair<String, (Boolean) -> Cfg>> = listOf(
    "1 hold" to { d -> Cfg(Preset.Holding, dark = d, fontScale = fontScale, mic = VoiceMicState(VoiceMicPhase.Holding)) },
    "2 sliding left" to { d -> Cfg(Preset.Holding, dark = d, fontScale = fontScale, mic = VoiceMicState(VoiceMicPhase.Holding, 0f, 55f)) },
    "3 sliding up" to { d -> Cfg(Preset.Holding, dark = d, fontScale = fontScale, mic = VoiceMicState(VoiceMicPhase.Holding, 40f, 0f)) },
    "4 locked" to { d -> Cfg(Preset.Locked, dark = d, fontScale = fontScale) },
    "5 paused" to { d -> Cfg(Preset.Paused, dark = d, fontScale = fontScale) },
    "6 draft after a call" to { d -> Cfg(Preset.Draft, dark = d, fontScale = fontScale) },
    "7 quick tap" to { d -> Cfg(Preset.Idle, dark = d, fontScale = fontScale, hint = VoiceHint.HoldToRecord) },
  )

  private fun popups(scene: WaHarness.Scene): List<Pair<View, IntArray>> = runCatching {
    val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
    @Suppress("UNCHECKED_CAST") val all = g.javaClass.getMethod("getWindowViews").invoke(g) as List<View>
    all.filter { it !== scene.act.window.decorView && it.width > 0 }.map { v -> v to IntArray(2).also { v.getLocationOnScreen(it) } }
  }.getOrDefault(emptyList())

  @Test fun render_all_states() {
    val out = System.getenv("KEYLINE_SCREENSHOT_DIR")
    Assume.assumeTrue("set KEYLINE_SCREENSHOT_DIR to write the pictures", out != null)
    val dir = File(out!!).also { it.mkdirs() }
    for (dark in listOf(false, true)) for ((name, cfg) in states) {
      val s = WaHarness.build(cfg(dark))
      val full = s.bitmap()
      val c = Canvas(full)
      for ((v, at) in popups(s)) { c.save(); c.translate(at[0].toFloat(), at[1].toFloat()); v.draw(c); c.restore() }
      val cropH = (330 * s.density).toInt().coerceAtMost(full.height)
      val head = (34 * s.density).toInt()
      val img = Bitmap.createBitmap(full.width, cropH + head, Bitmap.Config.ARGB_8888)
      val ic = Canvas(img)
      ic.drawColor(Color.WHITE)
      val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 12 * s.density }
      ic.drawText("Computer render: $name, ${if (dark) "dark" else "light"}, $widthLabel", 6 * s.density, 22 * s.density, p)
      ic.drawBitmap(full, android.graphics.Rect(0, full.height - cropH, full.width, full.height), android.graphics.Rect(0, head, full.width, head + cropH), null)
      val file = File(dir, "wa-$widthLabel-${if (dark) "dark" else "light"}-${name.replace(' ', '-')}.png")
      file.outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
      s.dispose(); VoiceCapture.active.value = null
    }
  }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline2237WaRender411 : Keyline2237WaRenderBase("411dp", 1f)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w320dp-h640dp-xhdpi")
class Keyline2237WaRender320Font2 : Keyline2237WaRenderBase("320dp-font-2.0", 2f)
