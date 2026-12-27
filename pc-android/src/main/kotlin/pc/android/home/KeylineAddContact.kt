package pc.android.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.phonebook.PhoneQr

/*
 * 2.2.41 Add contact (owner, Dec 25, 2026: home, plus, "Add contact", choose platform).
 * Main code only knows this small list. Phone Link and the bridges add their platforms through their own entry points
 * (PhoneLinkEntry / BridgesEntry), so the core never imports a bridge. A platform whose module is not in the build has no row.
 */
enum class AddContactPlatform(val title: String, val note: String) {
    KEYLINE("KeyLine", "Most private."),
    MY_NUMBER("My Number", "Not private. Phone companies can read it."),
    WHATSAPP("WhatsApp", "Encrypted, but Meta sees who you talk to."),
    SIGNAL("Signal", "Encrypted by Signal."),
    IMESSAGE("iMessage", "Goes through your Mac. Green texts aren't private."),
    TELEGRAM("Telegram", "Not end-to-end encrypted by default."),
    MESSENGER("Messenger", "Meta sees who you talk to and when."),
    INSTAGRAM("Instagram", "Meta sees who you talk to and when."),
    GOOGLE_MESSAGES("Google Messages", "SMS is not private. RCS goes through Google."),
    SLACK("Slack", "Workspace admins can read messages."),
    MESHCORE("MeshCore", "Local LoRa radio. Metadata is visible on the mesh."),
    X("X", "X can read these messages."),
    DISCORD("Discord", "Discord can read these messages."),
    LINKEDIN("LinkedIn", "LinkedIn can read these messages."),
}

const val ADD_CONTACT_LABEL = "Add contact"
const val ADD_CONTACT_PHONE_LABEL = "Phone number"
const val ADD_CONTACT_PHONE_OR_EMAIL_LABEL = "Phone number or email"
const val ADD_CONTACT_NAME_LABEL = "Name (optional)"
const val ADD_CONTACT_OPEN_LABEL = "Open"
const val ADD_CONTACT_BAD_PHONE = "Check the number. Start with + and the country code."
const val ADD_CONTACT_BAD_PHONE_OR_EMAIL = "Check the phone number or email."
const val ADD_CONTACT_NO_CHAT = "No chat with this number yet."
const val ADD_CONTACT_SAVE_FAILED = "Couldn't save. Try again."

/** Platforms in the picker, in order. KeyLine always; the others only when their module is in this build. */
fun addContactPlatforms(
    myNumber: Boolean = pc.android.phonelinkentry.PhoneLinkEntry.AVAILABLE,
    bridges: List<AddContactPlatform> = pc.android.bridgesentry.BridgesEntry.addContactPlatforms(),
): List<AddContactPlatform> = buildList {
    add(AddContactPlatform.KEYLINE)
    if (myNumber) add(AddContactPlatform.MY_NUMBER)
    listOf(
        AddContactPlatform.WHATSAPP,
        AddContactPlatform.SIGNAL,
        AddContactPlatform.IMESSAGE,
        AddContactPlatform.TELEGRAM,
        AddContactPlatform.MESSENGER,
        AddContactPlatform.INSTAGRAM,
        AddContactPlatform.GOOGLE_MESSAGES,
        AddContactPlatform.SLACK,
        AddContactPlatform.MESHCORE,
        AddContactPlatform.X,
        AddContactPlatform.DISCORD,
        AddContactPlatform.LINKEDIN,
    ).forEach { if (it in bridges) add(it) }
}

/** What the entry step hands on: a normalized phone number (or email for iMessage) and an optional name. */
data class AddContactInput(val address: String, val name: String)

private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/**
 * Phone number as E.164: with + or 00 and the country code (PhoneQr rules), or a 10-digit US/Canada number, or 11 digits
 * starting with 1 (the same rule My Number uses for typed numbers). Null if not a phone number.
 */
fun addContactPhone(raw: String): String? {
    PhoneQr.normalize(raw)?.let { return it }
    val t = raw.trim()
    if (t.isEmpty() || t.any { !(it.isDigit() || it in "+-(). ") }) return null
    if (t.startsWith("+")) return null
    val d = t.filter { it.isDigit() }
    return when {
        d.length == 10 && d[0] in '2'..'9' -> "+1$d"
        d.length == 11 && d[0] == '1' && d[1] in '2'..'9' -> "+$d"
        else -> null
    }
}

