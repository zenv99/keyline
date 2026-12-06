package pc.android.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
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

/** 1.1.0: subtitle under the scanner title (the owner's wording, 27 Nov). Same text as PcUiHooks.SCAN_SUBTITLE in the app module. */
const val PHONE_QR_SCAN_HINT = "Point at QR code of someone's phone number to save it"
/** 2.2.11: where a text to a saved number points when the user has no KeyLine invite link yet (always the newest release). */
const val KEYLINE_SITE = "https://keyline.tech"

/**
 * "+12025550100" -> "+1 202 555 0100" for NANP (+1, 10 digits). Other numbers: "+CC" then the rest in groups of 3 (last group
 * up to 4), with the country-code length from the ITU-T E.164 assignment (1 and 7 are one digit; the listed codes two
 * digits; everything else three). Display only; the stored value stays E.164.
 */
fun displayPhone(e164: String): String {
    val d = e164.removePrefix("+")
    if (!e164.startsWith("+") || d.any { !it.isDigit() } || d.length < 7) return e164
    if (d.startsWith("1") && d.length == 11) return "+1 ${d.substring(1, 4)} ${d.substring(4, 7)} ${d.substring(7)}"
    val two = setOf("20","27","30","31","32","33","34","36","39","40","41","43","44","45","46","47","48","49","51","52","53","54","55","56","57","58",
        "60","61","62","63","64","65","66","81","82","84","86","90","91","92","93","94","95","98")
    val ccLen = when { d[0] == '1' || d[0] == '7' -> 1; d.substring(0, 2) in two -> 2; else -> 3 }
    val rest = d.substring(ccLen)
    val groups = mutableListOf<String>(); var i = 0
    while (rest.length - i > 4) { groups += rest.substring(i, i + 3); i += 3 }
    groups += rest.substring(i)
    return "+" + d.substring(0, ccLen) + " " + groups.joinToString(" ")
}

/** The system dialer with the number filled in (ACTION_DIAL needs no permission; nothing is dialled without the user's tap). */
fun dialerIntent(e164: String): Intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(e164))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Opens the system dialer. False when the phone has no dialer app. */
fun dialPhoneNumber(ctx: Context, e164: String): Boolean = try { ctx.startActivity(dialerIntent(e164)); true } catch (e: ActivityNotFoundException) { false }

/** 2.2.11: the text prefilled for a saved number: the user's own invite link if there is one, else the KeyLine site. */
fun inviteSmsBody(link: String?): String = "Chat with me on KeyLine: ${link?.trim()?.takeIf { it.isNotEmpty() } ?: KEYLINE_SITE}"

/**
 * 2.2.11: the phone's own text-message app with [body] typed in and the number as the only recipient. ACTION_SENDTO with
 * smsto: needs no SMS permission and KeyLine never sends anything: the user reads the text and taps send there.
 */
fun smsIntent(e164: String, body: String): Intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$e164"))
    .putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Opens the text-message app. False when the phone has none. */
fun messageViaSms(ctx: Context, e164: String, body: String): Boolean = try { ctx.startActivity(smsIntent(e164, body)); true } catch (e: ActivityNotFoundException) { false }

/** 2.2.6: the toast after a scanned number is saved, e.g. "Saved +1 555 123 4567". */
fun phoneSavedToast(e164: String): String = "Saved ${displayPhone(e164)}"

/**
 * 2.2.6: a number from a QR code with no country code (e.g. a contacts card with "0812 3456 7890" or "(555) 123-4567"),
 * written as an international number for the first country in [countryIsos] where Android's own number rules accept it
 * (PhoneNumberUtils, no permission). Only a suggestion: the save sheet shows it in an editable field for the user to check.
 */
fun guessE164(raw: String, countryIsos: List<String?>): String? = countryIsos.asSequence()
    .mapNotNull { it?.trim()?.uppercase()?.takeIf { c -> c.length == 2 } }.distinct()
    .mapNotNull { iso -> runCatching { PhoneNumberUtils.formatNumberToE164(raw, iso) }.getOrNull()?.let { PhoneQr.normalize(it) } }
    .firstOrNull()

