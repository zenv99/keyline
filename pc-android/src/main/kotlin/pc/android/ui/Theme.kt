package pc.android.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import pc.security.BadgeEngine
import pc.security.BadgeState

private val Dark = darkColorScheme(primary = Color(0xFF8AB4F8), secondary = Color(0xFFB4C5FF), background = Color(0xFF0E1116), surface = Color(0xFF0E1116),
    surfaceContainer = Color(0xFF161B22), onBackground = Color(0xFFE6EAF0), onSurface = Color(0xFFE6EAF0))
private val Light = lightColorScheme(primary = Color(0xFF1B5FD1), secondary = Color(0xFF3F5AA9))

/** App theme: dynamic color (Android 12+) for chrome only. Security colors never come from here (see [securityColor]). */
@Composable
fun PcTheme(dark: Boolean = isSystemInDarkTheme(), dynamic: Boolean = true, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}

/** Fixed security colors (design-v1 §8.2), independent of theme and dynamic color. */
fun securityColor(s: BadgeState, dark: Boolean): Color = Color((if (dark) BadgeEngine.Colors.dark else BadgeEngine.Colors.light).getValue(s))
