package chat.simplex.common.views.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import chat.simplex.common.AppLock
import chat.simplex.common.model.ChatModel
import chat.simplex.common.platform.ntfManager

@Composable
actual fun KeylineChatNotificationView(chatId: String) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val locked = AppLock.userAuthorized.value == false
  DisposableEffect(lifecycle, chatId, locked) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME && AppLock.userAuthorized.value != false && ChatModel.chatId.value == chatId) {
        runCatching { if (ntfManager.hasNotificationsForChat(chatId)) ntfManager.cancelNotificationsForChat(chatId) }
      }
    }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
}
