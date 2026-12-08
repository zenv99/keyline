package chat.simplex.common.views.call

import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import chat.simplex.common.PcBranding

/** KeyLine 2.2.12: with Extra security: Tor on, call invitations go over Tor and can arrive late. */
const val TOR_LATE_NOTE = "Tor on: calls may be late."

fun keylineShowTorLateNote(keyline: Boolean, torOn: Boolean): Boolean = keyline && torOn

/** One short line on the call screens; nothing when Tor is off. */
@Composable
fun KeylineTorLateNote(color: Color, modifier: Modifier = Modifier) {
  val torOn = remember { runCatching { PcCallHooks.torOn?.invoke() == true }.getOrDefault(false) }
  if (!keylineShowTorLateNote(PcBranding.KEYLINE, torOn)) return
  Text(TOR_LATE_NOTE, color = color, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = modifier.testTag("kl-call-tor-late"))
}
