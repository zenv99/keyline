package chat.simplex.common.views.helpers

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.offset
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.roundToInt

fun Modifier.badgeLayout() =
  layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)

    // based on the expectation of only one line of text
    val minPadding = placeable.height / 4

    val width = maxOf(placeable.width + minPadding, placeable.height)
    layout(width, placeable.height) {
      placeable.place((width - placeable.width) / 2, 0)
    }
  }

@Composable
fun SwipeToDismissModifier(
  state: DismissState,
  directions: Set<DismissDirection> = setOf(DismissDirection.EndToStart, DismissDirection.StartToEnd),
  swipeDistance: Float,
  gate: MessageSwipeGate,
): Modifier {
  val swipeGate = gate
  val haptic = LocalHapticFeedback.current
  LaunchedEffect(state, swipeGate) {
    snapshotFlow { state.offset.value }.collect { offset ->
      if (swipeGate.claimHaptic(offset)) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
  }
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  // The anchor is the shared trigger distance for this row's width, so the bubble can be dragged that far.
  val rowWidth = swipeGate.widthPx
  val trigger = if (rowWidth > 0f) swipeGate.replyDistancePx(rowWidth) else swipeDistance
  val anchors = mutableMapOf(0f to DismissValue.Default)
  if (DismissDirection.StartToEnd in directions) anchors += trigger to DismissValue.DismissedToEnd
  if (DismissDirection.EndToStart in directions) anchors += -trigger to DismissValue.DismissedToStart
  return Modifier.then(swipeGate.modifier).swipeable(
    state = state,
    anchors = anchors,
    thresholds = { _, to -> if (to == DismissValue.Default) FractionalThreshold(0.01f) else FractionalThreshold(1f) },
    velocityThreshold = messageSwipeVelocityDp.dp,
    orientation = Orientation.Horizontal,
    reverseDirection = isRtl,
  ).offset { IntOffset(state.offset.value.roundToInt(), 0) }
}
