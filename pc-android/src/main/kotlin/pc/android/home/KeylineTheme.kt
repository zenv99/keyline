package pc.android.home

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize

/** Keyline obsidian palette (shared with web/index.html): always dark, no dynamic color. */
object KeylineColors {
    val Obsidian = Color(0xFF0B0E14)      // app background
    val Surface = Color(0xFF141923)       // cards, bars
    val SurfaceHigh = Color(0xFF1B2230)   // raised: search field, selected
    val Outline = Color(0xFF263044)
    val Text = Color(0xFFECF2FF)
    val Muted = Color(0xFF9AA6C2)
    val Dim = Color(0xFF6E7A96)
    val Accent = Color(0xFF2EFF9A)        // Keyline mint
    val AccentDeep = Color(0xFF14C877)
    val AccentInk = Color(0xFF04140C)
    val Amber = Color(0xFFF5B942)
    val Red = Color(0xFFFF6B78)
    val Blue = Color(0xFF7FB2FF)
}

private val KeylineScheme = darkColorScheme(
    primary = KeylineColors.Accent, onPrimary = KeylineColors.AccentInk,
    primaryContainer = Color(0xFF0F3B28), onPrimaryContainer = Color(0xFFB6FFD9),
    secondary = KeylineColors.Blue, onSecondary = Color(0xFF051226),
    secondaryContainer = KeylineColors.SurfaceHigh, onSecondaryContainer = KeylineColors.Text,
    tertiary = KeylineColors.Amber, onTertiary = Color(0xFF2A1E05),
    background = KeylineColors.Obsidian, onBackground = KeylineColors.Text,
    surface = KeylineColors.Obsidian, onSurface = KeylineColors.Text,
    surfaceVariant = KeylineColors.SurfaceHigh, onSurfaceVariant = KeylineColors.Muted,
    surfaceContainerLowest = Color(0xFF080A0F), surfaceContainerLow = Color(0xFF10141C),
    surfaceContainer = KeylineColors.Surface, surfaceContainerHigh = KeylineColors.SurfaceHigh, surfaceContainerHighest = Color(0xFF222A3A),
    outline = KeylineColors.Outline, outlineVariant = Color(0xFF1E2636),
    error = KeylineColors.Red, onError = Color(0xFF2A0A0E),
)

@Composable
fun KeylineTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = KeylineScheme, typography = Typography(), content = content)

/** Full-screen Keyline surface (M3 content colors set), for screens shown from the app shell. */
@Composable
fun KeylineScreen(content: @Composable () -> Unit) = KeylineTheme {
    Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = KeylineColors.Obsidian, contentColor = KeylineColors.Text) { content() }
}

