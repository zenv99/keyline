package pc.android.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.KeystoreSeedWrapper
import pc.identity.SeedWrapper
import pc.phonebook.PhoneBook
import pc.phonebook.PhoneEntry
import pc.phonebook.PhoneQr
import java.io.File

/**
 * Keyline's own phone-number book: numbers saved from a scanned phone-number QR code. It is NOT the phone's address book:
 * Keyline asks for no contacts permission and never reads or writes system contacts. The list is stored on this phone only,
 * encrypted with a non-exportable Android Keystore AES-GCM key (the same audited wrapper as the identity seed, own alias),
 * in no-backup storage.
 */
class PhoneBookStore(private val file: File, private val wrapper: () -> SeedWrapper) {
    fun load(): PhoneBook = runCatching {
        if (!file.exists()) PhoneBook() else PhoneBook.decode(String(wrapper().unwrap(file.readBytes()), Charsets.UTF_8))
    }.getOrElse { PhoneBook() }

    fun save(book: PhoneBook) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(wrapper().wrap(book.encode().toByteArray(Charsets.UTF_8)))
        tmp.renameTo(file)
    }

    companion object {
        fun forContext(ctx: Context): PhoneBookStore {
            val app = ctx.applicationContext
            return PhoneBookStore(File(app.noBackupFilesDir, "pc-phonebook.bin")) { KeystoreSeedWrapper(app, alias = "pc-phonebook-wrap-v1") }
        }
    }
}

const val PHONE_QR_SCAN_HINT = "Also reads phone-number QR codes."
const val PHONE_CALL_NEEDS_NUMBER_TITLE = "Get a Keyline number to call this"
const val PHONE_CALL_NEEDS_NUMBER_BODY = "Calling a regular phone number goes through a Keyline number. Keyline-to-Keyline calls never need one."

/** "+12025550100" -> "+1 202 555 0100" for NANP (+1, 10 digits); every other number is shown exactly as stored (E.164). Display only. */
fun displayPhone(e164: String): String {
    val d = e164.removePrefix("+")
    if (d.startsWith("1") && d.length == 11) return "+1 ${d.substring(1, 4)} ${d.substring(4, 7)} ${d.substring(7)}"
    return e164
}

/** Opens the system dialer with the number (ACTION_DIAL needs no permission; nothing is dialled without the user's tap). */
fun dialThroughKeylineNumber(ctx: Context, e164: String): Boolean = try {
    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(e164))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
} catch (e: ActivityNotFoundException) { false }

/** Confirm sheet after a phone-number QR was scanned: shows the number, name field prefilled from the card, Save / Not now. */
@Composable
fun PhoneQrSaveSheet(result: PhoneQr.Result, onSave: (name: String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(result.name ?: "") }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-phoneqr-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().imePadding().padding(22.dp).testTag("kl-phoneqr-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Avatar(name.ifBlank { "#" }, null, 64.dp, icon = if (name.isBlank()) Icons.Default.Phone else null)
            Text("Phone number found", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(displayPhone(result.e164), color = KeylineColors.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-phoneqr-number"))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(PhoneQr.MAX_NAME) },
                label = { Text("Name") },
                placeholder = { Text("Who is this?") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth().testTag("kl-phoneqr-name"),
                colors = keylineFieldColors(),
            )
            Text("Saved only in Keyline on this phone, encrypted. Keyline doesn't read or change your phone's contacts.",
                color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-phoneqr-privacy"))
            Button({ onSave(name.trim()) }, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-phoneqr-save"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Save number", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-phoneqr-cancel")) { Text("Not now", color = KeylineColors.Muted) }
        }
    }
}

/** Saved phone numbers (Keyline's own list). Call: through the user's Keyline number if they have one, otherwise [onNeedNumber]. */
@Composable
fun SavedNumbersScreen(entries: List<PhoneEntry>, hasKeylineNumber: Boolean, onCall: (PhoneEntry) -> Unit, onNeedNumber: () -> Unit,
                       onRemove: (PhoneEntry) -> Unit, onBack: () -> Unit) {
    var pendingRemove by remember { mutableStateOf<PhoneEntry?>(null) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-saved-numbers"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-saved-numbers-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Saved phone numbers", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text("Numbers you saved from a QR code. They stay in Keyline on this phone, encrypted.", color = KeylineColors.Muted, fontSize = 14.sp)
        if (entries.isEmpty()) Text("Nothing saved yet. Scan a phone-number QR code on the Scan QR tab.", color = KeylineColors.Muted, fontSize = 14.sp,
            modifier = Modifier.testTag("kl-saved-numbers-empty"))
        else SectionCard("Phone numbers", Icons.Default.Phone) {
            entries.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("kl-saved-number-row"), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(e.name, null, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(displayPhone(e.e164), color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1)
                    }
                    IconButton({ if (hasKeylineNumber) onCall(e) else onNeedNumber() }, Modifier.testTag("kl-saved-number-call")) {
                        Icon(Icons.Default.Call, "Call", tint = KeylineColors.Accent) }
                    IconButton({ pendingRemove = e }, Modifier.testTag("kl-saved-number-remove")) { Icon(Icons.Default.Delete, "Remove", tint = KeylineColors.Muted) }
                }
            }
        }
    }
    pendingRemove?.let { e ->
        AlertDialog(onDismissRequest = { pendingRemove = null }, containerColor = KeylineColors.Surface,
            title = { Text("Remove ${e.name}?", color = KeylineColors.Text) },
            text = { Text("This removes the number from Keyline's list only.", color = KeylineColors.Muted) },
            confirmButton = { TextButton({ pendingRemove = null; onRemove(e) }) { Text("Remove", color = KeylineColors.Accent) } },
            dismissButton = { TextButton({ pendingRemove = null }) { Text("Cancel", color = KeylineColors.Muted) } })
    }
}

/** Shown when the user taps call on a saved number but has no Keyline number yet. */
@Composable
fun NeedKeylineNumberSheet(onGetNumber: () -> Unit, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-need-number-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().padding(22.dp).testTag("kl-need-number-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Text(PHONE_CALL_NEEDS_NUMBER_TITLE, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.testTag("kl-need-number-title"))
            Text(PHONE_CALL_NEEDS_NUMBER_BODY, color = KeylineColors.Muted, fontSize = 15.sp)
            Button(onGetNumber, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-need-number-get"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Get a number", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-need-number-cancel")) { Text("Not now", color = KeylineColors.Muted) }
        }
    }
}
