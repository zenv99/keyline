package pc.android.ui


import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.IdentityRepository
import pc.identity.*
import pc.security.*

@Composable
internal fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)

// ---------------- Onboarding: one tap, done (< 10 s) ----------------
/** One screen. The key is generated silently when the user taps Start; backup is offered later, not here. */
@Composable
fun KeylineHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("pc-keyline-header")) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(pc.android.R.drawable.keyline_logo), contentDescription = "KeyLine logo", modifier = Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Text("KeyLine", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun OnboardingScreen(busy: Boolean, error: String? = null, onStart: () -> Unit, onRestore: () -> Unit) {
    ScreenColumn {
        Spacer(Modifier.height(32.dp))
        KeylineHeader()
        Spacer(Modifier.height(8.dp))
        Text("No phone number, no email.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pc-error")) }
        Button(onClick = onStart, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("pc-create")) {
            if (busy) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text("Setting up…") } else Text("Start")
        }
        TextButton(onClick = onRestore, enabled = !busy) { Text("Restore backup") }
    }
}

// ---------------- Me: invite QR ----------------
/**
 * The QR is an invite: scanning it adds you with no extra friction. Under it is the full pc1 key (never shown).
 * Backup is offered here later as one dismissible card.
 */
@Composable
fun NumberCardScreen(s: IdentityRepository.State, inviteText: String, pendingRequests: Int, showBackupPrompt: Boolean,
                     onShare: () -> Unit, onAdd: () -> Unit, onRequests: () -> Unit, onSettings: () -> Unit, onBackup: () -> Unit, onDismissBackup: () -> Unit) {
    ScreenColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Me", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).testTag("pc-me"))
            TextButton(onClick = onSettings, modifier = Modifier.testTag("pc-open-settings")) { Text("Settings") }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1B2A4A), Color(0xFF2B1B4A), Color(0xFF0F3B3A)))).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            QrCode(inviteText, "Your invite QR code", 240.dp)
            Text("Let a friend scan this to add you", color = Color(0xFFD6DEEF), style = MaterialTheme.typography.bodyMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onAdd, modifier = Modifier.weight(1f).height(52.dp).testTag("pc-open-add")) { Text("Add contact") }
            FilledTonalButton(onClick = onShare, modifier = Modifier.weight(1f).height(52.dp)) { Text("Share invite") }
        }
        FilledTonalButton(onClick = onRequests, modifier = Modifier.fillMaxWidth().testTag("pc-open-inbox")) { Text(if (pendingRequests > 0) "Requests ($pendingRequests)" else "Requests") }
        if (showBackupPrompt) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp).testTag("pc-backup-prompt")) {
            Text("Back up your account", style = MaterialTheme.typography.titleMedium)
            Text("If you lose this phone, a backup is the only way to keep your contacts.", style = MaterialTheme.typography.bodySmall)
            Row { TextButton(onClick = onBackup) { Text("Back up") }; TextButton(onClick = onDismissBackup) { Text("Later") } }
        }
    }
}

