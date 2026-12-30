package pc.android.phonelink

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.android.home.Avatar
import pc.android.home.KeylineColors
import pc.android.home.KeylineIcons
import pc.android.phonelink.jmp.JmpAddress

/** Phone contacts for the lookup, loaded off the main thread and reloaded when the screen comes back. */
class PhoneContactsState(val granted: Boolean, val loaded: Boolean, val contacts: List<PhoneContact>, val ask: () -> Unit)

/** Test / render hook: when set, the lookup uses these contacts instead of reading the phone. */
val LocalPhoneContactsOverride = staticCompositionLocalOf<PhoneContactsState?> { null }

@Composable
fun rememberPhoneContacts(): PhoneContactsState {
    LocalPhoneContactsOverride.current?.let { return it }
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    var granted by remember { mutableStateOf(JmpContacts.granted(app)) }
    var loaded by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf(emptyList<PhoneContact>()) }
    var version by remember { mutableStateOf(0) }
    var explainer by remember { mutableStateOf(false) }
    val asker = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; version++ }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { granted = JmpContacts.granted(app); version++ } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(version, granted) {
        contacts = if (granted) withContext(Dispatchers.IO) { ContactLookup.load(app) } else emptyList()
        loaded = true
    }
    if (explainer) ContactNamesExplainer(
        onAllow = { explainer = false; JmpContacts.setAsked(ctx); runCatching { asker.launch(Manifest.permission.READ_CONTACTS) } },
        onNotNow = { explainer = false; JmpContacts.setAsked(ctx) },
    )
    return PhoneContactsState(granted, loaded, contacts) { explainer = true }
}

/** Contact photo, decoded small and off the main thread; null falls back to initials. */
@Composable
private fun rememberContactPhoto(uri: String?): ImageBitmap? {
    val ctx = LocalContext.current.applicationContext
    var img by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        if (uri == null) return@LaunchedEffect
        img = withContext(Dispatchers.IO) { decodePhoto(ctx, uri) }
    }
    return img
}

private fun decodePhoto(ctx: Context, uri: String): ImageBitmap? = runCatching {
    ctx.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
}.getOrNull()

/** A 48dp round action button (Text or Call), home's icon-button size. */
@Composable
fun LookupAction(text: Boolean, who: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp).testTag(tag), enabled = enabled) {
        Icon(if (text) KeylineIcons.Chat else Icons.Default.Call, (if (text) PhoneLinkCopy.TEXT_ACTION else PhoneLinkCopy.CALL_ACTION) + " " + who,
            tint = if (enabled) KeylineColors.Accent else KeylineColors.Dim)
    }
}

/**
 * One person row in home's row style (52dp avatar for threads, 48dp elsewhere, 16dp side padding). [onRow] is the tab's own
 * action (text on Texts, call on Calls). [onText] / [onCall] are the two buttons; null hides a button.
 */
@Composable
fun PersonRow(
    name: String,
    sub: String,
    photoUri: String?,
    tag: String,
    onRow: (() -> Unit)?,
    onText: (() -> Unit)?,
    onCall: (() -> Unit)?,
    avatarSize: androidx.compose.ui.unit.Dp = 48.dp,
    avatarIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    subColor: androidx.compose.ui.graphics.Color = KeylineColors.Muted,
    leading: (@Composable () -> Unit)? = null,
    /** 2.2.55: hold the row to copy or share this phone number. */
    holdNumber: String? = null,
) {
    val row: @Composable () -> Unit = {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, rememberContactPhoto(photoUri), avatarSize, icon = avatarIcon); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                leading?.invoke()
                Text(sub, color = subColor, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onText != null) LookupAction(true, name, "$tag-text", onClick = onText)
        if (onCall != null) LookupAction(false, name, "$tag-call", onClick = onCall)
    }
    }
    if (holdNumber != null) {
        HoldNumberBox(holdNumber, tag, Modifier.testTag(tag), onTap = onRow, tapEnabled = onRow != null) { row() }
    } else {
        Box(Modifier.then(if (onRow != null) Modifier.clickable(onClick = onRow) else Modifier).testTag(tag)) { row() }
    }
}

/** Contact number with its label: "+1 555-010-0100 · Mobile". */
fun contactSub(c: PhoneContact): String {
    val n = c.e164?.let { JmpAddress.pretty(it) } ?: c.raw
    return if (c.label.isBlank()) n else n + " · " + c.label
}

/** One contact number in the lookup. Row tap = the tab's action; Text and Call buttons. A number JMP can't use shows why. */
@Composable
fun ContactResultRow(c: PhoneContact, textsTab: Boolean, noNumber: Boolean, onText: (String) -> Unit, onCall: (String) -> Unit) {
    val ok = c.e164
    val why = PhoneNumbers.reason(c.check)
    val tag = "kl-lookup-contact-" + c.contactId + "-" + c.key
    PersonRow(
        name = c.name, sub = if (ok == null && why != null) contactSub(c) + " · " + why else contactSub(c), photoUri = c.photoUri, tag = tag,
        onRow = if (ok != null && !noNumber) ({ if (textsTab) onText(ok) else onCall(ok) }) else null,
        onText = if (ok != null && !noNumber) ({ onText(ok) }) else null,
        onCall = if (ok != null && !noNumber) ({ onCall(ok) }) else null,
        holdNumber = ok ?: c.raw.takeIf { it.any { ch -> ch.isDigit() } },
    )
}

/** A typed or pasted number that is not a contact: both Text and Call, or the short reason it can't be used. */
@Composable
fun TypedNumberRow(query: String, noNumber: Boolean, textsTab: Boolean, onText: (String) -> Unit, onCall: (String) -> Unit) {
    val q = PhoneNumbers.cleanPasted(query).trim()
    if (q.count { it.isDigit() } < 3) return
    val check = PhoneNumbers.check(q)
    if (check is NumberCheck.Ok) {
        if (noNumber) return
        val pretty = JmpAddress.pretty(check.e164)
        PersonRow(pretty, "", null, if (textsTab) "kl-pt-text-number" else "kl-pt-call-number", onRow = { if (textsTab) onText(check.e164) else onCall(check.e164) },
            onText = { onText(check.e164) }, onCall = { onCall(check.e164) }, holdNumber = check.e164)
        return
    }
    val why = PhoneNumbers.reason(check) ?: return
    Text(why, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("kl-lookup-typed-reason"))
}

/** Without permission: one short row that asks (the existing explainer first). The picker stays below as the fallback. */
@Composable
fun ShowContactsRow(onAsk: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onAsk).padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-lookup-show-contacts"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(PhoneLinkCopy.SHOW_CONTACTS, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun LookupNote(text: String, tag: String) =
    Text(text, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag))

@Suppress("unused")
private val keepAlign = Alignment.Center
@Suppress("unused")
private val keepSem: Modifier.() -> Modifier = { semantics { contentDescription = "" } }
@Suppress("unused")
private val keepImg = ContentScale.Crop
@Suppress("unused")
private val keepClip = CircleShape
@Suppress("unused")
private val keepBg = Modifier.background(KeylineColors.SurfaceHigh)
@Suppress("unused")
private val keepFw: FontWeight = FontWeight.Bold
