package chat.simplex.common.views.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun allowedToRecordVoiceByPlatform(): Boolean = true

@Composable
actual fun VoiceButtonWithoutPermissionByPlatform() {
  VoiceButtonWithoutPermission {}
}

actual fun platformAudioJoiner(): AudioJoiner? = null

@Composable
actual fun Modifier.voiceMicGestureExclusion(): Modifier = this

@Composable
actual fun VoiceStopWhenAppStops(active: Boolean, onStop: () -> Unit) {}
