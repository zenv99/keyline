package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import chat.simplex.common.views.chat.item.gallerySwipeDismiss
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** KeyLine 2.2.12: real touch events through the real swipe-to-close modifier; saves the mid-drag picture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2212GallerySwipeRender {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: (System.getProperty("java.io.tmpdir") + "/keyline-2212-renders")).apply { mkdirs() }
  private val green = Color(0xFF3C6B57)

  private class Rig(val act: ComponentActivity, var closed: Boolean = false, var scale: Float = 1f)

  private fun rig(scale: Float = 1f): Rig {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val r = Rig(act, scale = scale)
    act.setContent {
      Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().gallerySwipeDismiss({ r.scale }, { r.closed = true }).background(green))
      }
    }
    idle()
    return r
  }

  private fun idle(ms: Long = 120, times: Int = 10) = repeat(times) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }

  private var t = SystemClock.uptimeMillis()
  private fun send(r: Rig, action: Int, x: Float, y: Float) {
    t += 16
    val e = MotionEvent.obtain(t - 16, t, action, x, y, 0)
    r.act.window.decorView.dispatchTouchEvent(e)
    e.recycle()
    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
  }

  private fun drag(r: Rig, dx: Float, dy: Float, steps: Int = 12) {
    val w = r.act.window.decorView.width / 2f
    val h = r.act.window.decorView.height / 2f
    send(r, MotionEvent.ACTION_DOWN, w, h)
    for (i in 1..steps) send(r, MotionEvent.ACTION_MOVE, w + dx * i / steps, h + dy * i / steps)
  }

  private fun shot(r: Rig, name: String): Bitmap {
    val v = r.act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return bmp
  }

  private fun isGreenish(px: Int) = android.graphics.Color.green(px) > android.graphics.Color.red(px) + 20

  @Test fun swipe_down_moves_and_fades_then_a_long_drag_closes() {
    val r = rig()
    val v = r.act.window.decorView
    assertTrue("rest: the picture is on screen", isGreenish(shot(r, "2.2.12-gallery-swipe-0-rest").getPixel(v.width / 2, 40)))
    drag(r, 0f, v.height * 0.30f)
    val mid = shot(r, "2.2.12-gallery-swipe-1-mid-drag")
    assertFalse("mid-drag: the top of the screen is empty, the picture moved down", isGreenish(mid.getPixel(v.width / 2, 40)))
    assertTrue("mid-drag: the picture is still there lower", android.graphics.Color.green(mid.getPixel(v.width / 2, v.height * 3 / 4)) > 0)
    assertFalse("not closed before the finger is lifted", r.closed)
    send(r, MotionEvent.ACTION_UP, v.width / 2f, v.height * 0.8f)
    idle()
    assertTrue("a drag past the distance closes", r.closed)
  }

  @Test fun a_short_drag_springs_back() {
    val r = rig()
    val v = r.act.window.decorView
    drag(r, 0f, v.height * 0.06f)
    send(r, MotionEvent.ACTION_UP, v.width / 2f, v.height * 0.56f)
    idle()
    assertFalse(r.closed)
    assertTrue("back at rest", isGreenish(shot(r, "2.2.12-gallery-swipe-2-sprung-back").getPixel(v.width / 2, 40)))
  }

  @Test fun sideways_drag_and_zoomed_page_do_not_move_it() {
    val r = rig()
    val v = r.act.window.decorView
    drag(r, v.width * 0.4f, 20f)
    assertTrue("sideways: untouched", isGreenish(shot(r, "2.2.12-gallery-swipe-3-sideways").getPixel(v.width / 2, 40)))
    send(r, MotionEvent.ACTION_UP, v.width * 0.9f, v.height / 2f + 20f)
    val z = rig(scale = 2f)
    drag(z, 0f, v.height * 0.3f)
    assertTrue("zoomed: untouched", isGreenish(shot(z, "2.2.12-gallery-swipe-4-zoomed").getPixel(v.width / 2, 40)))
    send(z, MotionEvent.ACTION_UP, v.width / 2f, v.height * 0.8f)
    idle()
    assertFalse(z.closed)
  }
}
