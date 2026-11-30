package pc.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.security.PrivacyStatus
import pc.security.PrivacyStatus.Rollup
import pc.security.PrivacyStatus.RowId
import pc.security.PrivacyStatus.Snapshot
import pc.security.PrivacyStatus.Tone

/** Existing Keyline / BadgeEngine tokens only — not a theme change. */
private object PrivacyColors {
    val ok = Color(0xFF6DD58C)          // BadgeEngine SECURE
    val check = Color(0xFFFFB95C)       // BadgeEngine PARTIAL; 11.36:1 on #0B0E14, 10.35:1 on #141923
    val caution = Color(0xFFF5B942)     // KeylineColors.Amber — VPN off / IP visible
    val alert = Color(0xFFFF6B78)       // Keyline error
    val off = Color(0xFF9AA0A6)         // BadgeEngine CHECKING / grey Off
    val muted = Color(0xFF9AA6C2)       // Keyline muted (not Dim: Dim fails 4.5:1 on surface)
    val text = Color(0xFFECF2FF)
    val surface = Color(0xFF141923)
    val obsidian = Color(0xFF0B0E14)
    val outline = Color(0xFF263044)
}

private fun toneColor(t: Tone) = when (t) {
    Tone.OK -> PrivacyColors.ok
    Tone.CHECK -> PrivacyColors.check
    Tone.ALERT -> PrivacyColors.alert
    Tone.OFF, Tone.NEUTRAL -> PrivacyColors.off
}

/** This phone's VPN only: on = green, off = caution amber (not grey, not red). Never a contact's VPN. */
internal fun vpnIndicatorColor(vpnOn: Boolean): Color = if (vpnOn) PrivacyColors.ok else PrivacyColors.caution

private fun rollupIcon(r: Rollup): ImageVector = when (r) {
    Rollup.QUIET -> Icons.Filled.Lock
    Rollup.CHECK, Rollup.ALERT -> Icons.Filled.Warning
}

/**
 * Chat-list control: a quiet shield when everything is normal, and a labelled chip only for Check or Alert.
 * [largeFont] moves the labelled chip into a tighter trailing slot so "Your chats" still fits at 200% font scale.
 */
