package pc.android.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import pc.android.bridgesentry.BridgesEntry
import pc.phonebook.PhoneEntry

/*
 * More > Contacts shows all of the user's contacts in one list (owner, Dec 27, 2026: "More- contacts -should enable all of
 * our contacts."): KeyLine contacts, the phone's address book, KeyLine's saved phone numbers, and the chats of connected
 * platforms (WhatsApp, Signal, iMessage). Everything is read on this phone only, kept in memory, never uploaded, synced or
 * logged. The phone's address book is read only when READ_CONTACTS is already allowed; it is asked for only after the user
 * taps "Show phone contacts". Each row keeps its own platform, so a tap always opens that platform's chat or actions.
 */

/** Where a contact in More > Contacts comes from. */
enum class ContactPlace(val label: String) {
    KEYLINE("KeyLine"),
    PHONE("Phone"),
    SAVED("Saved number"),
    MY_NUMBER("My Number"),
    WHATSAPP("WhatsApp"),
    SIGNAL("Signal"),
    IMESSAGE("iMessage"),
    TELEGRAM("Telegram"),
    MESSENGER("Messenger"),
    INSTAGRAM("Instagram"),
    GOOGLE_MESSAGES("Google Messages"),
    SLACK("Slack"),
    MESHCORE("MeshCore"),
    X("X"),
    DISCORD("Discord"),
    LINKEDIN("LinkedIn"),
}

/** One contact from outside KeyLine's own contacts. [ref] is the platform's own id (chat id, number or email). */
data class ExtraContact(val place: ContactPlace, val ref: String, val name: String, val detail: String = "")

/** Stable LazyColumn key: platform plus its own id, so ids from different platforms never collide. */
fun ContactUi.rowId(): String = if (place == ContactPlace.KEYLINE) "KEYLINE:" + key else place.name + ":" + ref

/** Name or detail contains [query] (case ignored), or the digits of the detail contain the query digits. No regex. */
fun contactMatchesQuery(c: ContactUi, query: String): Boolean {
    val q = query.trim().removePrefix("@").lowercase()
    if (q.isEmpty()) return true
    if (c.name.lowercase().contains(q)) return true
    if (c.detail.isNotEmpty() && c.detail.lowercase().contains(q)) return true
    val digits = q.filter { it.isDigit() }
    if (digits.length >= 3 && c.detail.isNotEmpty() && c.detail.filter { it.isDigit() }.contains(digits)) return true
    return false
}