/** iMessage: a phone number as above, or an email address (lower case). Null if neither. */
fun addContactPhoneOrEmail(raw: String): String? {
    addContactPhone(raw)?.let { return it }
    val t = raw.trim().lowercase()
    return if (t.length <= 254 && EMAIL.matches(t)) t else null
}

fun addContactValid(p: AddContactPlatform, raw: String): String? =
    if (p == AddContactPlatform.IMESSAGE) addContactPhoneOrEmail(raw) else addContactPhone(raw)

/** Saves a My Number contact in KeyLine's phone book (encrypted, on this phone). Blocking: call off the main thread. */
fun saveAddContactToPhoneBook(ctx: android.content.Context, input: AddContactInput): Boolean = runCatching {
    val store = PhoneBookStore.forContext(ctx)
    val book = store.load()
    book.add(input.name, input.address, System.currentTimeMillis() / 1000)
    store.save(book)
    true
}.getOrDefault(false)

/**
 * The Add contact flow drawn over the home screen: the platform list, then the entry step for My Number / WhatsApp /
 * Signal / iMessage. KeyLine calls [onKeyline] (the existing New chat). Back: entry step -> list -> home.
 */
@Composable
fun AddContactFlow(
    onClose: () -> Unit,
    onKeyline: () -> Unit,
    platforms: List<AddContactPlatform> = addContactPlatforms(),
    /** Tests pass their own checks; null = ask the module. */
    myNumberReady: (suspend () -> Boolean)? = null,
    bridgeLinked: (suspend (AddContactPlatform) -> Boolean)? = null,
    saveMyNumber: (suspend (AddContactInput) -> Boolean)? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf("") }          // "" = list, else platform name
    var waiting by rememberSaveable { mutableStateOf("") }       // platform whose setup is open; carry on after it closes
    var bridgeSetup by rememberSaveable { mutableStateOf("") }   // platform whose setup screen is showing
    var bridgeChat by rememberSaveable { mutableStateOf("") }    // "PLATFORM\nchatId" while a bridge chat is showing
    var address by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val current = AddContactPlatform.entries.firstOrNull { it.name == step }

    fun back() { if (step.isNotEmpty()) { step = ""; error = null } else onClose() }
    fun showEntry(p: AddContactPlatform) { step = p.name; error = null }

    fun openMyNumber(input: AddContactInput) {
        busy = true
        scope.launch {
            val saved = (saveMyNumber ?: { i -> withContext(Dispatchers.IO) { saveAddContactToPhoneBook(ctx, i) } })(input)
            busy = false
            if (!saved) { error = ADD_CONTACT_SAVE_FAILED; return@launch }
            pc.android.phonelinkentry.PhoneLinkEntry.openThread(ctx, input.address)
            onClose()
        }
    }

    fun openBridgeChat(p: AddContactPlatform, addr: String) {
        busy = true
        scope.launch {
            val id = withContext(Dispatchers.IO) { pc.android.bridgesentry.BridgesEntry.chatForAddress(ctx, p, addr) }
            busy = false
            if (id == null) error = ADD_CONTACT_NO_CHAT else bridgeChat = p.name + "\n" + id
        }
    }

    /** After a platform's setup closes: if it is linked now and an address was typed, carry on; else show its entry step. */
    fun afterSetup(p: AddContactPlatform) {
        waiting = ""
        scope.launch {
            val linked = withContext(Dispatchers.IO) {
                if (p == AddContactPlatform.MY_NUMBER) pc.android.phonelinkentry.PhoneLinkEntry.hasNumber(ctx)
                else pc.android.bridgesentry.BridgesEntry.isLinked(ctx, p)
            }
            val typed = addContactValid(p, address)
            if (linked && typed != null) {
                val input = AddContactInput(typed, name.trim())
                if (p == AddContactPlatform.MY_NUMBER) openMyNumber(input) else openBridgeChat(p, typed)
            } else if (linked) showEntry(p)
            else { step = ""; error = null }   // setup closed without linking: back to the platform list
        }
    }

    fun pick(p: AddContactPlatform) {
        address = ""; name = ""; error = null
        when (p) {
            AddContactPlatform.KEYLINE -> { onClose(); onKeyline() }
            AddContactPlatform.MY_NUMBER -> scope.launch {
                val ready = (myNumberReady ?: { withContext(Dispatchers.IO) { pc.android.phonelinkentry.PhoneLinkEntry.hasNumber(ctx) } })()
                if (ready) showEntry(p) else { waiting = p.name; pc.android.phonelinkentry.PhoneLinkEntry.openRequest.value = true }
            }
            else -> scope.launch {
                val linked = (bridgeLinked ?: { q -> withContext(Dispatchers.IO) { pc.android.bridgesentry.BridgesEntry.isLinked(ctx, q) } })(p)
                if (linked) showEntry(p) else { waiting = p.name; bridgeSetup = p.name }
            }
        }
    }

    // My Number setup (the existing My Number screen) closed: carry on if a number is there now.
    if (waiting == AddContactPlatform.MY_NUMBER.name) {
        // This flow is only composed while My Number is closed, so being here with the request already taken means it closed.
        val openReq by pc.android.phonelinkentry.PhoneLinkEntry.openRequest.collectAsState()
        LaunchedEffect(openReq) { if (!openReq) afterSetup(AddContactPlatform.MY_NUMBER) }
    }

    BackHandler(enabled = bridgeSetup.isEmpty() && bridgeChat.isEmpty()) { back() }

    if (bridgeChat.isNotEmpty()) {
        val p = AddContactPlatform.valueOf(bridgeChat.substringBefore("\n"))
        val id = bridgeChat.substringAfter("\n")
        pc.android.bridgesentry.BridgesEntry.Host(onBack = { bridgeChat = ""; onClose() }, startPlatform = p, startChatId = id)
        return
    }
    if (bridgeSetup.isNotEmpty()) {
        val p = AddContactPlatform.valueOf(bridgeSetup)
        pc.android.bridgesentry.BridgesEntry.Host(onBack = { bridgeSetup = ""; afterSetup(p) }, startPlatform = p, startChatId = null)
        return
    }

    Surface(Modifier.fillMaxSize().testTag("kl-add-contact"), color = KeylineColors.Obsidian, contentColor = KeylineColors.Text) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ back() }, Modifier.testTag("kl-add-contact-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
                Text(current?.title ?: ADD_CONTACT_LABEL, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("kl-add-contact-title"))
            }
            if (current == null) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.SurfaceHigh)
                    .border(1.dp, KeylineColors.Outline, RoundedCornerShape(20.dp)).padding(vertical = 6.dp).testTag("kl-add-contact-list")) {
                    platforms.forEach { p -> AddContactRow(p) { pick(p) } }
                }
            } else {
                Text(current.note, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-add-contact-step-note"))
                val normalized = addContactValid(current, address)
                OutlinedTextField(
                    value = address, onValueChange = { address = it.take(254); error = null },
                    label = { Text(if (current == AddContactPlatform.IMESSAGE) ADD_CONTACT_PHONE_OR_EMAIL_LABEL else ADD_CONTACT_PHONE_LABEL) },
                    placeholder = { Text(if (current == AddContactPlatform.IMESSAGE) "+1 555 0100 or name@example.com" else "+1 555 0100") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("kl-add-contact-address"), colors = keylineFieldColors(),
                )
                if (current == AddContactPlatform.MY_NUMBER) OutlinedTextField(
                    value = name, onValueChange = { name = it.take(PhoneQr.MAX_NAME) },
                    label = { Text(ADD_CONTACT_NAME_LABEL) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth().testTag("kl-add-contact-name"), colors = keylineFieldColors(),
                )
                error?.let { Text(it, color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.testTag("kl-add-contact-error")) }
                Button({
                    if (normalized == null) {
                        error = if (current == AddContactPlatform.IMESSAGE) ADD_CONTACT_BAD_PHONE_OR_EMAIL else ADD_CONTACT_BAD_PHONE
                    } else {
                        val input = AddContactInput(normalized, name.trim())
                        if (current == AddContactPlatform.MY_NUMBER) openMyNumber(input) else openBridgeChat(current, normalized)
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-add-contact-open"), shape = androidx.compose.foundation.shape.CircleShape,
                    colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                    Text(ADD_CONTACT_OPEN_LABEL, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun AddContactRow(p: AddContactPlatform, onClick: () -> Unit) {
    val tag = "kl-add-contact-" + p.name.lowercase().replace('_', '-')
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.title, color = KeylineColors.Text, fontSize = 15.sp)
            Text(p.note, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("$tag-note"))
        }
    }
}
