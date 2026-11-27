package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pc.security.*

private fun icon(s: BadgeState): ImageVector = when (s) {
    BadgeState.CHECKING -> Icons.Filled.Refresh; BadgeState.SECURE -> Icons.Filled.Lock
    BadgeState.PARTIAL -> Icons.Filled.Warning; BadgeState.NOT_SECURE -> Icons.Filled.Close
}

/**
 * In-call security badge (design-v1 §8). Shape + icon + text, not color alone. Tap opens the explanation sheet.
 * It only renders [BadgeEngine]'s verdict; it has no logic that could make it claim more.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityBadge(result: BadgeResult, contactName: String, verifiedOn: String? = null, onVerify: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme(); val c = securityColor(result.state, dark)
    var open by remember { mutableStateOf(false) }
    val label = BadgeEngine.Copy.badgeLabel(result)
    Row(modifier.testTag("pc-badge").clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.16f)).clickable(onClickLabel = "Explain call security") { open = true }
        .semantics(mergeDescendants = true) { contentDescription = "Call security: $label. Double tap for details."; role = Role.Button }
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon(result.state), null, tint = c, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = c, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }) {
        BadgeExplanation(result, contactName, verifiedOn, onVerify = onVerify?.let { { open = false; it() } })
    }
}

/** Minimal security UI: one color, one plain sentence. */
@Composable
fun BadgeExplanation(result: BadgeResult, contactName: String, verifiedOn: String?, onVerify: (() -> Unit)?) {
    val c = securityColor(result.state, isSystemInDarkTheme())
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp).testTag("pc-badge-sheet"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Icon(icon(result.state), null, tint = c) }
            Spacer(Modifier.width(12.dp)); Text(BadgeEngine.Copy.badgeLabel(result), style = MaterialTheme.typography.headlineSmall, color = c)
        }
        Text(BadgeEngine.Copy.sentence(result, contactName), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("pc-badge-sentence"))
        // Keyline 1.0.5: every reason behind the verdict (existing Copy.reason text), so nothing is hidden behind one sentence.
        BadgeEngine.Copy.reasonLines(result, contactName).forEachIndexed { i, line ->
            Text("• $line", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("pc-badge-reason-$i"))
        }
    }
}

/**
 * Red anomaly banner (key change, encryption failure, downgrade, record conflict). Plain words, one line per anomaly.
 * For a key change it offers "End call" and "I know, they got a new phone"; it blocks the call screen until answered.
 */
@Composable
fun AnomalyBanner(result: BadgeResult, contactName: String, onEndCall: () -> Unit, onAcceptNewKey: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (result.banner.isEmpty()) return
    val red = securityColor(BadgeState.NOT_SECURE, isSystemInDarkTheme())
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF3A0E0E)).padding(16.dp).testTag("pc-anomaly-banner")
        .semantics { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        result.banner.forEach { a -> Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Warning, null, tint = red, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
            Text(BadgeEngine.Copy.banner(a, contactName), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onEndCall, colors = ButtonDefaults.buttonColors(containerColor = red, contentColor = Color(0xFF3A0E0E)), modifier = Modifier.testTag("pc-end-call")) { Text("End call") }
            val keyIssue = Anomaly.KEY_CHANGED in result.banner || Anomaly.KEY_ROTATED in result.banner
            if (keyIssue) OutlinedButton(onClick = onAcceptNewKey, modifier = Modifier.testTag("pc-accept-key")) { Text("I know, they got a new phone", color = Color.White) }
            else OutlinedButton(onClick = onDismiss, modifier = Modifier.testTag("pc-dismiss")) { Text("Continue anyway", color = Color.White) }
        }
    }
}