object AllContacts {
    fun phoneContactsGranted(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Phone address book: one row per number, plus one row per email for contacts that have no number. Blocking; IO thread. */
    fun loadPhoneContacts(ctx: Context): List<ExtraContact> {
        if (!phoneContactsGranted(ctx)) return emptyList()
        return runCatching {
            val out = ArrayList<ExtraContact>()
            val withPhone = HashSet<Long>()
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c ->
                val seen = HashSet<String>()
                while (c.moveToNext()) {
                    val num = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val id = c.getLong(0)
                    val name = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() } ?: num
                    val digits = num.filter { it.isDigit() }
                    val k = id.toString() + "|" + digits.ifEmpty { num }
                    if (!seen.add(k)) continue
                    withPhone.add(id)
                    out.add(ExtraContact(ContactPlace.PHONE, "p" + id + ":" + num, name, num))
                }
            }
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Email.CONTACT_ID, ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
                null, null, null,
            )?.use { c ->
                val seen = HashSet<String>()
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id in withPhone) continue
                    val email = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val name = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() } ?: email
                    if (!seen.add(id.toString() + "|" + email.lowercase())) continue
                    out.add(ExtraContact(ContactPlace.PHONE, "e" + id + ":" + email, name, email))
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    /** KeyLine's own saved phone numbers (scanned phone-number QR codes). Blocking; IO thread. */
    fun savedNumbers(entries: List<PhoneEntry>): List<ExtraContact> =
        entries.map { ExtraContact(ContactPlace.SAVED, it.e164, it.name.ifBlank { it.e164 }, it.e164) }

    /** Connected platform chats (1:1 and groups), each with its platform. Blocking; IO thread. */
    fun loadBridgeContacts(ctx: Context): List<ExtraContact> =
        runCatching { BridgesEntry.listContacts(ctx) }.getOrDefault(emptyList())
            .mapNotNull { (platform, chatId, title, address) ->
                val place = when (platform) {
                    AddContactPlatform.WHATSAPP -> ContactPlace.WHATSAPP
                    AddContactPlatform.SIGNAL -> ContactPlace.SIGNAL
                    AddContactPlatform.IMESSAGE -> ContactPlace.IMESSAGE
                    AddContactPlatform.TELEGRAM -> ContactPlace.TELEGRAM
                    AddContactPlatform.MESSENGER -> ContactPlace.MESSENGER
                    AddContactPlatform.INSTAGRAM -> ContactPlace.INSTAGRAM
                    AddContactPlatform.GOOGLE_MESSAGES -> ContactPlace.GOOGLE_MESSAGES
                    AddContactPlatform.SLACK -> ContactPlace.SLACK
                    AddContactPlatform.MESHCORE -> ContactPlace.MESHCORE
                    AddContactPlatform.X -> ContactPlace.X
                    AddContactPlatform.DISCORD -> ContactPlace.DISCORD
                    AddContactPlatform.LINKEDIN -> ContactPlace.LINKEDIN
                    else -> return@mapNotNull null
                }
                ExtraContact(place, chatId, title.ifBlank { address }.ifBlank { chatId }, address)
            }

    /**
     * Rows for the list: KeyLine contacts unchanged, then the others. A saved number that is already a phone contact
     * (same last digits) is shown once, as the phone contact.
     */
    fun merge(keyline: List<ContactUi>, phone: List<ExtraContact>, saved: List<ExtraContact>, bridges: List<ExtraContact>): List<ContactUi> {
        val out = ArrayList<ContactUi>(keyline.size + phone.size + saved.size + bridges.size)
        out.addAll(keyline)
        val phoneKeys = HashSet<String>()
        phone.forEach { p ->
            numberKey(p.detail).takeIf { it.isNotEmpty() }?.let { phoneKeys.add(it) }
            out.add(ContactUi(0L, p.name, p.place, p.ref, p.detail))
        }
        val savedSeen = HashSet<String>()
        saved.forEach { s ->
            val k = numberKey(s.detail)
            if (k.isNotEmpty() && (k in phoneKeys || !savedSeen.add(k))) return@forEach
            out.add(ContactUi(0L, s.name, s.place, s.ref, s.detail))
        }
        val bridgeSeen = HashSet<String>()
        bridges.forEach { b -> if (bridgeSeen.add(b.place.name + ":" + b.ref)) out.add(ContactUi(0L, b.name, b.place, b.ref, b.detail)) }
        return out
    }

    /** Compare numbers by digits: last 10 when longer (country code differences), else all digits. */
    fun numberKey(s: String): String {
        if (s.contains("@")) return ""
        val d = s.filter { it.isDigit() }
        return if (d.length > 10) d.takeLast(10) else d
    }
}

/**
 * Actions for a phone or saved-number contact in More > Contacts. Shown over the list, kept clear of the status bar,
 * navigation bar and keyboard. [onText] is null when My Number isn't in this build.
 */
