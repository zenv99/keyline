package chat.simplex.common.platform

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.delay

/**
 * Keyboard height (px, from the bottom of the window) as the window itself reports it right now, or 0 when the
 * keyboard is hidden. This is the system's own value (View root insets), independent of Compose's animated copy.
 * Replaceable only so a JVM test can stand in for the window manager.
 */
var keylineWindowImeBottomPx: (View) -> Int = { view ->
  ViewCompat.getRootWindowInsets(view)?.let {
    if (it.isVisible(WindowInsetsCompat.Type.ime())) it.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
  } ?: 0
}

/**
 * Keyline 1.0.3-test fix for "the keyboard covers half of the Message bar".
 *
 * Upstream lifts the compose bar with `.imePadding()`, which follows Compose's own animated copy of the keyboard inset.
 * When that copy ends up short of the real keyboard (the inset animation is cut off, e.g. when the keyboard is raised by
 * code while the chat is still opening, which 1.0.2 does), the bar is left partly under the keyboard. This reads the
 * window's real keyboard inset after every layout and pads the missing difference:
 *  - keyboard opening: Compose's animation runs first; the real value is applied only if Compose has not reached it
 *    ~0.45 s later, so the normal smooth slide is unchanged;
 *  - keyboard closing: the real value (0) applies at once, so no gap is left behind.
 * When Compose's value is right, the extra padding is 0 and nothing changes.
 */
actual fun Modifier.keylineKeyboardGapFix(): Modifier = composed {
  val view = LocalView.current
  val density = LocalDensity.current
  val composeIme = WindowInsets.ime.getBottom(density)
  val composeNav = WindowInsets.navigationBars.getBottom(density)
  var windowIme by remember { mutableStateOf(keylineWindowImeBottomPx(view)) }
  DisposableEffect(view) {
    val listener = ViewTreeObserver.OnGlobalLayoutListener { windowIme = keylineWindowImeBottomPx(view) }
    view.viewTreeObserver.addOnGlobalLayoutListener(listener)
    windowIme = keylineWindowImeBottomPx(view)
    onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
  }
  var settledIme by remember { mutableStateOf(0) }
  LaunchedEffect(windowIme) {
    if (windowIme > settledIme) delay(450)
    settledIme = windowIme
  }
  // What `.imePadding().navigationBarsPadding()` already gave = max(ime, nav bar); add only what is still missing.
  val missingPx = (settledIme - maxOf(composeIme, composeNav)).coerceAtLeast(0)
  if (missingPx == 0) this else this.padding(bottom = with(density) { missingPx.toDp() })
}
