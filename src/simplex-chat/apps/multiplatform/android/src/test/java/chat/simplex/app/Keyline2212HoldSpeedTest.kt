package chat.simplex.app

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import chat.simplex.common.views.chat.item.HoldToSpeedUp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** KeyLine 2.2.12: press and hold a playing video for 2x, release for 1x; a swipe or a second finger does not start 2x. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline2212HoldSpeedTest {
  private val speeds = mutableListOf<Float>()
  private var playing = true
  private val hold = HoldToSpeedUp(slop = 20f, isPlaying = { playing }, setSpeed = { speeds += it }, holdMs = 400)

  private var t = SystemClock.uptimeMillis()
  private fun ev(action: Int, x: Float = 100f, y: Float = 100f) {
    val e = MotionEvent.obtain(t, t, action, x, y, 0)
    hold.onTouch(e); e.recycle()
  }
  private fun idle(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); t += ms }

  @Test fun hold_goes_2x_and_release_goes_back_to_1x() {
    ev(MotionEvent.ACTION_DOWN); idle(200)
    assertTrue(speeds.isEmpty())
    idle(300)
    assertEquals(listOf(2f), speeds)
    ev(MotionEvent.ACTION_UP)
    assertEquals(listOf(2f, 1f), speeds)
  }

  @Test fun a_short_tap_does_not_change_speed() {
    ev(MotionEvent.ACTION_DOWN); idle(100); ev(MotionEvent.ACTION_UP); idle(600)
    assertTrue(speeds.isEmpty())
  }

  @Test fun moving_like_a_swipe_cancels_the_hold() {
    ev(MotionEvent.ACTION_DOWN); ev(MotionEvent.ACTION_MOVE, 100f, 200f); idle(600)
    assertTrue(speeds.isEmpty())
    ev(MotionEvent.ACTION_UP)
    assertTrue(speeds.isEmpty())
  }

  @Test fun a_second_finger_ends_2x() {
    ev(MotionEvent.ACTION_DOWN); idle(500)
    assertEquals(listOf(2f), speeds)
    ev(MotionEvent.ACTION_POINTER_DOWN)
    assertEquals(listOf(2f, 1f), speeds)
  }

  @Test fun a_paused_video_does_not_speed_up() {
    playing = false
    ev(MotionEvent.ACTION_DOWN); idle(600)
    assertTrue(speeds.isEmpty())
  }
}
