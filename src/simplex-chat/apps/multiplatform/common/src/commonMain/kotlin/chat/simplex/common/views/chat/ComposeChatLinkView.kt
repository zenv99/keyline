package chat.simplex.common.views.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.simplex.common.model.MsgChatLink
import chat.simplex.common.ui.theme.appColors
import chat.simplex.common.views.helpers.ProfileImage

@Composable
fun ComposeChatLinkView(
  chatLink: MsgChatLink,
  cancelEnabled: Boolean,
  cancelPreview: () -> Unit
) {
  val sentColor = MaterialTheme.appColors.sentMessage
  Row(
    Modifier
      .fillMaxWidth()
      .padding(top = 8.dp)
      .background(sentColor)
      .heightIn(min = 68.dp)
      .padding(start = 8.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    ProfileImage(size = 54.dp, image = chatLink.image, icon = chatLink.iconRes)
    Column(
      Modifier.fillMaxWidth().weight(1f).padding(start = 8.dp, end = 8.dp)
    ) {
      Text(chatLink.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
      chatLink.shortDescription?.let { descr ->
        Text(
          descr,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.body2,
          color = MaterialTheme.colors.secondary,
        )
      }
    }
    if (cancelEnabled) {
      ComposePreviewCancelButton(
        contentDescription = null,
        onClick = cancelPreview,
      )
    }
  }
}