@Composable
fun PrivacyStatusChip(snapshot: Snapshot, onOpen: () -> Unit, largeFont: Boolean = false, modifier: Modifier = Modifier) {
    val cd = if (snapshot.showChip) snapshot.chipContentDescription else snapshot.quietContentDescription
    if (!snapshot.showChip) {
        IconButton(onClick = onOpen, modifier = modifier.testTag("kl-privacy-quiet").semantics { contentDescription = cd; role = Role.Button }) {
            Icon(Icons.Filled.Lock, null, tint = PrivacyColors.muted, modifier = Modifier.size(if (largeFont) 22.dp else 18.dp))
        }
        return
    }
    val c = if (snapshot.rollup == Rollup.ALERT) PrivacyColors.alert else PrivacyColors.caution
    Row(
        modifier
            .testTag("kl-privacy-chip")
            .clip(RoundedCornerShape(50))
            .background(c.copy(alpha = 0.16f))
            .clickable(onClickLabel = "Privacy status details") { onOpen() }
            .semantics(mergeDescendants = true) { contentDescription = cd; role = Role.Button }
            .padding(horizontal = if (largeFont) 10.dp else 12.dp, vertical = 6.dp)
            .defaultMinSize(minHeight = 32.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(rollupIcon(snapshot.rollup), null, tint = c, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(snapshot.chipLabel, color = c, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Keyline 2.0: one status line ("VPN: Off") in its row tone, for Settings → Calls under Always use relay. Existing colours only. */
@Composable
fun PrivacyStatusLine(row: PrivacyStatus.Row, modifier: Modifier = Modifier) {
    Text("${row.name}: ${row.state}", color = rowColor(row), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
        modifier = modifier.testTag("kl-privacy-line-${row.id.name}"))
}

private fun rowColor(row: PrivacyStatus.Row) =
    if (row.id == PrivacyStatus.RowId.VPN) vpnIndicatorColor(row.tone == Tone.OK) else toneColor(row.tone)


@Composable
fun PrivacyVpnChip(snapshot: Snapshot, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val c = vpnIndicatorColor(snapshot.vpnChipTone == Tone.OK)
    Row(
        modifier
            .testTag("kl-vpn-chip")
            .clip(RoundedCornerShape(50))
            .background(c.copy(alpha = 0.16f))
            .clickable { onOpen() }
            .semantics(mergeDescendants = true) { contentDescription = snapshot.vpnChip + ". Double tap to learn what a VPN hides."; role = Role.Button }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Lock, null, tint = c, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(snapshot.vpnChip, color = c, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PrivacyCallUnverifiedLabel(snapshot: Snapshot, modifier: Modifier = Modifier) {
    val label = snapshot.callUnverifiedLabel ?: return
    val alert = snapshot.callUnverifiedLabel == PrivacyStatus.Copy.VERIFIED_CHANGED
    val c = if (alert) PrivacyColors.alert else PrivacyColors.off
    Text(label, color = c, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = modifier.testTag("kl-call-verified"))
}

/** Keyline 1.1.0 (11:29): one-sided Extra security: Tor call on the relay. Same style as [PrivacyCallUnverifiedLabel]. */
@Composable
fun PrivacyCallTorNote(show: Boolean, modifier: Modifier = Modifier) {
    if (!show) return
    Text(pc.security.MixedTorCall.NOTE, color = PrivacyColors.off, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = modifier.padding(horizontal = 24.dp).testTag("kl-call-tor-note"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyStatusSheet(
    snapshot: Snapshot,
    onRow: (PrivacyStatus.Row) -> Unit,
    onFix: (PrivacyStatus.Row) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(PrivacyColors.surface)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
            .testTag("kl-privacy-sheet")
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(4.dp)).background(PrivacyColors.outline))
        }
        Text(PrivacyStatus.Copy.SHEET_TITLE, color = PrivacyColors.text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        Text(snapshot.summary, color = PrivacyColors.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp).testTag("kl-privacy-summary"))
        section(PrivacyStatus.Copy.SECTION_NOW, snapshot.now, onRow, onFix)
        if (snapshot.thisChat.isNotEmpty()) section(PrivacyStatus.Copy.SECTION_CHAT, snapshot.thisChat, onRow, onFix)
        section(PrivacyStatus.Copy.SECTION_DELIVERY, snapshot.delivery, onRow, onFix)
        section(PrivacyStatus.Copy.SECTION_DEVICE, snapshot.onDevice, onRow, onFix)
    }
}

@Composable
fun PrivacyExplainer(row: PrivacyStatus.Row, onFix: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = rowColor(row)
    Column(modifier.fillMaxWidth().background(PrivacyColors.surface).padding(horizontal = 24.dp, vertical = 16.dp).padding(bottom = 24.dp).testTag("kl-privacy-explainer")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Info, null, tint = c)
            }
            Spacer(Modifier.width(12.dp))
            Text(row.explainerTitle, color = PrivacyColors.text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        row.explainer.forEach { para ->
            Text(para, color = PrivacyColors.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 10.dp))
        }
        if (onFix != null && row.fixLabel != null) {
            TextButton(onClick = onFix, modifier = Modifier.testTag("kl-privacy-explainer-fix").defaultMinSize(minHeight = 48.dp)) {
                Text(row.fixLabel!!, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun section(title: String, rows: List<PrivacyStatus.Row>, onRow: (PrivacyStatus.Row) -> Unit, onFix: (PrivacyStatus.Row) -> Unit) {
    if (rows.isEmpty()) return
    Text(
        title,
        color = PrivacyColors.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 4.dp)
    )
    rows.forEach { row -> PrivacyRow(row, onClick = { onRow(row) }, onFix = row.fixLabel?.let { { onFix(row) } }) }
}

@Composable
private fun PrivacyRow(row: PrivacyStatus.Row, onClick: () -> Unit, onFix: (() -> Unit)?) {
    val c = rowColor(row)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = row.explainerTitle, onClick = onClick)
            .defaultMinSize(minHeight = 56.dp)
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .testTag("kl-privacy-row-${row.id.name}")
            .semantics { contentDescription = "${row.name}: ${row.state}. Double tap for details."; role = Role.Button },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(rowIcon(row.id, row.tone), null, tint = c, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.name, color = PrivacyColors.text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(row.state, color = c, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        if (onFix != null && row.fixLabel != null) {
            TextButton(
                onClick = onFix,
                modifier = Modifier.testTag("kl-privacy-fix-${row.id.name}").defaultMinSize(minHeight = 48.dp, minWidth = 48.dp)
                    .semantics { contentDescription = "${row.fixLabel} ${row.name}"; role = Role.Button }
            ) { Text(row.fixLabel!!, color = PrivacyColors.text, fontWeight = FontWeight.SemiBold) }
        }
    }
}

private fun rowIcon(id: RowId, tone: Tone): ImageVector = when (id) {
    RowId.APP_LOCK, RowId.SCREEN_SECURITY -> Icons.Filled.Lock
    RowId.VERIFIED, RowId.CODE_CHANGED -> if (tone == Tone.OK) Icons.Filled.Lock else Icons.Filled.Lock
    RowId.CALL_PATH -> Icons.Filled.Lock
    else -> Icons.Filled.Lock
}
