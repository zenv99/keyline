package pc.android.phonelink

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpAddress

/*
 * 2.2.18 My Number contacts (owner OK, Dec 17, 2026 9:14 AM). On the phone only:
 * - "Choose contact" opens Android's own contact picker (ACTION_PICK on phone numbers). No permission: Android grants
 *   read access to the one number picked.
 * - Optional READ_CONTACTS, asked only after the user taps "Choose contact" (first time) or "Show names", and used only to
 *   show contact names on My Number texts and calls. Read from the phone's contacts, kept in memory.
 * Never uploaded, synced or hashed; no network use; no discovery of KeyLine users. Denying leaves everything working.
 */
object JmpContacts {
    private const val PREFS = "kl-mynumber-contacts"
    private const val ASKED = "names-asked"

    /** Lookup key: last 10 digits (US/Canada), so "+1 (571) 512-5647" and "5715125647" match. */
    fun key(number: String): String = number.filter { it.isDigit() }.takeLast(10)
    fun nameFor(number: String, names: Map<String, String>): String? = names[key(number)]
    /** Title for a thread or call: the contact name if known, else the number. */
    fun title(number: String, names: Map<String, String>): String =
        if (number == JmpAddress.SERVICE_THREAD) "JMP" else nameFor(number, names) ?: JmpAddress.pretty(number)
    /**
     * 2.2.41 Add contact: [phone] (the phone's own contacts) plus names from KeyLine's phone book [saved] (number to name),
     * only for numbers the phone's contacts don't name. A phone contact name always wins. Entries saved without a name
     * (name = the number) are skipped.
     */
    fun withSavedNames(phone: Map<String, String>, saved: List<Pair<String, String>>): Map<String, String> {
        if (saved.isEmpty()) return phone
        val m = HashMap(phone)
        saved.forEach { (number, name) ->
            val k = key(number); val n = name.trim()
            if (k.isNotEmpty() && n.isNotEmpty() && n != number.trim() && n.filter { it.isDigit() } != k && k !in m) m[k] = n
        }
        return m
    }

    /** Searchable list: names or digits containing [q], sorted by name. */
    fun search(names: Map<String, String>, q: String): List<Pair<String, String>> {
        val s = q.trim().lowercase(); val d = q.filter { it.isDigit() }
        return names.entries.filter { (k, v) -> s.isEmpty() || v.lowercase().contains(s) || (d.isNotEmpty() && k.contains(d)) }
            .map { it.value to it.key }.sortedBy { it.first.lowercase() }
    }

    fun granted(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    fun asked(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ASKED, false)
    fun setAsked(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ASKED, true).apply()

    /** Names by number key, only with the permission. Blocking; IO thread. */
    fun loadNames(ctx: Context): Map<String, String> {
        if (!granted(ctx)) return emptyMap()
        return runCatching {
            val m = HashMap<String, String>()
            ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue; val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    val k = key(n); if (k.length == 10 && k !in m) m[k] = name
                }
            }
            m as Map<String, String>
        }.getOrDefault(emptyMap())
    }

    /** The number of the contact the user picked (Android grants access to that one row). */
    fun numberFrom(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
}

/** Android's phone-number picker. No permission needed. */
class PickPhoneNumber : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/** Contact names for My Number screens (empty = show numbers). */
val LocalContactNames = compositionLocalOf { emptyMap<String, String>() }

/** Names from the phone's contacts if allowed; reloads when [version] changes. */
@Composable
fun rememberContactNames(version: Int = 0): Map<String, String> {
    val ctx = LocalContext.current.applicationContext
    var names by remember { mutableStateOf(emptyMap<String, String>()) }
    // 2.2.39: also reload when the screen comes back, so changed contacts show.
    var resumed by remember { mutableStateOf(0) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(version, resumed) {
        names = withContext(Dispatchers.IO) {
            // 2.2.41 Add contact: names typed in KeyLine's own phone book fill in where the phone's contacts have none.
            val phone = JmpContacts.loadNames(ctx)
            val saved = runCatching { pc.android.home.PhoneBookStore.forContext(ctx).load().entries.map { it.e164 to it.name } }.getOrDefault(emptyList())
            JmpContacts.withSavedNames(phone, saved)
        }
    }
    return names
}

/** The permission explainer (shown before Android's own permission prompt). */
@Composable
fun ContactNamesExplainer(onAllow: () -> Unit, onNotNow: () -> Unit) = AlertDialog(
    onDismissRequest = onNotNow,
    containerColor = KeylineColors.Surface, titleContentColor = KeylineColors.Text, textContentColor = KeylineColors.Text,
    modifier = Modifier.testTag("kl-contacts-explainer"),
    title = { Text(PhoneLinkCopy.CONTACTS_ASK_TITLE, fontWeight = FontWeight.Bold) },
    text = { Text(PhoneLinkCopy.CONTACTS_ASK_BODY, fontSize = 15.sp, modifier = Modifier.testTag("kl-contacts-explainer-text")) },
    confirmButton = { TextButton(onAllow, Modifier.testTag("kl-contacts-allow")) { Text(PhoneLinkCopy.CONTACTS_ALLOW, color = KeylineColors.Accent, fontWeight = FontWeight.Bold) } },
    dismissButton = { TextButton(onNotNow, Modifier.testTag("kl-contacts-not-now")) { Text(PhoneLinkCopy.CONTACTS_NOT_NOW, color = KeylineColors.Muted) } },
)

/**
 * "Choose contact" (+ "Show names" until allowed) for the new text / new call box. [onNumber] gets the picked number.
 * [onNamesChanged] runs after the permission answer so names reload. [explainerOpenInitially] is for renders.
 */
@Composable
fun ChooseContactRow(onNumber: (String) -> Unit, onNamesChanged: () -> Unit = {}, explainerOpenInitially: Boolean = false) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(JmpContacts.granted(ctx)) }
    var explainer by remember { mutableStateOf(explainerOpenInitially) }
    var pickAfter by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickPhoneNumber()) { uri -> uri?.let { JmpContacts.numberFrom(ctx, it) }?.let(onNumber) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok; onNamesChanged()
        if (pickAfter) { pickAfter = false; runCatching { picker.launch(Unit) } }
    }
    fun pick() = runCatching { picker.launch(Unit) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                if (!granted && !JmpContacts.asked(ctx)) { pickAfter = true; explainer = true } else pick()
            }, Modifier.height(44.dp).testTag("kl-contacts-choose"), shape = androidx.compose.foundation.shape.CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text)) {
                Icon(Icons.Default.Person, null, tint = KeylineColors.Accent, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(PhoneLinkCopy.CONTACTS_CHOOSE, fontWeight = FontWeight.SemiBold)
            }
            if (!granted) TextButton({ pickAfter = false; explainer = true }, Modifier.testTag("kl-contacts-show-names")) {
                Text(PhoneLinkCopy.CONTACTS_SHOW_NAMES, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(PhoneLinkCopy.CONTACTS_STAY, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-contacts-stay"))
    }
    if (explainer) ContactNamesExplainer(
        onAllow = { explainer = false; JmpContacts.setAsked(ctx); runCatching { ask.launch(Manifest.permission.READ_CONTACTS) } },
        onNotNow = { explainer = false; JmpContacts.setAsked(ctx); if (pickAfter) { pickAfter = false; pick() } },
    )
}
