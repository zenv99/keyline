package chat.simplex.common.views.helpers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlin.math.abs
import pc.android.home.*

public actual val messageReplyDistanceDp: Float = KeylineSwipePolicy.REPLY_DP
public actual val messageSwipeVelocityDp: Float = KeylineSwipePolicy.VELOCITY_THRESHOLD_DP

@Composable
public actual fun rememberMessageSwipeGate(): MessageSwipeGate {
  val tracker = rememberKeylineSwipeTracker()
  return remember(tracker) {
    object : MessageSwipeGate {
      override val modifier: Modifier = Modifier.keylineSwipeTracking(tracker)
      override fun claim(offset: Float): Boolean = tracker.claimAction(allows(offset))
      override fun claimHaptic(offset: Float): Boolean = tracker.claimHaptic(allows(offset))
      override fun allows(offset: Float, delete: Boolean): Boolean {
        if (!tracker.horizontal) return false
        if (delete) return tracker.allows(KeylineSwipePolicy.Action.DELETE, abs(offset))
        return offset > 0f && offset >= KeylineSwipePolicy.REPLY_DP * tracker.density
      }
    }
  }
}
