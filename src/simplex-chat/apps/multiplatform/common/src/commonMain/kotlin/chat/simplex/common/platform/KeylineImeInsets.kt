package chat.simplex.common.platform

import androidx.compose.ui.Modifier

/**
 * Keyline 1.0.3-test: extra bottom padding for the chat compose bar so it always sits fully above the on-screen keyboard.
 * It goes after the upstream `.imePadding().navigationBarsPadding()` and adds only the part of the keyboard that those
 * missed (0 when Compose's keyboard inset is right, which is the normal case). No colours, sizes or layout otherwise.
 */
expect fun Modifier.keylineKeyboardGapFix(): Modifier
