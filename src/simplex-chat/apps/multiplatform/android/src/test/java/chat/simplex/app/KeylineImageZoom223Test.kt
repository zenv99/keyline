package chat.simplex.app

import chat.simplex.common.views.chat.item.ImageZoomState
import org.junit.Assert.*
import org.junit.Test

/** 2.2.3: full-screen image zoom and pan rules (pure logic). View 1000 x 2000 px. */
class KeylineImageZoom223Test {
  private fun state(aspect: Float? = null) = ImageZoomState().apply { setLayout(1000f, 2000f, aspect) }

  @Test fun scale_one_never_moves_and_hands_the_drag_to_the_pager() {
    val s = state()
    assertFalse(s.onGesture(0f, 0f, 120f, 0f, 1f))
    assertFalse(s.onGesture(0f, 0f, -120f, 30f, 1f))
    assertEquals(0f, s.offsetX, 0f); assertEquals(0f, s.offsetY, 0f); assertEquals(1f, s.scale, 0f)
  }

  @Test fun pan_stays_inside_the_picture() {
    val s = state()
    assertTrue(s.onGesture(0f, 0f, 0f, 0f, 3f))
    assertEquals(3f, s.scale, 0.0001f)
    assertEquals(1000f, s.maxOffsetX(), 0.001f)   // (1000*3 - 1000) / 2
    assertTrue(s.onGesture(0f, 0f, 900f, 0f, 1f))
    assertEquals(900f, s.offsetX, 0.001f)
    assertTrue(s.onGesture(0f, 0f, 900f, 0f, 1f))  // only 100 px left to the edge: still used
    assertEquals(1000f, s.offsetX, 0.001f)          // never past the edge
    assertTrue(s.onGesture(0f, 0f, 0f, 5000f, 1f))
    assertEquals(s.maxOffsetY(), s.offsetY, 0.001f)
  }

  @Test fun at_the_edge_the_drag_goes_to_the_pager_but_the_other_way_still_pans() {
    val s = state()
    s.onGesture(0f, 0f, 0f, 0f, 3f)
    s.onGesture(0f, 0f, 5000f, 0f, 1f)               // at the left edge of the picture (picture moved right)
    assertEquals(s.maxOffsetX(), s.offsetX, 0.001f)
    assertFalse("drag further right at the left edge: pager", s.onGesture(0f, 0f, 80f, 0f, 1f))
    assertEquals(s.maxOffsetX(), s.offsetX, 0.001f)
    assertTrue("drag back left: pan", s.onGesture(0f, 0f, -80f, 0f, 1f))
    assertEquals(s.maxOffsetX() - 80f, s.offsetX, 0.001f)
  }

  @Test fun zooming_out_brings_the_picture_back_inside_its_bounds() {
    val s = state()
    s.onGesture(0f, 0f, 0f, 0f, 5f)
    s.onGesture(0f, 0f, -9000f, 0f, 1f)              // far right part of the picture
    assertEquals(-s.maxOffsetX(), s.offsetX, 0.001f)
    s.onGesture(0f, 0f, 0f, 0f, 0.4f)                // pinch out to 2x
    assertEquals(2f, s.scale, 0.0001f)
    assertTrue(Math.abs(s.offsetX) <= s.maxOffsetX() + 0.001f)
    s.onGesture(0f, 0f, 0f, 0f, 0.1f)                // back to 1x: centered again
    assertEquals(1f, s.scale, 0f); assertEquals(0f, s.offsetX, 0f); assertEquals(0f, s.offsetY, 0f)
  }

  @Test fun small_picture_stays_centered() {
    val s = state(aspect = 2f)                        // wide picture: 1000 x 500 inside the 1000 x 2000 view
    s.onGesture(0f, 0f, 0f, 0f, 2f)                   // 2000 x 1000 on screen: wider than the view, shorter than it
    assertEquals(500f, s.maxOffsetX(), 0.001f)
    assertEquals(0f, s.maxOffsetY(), 0.001f)
    assertTrue(s.onGesture(0f, 0f, 200f, 0f, 1f))
    assertEquals(200f, s.offsetX, 0.001f)
    assertFalse("a vertical drag cannot move a picture that is shorter than the view", s.onGesture(0f, 0f, 0f, 700f, 1f))
    assertEquals("no vertical movement while it is shorter than the view", 0f, s.offsetY, 0f)
  }

  @Test fun zoom_keeps_the_point_under_the_fingers_in_place() {
    val s = state()
    val cx = 200f; val cy = -300f                     // fingers, relative to the view centre
    // picture point under the fingers before zooming (scale 1, no offset) is (cx, cy)
    s.onGesture(cx, cy, 0f, 0f, 2f)
    assertEquals(cx, s.offsetX + s.scale * cx, 0.001f)
    assertEquals(cy, s.offsetY + s.scale * cy, 0.001f)
    // zoom again with other fingers: the point under them stays put too
    val px = (150f - s.offsetX) / s.scale; val py = (400f - s.offsetY) / s.scale
    s.onGesture(150f, 400f, 0f, 0f, 1.5f)
    assertEquals(150f, s.offsetX + s.scale * px, 0.01f)
    assertEquals(400f, s.offsetY + s.scale * py, 0.01f)
  }

  @Test fun scale_is_limited() {
    val s = state()
    s.onGesture(0f, 0f, 0f, 0f, 100f)
    assertEquals(20f, s.scale, 0f)
    s.onGesture(0f, 0f, 0f, 0f, 0.001f)
    assertEquals(1f, s.scale, 0f)
  }

  @Test fun rotation_reclamps() {
    val s = state()
    s.onGesture(0f, 0f, 0f, 0f, 2f)
    s.onGesture(0f, 0f, 9000f, 0f, 1f)
    s.setLayout(400f, 300f, null)
    assertTrue(Math.abs(s.offsetX) <= s.maxOffsetX() + 0.001f)
  }

  @Test fun double_tap_zooms_around_tap_point_and_resets() {
    val s = state()
    s.toggleDoubleTap(200f, -300f)
    assertEquals(ImageZoomState.DOUBLE_TAP_SCALE, s.scale, 0.001f)
    assertTrue("offsetX shifts opposite tapX", s.offsetX < 0f)
    assertTrue("offsetY shifts opposite tapY", s.offsetY > 0f)
    assertTrue(Math.abs(s.offsetX) <= s.maxOffsetX() + 0.001f)
    assertTrue(Math.abs(s.offsetY) <= s.maxOffsetY() + 0.001f)
    // second double-tap resets to 1x centered
    s.toggleDoubleTap(0f, 0f)
    assertEquals(1f, s.scale, 0.001f)
    assertEquals(0f, s.offsetX, 0.001f)
    assertEquals(0f, s.offsetY, 0.001f)
  }
}
