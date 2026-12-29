package pc.android.home

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Modifier
import kotlin.math.abs

class KeylineSwipe internal constructor(internal val tracker: KeylineSwipeTracker) {
    internal var bound: SwipeToDismissBoxState? = null
    val state: SwipeToDismissBoxState get() = checkNotNull(bound)
    val modifier: Modifier get() = Modifier.keylineSwipeTracking(tracker)
}


/** Swipe state shared by list rows and Phone Link messages. Only deliberate drags confirm an action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberKeylineSwipe(
    initialValue: SwipeToDismissBoxValue = SwipeToDismissBoxValue.Settled,
    deleteBothDirections: Boolean = false,
    confirmValueChange: (SwipeToDismissBoxValue) -> Boolean,
): KeylineSwipe {
    val tracker = rememberKeylineSwipeTracker()
    val both = deleteBothDirections
    val options = remember { booleanArrayOf(both) }
    options[0] = both

    fun action(value: SwipeToDismissBoxValue): KeylineSwipePolicy.Action =
        if (value == SwipeToDismissBoxValue.StartToEnd && !options[0]) KeylineSwipePolicy.Action.REPLY
        else KeylineSwipePolicy.Action.DELETE

    val latest = androidx.compose.runtime.rememberUpdatedState(confirmValueChange)
    val holder = remember(tracker) { KeylineSwipe(tracker) }
    val state = rememberSwipeToDismissBoxState(
        initialValue = initialValue,
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.Settled) {
                latest.value(value)
            } else {
                val offset = holder.bound?.let { runCatching { it.requireOffset() }.getOrDefault(Float.NaN) } ?: Float.NaN
                val towardsEnd = value == SwipeToDismissBoxValue.StartToEnd
                val offsetTowardsEnd = if (tracker.rtl) offset < 0f else offset > 0f
                val allowed = towardsEnd == offsetTowardsEnd &&
                    towardsEnd == tracker.towardsEnd &&
                    tracker.allows(action(value), abs(offset))
                if (tracker.claimAction(allowed)) latest.value(value) else false
            }
        },
        positionalThreshold = { total ->
            val a =
                if (!options[0] && tracker.towardsEnd) KeylineSwipePolicy.Action.REPLY
                else KeylineSwipePolicy.Action.DELETE
            KeylineSwipePolicy.distance(a, total, tracker.density)
        },
    )
    holder.bound = state
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(state, tracker) {
        snapshotFlow { runCatching { state.requireOffset() }.getOrDefault(0f) }.collect { offset ->
            if (offset.isFinite() && offset != 0f) {
                val towardsEnd = if (tracker.rtl) offset < 0f else offset > 0f
                val a = if (towardsEnd && !options[0]) KeylineSwipePolicy.Action.REPLY else KeylineSwipePolicy.Action.DELETE
                if (tracker.claimHaptic(tracker.allows(a, abs(offset)))) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }
    return holder
}
