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
import androidx.compose.ui.unit.Dp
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
 * The size parameters default to the shared look; only the voice bar passes other sizes (see VoiceBarButtonDims).
 */
@Composable
fun ComposePreviewCancelButton(
  contentDescription: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  targetSize: Dp = ComposePreviewCancelTargetSize,
  circleSize: Dp = ComposePreviewCancelCircleSize,
  iconSize: Dp = ComposePreviewCancelIconSize,
  glyphInset: Dp = 9.dp,
  stroke: Dp = ComposePreviewCancelStroke,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val ripple = remember(targetSize) { ripple(bounded = true, radius = targetSize / 2) }
  val circleColor = MaterialTheme.colors.primary
  val crossColor = MaterialTheme.colors.background
  val description = contentDescription
  Box(
    modifier = modifier
      .size(targetSize)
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
        .size(circleSize)
        .clip(CircleShape)
        .background(circleColor),
      contentAlignment = Alignment.Center
    ) {
      Canvas(Modifier.size(iconSize)) {
        val inset = glyphInset.toPx()
        val strokePx = stroke.toPx()
        drawLine(
          color = crossColor,
          start = Offset(inset, inset),
          end = Offset(size.width - inset, size.height - inset),
          strokeWidth = strokePx,
          cap = StrokeCap.Round
        )
        drawLine(
          color = crossColor,
          start = Offset(size.width - inset, inset),
          end = Offset(inset, size.height - inset),
          strokeWidth = strokePx,
          cap = StrokeCap.Round
        )
      }
    }
  }
}
