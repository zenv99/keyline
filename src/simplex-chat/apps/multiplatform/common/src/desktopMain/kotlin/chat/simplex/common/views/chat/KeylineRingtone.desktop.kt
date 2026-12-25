package chat.simplex.common.views.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import chat.simplex.common.platform.SoundPlayer
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.helpers.AppBarTitle
import chat.simplex.common.platform.ColumnWithScrollBar
import kotlinx.coroutines.CoroutineScope

actual fun keylineStartIncomingRing(scope: CoroutineScope, sound: Boolean, contactId: Long?) {
  SoundPlayer.start(scope, sound)
}

actual fun keylineStopIncomingRing() {
  SoundPlayer.stop()
}

actual fun keylineMessageSoundLabel(): String = "Default"

actual val keylineMessageSoundRevision: androidx.compose.runtime.State<Int> = androidx.compose.runtime.mutableStateOf(0)

@Composable
actual fun KeylineMessageSoundPicker(close: () -> Unit) {
  ColumnWithScrollBar {
    AppBarTitle("Message sound")
    Text("The message sound can be chosen on an Android phone.", Modifier.padding(DEFAULT_PADDING))
  }
}

@Composable
actual fun KeylineRingtonePicker(contactId: Long?, close: () -> Unit) {
  ColumnWithScrollBar {
    AppBarTitle("Custom notification")
    Text("Ringtones can be chosen on an Android phone.", Modifier.padding(DEFAULT_PADDING))
  }
}
