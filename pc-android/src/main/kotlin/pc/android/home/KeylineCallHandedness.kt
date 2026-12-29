package pc.android.home

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Reads the same app preference that Settings → Calls writes. Default: right-handed. */
object KeylineCallHandedness {
  const val PREFS = "chat.simplex.app.SIMPLEX_APP_PREFS"
  const val KEY = "KeylineLeftHandedCalls"

  /** Installed by the Android app; returns the observable value of AppPreferences.leftHandedCalls. */
  var source: (() -> Boolean)? = null

  @Composable
  fun leftHanded(): Boolean {
    source?.let { return it() }
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val value = remember(prefs) { mutableStateOf(prefs.getBoolean(KEY, false)) }
    DisposableEffect(prefs) {
      val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == null || key == KEY) value.value = p.getBoolean(KEY, false)
      }
      prefs.registerOnSharedPreferenceChangeListener(listener)
      value.value = prefs.getBoolean(KEY, false)
      onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value.value
  }
}
