package chat.simplex.common.views.chat.item

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * KeyLine 2.2.12: swipe up or down to close a full-screen picture or video (the gesture every gallery has).
 * Upstream SimpleX has none, so this follows the usual Compose pattern: watch the pointer in the Initial pass, take the
 * drag only when it is a single finger moving mainly up or down on a page that is not zoomed, move and fade the
 * content with the finger, then close past a distance or a fling, else spring back. Horizontal drags (the pager),
 * pinch and a zoomed picture's pan never reach this code's drag, so zoom, paging and video controls keep working.
 */
object GallerySwipeDismiss {
  /** Close when dragged further than this fraction of the height. */
  const val DISTANCE_FRACTION = 0.2f
  /** Or when released faster than this (px/s) and dragged a little in that direction. */
  const val FLING_PX_PER_S = 1500f
  const val MIN_FLING_DRAG_PX = 24f
  /** The content is fully faded after this fraction of the height. */
  const val FADE_FRACTION = 0.6f

  /** Decided once, when the finger first moves past the touch slop: take the gesture only if mainly vertical and not zoomed. */
  fun takesGesture(totalX: Float, totalY: Float, zoomScale: Float): Boolean =
    zoomScale <= 1.001f && abs(totalY) > abs(totalX) * 1.2f

  fun shouldClose(dragPx: Float, velocityPx: Float, heightPx: Float): Boolean {
    if (heightPx <= 0f) return false
    if (abs(dragPx) >= heightPx * DISTANCE_FRACTION) return true
    return abs(velocityPx) >= FLING_PX_PER_S && abs(dragPx) >= MIN_FLING_DRAG_PX && sign(velocityPx) == sign(dragPx)
  }

  /** 1 at rest, down to 0 as the drag reaches [FADE_FRACTION] of the height. */
  fun alpha(dragPx: Float, heightPx: Float): Float =
    if (heightPx <= 0f) 1f else 1f - (abs(dragPx) / (heightPx * FADE_FRACTION)).coerceIn(0f, 1f)
}

/**
 * Wraps a full-screen viewer. [zoomScale] is read when a gesture starts (1 = not zoomed); [onClose] runs after the close animation.
 */
@Composable
fun Modifier.gallerySwipeDismiss(zoomScale: () -> Float, onClose: () -> Unit): Modifier {
  var dragY by remember { mutableStateOf(0f) }
  var heightPx by remember { mutableStateOf(0f) }
  val scope = rememberCoroutineScope()
  val zoom = rememberUpdatedState(zoomScale)
  val close = rememberUpdatedState(onClose)
  fun release(velocity: Float, cancelled: Boolean) {
    val from = dragY
    val closeIt = !cancelled && GallerySwipeDismiss.shouldClose(from, velocity, heightPx)
    scope.launch {
      val target = if (closeIt) (if (from < 0f) -heightPx else heightPx) else 0f
      animate(from, target, animationSpec = tween(if (closeIt) 150 else 180)) { v, _ -> dragY = v }
      if (closeIt) close.value()
    }
  }
  return this
    .onSizeChanged { heightPx = it.height.toFloat() }
    .pointerInput(Unit) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var total = Offset.Zero
        var mode = 0 // 0 undecided, 1 dragging, 2 not ours
        do {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          if (event.changes.count { it.pressed } > 1) {
            if (mode == 1) release(0f, cancelled = true)
            mode = 2
          }
          if (mode == 2) continue
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (change.isConsumed && mode == 0) { mode = 2; continue }
          val delta = change.positionChange()
          total += delta
          tracker.addPosition(change.uptimeMillis, change.position)
          if (mode == 0 && total.getDistance() > viewConfiguration.touchSlop) {
            if (GallerySwipeDismiss.takesGesture(total.x, total.y, zoom.value())) { mode = 1; dragY = total.y } else mode = 2
          } else if (mode == 1) {
            dragY += delta.y
          }
          if (mode == 1) change.consume()
        } while (event.changes.any { it.pressed })
        if (mode == 1) release(tracker.calculateVelocity().y, cancelled = false)
      }
    }
    .graphicsLayer {
      translationY = dragY
      alpha = GallerySwipeDismiss.alpha(dragY, heightPx)
    }
}
