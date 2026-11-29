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

@Composable
actual fun KeylineRingtonePicker(contactId: Long?, close: () -> Unit) {
  ColumnWithScrollBar {
    AppBarTitle("Custom notification")
    Text("Ringtones can be chosen on an Android phone.", Modifier.padding(DEFAULT_PADDING))
  }
}
