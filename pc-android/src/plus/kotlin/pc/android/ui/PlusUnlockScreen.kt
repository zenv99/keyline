package pc.android.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Kept behind KeylineFeatures.PLUS_ENABLED. Compiled into tests (and a future re-enable
 * by adding this source set to main). Not shipped in the customer APK.
 */
const val PLUS_PLANS_URL = "https://keyline.tech/#pricing"
/** Paste a KL-PLUS key; it is checked on the phone (no account, no server) and kept in the Keystore-protected store. */
@Composable
fun PlusUnlockScreen(status: String?, message: String?, ok: Boolean, onUnlock: (String) -> Unit, onRemove: () -> Unit, onBack: () -> Unit, keyId: String? = null,
                     allowScan: Boolean = true, initialCode: String = "") {
    var code by remember { mutableStateOf(initialCode) }
    var scanning by remember { mutableStateOf(false) }
    ScreenColumn {
        Text("Keyline Plus", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(status ?: "Not unlocked", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("pc-plus-current"))
        if (status != null && keyId != null) Text("Key ID: $keyId", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("pc-plus-keyid"))
        Text("Paste or scan the key you received. It's checked on this phone; nothing is sent anywhere.", style = MaterialTheme.typography.bodyMedium)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        OutlinedButton(onClick = { runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(PLUS_PLANS_URL))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }, modifier = Modifier.fillMaxWidth().testTag("pc-plus-get")) { Text("Get a Plus key · price shown at checkout") }
        Text("Keyline Plus is an optional upgrade. Its price is shown only at checkout on keyline.tech, when payments go live. Your key arrives as a QR code and a copy-paste code.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("pc-plus-pay-note"))
        if (allowScan) {
            OutlinedButton(onClick = { scanning = !scanning }, modifier = Modifier.fillMaxWidth().testTag("pc-plus-scan")) { Text(if (scanning) "Stop scanning" else "Scan Key QR") }
            if (scanning) QrScannerView(onResult = { code = it.trim(); scanning = false })
        }
        OutlinedTextField(code, { code = it }, label = { Text("KL-PLUS-…") }, minLines = 2, maxLines = 4,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag("pc-plus-input"))
        message?.let { Text(it, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pc-plus-message")) }
        Button(onClick = { onUnlock(code) }, enabled = code.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp).testTag("pc-plus-unlock")) { Text("Unlock") }
        if (status != null) TextButton(onClick = onRemove, modifier = Modifier.testTag("pc-plus-remove")) { Text("Remove key from this phone") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

