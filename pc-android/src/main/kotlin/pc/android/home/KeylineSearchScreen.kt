package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.discovery.KeylineSearch
import pc.identity.Time
import java.text.SimpleDateFormat
import java.util.*

/** True when [q] should open directory search (not a local chat filter): @username, Keyline ID, or a full key. */
fun isDirectoryQuery(q: String): Boolean {
    val t = q.trim()
    if (t.startsWith("@") && t.length > 1) return true
    if (t.startsWith("pc1", true) && t.length > 20) return true
    return (t.startsWith("+0") || t.count { it.isDigit() } >= 16) && t.all { it.isDigit() || it.isWhitespace() || it == '+' || it == '-' }
}

/**
 * Search-to-connect screen: finds a person in the public directory by @username or Keyline ID and offers Message / Call over
 * the contact link they published. [runSearch] does the (blocking) directory work off the main thread.
 */
@Composable
fun KeylineSearchScreen(
    initialQuery: String,
    runSearch: suspend (String) -> KeylineSearch.Result,
    onMessage: (KeylineSearch.Person) -> Unit,
    onCall: (KeylineSearch.Person) -> Unit,
    onClose: () -> Unit,
    now: Long = System.currentTimeMillis() / 1000,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var submitted by rememberSaveable { mutableStateOf(initialQuery) }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<KeylineSearch.Result?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(submitted, attempt) {
        if (submitted.isBlank()) return@LaunchedEffect
        loading = true; result = null
        result = runCatching { runSearch(submitted) }.getOrElse { KeylineSearch.Result.Offline }
        loading = false
    }
    fun go(q: String) { query = q; if (q == submitted) attempt++ else submitted = q }

    LazyColumn(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-dir"), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose, Modifier.testTag("kl-dir-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
                Text("Find people", color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = KeylineColors.Muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("@username or Keyline ID", color = KeylineColors.Dim, fontSize = 15.sp)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = LocalTextStyle.current.copy(color = KeylineColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(KeylineColors.Accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onSearch = { go(query.trim()) }), modifier = Modifier.fillMaxWidth().testTag("kl-dir-input"))
                }
                TextButton({ go(query.trim()) }, enabled = query.isNotBlank(), modifier = Modifier.testTag("kl-dir-go")) { Text("Search", color = KeylineColors.Accent) }
            }
        }
        if (loading) item {
            Row(Modifier.fillMaxWidth().padding(top = 24.dp).testTag("kl-dir-loading"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), color = KeylineColors.Accent, strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
                Text("Searching the directory…", color = KeylineColors.Muted)
            }
        }
        when (val r = result) {
            null -> {}
            is KeylineSearch.Result.Found -> {
                if (r.contested) item { Notice("More than one person uses ${r.query}", "Only connect if you can confirm their Keyline ID with them, in person or on a channel you trust.", KeylineColors.Amber, "kl-dir-contested") }
                if (r.pinChanged) item { Notice("${r.query} now belongs to a different key", "The person you saved before is unchanged" +
                    (if (r.pinned != null) " and shown first." else ".") + " Verify with their QR code before connecting to anyone new.", KeylineColors.Red, "kl-dir-pin-changed") }
                if (r.ignoredCount > 0) item { Notice("Multiple matches: verify by QR", "${r.ignoredCount} other " + (if (r.ignoredCount == 1) "account" else "accounts") +
                    " also tried to use ${r.query}. Usernames can't be shared, so Keyline shows only the first one who claimed it. Check their Keyline ID or QR code before you share anything.",
                    KeylineColors.Amber, "kl-dir-multiple") }
                r.pinned?.let { p -> item(key = "pinned") { PersonCard(p, now, onMessage, onCall) } }
                items(r.people, key = { it.identity.fullNumber }) { p -> PersonCard(p, now, onMessage, onCall) }
            }
            is KeylineSearch.Result.Superseded -> item {
                Notice("${pc.identity.Username.display(r.oldName)} isn't used anymore", "Its owner changed their username to ${pc.identity.Username.display(r.newName)}.", KeylineColors.Blue, "kl-dir-superseded") {
                    OutlinedButton({ go(pc.identity.Username.display(r.newName)) }, modifier = Modifier.testTag("kl-dir-new-name")) { Text("Find ${pc.identity.Username.display(r.newName)}", color = KeylineColors.Accent) }
                }
            }
            is KeylineSearch.Result.Stale -> item { Notice("${r.query}'s listing has expired", "They haven't opened Keyline for over a month, so their listing is out of date. Ask them for their QR code or invite link.", KeylineColors.Amber, "kl-dir-stale") }
            is KeylineSearch.Result.NotFound -> item { Notice("No one found for ${r.query}", "Check the spelling. Keyline profiles are Anonymous unless their owner switches them to Public, so many people can't be found by name. Ask for their QR code, invite link or Keyline ID.", KeylineColors.Muted, "kl-dir-notfound") }
            KeylineSearch.Result.Offline -> item {
                Notice("Can't reach the directory", "None of the directory relays answered, so Keyline couldn't look this up. Check your connection (or Tor, if it's on) and try again.", KeylineColors.Red, "kl-dir-offline") {
                    OutlinedButton({ attempt++ }, modifier = Modifier.testTag("kl-dir-retry")) { Text("Try again", color = KeylineColors.Accent) }
                }
            }
            is KeylineSearch.Result.Invalid -> item { Notice("Check what you typed", r.why, KeylineColors.Amber, "kl-dir-invalid") }
        }
        item { Text("Search looks up public profiles in Keyline's directory. Results are checked on this phone; a name alone doesn't prove who someone is.",
            color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun Notice(title: String, body: String, color: androidx.compose.ui.graphics.Color, tag: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.10f)).border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
        .padding(14.dp).testTag(tag)) {
        Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(body, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        if (action != null) { Spacer(Modifier.height(8.dp)); action() }
    }
}

