package chat.simplex.common.views.call

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.compose.stringResource
import chat.simplex.common.ui.theme.SimplexGreen
import chat.simplex.res.*

/** Incoming KeyLine calls: large Accept at the right-hand middle, smaller Decline on the left. */
@Composable
fun KeylineIncomingCallButtons(
  rejectCall: () -> Unit,
  ignoreCall: () -> Unit,
  acceptCall: () -> Unit,
  declineIcon: Painter,
  acceptIcon: Painter,
  ignoreIcon: Painter,
) {
  val reject = stringResource(MR.strings.reject)
  val decline = if (reject == "Reject") "Decline" else reject
  val accept = stringResource(MR.strings.accept)
  val ignore = stringResource(MR.strings.ignore)
  val leftHanded = chat.simplex.common.model.ChatController.appPrefs.leftHandedCalls.state.value
  // 2.2.55: darker labels in the light theme so they are easy to read.
  val labelColor = if (MaterialTheme.colors.isLight) Color(0xFF312D2C) else MaterialTheme.colors.secondary
  Layout(
    modifier = Modifier.fillMaxSize(),
    content = {
      IncomingRoundButton(decline, declineIcon, Color.Red, 64.dp, "kl-incoming-decline", rejectCall)
      Text(decline, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.body2, color = labelColor)
      IncomingRoundButton(accept, acceptIcon, SimplexGreen, 92.dp, "kl-incoming-accept", acceptCall)
      Text(accept, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.body2, color = labelColor)
    }
  ) { items, constraints ->
    val p = items.map { it.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)) }
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    layout(w, h) {
      val margin = 20.dp.roundToPx()
      val gap = 6.dp.roundToPx()
      val left = if (leftHanded) w - margin - p[0].width else margin
      val right = if (leftHanded) margin else w - margin - p[2].width
      p[0].place(left, (h - p[0].height) / 2)
      p[1].place(left + (p[0].width - p[1].width) / 2, (h + p[0].height) / 2 + gap)
      p[2].place(right, (h - p[2].height) / 2)
      p[3].place(right + (p[2].width - p[3].width) / 2, (h + p[2].height) / 2 + gap)
    }
  }
  Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
    TextButton(onClick = ignoreCall, modifier = Modifier.heightIn(min = 48.dp).testTag("kl-incoming-ignore")) {
      Icon(ignoreIcon, null, tint = MaterialTheme.colors.primary, modifier = Modifier.size(20.dp))
      Spacer(Modifier.width(6.dp))
      Text(ignore, style = MaterialTheme.typography.body2, color = labelColor)
    }
  }
}

@Composable
private fun IncomingRoundButton(label: String, icon: Painter, color: Color, size: Dp, tag: String, action: () -> Unit) {
  Box(
    Modifier.size(size).clip(CircleShape).background(color)
      .clickable(role = Role.Button, onClick = action).testTag(tag),
    contentAlignment = Alignment.Center
  ) {
    Icon(icon, label, tint = if (color == SimplexGreen) Color(0xFF04140C) else Color.White, modifier = Modifier.size(size * 0.45f))
  }
}
