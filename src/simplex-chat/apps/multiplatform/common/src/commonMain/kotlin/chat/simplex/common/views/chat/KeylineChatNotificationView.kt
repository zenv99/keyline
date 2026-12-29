package chat.simplex.common.views.chat

import androidx.compose.runtime.Composable

/** Clears this chat's notification when the unlocked chat is actually visible. */
@Composable
expect fun KeylineChatNotificationView(chatId: String)
