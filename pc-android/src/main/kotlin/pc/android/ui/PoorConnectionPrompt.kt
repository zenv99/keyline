package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.voice.CallQualityMonitor

/** 1.0.2 (Zen): shown on poor call quality AND when a call fails. */
const val POOR_CONNECTION_TITLE = "Weak signal. Send a voice message or text until it improves."
const val CALL_FAILED_TITLE = "Call failed"

/**
 * Non-intrusive call-screen card shown by [CallQualityMonitor]. 1.0.2 (Zen, 11:11): message only, no action button;
 * the user switches to a voice message or text themselves. The X only hides the card.
 */
@Composable
fun PoorConnectionPrompt(reason: CallQualityMonitor.Reason?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val amber = Color(0xFFF5B942)
    Row(modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xE6141923))
        .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag("pc-poor-connection"),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(amber.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Warning, null, tint = amber) }
        Spacer(Modifier.width(10.dp))
        Text(POOR_CONNECTION_TITLE, color = Color(0xFFECF2FF), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
        IconButton(onDismiss, Modifier.size(36.dp).testTag("pc-poor-dismiss")) { Icon(Icons.Default.Close, "Dismiss", tint = Color(0xFF9AA6C2)) }
    }
}
