package pc.android.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One set of rules for every swipe-to-delete and swipe-to-reply action. */
object KeylineSwipePolicy {
    /** Delete and reply both need at least half the row width. */
    const val DELETE_FRACTION = 0.5f
    const val REPLY_FRACTION = 0.5f
    /** Floor for narrow rows, never more than the row itself. */
    const val MIN_TRIGGER_DP = 160f
    /** Kept for callers that size the reply anchor; the real distance depends on the row width. */
    const val REPLY_DP = MIN_TRIGGER_DP
    const val HORIZONTAL_RATIO = 2f
    /** High enough that speed never substitutes for the required distance. */
    const val VELOCITY_THRESHOLD_DP = 100000f

    enum class Action { DELETE, REPLY }

    fun triggerDistance(fraction: Float, width: Float, density: Float): Float {
        if (width <= 0f) return Float.POSITIVE_INFINITY
        return min(width, maxOf(width * fraction, MIN_TRIGGER_DP * density))
    }

    fun deleteDistance(width: Float, density: Float = 1f): Float = triggerDistance(DELETE_FRACTION, width, density)

    fun replyDistance(width: Float, density: Float): Float = triggerDistance(REPLY_FRACTION, width, density)

    fun distance(action: Action, width: Float, density: Float): Float =
        if (action == Action.DELETE) deleteDistance(width, density) else replyDistance(width, density)

    fun isHorizontal(dx: Float, dy: Float, touchSlop: Float): Boolean =
        abs(dx) > touchSlop && abs(dx) >= abs(dy) * HORIZONTAL_RATIO

    fun reached(action: Action, distance: Float, width: Float, density: Float): Boolean =
        width > 0f && distance.isFinite() && distance > 0f && distance >= distance(action, width, density)
}

/** Observes pointer movement without consuming it, so lists and taps keep working. */
class KeylineSwipeTracker {
    var width: Float
        get() = widthState.floatValue
        set(value) { widthState.floatValue = value }
    private val widthState = androidx.compose.runtime.mutableFloatStateOf(0f)
    var density: Float = 1f
    var rtl: Boolean = false
    private var dx = 0f
    private var dy = 0f
    private var slop = 0f
    private var started = false
    private var decided = false
    private var rejected = false
    var active = false
        private set
    private var ticked = false
    /** True while the drag is past the trigger point, so crossing back and again ticks again. */
    private var past = false
    private var acted = false

    fun claimHaptic(armed: Boolean): Boolean {
        if (!active) return false
        if (!armed || !horizontal) {
            past = false
            return false
        }
        if (past) return false
        past = true
        ticked = true
        return true
    }

    /** Called when the row is back at rest, so the next drag starts fresh. */
    fun rest() { if (!active) past = false }

    fun claimAction(allowed: Boolean): Boolean {
        if (active || acted || !allowed) return false
        acted = true
        return true
    }

    fun down(touchSlop: Float) {
        dx = 0f
        dy = 0f
        slop = touchSlop
        started = true
        decided = false
        rejected = false
        active = true
        ticked = false
        past = false
        acted = false
    }

    fun move(x: Float, y: Float) {
        dx += x
        dy += y
        // A drag that turns mostly vertical at any point stops counting as a swipe.
        if (decided && !rejected && abs(dy) > slop && abs(dy) > abs(dx)) rejected = true
        if (!decided) {
            // Once a gesture starts as a scroll, it stays a scroll until the finger lifts.
            if (abs(dy) > slop && abs(dx) < abs(dy) * KeylineSwipePolicy.HORIZONTAL_RATIO) {
                decided = true
                rejected = true
            } else if (abs(dx) > slop) {
                decided = true
                if (!KeylineSwipePolicy.isHorizontal(dx, dy, slop)) rejected = true
            }
        }
    }

    fun release() { active = false }

    fun reject() { rejected = true }

    val horizontal: Boolean
        get() = started && !rejected && KeylineSwipePolicy.isHorizontal(dx, dy, slop)

    /** True when the finger is moving towards the trailing edge. */
    val towardsEnd: Boolean
        get() = if (rtl) dx < 0f else dx > 0f

    fun allows(action: KeylineSwipePolicy.Action, distance: Float): Boolean =
        horizontal && KeylineSwipePolicy.reached(action, distance, width, density)

}

@Composable
fun rememberKeylineSwipeTracker(): KeylineSwipeTracker {
    val tracker = remember { KeylineSwipeTracker() }
    tracker.rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    tracker.density = androidx.compose.ui.platform.LocalDensity.current.density
    return tracker
}

fun Modifier.keylineSwipeTracking(tracker: KeylineSwipeTracker): Modifier =
    this.onSizeChanged { tracker.width = it.width.toFloat() }
        .pointerInput(tracker) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                tracker.down(viewConfiguration.touchSlop)
                var pressed = true
                while (pressed) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change != null) {
                        val d = change.position - change.previousPosition
                        tracker.move(d.x, d.y)
                    }
                    if (event.changes.count { it.pressed } > 1) tracker.reject()
                    pressed = event.changes.any { it.pressed }
                }
                tracker.release()
            }
        }
