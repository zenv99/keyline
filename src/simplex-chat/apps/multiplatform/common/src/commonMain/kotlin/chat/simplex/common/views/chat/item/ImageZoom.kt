package chat.simplex.common.views.chat.item

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max

/**
 * Zoom and pan state of one page of the full-screen gallery.
 *
 * The page is drawn centered in the view and scaled around the view centre; (offsetX, offsetY) is the translation in pixels.
 * Rules: the picture can only be panned inside its own bounds, a picture smaller than the view stays centered,
 * pinch zooms around the fingers, double-tap toggles 1x <-> 2.5x centered on the tap point, and a drag is only used (consumed)
 * while it can still move the picture, so the pager changes page only at scale 1 or when the picture is already at that edge.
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

  internal fun setTransform(newScale: Float, newX: Float, newY: Float) {
    scale = newScale.coerceIn(MIN_SCALE, MAX_SCALE)
    offsetX = newX.coerceIn(-maxOffsetX(scale), maxOffsetX(scale))
    offsetY = newY.coerceIn(-maxOffsetY(scale), maxOffsetY(scale))
  }

  /** Target (scale, offsetX, offsetY) for a double-tap at ([tapX], [tapY]) relative to the view centre. */
  fun doubleTapTarget(tapX: Float, tapY: Float): Triple<Float, Float, Float> {
    if (scale > DOUBLE_TAP_RESET_THRESHOLD) return Triple(1f, 0f, 0f)
    val targetScale = DOUBLE_TAP_SCALE.coerceIn(MIN_SCALE, MAX_SCALE)
    val nx = (-tapX * (targetScale - 1f)).coerceIn(-maxOffsetX(targetScale), maxOffsetX(targetScale))
    val ny = (-tapY * (targetScale - 1f)).coerceIn(-maxOffsetY(targetScale), maxOffsetY(targetScale))
    return Triple(targetScale, nx, ny)
  }

  /** Immediately applies a double-tap zoom toggle at ([tapX], [tapY]) relative to the view centre. */
  fun toggleDoubleTap(tapX: Float, tapY: Float) {
    val (ns, nx, ny) = doubleTapTarget(tapX, tapY)
    setTransform(ns, nx, ny)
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
    const val DOUBLE_TAP_SCALE = 2.5f
    const val DOUBLE_TAP_RESET_THRESHOLD = 1.05f
    private const val EPS = 0.01f
  }
}

/**
 * Pinch to zoom, double-tap to zoom (1x <-> 2.5x centered on tap), drag to pan [state], and optional single-tap /
 * long-press callbacks; the picture is drawn with the matching graphics layer.
 *
 * Taps are tracked inside the same pan loop (never with detectTapGestures, which consumes the finger-down and
 * makes the pan loop treat the drag as cancelled, so a zoomed drag leaked to the pager).
 */
@Composable
fun Modifier.imageZoomable(
  state: ImageZoomState,
  contentAspect: Float?,
  onTap: (() -> Unit)? = null,
  onLongPress: (() -> Unit)? = null,
): Modifier {
  val scope = rememberCoroutineScope()
  val latestTap = rememberUpdatedState(onTap)
  val latestLongPress = rememberUpdatedState(onLongPress)
  return this
    .onSizeChanged { state.setLayout(it.width.toFloat(), it.height.toFloat(), contentAspect) }
    .pointerInput(state) {
      detectImageZoomPan(
        scope = scope,
        onGesture = { centroid, pan, zoom ->
          state.onGesture(centroid.x - size.width / 2f, centroid.y - size.height / 2f, pan.x, pan.y, zoom)
        },
        onTap = { latestTap.value?.invoke() },
        onLongPress = { latestLongPress.value?.invoke() },
        longPressEnabled = { latestLongPress.value != null },
        onDoubleTap = { tap ->
          val fromS = state.scale
          val fromX = state.offsetX
          val fromY = state.offsetY
          val (toS, toX, toY) = state.doubleTapTarget(tap.x - size.width / 2f, tap.y - size.height / 2f)
          scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(1f, animationSpec = tween(200)) {
              val t = value
              state.setTransform(
                fromS + (toS - fromS) * t,
                fromX + (toX - fromX) * t,
                fromY + (toY - fromY) * t,
              )
            }
          }
        },
      )
    }
    .graphicsLayer {
      scaleX = state.scale
      scaleY = state.scale
      translationX = state.offsetX
      translationY = state.offsetY
    }
}

private suspend fun PointerInputScope.detectImageZoomPan(
  scope: kotlinx.coroutines.CoroutineScope,
  onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Boolean,
  onTap: () -> Unit,
  onLongPress: () -> Unit,
  longPressEnabled: () -> Boolean,
  onDoubleTap: (Offset) -> Unit,
) {
  var lastTapUpTime = -1L
  var lastTapPos = Offset.Zero
  var pendingSingleTap: kotlinx.coroutines.Job? = null
  awaitEachGesture {
    var zoom = 1f
    var pan = Offset.Zero
    var pastTouchSlop = false
    val touchSlop = viewConfiguration.touchSlop
    val down = awaitFirstDown(requireUnconsumed = false)
    val downPos = down.position
    val downTime = down.uptimeMillis
    var lastPos = downPos
    var lastTime = downTime
    var multiTouch = false
    var movedAway = false
    var longPressed = false
    var canceled = false
    while (true) {
      // Only wait with a timeout while a still finger could still become a long press.
      val stillCandidate = longPressEnabled() && !movedAway && !pastTouchSlop && !multiTouch && !longPressed
      val event = if (stillCandidate) {
        val left = viewConfiguration.longPressTimeoutMillis - (lastTime - downTime)
        withTimeoutOrNull(left.coerceAtLeast(1L)) { awaitPointerEvent() }
      } else {
        awaitPointerEvent()
      }
      if (event == null) {
        longPressed = true
        pendingSingleTap?.cancel()
        lastTapUpTime = -1L
        onLongPress()
        continue
      }
      event.changes.firstOrNull()?.let { lastPos = it.position; lastTime = it.uptimeMillis }
      if (event.changes.size > 1) multiTouch = true
      if ((lastPos - downPos).getDistance() > touchSlop) movedAway = true
      canceled = event.changes.any { it.isConsumed }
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
      if (canceled || !event.changes.any { it.pressed }) break
    }
    if (!canceled && !movedAway && !pastTouchSlop && !multiTouch && !longPressed) {
      val isDouble = lastTapUpTime >= 0L &&
        lastTime - lastTapUpTime <= viewConfiguration.doubleTapTimeoutMillis &&
        (lastPos - lastTapPos).getDistance() <= touchSlop * 4f
      if (isDouble) {
        pendingSingleTap?.cancel()
        pendingSingleTap = null
        lastTapUpTime = -1L
        onDoubleTap(lastPos)
      } else {
        lastTapUpTime = lastTime
        lastTapPos = lastPos
        pendingSingleTap?.cancel()
        pendingSingleTap = scope.launch {
          kotlinx.coroutines.delay(viewConfiguration.doubleTapTimeoutMillis)
          onTap()
        }
      }
    } else if (movedAway || pastTouchSlop || multiTouch) {
      lastTapUpTime = -1L
    }
  }
}
