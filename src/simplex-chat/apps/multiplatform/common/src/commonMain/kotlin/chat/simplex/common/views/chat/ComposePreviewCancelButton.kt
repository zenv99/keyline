package chat.simplex.common.views.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** X glyph is about 2x the original 24.dp Material close icon. */
val ComposePreviewCancelIconSize = 48.dp

/** Solid filled circle behind the X. */
val ComposePreviewCancelCircleSize = 54.dp

/** Minimum touch target. Material IconButton is fixed at 48.dp, so this control is a Box. */
val ComposePreviewCancelTargetSize = 56.dp

/** Stroke width of the X; thicker than the original ~2.dp Material close at 24.dp. */
val ComposePreviewCancelStroke = 5.5.dp

/**
 * Shared cancel (X) control for image, video, file, voice, quoted-reply and chat-link
 * previews in the compose bar. Primary-green filled circle with a dark X, so it stays
 * visible over a photo and on the dark sent-message bar, without changing the theme.
 */
@Composable
fun ComposePreviewCancelButton(
  contentDescription: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val ripple = remember { ripple(bounded = true, radius = 28.dp) }
  val circleColor = MaterialTheme.colors.primary
  val crossColor = MaterialTheme.colors.background
  val description = contentDescription
  Box(
    modifier = modifier
      .size(ComposePreviewCancelTargetSize)
      .semantics {
        role = Role.Button
        if (description != null) this.contentDescription = description
      }
      .clickable(
        onClick = onClick,
        role = Role.Button,
        interactionSource = interactionSource,
        indication = ripple
      ),
    contentAlignment = Alignment.Center
  ) {
    Box(
      Modifier
        .size(ComposePreviewCancelCircleSize)
        .clip(CircleShape)
        .background(circleColor),
      contentAlignment = Alignment.Center
    ) {
      Canvas(Modifier.size(ComposePreviewCancelIconSize)) {
        val inset = 9.dp.toPx()
        val stroke = ComposePreviewCancelStroke.toPx()
        drawLine(
          color = crossColor,
          start = Offset(inset, inset),
          end = Offset(size.width - inset, size.height - inset),
          strokeWidth = stroke,
          cap = StrokeCap.Round
        )
        drawLine(
          color = crossColor,
          start = Offset(size.width - inset, inset),
          end = Offset(inset, size.height - inset),
          strokeWidth = stroke,
          cap = StrokeCap.Round
        )
      }
    }
  }
}