/** Material symbols not in material-icons-core (paths from Material Icons, Apache 2.0). */
object KeylineIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black)).build()
    val Chat by lazy { icon("chat", "M20,2L4,2c-1.1,0 -1.99,0.9 -1.99,2L2,22l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2zM6,9h12v2L6,11L6,9zM14,14L6,14v-2h8v2zM18,8L6,8L6,6h12v2z") }
    val Camera by lazy { icon("camera", "M12,15.2A3.2,3.2 0,1 0,12 8.8a3.2,3.2 0,0 0,0 6.4zM9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z") }
    val Qr by lazy { icon("qr", "M3,11h8V3H3V11zM5,5h4v4H5V5zM3,21h8v-8H3V21zM5,15h4v4H5V15zM13,3v8h8V3H13zM19,9h-4V5h4V9zM19,19h2v2h-2V19zM13,13h2v2h-2V13zM15,15h2v2h-2V15zM13,17h2v2h-2V17zM15,19h2v2h-2V19zM17,17h2v2h-2V17zM17,13h2v2h-2V13zM19,15h2v2h-2V15z") }
    val Dialpad by lazy { icon("dialpad", "M12,19c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM6,1c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM6,7c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM6,13c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,5c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,13c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,13c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,7c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,7c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,1c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z") }
    val Mic by lazy { icon("mic", "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z") }
    val Video by lazy { icon("video", "M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11l-4,4z") }
    val Group by lazy { icon("group", "M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3zM8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3zM8,13c-2.33,0 -7,1.17 -7,3.5V19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5zM16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45V19h6v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z") }
    val Globe by lazy { icon("globe", "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM11,19.93c-3.95,-0.49 -7,-3.85 -7,-7.93 0,-0.62 0.08,-1.21 0.21,-1.79L9,15v1c0,1.1 0.9,2 2,2v1.93zM17.9,17.39c-0.26,-0.81 -1,-1.39 -1.9,-1.39h-1v-3c0,-0.55 -0.45,-1 -1,-1H8v-2h2c0.55,0 1,-0.45 1,-1V7h2c1.1,0 2,-0.9 2,-2v-0.41c2.93,1.19 5,4.06 5,7.41 0,2.08 -0.8,3.97 -2.1,5.39z") }
    val Flight by lazy { icon("flight", "M21,16v-2l-8,-5V3.5C13,2.67 12.33,2 11.5,2S10,2.67 10,3.5V9l-8,5v2l8,-2.5V19l-2,1.5V22l3.5,-1 3.5,1v-1.5L13,19v-5.5l8,2.5z") }
    val Incognito by lazy { icon("incognito", "M12,4C9.24,4 7,6.24 7,9h10c0,-2.76 -2.24,-5 -5,-5zM3,10v2h18v-2H3zM7.5,14C5.57,14 4,15.57 4,17.5S5.57,21 7.5,21c1.76,0 3.2,-1.31 3.45,-3h2.1c0.25,1.69 1.69,3 3.45,3 1.93,0 3.5,-1.57 3.5,-3.5S18.43,14 16.5,14c-1.6,0 -2.93,1.08 -3.34,2.55h-2.32C10.43,15.08 9.1,14 7.5,14zM7.5,15.5c1.1,0 2,0.9 2,2s-0.9,2 -2,2 -2,-0.9 -2,-2 0.9,-2 2,-2zM16.5,15.5c1.1,0 2,0.9 2,2s-0.9,2 -2,2 -2,-0.9 -2,-2 0.9,-2 2,-2z") }
    val CallMade by lazy { icon("call_made", "M9,5v2h6.59L4,18.59 5.41,20 17,8.41V15h2V5z") }
    val CallReceived by lazy { icon("call_received", "M20,5.41L18.59,4 7,15.59V9H5v10h10v-2H8.41z") }
    val CallMissed by lazy { icon("call_missed", "M19.59,7L12,14.59 6.41,9H11V7H3v8h2v-4.59l7,7 9,-9z") }
    val Shield by lazy { icon("shield", "M12,1L3,5v6c0,5.55 3.84,10.74 9,12 5.16,-1.26 9,-6.45 9,-12V5l-9,-4z") }
    val Port by lazy { icon("port", "M19,8l-4,4h3c0,3.31 -2.69,6 -6,6 -1.01,0 -1.97,-0.25 -2.8,-0.7l-1.46,1.46C8.97,19.54 10.43,20 12,20c4.42,0 8,-3.58 8,-8h3l-4,-4zM6,12c0,-3.31 2.69,-6 6,-6 1.01,0 1.97,0.25 2.8,0.7l1.46,-1.46C15.03,4.46 13.57,4 12,4c-4.42,0 -8,3.58 -8,8H1l4,4 4,-4H6z") }
    val Copy by lazy { icon("copy", "M16,1L4,1c-1.1,0 -2,0.9 -2,2v14h2L4,3h12L16,1zM19,5L8,5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2L21,7c0,-1.1 -0.9,-2 -2,-2zM19,21L8,21L8,7h11v14z") }
    val Bolt by lazy { icon("bolt", "M7,2v11h3v9l7,-12h-4l4,-8z") }
    val Battery by lazy { icon("battery", "M15.67,4H14V2h-4v2H8.33C7.6,4 7,4.6 7,5.33v15.33C7,21.4 7.6,22 8.33,22h7.33c0.74,0 1.34,-0.6 1.34,-1.33V5.33C17,4.6 16.4,4 15.67,4z") }
    val Relay by lazy { icon("relay", "M20,13H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1v-6c0,-0.55 -0.45,-1 -1,-1zM7,19c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2zM20,3H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1V4c0,-0.55 -0.45,-1 -1,-1zM7,9c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z") }
    val PersonAdd by lazy { icon("person_add", "M15,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM6,10L6,7L4,7v3L1,10v2h3v3h2v-3h3v-2L6,10zM15,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z") }
    val Reply by lazy { icon("reply", "M10,9V5l-7,7 7,7v-4.1c5,0 8.5,1.6 11,5.1C19,15 16,10 10,8.9z") }
}
