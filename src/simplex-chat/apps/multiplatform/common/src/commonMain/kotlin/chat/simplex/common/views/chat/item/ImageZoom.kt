package chat.simplex.common.views.chat.item

import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.abs
import kotlin.math.max

/**
 * Zoom and pan state of one page of the full-screen gallery.
 *
 * The page is drawn centered in the view and scaled around the view centre; (offsetX, offsetY) is the translation in pixels.
 * Rules: the picture can only be panned inside its own bounds, a picture smaller than the view stays centered,
 * pinch zooms around the fingers, and a drag is only used (consumed) while it can still move the picture,
 * so the pager changes page only at scale 1 or when the picture is already at that edge.
 */
@Stable
class ImageZoomState {
  var scale by mutableStateOf(1f)
    private set
  var offsetX by mutableStateOf(0f)
    private set
  var offsetY by mutableStateOf(0f)
    private set
  var viewWidth = 0f
    private set
  var viewHeight = 0f
    private set
  /** width / height of the picture shown with ContentScale.Fit, or null when it fills the view (video) */
  var contentAspect: Float? = null
    private set

  fun setLayout(width: Float, height: Float, aspect: Float?) {
    viewWidth = width
    viewHeight = height
    contentAspect = aspect?.takeIf { it > 0f && it.isFinite() }
    clamp()
  }

  fun reset() {
    scale = 1f
    offsetX = 0f
    offsetY = 0f
  }

  private fun contentWidth(): Float {
    val a = contentAspect ?: return viewWidth
    if (viewHeight <= 0f) return viewWidth
    return if (a > viewWidth / viewHeight) viewWidth else viewHeight * a
  }

  private fun contentHeight(): Float {
    val a = contentAspect ?: return viewHeight
    if (viewWidth <= 0f) return viewHeight
    return if (a > viewWidth / viewHeight) viewWidth / a else viewHeight
  }

  /** Largest allowed |offsetX| at the given scale: 0 while the picture is not wider than the view (it stays centered). */
  fun maxOffsetX(atScale: Float = scale): Float = max(0f, (contentWidth() * atScale - viewWidth) / 2f)

  fun maxOffsetY(atScale: Float = scale): Float = max(0f, (contentHeight() * atScale - viewHeight) / 2f)

  private fun clamp() {
    offsetX = offsetX.coerceIn(-maxOffsetX(), maxOffsetX())
    offsetY = offsetY.coerceIn(-maxOffsetY(), maxOffsetY())
  }

  /**
   * Applies one pinch/pan step. [centroidX] and [centroidY] are the finger centre relative to the view centre, in pixels.
   * Returns true when the gesture was used and must be consumed so that the pager does not also see it.
   */
  fun onGesture(centroidX: Float, centroidY: Float, panX: Float, panY: Float, zoom: Float): Boolean {
    val oldScale = scale
    val newScale = (oldScale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
    val z = newScale / oldScale
    // keep the picture point under the fingers where it is, then follow the fingers
    val nx = (centroidX - z * (centroidX - offsetX) + panX).coerceIn(-maxOffsetX(newScale), maxOffsetX(newScale))
    val ny = (centroidY - z * (centroidY - offsetY) + panY).coerceIn(-maxOffsetY(newScale), maxOffsetY(newScale))
    val scaling = zoom != 1f
    val horizontal = abs(panX) >= abs(panY)
    val moved = if (horizontal) abs(nx - offsetX) > EPS else abs(ny - offsetY) > EPS
    val use = scaling || (newScale > 1f && moved)
    if (use) {
      scale = newScale
      offsetX = nx
      offsetY = ny
    }
    return use
  }

  companion object {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 20f
    private const val EPS = 0.01f
  }
}

/** Pinch to zoom and drag to pan [state]; the picture is drawn with the matching graphics layer. */
fun Modifier.imageZoomable(state: ImageZoomState, contentAspect: Float?): Modifier =
  this
    .onSizeChanged { state.setLayout(it.width.toFloat(), it.height.toFloat(), contentAspect) }
    .pointerInput(state) {
      detectImageZoomPan { centroid, pan, zoom ->
        state.onGesture(centroid.x - size.width / 2f, centroid.y - size.height / 2f, pan.x, pan.y, zoom)
      }
    }
    .graphicsLayer {
      scaleX = state.scale
      scaleY = state.scale
      translationX = state.offsetX
      translationY = state.offsetY
    }

private suspend fun PointerInputScope.detectImageZoomPan(onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Boolean) {
  awaitEachGesture {
    var zoom = 1f
    var pan = Offset.Zero
    var pastTouchSlop = false
    val touchSlop = viewConfiguration.touchSlop
    awaitFirstDown(requireUnconsumed = false)
    do {
      val event = awaitPointerEvent()
      val canceled = event.changes.any { it.isConsumed }
      if (!canceled) {
        val zoomChange = event.calculateZoom()
        val panChange = event.calculatePan()
        if (!pastTouchSlop) {
          zoom *= zoomChange
          pan += panChange
          val zoomMotion = abs(1 - zoom) * event.calculateCentroidSize(useCurrent = false)
          if (zoomMotion > touchSlop || pan.getDistance() > touchSlop) pastTouchSlop = true
        }
        if (pastTouchSlop && (zoomChange != 1f || panChange != Offset.Zero)) {
          if (onGesture(event.calculateCentroid(useCurrent = false), panChange, zoomChange)) {
            event.changes.forEach { if (it.positionChanged()) it.consume() }
          }
        }
      }
    } while (!canceled && event.changes.any { it.pressed })
  }
}