// ---------------- Add contact: QR ----------------
@Composable
fun AddContactScreen(onScanned: (String) -> Unit, onBack: () -> Unit) {
    var camera by remember { mutableStateOf(false) }
    ScreenColumn {
        Text("Add contact", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (camera) QrScannerView(onResult = { camera = false; onScanned(it) }) else
            Button(onClick = { camera = true }, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("pc-open-camera")) { Text("Scan their QR code") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

// ---------------- Verify in person (optional, Settings) ----------------
/** Pick a contact, show my QR for them, scan theirs. The QR carries both keys, so it also catches a wrong key for me. */
@Composable
fun VerifyInPersonScreen(me: PublicIdentity, contacts: List<IdentityRepository.Contact>, onVerified: (name: String, key: PublicIdentity) -> Unit, onBack: () -> Unit) {
    var pick by remember { mutableStateOf(contacts.firstOrNull()) }; var scanned by remember { mutableStateOf("") }; var camera by remember { mutableStateOf(false) }
    ScreenColumn {
        Text("Check in person", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Optional. Meet, then scan each other's code.", style = MaterialTheme.typography.bodyMedium)
        if (contacts.isEmpty()) Text("No contacts yet.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { contacts.take(4).forEach { c -> FilterChip(pick == c, { pick = c; scanned = "" }, label = { Text(c.name) }) } }
        pick?.let { c ->
            QrCode(SafetyCode.qrPayload(me, c.trust.key), "Your check code for ${c.name}", 200.dp)
            if (camera) QrScannerView(onResult = { scanned = it; camera = false }) else
                FilledTonalButton(onClick = { camera = true }, modifier = Modifier.testTag("pc-open-camera")) { Text("Scan ${c.name}'s code") }
            OutlinedTextField(scanned, { scanned = it }, label = { Text("Scanned code") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("pc-scanned"))
            when (if (scanned.isBlank()) null else SafetyQr.check(scanned.trim(), me, c.trust.key)) {
                SafetyQr.Result.MATCH -> {
                    Text("✓ Keys match on both phones", color = securityColor(BadgeState.SECURE, androidx.compose.foundation.isSystemInDarkTheme()), modifier = Modifier.testTag("pc-match"))
                    Button(onClick = { onVerified(c.name, c.trust.key) }, modifier = Modifier.fillMaxWidth().testTag("pc-mark-verified")) { Text("Done") }
                }
                SafetyQr.Result.MISMATCH -> Text("✗ This code doesn't match. One of you has the wrong key.", color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pc-mismatch"))
                SafetyQr.Result.INVALID -> Text("That isn't a check code.", color = MaterialTheme.colorScheme.error)
                null -> {}
            }
        }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

// ---------------- Settings: essentials only ----------------
@Composable
fun SettingsScreen(powBits: Int, onPowBits: (Int) -> Unit, onBackup: () -> Unit, onVerifyInPerson: () -> Unit, onRotate: () -> Unit, onBack: () -> Unit,
                   privateCalls: Boolean = true, onPrivateCalls: (Boolean) -> Unit = {}, plusStatus: String? = null, onPlus: (() -> Unit)? = null, onNumbers: (() -> Unit)? = null) {
    ScreenColumn {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        ListItem(headlineContent = { Text("Back up") }, supportingContent = { Text("Save an encrypted copy of your account") },
            trailingContent = { TextButton(onClick = onBackup, modifier = Modifier.testTag("pc-open-backup")) { Text("Open") } })
        ListItem(headlineContent = { Text("Check a contact in person") }, supportingContent = { Text("Optional: scan each other's code") },
            trailingContent = { TextButton(onClick = onVerifyInPerson, modifier = Modifier.testTag("pc-open-verify")) { Text("Open") } })
        ListItem(headlineContent = { Text("Private calls over Tor") }, supportingContent = { Text("Routes voice calls through Tor so the other person and the call relay do not see your IP. If the person you call has it off, calls use an encrypted relay instead, which can see your IP address.") },
            trailingContent = { Switch(privateCalls, onPrivateCalls, modifier = Modifier.testTag("pc-private-calls")) })
        // Plus settings row lives in src/plus; omitted from the customer APK.
        if (pc.android.KeylineFeatures.PLUS_ENABLED && onPlus != null) { /* re-enable via src/plus */ }
        if (onNumbers != null) ListItem(headlineContent = { Text("Get a number") },
            supportingContent = { Text("Get a number or eSIM from a partner. Price shown on their site.") },
            trailingContent = { TextButton(onClick = onNumbers, modifier = Modifier.testTag("pc-open-numbers")) { Text("Open") } })
        PowSetting(powBits, onPowBits)
        ListItem(headlineContent = { Text("New key") }, supportingContent = { Text("If you think your key was exposed") },
            trailingContent = { TextButton(onClick = onRotate, modifier = Modifier.testTag("pc-open-rotate")) { Text("Open") } })
        TextButton(onClick = onBack) { Text("Back") }
    }
}

// ---------------- Plus (disabled) ----------------
// The unlock screen and "Get a Plus" CTA are kept in src/plus and are not compiled into
// the customer APK. See KeylineFeatures.PLUS_ENABLED.

// ---------------- Backup / restore / rotate ----------------
@Composable
fun PassphraseScreen(title: String, explain: String, confirm: Boolean, action: String, busy: Boolean, error: String?, onSubmit: (CharArray) -> Unit, onBack: () -> Unit) {
    var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }
    val ok = p1.length >= BackupCodec.MIN_PASSPHRASE && (!confirm || p1 == p2)
    ScreenColumn {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(explain, style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(p1, { p1 = it }, label = { Text("Passphrase (at least ${BackupCodec.MIN_PASSPHRASE} characters)") }, visualTransformation = PasswordVisualTransformation(),
            singleLine = true, modifier = Modifier.fillMaxWidth().testTag("pc-pass1"))
        if (confirm) OutlinedTextField(p2, { p2 = it }, label = { Text("Repeat passphrase") }, visualTransformation = PasswordVisualTransformation(), singleLine = true,
            isError = p2.isNotEmpty() && p1 != p2, modifier = Modifier.fillMaxWidth().testTag("pc-pass2"))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pc-error")) }
        Button(onClick = { onSubmit(p1.toCharArray()) }, enabled = ok && !busy, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("pc-submit")) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(action)
        }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

@Composable
fun RotateScreen(busy: Boolean, onRotate: (reason: String) -> Unit, onBack: () -> Unit) {
    var reason by remember { mutableStateOf("scheduled") }
    ScreenColumn {
        Text("Rotate key", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("You get a new key and a new number. Your old key signs a key-move so contacts can follow you, but they will need to verify your safety code again before calls show Secure.",
            style = MaterialTheme.typography.bodyMedium)
        listOf("scheduled" to "Routine rotation", "device-change" to "Moving to a new phone", "suspected-compromise" to "I think my key was exposed").forEach { (k, v) ->
            Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(reason == k, { reason = k }); Text(v) }
        }
        if (reason == "suspected-compromise") Text("Also tell important contacts in person. Someone with your old key could sign a move too; that's why re-verifying is required.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Button(onClick = { onRotate(reason) }, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("pc-rotate")) { Text(if (busy) "Rotating…" else "Rotate now") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

// ---------------- In-call screen preview: badge + anomaly banner ----------------
/**
 * Drives the real BadgeEngine with the supported call paths. When everything is fine nothing extra is shown.
 * Any anomaly: badge turns red, the red banner appears with the reason, and the alert beep + vibration fire once.
 */
@Composable
fun CallPreviewScreen(contactName: String, verified: Boolean, keyChanged: Boolean, alert: pc.android.AlertSignal?, onAcceptNewKey: () -> Unit, onBack: () -> Unit,
                      initialScenario: Int = 1, showPreviewControls: Boolean = true, poorConnection: pc.voice.CallQualityMonitor.Reason? = null) {
    val scenarios = remember(verified, keyChanged) { listOf(
        "Connecting" to CallSecurityInputs(millisSinceStart = 500, keyChanged = keyChanged),
        "Standard call (TURN relay)" to CallSecurityInputs(Transport.RELAY, true, null, true, verified, keyChanged, millisSinceStart = 5000),
        "Private call (Tor)" to CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, verified, keyChanged, millisSinceStart = 5000),
        "Regular phone call" to CallSecurityInputs(Transport.PSTN, millisSinceStart = 5000),
        "Key changed" to CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, verified, true, millisSinceStart = 5000),
        "Downgraded" to CallSecurityInputs(Transport.RELAY, true, null, true, verified, false, millisSinceStart = 5000, anomalies = setOf(Anomaly.DOWNGRADE)),
    ) }
    var i by remember { mutableIntStateOf(initialScenario) }
    var dismissed by remember { mutableStateOf(setOf<Int>()) }; var ended by remember { mutableStateOf(false) }
    val result = BadgeEngine.evaluate(scenarios[i].second)
    LaunchedEffect(i, result.banner) { if (result.banner.isNotEmpty()) alert?.fire() }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B0F17), Color(0xFF1A2233)))).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        AnimatedContent(result, label = "badge") { r -> SecurityBadge(r, contactName) }
        if (i !in dismissed && !ended) AnomalyBanner(result, contactName, onEndCall = { ended = true }, onAcceptNewKey = { onAcceptNewKey(); dismissed = dismissed + i },
            onDismiss = { dismissed = dismissed + i }, modifier = Modifier.padding(top = 16.dp))
        var poorShown by remember(poorConnection) { mutableStateOf(poorConnection != null) }
        if (poorShown && !ended) PoorConnectionPrompt(poorConnection, onDismiss = { poorShown = false }, modifier = Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(28.dp))
        Box(Modifier.size(120.dp).clip(RoundedCornerShape(60.dp)).background(Color(0xFF2B3A55)), contentAlignment = Alignment.Center) {
            Text(contactName.take(1).uppercase(), color = Color.White, fontSize = 48.sp)
        }
        Spacer(Modifier.height(12.dp)); Text(contactName, color = Color.White, style = MaterialTheme.typography.headlineSmall)
        Text(if (ended) "Call ended" else "00:42", color = Color(0xFFB0B8C8), modifier = Modifier.testTag("pc-call-status"))
        Spacer(Modifier.weight(1f))
        if (showPreviewControls) {
            Text("Preview path", color = Color(0xFFB0B8C8), style = MaterialTheme.typography.labelMedium)
            scenarios.forEachIndexed { idx, (label, _) ->
                FilterChip(selected = idx == i, onClick = { i = idx; ended = false }, label = { Text(label) }, modifier = Modifier.testTag("pc-scn-$idx"))
            }
            TextButton(onClick = onBack) { Text("Back", color = Color.White) }
        } else CallControls()
    }
}

/** Call controls row (mute, speaker, end, more) as in design-v1 §9. Visual only in the preview. */
@Composable
fun CallControls() {
    Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        listOf("Mute" to Color(0xFF2B3A55), "Speaker" to Color(0xFF2B3A55), "End" to Color(0xFFD93025), "More" to Color(0xFF2B3A55)).forEach { (l, c) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(32.dp)).background(c), contentAlignment = Alignment.Center) {
                    Icon(when (l) { "Mute" -> androidx.compose.material.icons.Icons.Filled.Clear; "Speaker" -> androidx.compose.material.icons.Icons.Filled.Notifications
                        "End" -> androidx.compose.material.icons.Icons.Filled.Call; else -> androidx.compose.material.icons.Icons.Filled.MoreVert }, l, tint = Color.White)
                }
                Spacer(Modifier.height(6.dp)); Text(l, color = Color(0xFFB0B8C8), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
