package chat.simplex.common.views.helpers

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

public interface MessageSwipeGate {
  val modifier: Modifier
  fun allows(offset: Float, delete: Boolean = false): Boolean
  fun claim(offset: Float): Boolean
  fun claimHaptic(offset: Float): Boolean
  /** Width of the swiped row in px, 0 before it is measured. */
  val widthPx: Float get() = 0f
  /** Shared reply trigger distance in px for a row of this width. */
  fun replyDistancePx(widthPx: Float): Float = widthPx
}

public expect val messageReplyDistanceDp: Float
public expect val messageSwipeVelocityDp: Float

@Composable
public expect fun rememberMessageSwipeGate(): MessageSwipeGate