/** The phone's country for [guessE164]: SIM, then network, then the language setting. TelephonyManager reads need no permission. */
fun deviceCountryIsos(ctx: Context): List<String?> {
    val tm = runCatching { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
    return listOf(runCatching { tm?.simCountryIso }.getOrNull(), runCatching { tm?.networkCountryIso }.getOrNull(), java.util.Locale.getDefault().country)
}

/**
 * Confirm sheet after a phone-number QR was scanned: shows the number, name field prefilled from the card, Save / Not now.
 * 2.2.6: [scannedWithoutCountryCode] is the number as written in a code that had no country code. Then the number is an
 * editable field (prefilled with [result].e164, the suggestion, or the raw number) and Save works only for a valid
 * international number. [onSave] gets the name and the E.164 number to store.
 */
@Composable
fun PhoneQrSaveSheet(result: PhoneQr.Result, onSave: (name: String, e164: String) -> Unit, onDismiss: () -> Unit,
                     scannedWithoutCountryCode: String? = null) {
    var name by rememberSaveable { mutableStateOf(result.name ?: "") }
    var number by rememberSaveable { mutableStateOf(result.e164.ifEmpty { scannedWithoutCountryCode ?: "" }) }
    val e164 = if (scannedWithoutCountryCode == null) result.e164 else PhoneQr.normalize(number)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-phoneqr-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().imePadding().padding(22.dp).testTag("kl-phoneqr-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Avatar(name.ifBlank { "#" }, null, 64.dp, icon = if (name.isBlank()) Icons.Default.Phone else null)
            Text("Phone number found", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            if (scannedWithoutCountryCode == null) {
                Text(displayPhone(result.e164), color = KeylineColors.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-phoneqr-number"))
            } else {
                Text("This QR code has $scannedWithoutCountryCode with no country code. Add the right country code, then save.",
                    color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-phoneqr-no-cc"))
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it.take(30) },
                    label = { Text("Phone number") },
                    placeholder = { Text("+ country code and number") },
                    singleLine = true,
                    isError = e164 == null,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().testTag("kl-phoneqr-number-edit"),
                    colors = keylineFieldColors(),
                )
            }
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
            Text("Saved only in KeyLine on this phone, encrypted. KeyLine doesn't read or change your phone's contacts.",
                color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-phoneqr-privacy"))
            Button({ e164?.let { onSave(name.trim(), it) } }, enabled = e164 != null, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-phoneqr-save"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Save number", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-phoneqr-cancel")) { Text("Not now", color = KeylineColors.Muted) }
        }
    }
}

/**
 * 2.2.11: one saved phone number with Message and Call. Used on the Saved phone numbers screen and in the Contacts tab.
 * [onRemove] null hides the remove button. Tags are "<tagPrefix>-row", "-message", "-call", "-remove".
 */
@Composable
fun PhoneNumberRow(e: PhoneEntry, onMessage: (PhoneEntry) -> Unit, onCall: (PhoneEntry) -> Unit, onRemove: ((PhoneEntry) -> Unit)? = null,
                   tagPrefix: String = "kl-saved-number", modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag("$tagPrefix-row"), verticalAlignment = Alignment.CenterVertically) {
        Avatar(e.name, null, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(displayPhone(e.e164), color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1)
        }
        IconButton({ onMessage(e) }, Modifier.testTag("$tagPrefix-message")) { Icon(KeylineIcons.Chat, "Message", tint = KeylineColors.Accent) }
        IconButton({ onCall(e) }, Modifier.testTag("$tagPrefix-call")) { Icon(Icons.Default.Call, "Call", tint = KeylineColors.Accent) }
        if (onRemove != null) IconButton({ onRemove(e) }, Modifier.testTag("$tagPrefix-remove")) { Icon(Icons.Default.Delete, "Remove", tint = KeylineColors.Muted) }
    }
}

/** Saved phone numbers (Keyline's own list). 2.2.11: Message opens the text app, Call opens the phone's dialer; neither needs a KeyLine number. */
@Composable
fun SavedNumbersScreen(entries: List<PhoneEntry>, onMessage: (PhoneEntry) -> Unit, onCall: (PhoneEntry) -> Unit,
                       onRemove: (PhoneEntry) -> Unit, onBack: () -> Unit) {
    var pendingRemove by remember { mutableStateOf<PhoneEntry?>(null) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-saved-numbers"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-saved-numbers-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Saved phone numbers", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text("Numbers you saved from a QR code. They stay in KeyLine on this phone, encrypted.", color = KeylineColors.Muted, fontSize = 14.sp)
        if (entries.isEmpty()) Text("Nothing saved yet. Scan a phone-number QR code on the Scan QR tab.", color = KeylineColors.Muted, fontSize = 14.sp,
            modifier = Modifier.testTag("kl-saved-numbers-empty"))
        else SectionCard("Phone numbers", Icons.Default.Phone) {
            entries.forEach { e -> PhoneNumberRow(e, onMessage, onCall, onRemove = { pendingRemove = it }, modifier = Modifier.padding(vertical = 8.dp)) }
        }
    }
    pendingRemove?.let { e ->
        AlertDialog(onDismissRequest = { pendingRemove = null }, containerColor = KeylineColors.Surface,
            title = { Text("Remove ${e.name}?", color = KeylineColors.Text) },
            text = { Text("This removes the number from KeyLine's list only.", color = KeylineColors.Muted) },
            confirmButton = { TextButton({ pendingRemove = null; onRemove(e) }) { Text("Remove", color = KeylineColors.Accent) } },
            dismissButton = { TextButton({ pendingRemove = null }) { Text("Cancel", color = KeylineColors.Muted) } })
    }
}

/** 2.2.11: shown right after a scanned number is saved: Message and Call at once, same sheet style as [PhoneQrSaveSheet]. */
@Composable
fun PhoneSavedSheet(name: String, e164: String, onMessage: () -> Unit, onCall: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDone).testTag("kl-phonesaved-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().padding(22.dp).testTag("kl-phonesaved-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Avatar(name.ifBlank { "#" }, null, 64.dp, icon = if (name.isBlank()) Icons.Default.Phone else null)
            Text("Saved", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            if (name.isNotBlank()) Text(name, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-phonesaved-name"))
            Text(displayPhone(e164), color = KeylineColors.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-phonesaved-number"))
            Button(onMessage, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-phonesaved-message"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Message", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            OutlinedButton(onCall, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-phonesaved-call"), shape = CircleShape) { Text("Call", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDone, Modifier.testTag("kl-phonesaved-done")) { Text("Done", color = KeylineColors.Muted) }
        }
    }
}
