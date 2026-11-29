package chat.simplex.app

import android.graphics.*
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import chat.simplex.common.views.chat.item.ImageZoomState
import chat.simplex.common.views.chat.item.imageZoomable
import chat.simplex.common.views.helpers.detectTransformGestures
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.absoluteValue

/**
 * 2.2.3: real touch events (pinch, drag) sent through a real HorizontalPager holding two zoomable pictures.
 * "legacy" is a copy of the 2.2.2 zoom code, so the same finger movements run against old and new.
 * Pictures are drawn test images (demo names Ava and Sam), not device screenshots: these are RENDER images, UNTESTED on a real device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineImageZoom223Render {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  private class Legacy {
    var scale by mutableStateOf(1f); var tx by mutableStateOf(0f); var ty by mutableStateOf(0f)
    var viewWidth by mutableStateOf(0); var allowTranslate by mutableStateOf(true)
  }

  private fun picture(name: String, c1: Int, c2: Int): Bitmap {
    val b = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
    val cv = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = LinearGradient(0f, 0f, 1600f, 1000f, c1, c2, Shader.TileMode.CLAMP)
    cv.drawRect(0f, 0f, 1600f, 1000f, p); p.shader = null
    p.color = 0x59FFFFFF
    for (x in 0..1600 step 200) cv.drawRect(x.toFloat() - 2, 0f, x + 2f, 1000f, p)
    for (y in 0..1000 step 200) cv.drawRect(0f, y.toFloat() - 2, 1600f, y + 2f, p)
    p.color = 0xFFFFFFFF.toInt(); p.textSize = 260f; p.typeface = Typeface.DEFAULT_BOLD
    cv.drawText(name, 110f, 560f, p)
    p.textSize = 70f
    cv.drawText("LEFT", 20f, 80f, p)
    cv.drawText("RIGHT", 1600f - 260f, 80f, p)
    p.color = 0xFFFFD54F.toInt(); cv.drawRect(0f, 0f, 1600f, 14f, p); cv.drawRect(0f, 986f, 1600f, 1000f, p)
    p.color = 0xFFFF5252.toInt(); cv.drawRect(0f, 0f, 14f, 1000f, p); p.color = 0xFF69F0AE.toInt(); cv.drawRect(1586f, 0f, 1600f, 1000f, p)
    return b
  }

  private class Harness(val legacy: Boolean) {
    lateinit var act: ComponentActivity
    lateinit var pager: PagerState
    val zoom = mutableMapOf<Int, ImageZoomState>()
    val old = mutableMapOf<Int, Legacy>()
    private var t = 0L
    val w get() = act.window.decorView.width
    val h get() = act.window.decorView.height
    fun idle(ms: Long = 150) = repeat((ms / 50).toInt().coerceAtLeast(1)) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }

    val diag = mutableListOf<String>()
    /** moves a parent of the picture saw: still free (nobody used them, so a pager would take them) or already consumed by the picture */
    var free = 0
    var used = 0
    fun resetCounts() { free = 0; used = 0 }
    fun settle() { idle(1200); var n = 0; while (pager.isScrollInProgress && n++ < 60) idle(100) }
    fun pagerInfo() = diag.takeLast(3).joinToString(" | ") + " ## page=${pager.currentPage} target=${pager.targetPage} fraction=${pager.currentPageOffsetFraction} scrolling=${pager.isScrollInProgress}"

    private fun send(downTime: Long, action: Int, pts: List<PointF>, actionIndex: Int = 0) {
      val props = pts.indices.map { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
      val coords = pts.map { MotionEvent.PointerCoords().apply { x = it.x; y = it.y; pressure = 1f; size = 1f } }.toTypedArray()
      val a = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
      t = SystemClock.uptimeMillis()
      val ev = MotionEvent.obtain(downTime, t, a, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
      val handled = act.window.decorView.dispatchTouchEvent(ev); ev.recycle()
      if (!handled || action == MotionEvent.ACTION_DOWN) diag.add("a=$action handled=$handled slop=${android.view.ViewConfiguration.get(act).scaledTouchSlop} dens=${act.resources.displayMetrics.density} w=$w h=$h")
      idle(16)
    }

    /** one finger from (x0,y0) to (x1,y1) */
    fun drag(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 12) {
      val dt = SystemClock.uptimeMillis()
      send(dt, MotionEvent.ACTION_DOWN, listOf(PointF(x0, y0)))
      for (i in 1..steps) send(dt, MotionEvent.ACTION_MOVE, listOf(PointF(x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps)))
      send(dt, MotionEvent.ACTION_UP, listOf(PointF(x1, y1)))
      settle()
    }

    /** two fingers, centred on (cx,cy), horizontal, half distance d0 -> d1 */
    fun pinch(cx: Float, cy: Float, d0: Float, d1: Float, steps: Int = 14) {
      val dt = SystemClock.uptimeMillis()
      send(dt, MotionEvent.ACTION_DOWN, listOf(PointF(cx - d0, cy)))
      send(dt, MotionEvent.ACTION_POINTER_DOWN, listOf(PointF(cx - d0, cy), PointF(cx + d0, cy)), 1)
      for (i in 1..steps) { val d = d0 + (d1 - d0) * i / steps; send(dt, MotionEvent.ACTION_MOVE, listOf(PointF(cx - d, cy), PointF(cx + d, cy))) }
      send(dt, MotionEvent.ACTION_POINTER_UP, listOf(PointF(cx - d1, cy), PointF(cx + d1, cy)), 1)
      send(dt, MotionEvent.ACTION_UP, listOf(PointF(cx - d1, cy)))
      settle()
    }

    val scale get() = if (legacy) old[pager.currentPage]!!.scale else zoom[pager.currentPage]!!.scale
    val offsetX get() = if (legacy) old[pager.currentPage]!!.tx else zoom[pager.currentPage]!!.offsetX
    /** largest |offsetX| that keeps the picture covering the view width (picture fills the width at scale 1) */
    val maxOffsetX get() = w * (scale - 1f).coerceAtLeast(0f) / 2f
  }

  private fun harness(legacy: Boolean): Harness {
    val hn = Harness(legacy)
    val pics = listOf(picture("Ava", 0xFF1565C0.toInt(), 0xFF00897B.toInt()), picture("Sam", 0xFFE65100.toInt(), 0xFFAD1457.toInt()))
    hn.act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    hn.act.setContent {
      hn.pager = rememberPagerState(initialPage = 1) { 2 }
      HorizontalPager(state = hn.pager) { page ->
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
          awaitPointerEventScope {
            var start = Offset.Zero
            while (true) {
              val e = awaitPointerEvent()
              if (e.changes.size == 1 && e.changes[0].changedToDown()) start = e.changes[0].position
              // moves before the touch slop is passed belong to nobody yet
              val moving = e.changes.filter { it.positionChangeIgnoreConsumed() != Offset.Zero && (it.position - start).getDistance() > viewConfiguration.touchSlop }
              if (moving.any { !it.isConsumed }) hn.free++ else if (moving.isNotEmpty()) hn.used++
            }
          }
        }) {
          val bmp = pics[page]
          val modifier = if (legacy) {
            val st = remember { Legacy().also { hn.old[page] = it } }
            Modifier
              .onGloballyPositioned { st.viewWidth = it.size.width }
              .graphicsLayer(scaleX = st.scale, scaleY = st.scale, translationX = st.tx, translationY = st.ty)
              .pointerInput(Unit) {
                detectTransformGestures({ st.allowTranslate }, onGesture = { _, pan, gestureZoom, _ ->
                  st.scale = (st.scale * gestureZoom).coerceIn(1f, 20f)
                  st.allowTranslate = st.viewWidth * (st.scale - 1f) - ((st.tx + pan.x * st.scale).absoluteValue * 2) > 0
                  if (st.scale > 1 && st.allowTranslate) { st.tx += pan.x * st.scale; st.ty += pan.y * st.scale }
                  else if (st.allowTranslate) { st.tx = 0f; st.ty = 0f }
                })
              }
              .fillMaxSize()
          } else {
            val st = remember { ImageZoomState().also { hn.zoom[page] = it } }
            Modifier.imageZoomable(st, bmp.width.toFloat() / bmp.height).fillMaxSize()
          }
          Image(bmp.asImageBitmap(), null, modifier, contentScale = ContentScale.Fit)
        }
      }
    }
    hn.idle(1000)
    return hn
  }

  private fun snap(hn: Harness, name: String) {
    if (out == null) return
    val v = hn.act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun log(s: String) { out?.let { File(it, "zoom-log.txt").appendText(s + "\n") } }

  /** pinch in at the right of centre, pan hard to the right edge, then pinch back out to a smaller zoom (bug 1) */
  private fun bug1(hn: Harness, tag: String) {
    val cx = hn.w * 0.6f; val cy = hn.h * 0.5f
    snap(hn, "$tag-0-start")
    hn.pinch(cx, cy, hn.w * 0.06f, hn.w * 0.24f)             // about 4x
    snap(hn, "$tag-1-zoomed")
    log("$tag after zoom: scale=${hn.scale} offsetX=${hn.offsetX} max=${hn.maxOffsetX} page=${hn.pager.currentPage}")
    hn.drag(hn.w * 0.8f, cy, hn.w * 0.1f, cy)                // finger left: show the right part of the picture
    hn.drag(hn.w * 0.8f, cy, hn.w * 0.1f, cy)
    hn.drag(hn.w * 0.8f, cy, hn.w * 0.1f, cy)
    snap(hn, "$tag-2-right-edge")
    log("$tag at right edge: scale=${hn.scale} offsetX=${hn.offsetX} max=${hn.maxOffsetX} page=${hn.pager.currentPage}")
    hn.pinch(hn.w * 0.5f, cy, hn.w * 0.24f, hn.w * 0.09f)    // pinch back out to about 1.5x
    snap(hn, "$tag-3-zoomed-out")
    log("$tag after zoom out: scale=${hn.scale} offsetX=${hn.offsetX} max=${hn.maxOffsetX} page=${hn.pager.currentPage}")
  }

  @Test fun old_bug1_and_bug2() {
    val hn = harness(true)
    bug1(hn, "before")
    // bug 2: drag right (finger right = show the left part again) while zoomed
    val cy = hn.h * 0.5f
    hn.resetCounts()
    hn.drag(hn.w * 0.3f, cy, hn.w * 0.6f, cy)
    snap(hn, "before-4-drag-right")
    log("before after drag right: scale=${hn.scale} offsetX=${hn.offsetX} page=${hn.pager.currentPage} (started on page 1) used=${hn.used} left-for-pager=${hn.free}")
  }

  @Test fun new_bug1_and_bug2_and_edge_handoff() {
    val hn = harness(false)
    bug1(hn, "after")
    assertEquals(1, hn.pager.currentPage)
    assertTrue("picture inside bounds after zoom out", hn.offsetX.absoluteValue <= hn.maxOffsetX + 1f)
    val s = hn.zoom[1]!!
    assertEquals("centered vertically (picture is shorter than the view)", 0f, s.offsetY, 0.5f)
    val cy = hn.h * 0.5f
    // bug 2: drag right while zoomed and not at the left edge: pans the picture, same page
    val before = hn.offsetX
    hn.resetCounts()
    hn.drag(hn.w * 0.3f, cy, hn.w * 0.45f, cy)
    assertTrue("the picture used the drag (${hn.used} used)", hn.used > 0)
    assertEquals("nothing left for the pager", 0, hn.free)
    snap(hn, "after-4-drag-right")
    assertEquals("still on the same picture", 1, hn.pager.currentPage)
    assertTrue("picture moved right", hn.offsetX > before + 1f)
    log("after drag right: scale=${hn.scale} offsetX=${hn.offsetX} max=${hn.maxOffsetX} page=${hn.pager.currentPage}")
    // small drags right until the left edge is reached: always the same picture
    var guard = 0
    while (hn.offsetX < hn.maxOffsetX - 1f && guard++ < 20) {
      hn.drag(hn.w * 0.4f, cy, hn.w * 0.4f + 100f, cy, steps = 8)
      assertEquals("same picture while the picture can still move", 1, hn.pager.currentPage)
    }
    assertEquals(hn.maxOffsetX, hn.offsetX, 1f)
    snap(hn, "after-5-left-edge")
    // at the left edge a further drag right is not used by the picture: it is left for the pager
    hn.resetCounts()
    hn.drag(hn.w * 0.2f, cy, hn.w * 0.8f, cy)
    snap(hn, "after-6-previous-picture")
    assertEquals("nothing used at the edge", 0, hn.used)
    assertTrue("left for the pager (${hn.free} moves)", hn.free > 0)
    log("after edge drag: page=${hn.pager.currentPage}")
  }

  @Test fun scale_one_swipes_pager_and_zoom_resets_to_centered() {
    val hn = harness(false)
    val cy = hn.h * 0.5f
    hn.drag(hn.w * 0.2f, cy, hn.w * 0.8f, cy)
    assertEquals("scale 1: nothing used", 0, hn.used)
    assertTrue("scale 1: the swipe is left for the pager", hn.free > 0)
    log("scale 1 swipe: " + hn.pagerInfo())
    hn.pinch(hn.w * 0.5f, cy, hn.w * 0.06f, hn.w * 0.2f)
    hn.pinch(hn.w * 0.5f, cy, hn.w * 0.3f, hn.w * 0.03f)
    assertEquals(1f, hn.scale, 0.001f)
    assertEquals(0f, hn.offsetX, 0.5f)
  }
}
