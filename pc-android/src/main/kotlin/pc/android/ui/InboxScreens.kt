package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.identity.*
import pc.inbox.*

/** "Inactive number" chip: shown when the directory has no valid heartbeat for that number (> 30 days without check-in). */
@Composable
fun LivenessChip(l: Liveness?, modifier: Modifier = Modifier) {
    val (text, color) = when (l) {
        Liveness.ACTIVE, null -> return
        Liveness.RENEW_DUE -> "Check-in overdue" to Color(0xFFFFB95C)
        Liveness.INACTIVE -> "Inactive number" to Color(0xFF9AA0A6)
    }
    Text(text, color = color, style = MaterialTheme.typography.labelMedium, modifier = modifier.testTag("pc-liveness-${l.name}")
        .clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp))
}

/** Request inbox (design-v1 §9.1 screen 6): first contacts wait here; nothing rings or lands in chats until accepted. */
@Composable
fun RequestInboxScreen(entries: List<RequestInbox.Entry>, powParams: PowParams, onAccept: (PublicIdentity) -> Unit, onBlock: (PublicIdentity) -> Unit,
                       onReport: (PublicIdentity) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Requests", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("People who didn't scan your QR land here. Ordinary requests arrive quietly. Only senders who look automated are asked for a voucher, a small one-time fee, or a signed check-in.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val pending = entries.filter { it.state == RequestInbox.State.PENDING }
        if (pending.isEmpty()) Text("No requests.", modifier = Modifier.testTag("pc-inbox-empty"))
        pending.forEach { e -> RequestCard(e, powParams, onAccept, onBlock, onReport) }
        val handled = entries.count { it.state != RequestInbox.State.PENDING }
        if (handled > 0) Text("$handled handled (accepted, blocked or reported).", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onBack) { Text("Back") }
    }
}

@Composable
private fun RequestCard(e: RequestInbox.Entry, p: PowParams, onAccept: (PublicIdentity) -> Unit, onBlock: (PublicIdentity) -> Unit, onReport: (PublicIdentity) -> Unit) {
    val r = e.request; var confirmReport by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp).testTag("pc-request"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF2B3A55)), contentAlignment = Alignment.Center) { Text(r.displayName.take(1).uppercase(), color = Color.White, fontSize = 20.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.displayName, style = MaterialTheme.typography.titleMedium)
                Text("Stranger · key " + SafetyCode.fingerprint(r.sender).take(10).chunked(5).joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LivenessChip(e.liveness)
        }
        if (r.note.isNotBlank()) Text("“${r.note}”", style = MaterialTheme.typography.bodyMedium)
        Text("Name not checked: it's what they typed.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onAccept(r.sender) }, modifier = Modifier.testTag("pc-accept")) { Text("Accept") }
            OutlinedButton(onClick = { onBlock(r.sender) }, modifier = Modifier.testTag("pc-block")) { Text("Block") }
            TextButton(onClick = { confirmReport = true }, modifier = Modifier.testTag("pc-report")) { Text("Report", color = MaterialTheme.colorScheme.error) }
        }
        if (confirmReport) AlertDialog(onDismissRequest = { confirmReport = false }, title = { Text("Report ${r.displayName}?") },
            text = { Text("They will be blocked. The report is kept on this phone only; nothing is sent to anyone.") },
            confirmButton = { TextButton(onClick = { confirmReport = false; onReport(r.sender) }, modifier = Modifier.testTag("pc-report-confirm")) { Text("Block and report") } },
            dismissButton = { TextButton(onClick = { confirmReport = false }) { Text("Cancel") } })
    }
}

/** Legacy estimate helper kept so older tests compile; the PoW slider was removed on 24 Nov 2026. */
const val PHONE_HASH_MS_16MIB = 55.0
fun powSeconds(p: PowParams): String { val s = p.expectedMillis(PHONE_HASH_MS_16MIB * p.memKiB / (16 * 1024) * p.iterations) / 1000; return if (s < 1) "under a second" else "${"%.0f".format(s)} s" }

/** Settings copy for automatic spam protection. The difficulty slider was removed (24 Nov 2026). */
@Composable
@Suppress("UNUSED_PARAMETER")
fun PowSetting(bits: Int, onBits: (Int) -> Unit) {
    Column(Modifier.testTag("pc-pow-setting")) {
        Text("Spam protection", style = MaterialTheme.typography.titleMedium)
        Text("Ordinary first contacts go through quietly. Limits tighten only if a sender looks automated; then they can use a voucher from someone you know, a small one-time fee, or a signed check-in. Invites and people you already know stay friction-free. No puzzles.",
            style = MaterialTheme.typography.bodySmall)
    }
}
