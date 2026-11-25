package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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

const val POOR_CONNECTION_TITLE = "Poor connection? Switch to encrypted voice notes"

/** Non-intrusive call-screen card shown by [CallQualityMonitor]. One tap: back to the chat, ready to record an E2E voice note. */
@Composable
fun PoorConnectionPrompt(reason: CallQualityMonitor.Reason?, onSwitch: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val amber = Color(0xFFF5B942)
    val why = when (reason) {
        CallQualityMonitor.Reason.PACKET_LOSS -> "Audio is dropping."
        CallQualityMonitor.Reason.JITTER -> "Audio is choppy."
        CallQualityMonitor.Reason.RECONNECTS -> "The call keeps reconnecting."
        null -> "The network is weak."
    }
    Row(modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xE6141923))
        .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag("pc-poor-connection"),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(amber.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(pc.android.home.KeylineIcons.Mic, null, tint = amber) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(POOR_CONNECTION_TITLE, color = Color(0xFFECF2FF), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("$why Voice notes stay clear and end-to-end encrypted on weak networks.", color = Color(0xFF9AA6C2), fontSize = 12.sp)
        }
        Spacer(Modifier.width(6.dp))
        Button(onSwitch, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2EFF9A), contentColor = Color(0xFF04140C)),
            contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(36.dp).testTag("pc-poor-switch")) { Text("Switch", fontWeight = FontWeight.SemiBold) }
        IconButton(onDismiss, Modifier.size(36.dp).testTag("pc-poor-dismiss")) { Icon(Icons.Default.Close, "Dismiss", tint = Color(0xFF9AA6C2)) }
    }
}