private fun day(ts: Long) = SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(ts * 1000))

@Composable
private fun PersonCard(p: KeylineSearch.Person, now: Long, onMessage: (KeylineSearch.Person) -> Unit, onCall: (KeylineSearch.Person) -> Unit) {
    val title = p.username?.let { pc.identity.Username.display(it) } ?: "No username"
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
        .padding(16.dp).testTag("kl-dir-person")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(p.username ?: "?", null, 48.dp); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.testTag("kl-dir-name"))
                Text(p.keylineId, color = KeylineColors.Muted, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.testTag("kl-dir-id"))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Not verified yet. Compare safety codes after you connect to be sure it's them.", color = KeylineColors.Dim, fontSize = 12.sp)
        p.listedAt?.let { Text("Listing updated ${day(it)}", color = KeylineColors.Dim, fontSize = 12.sp) }
        if (p.olderCopiesIgnored) Text("Older copies of this listing were ignored.", color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.testTag("kl-dir-older"))
        Spacer(Modifier.height(10.dp))
        if (p.canConnect) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ onMessage(p) }, shape = CircleShape, modifier = Modifier.weight(1f).height(46.dp).testTag("kl-dir-message"),
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Icon(Icons.Default.Email, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Message", fontWeight = FontWeight.Bold) }
            OutlinedButton({ onCall(p) }, shape = CircleShape, modifier = Modifier.weight(1f).height(46.dp).testTag("kl-dir-call")) {
                Icon(Icons.Default.Call, null, Modifier.size(18.dp), tint = KeylineColors.Accent); Spacer(Modifier.width(6.dp)); Text("Call", color = KeylineColors.Accent, fontWeight = FontWeight.Bold) }
        } else Text(when (p.listing) {
            KeylineSearch.Listing.WITHDRAWN -> "$title isn't accepting new contacts from search. Ask them for their QR code or invite link."
            KeylineSearch.Listing.EXPIRED -> "$title's listing has expired. Ask them for their QR code or invite link."
            else -> "$title hasn't shared a way to connect yet. Ask them for their QR code or invite link."
        }, color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.testTag("kl-dir-cant-connect"))
    }
}