@Composable
fun PhoneContactActionsSheet(name: String, number: String, place: ContactPlace, onText: (() -> Unit)?, onCall: () -> Unit, onClose: () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().testTag("kl-contact-actions")) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onClose).testTag("kl-contact-actions-scrim"),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(KeylineColors.Surface)
                .navigationBarsPadding().imePadding().padding(22.dp).testTag("kl-contact-actions-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(name, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (number.isNotBlank() && number != name) place.label + " · " + number else place.label,
                color = KeylineColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (onText != null) Button(
                onText, Modifier.fillMaxWidth().height(48.dp).testTag("kl-contact-actions-text"),
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
            ) { Text("Text with My Number", fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onCall, Modifier.fillMaxWidth().height(48.dp).testTag("kl-contact-actions-call"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
            ) { Icon(Icons.Default.Call, null, tint = KeylineColors.Accent, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Call", fontWeight = FontWeight.SemiBold) }
            TextButton(onClose, Modifier.align(Alignment.CenterHorizontally).testTag("kl-contact-actions-close")) { Text("Close", color = KeylineColors.Muted) }
        }
    }
}

/** Short note before Android asks for contacts access. Only shown after the user taps "Show phone contacts". */
@Composable
fun ShowPhoneContactsExplainer(onAllow: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        containerColor = KeylineColors.Surface,
        title = { Text("Show phone contacts?", color = KeylineColors.Text) },
        text = { Text("Private on your device only. We never collect or upload your contacts.", color = KeylineColors.Muted) },
        confirmButton = { TextButton(onAllow, Modifier.testTag("kl-contact-phone-allow")) { Text("Allow", color = KeylineColors.Accent) } },
        dismissButton = { TextButton(onNotNow, Modifier.testTag("kl-contact-phone-not-now")) { Text("Not now", color = KeylineColors.Muted) } },
        modifier = Modifier.testTag("kl-contact-phone-explainer"),
    )
}

/** Where a tap on a More > Contacts row goes. Each platform opens only its own chat or actions. */
sealed class ContactOpen {
    data class KeylineChat(val contactKey: Long) : ContactOpen()
    /** Phone or saved-number contact: its own actions (Text with My Number, Call). */
    data class PhoneActions(val contact: ContactUi) : ContactOpen()
    /** Email-only phone contact: its iMessage chat if iMessage is linked, else its details. */
    data class EmailContact(val contact: ContactUi) : ContactOpen()
    data class BridgeChat(val platform: AddContactPlatform, val chatId: String) : ContactOpen()
}

fun contactOpenTarget(ct: ContactUi): ContactOpen = when (ct.place) {
    ContactPlace.KEYLINE -> ContactOpen.KeylineChat(ct.key)
    ContactPlace.PHONE, ContactPlace.SAVED, ContactPlace.MY_NUMBER ->
        if (ct.detail.contains("@")) ContactOpen.EmailContact(ct) else ContactOpen.PhoneActions(ct)
    ContactPlace.WHATSAPP -> ContactOpen.BridgeChat(AddContactPlatform.WHATSAPP, ct.ref)
    ContactPlace.SIGNAL -> ContactOpen.BridgeChat(AddContactPlatform.SIGNAL, ct.ref)
    ContactPlace.IMESSAGE -> ContactOpen.BridgeChat(AddContactPlatform.IMESSAGE, ct.ref)
    ContactPlace.TELEGRAM -> ContactOpen.BridgeChat(AddContactPlatform.TELEGRAM, ct.ref)
    ContactPlace.MESSENGER -> ContactOpen.BridgeChat(AddContactPlatform.MESSENGER, ct.ref)
    ContactPlace.INSTAGRAM -> ContactOpen.BridgeChat(AddContactPlatform.INSTAGRAM, ct.ref)
    ContactPlace.GOOGLE_MESSAGES -> ContactOpen.BridgeChat(AddContactPlatform.GOOGLE_MESSAGES, ct.ref)
    ContactPlace.SLACK -> ContactOpen.BridgeChat(AddContactPlatform.SLACK, ct.ref)
    ContactPlace.MESHCORE -> ContactOpen.BridgeChat(AddContactPlatform.MESHCORE, ct.ref)
    ContactPlace.X -> ContactOpen.BridgeChat(AddContactPlatform.X, ct.ref)
    ContactPlace.DISCORD -> ContactOpen.BridgeChat(AddContactPlatform.DISCORD, ct.ref)
    ContactPlace.LINKEDIN -> ContactOpen.BridgeChat(AddContactPlatform.LINKEDIN, ct.ref)
}
