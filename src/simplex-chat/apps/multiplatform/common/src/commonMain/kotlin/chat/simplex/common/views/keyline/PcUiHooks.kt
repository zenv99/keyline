package chat.simplex.common.views.keyline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import chat.simplex.common.views.helpers.AnimatedViewState
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Keyline UI on Android (installed from androidMain at app start, see KeylineAppUi). null = stock UI (desktop).
 * Same pattern as PcCallHooks: commonMain only knows these slots, the Keyline screens live in :pc-android.
 */
object PcUiHooks {
  var welcome: (@Composable () -> Unit)? = null
  var setup: (@Composable () -> Unit)? = null
  var home: (@Composable (userPickerState: MutableStateFlow<AnimatedViewState>, stopped: Boolean) -> Unit)? = null
  var legal: (@Composable (close: () -> Unit) -> Unit)? = null
  /** Blocks screenshots/recording while full-screen media is open (view-once and timed media). */
  var secureWindow: ((Boolean) -> Unit)? = null
  /** A keyline:// or https://keyline.tech link waiting for the user's confirmation (never acted on without a tap). */
  val pendingLink = mutableStateOf<String?>(null)
  /** Someone opened a one-time invite that was already used or has expired. */
  val usedInvite = mutableStateOf(false)
}
