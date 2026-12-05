package chat.simplex.common.views.chat

import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.compose.painterResource
import chat.simplex.res.*

/** Visible close glyph on compose previews. Material's default icon is 24.dp, which was hard to see. */
val ComposePreviewCancelIconSize = 32.dp

/** Minimum touch target for compose preview cancel buttons, per Android accessibility (48.dp). */
val ComposePreviewCancelTargetSize = 48.dp

/**
 * Shared cancel (X) control for image, video, file, voice, quoted-reply and chat-link
 * previews in the compose bar. Same theme primary color, larger glyph, 48.dp target.
 */
@Composable
fun ComposePreviewCancelButton(
  contentDescription: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  IconButton(
    onClick = onClick,
    modifier = modifier.size(ComposePreviewCancelTargetSize)
  ) {
    Icon(
      painterResource(MR.images.ic_close),
      contentDescription = contentDescription,
      tint = MaterialTheme.colors.primary,
      modifier = Modifier.size(ComposePreviewCancelIconSize)
    )
  }
}
