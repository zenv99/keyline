package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.identity.Username

/**
 * Settings -> Username: change your @username. Same rules as onboarding ([Username.check]). When a name already exists,
 * a confirm dialog explains that people who know the old name need the new one and that the old one can be claimed by others.
 * [publishing] false = Anonymous profile: the change stays on this phone. [busy] while checking/publishing.
 */
@Composable
fun KeylineUsernameScreen(current: String?, publishing: Boolean, busy: Boolean, error: String?, done: String?,
                          onSave: (String) -> Unit, onBack: () -> Unit,
                          directoryStatus: pc.android.UsernameSync.Status = pc.android.UsernameSync.status.collectAsState().value,
                          onRetry: () -> Unit = { kotlin.concurrent.thread(isDaemon = true) { runCatching { pc.android.UsernameSync.retry() } } }) {
    var input by rememberSaveable { mutableStateOf(current ?: "") }
    var confirm by remember { mutableStateOf(false) }
    val check = Username.check(input)
    val newName = (check as? Username.Check.Ok)?.name
    val same = newName != null && newName == current
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-username-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-username-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(if (current == null) "Choose a username" else "Change username", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
        current?.let { Text("Now: ${Username.display(it)}", color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-username-current")) }
        OutlinedTextField(input, { input = it.take(Username.MAX + 1) }, label = { Text("@username") }, prefix = { Text("@") }, singleLine = true, enabled = !busy,
            isError = input.isNotBlank() && check is Username.Check.Bad,
            supportingText = { Text(if (check is Username.Check.Bad && input.isNotBlank()) check.why else "a–z, 0–9, dot, underscore; 3–20 characters") },
            modifier = Modifier.fillMaxWidth().testTag("kl-username-input"))
        Text("Choose a long, distinctive name. A username only helps people find you; it never proves who you are.",
            color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        if (!publishing) Text("Your profile is Anonymous, so the new name stays on this phone and isn't listed anywhere. Turn on Public profile to be found by it.",
            color = KeylineColors.Amber, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("kl-username-local"))
        if (publishing) DirectoryStatusLine(directoryStatus, onRetry)
        error?.let { Text(it, color = KeylineColors.Red, fontSize = 14.sp, modifier = Modifier.testTag("kl-username-error")) }
        done?.let { Text(it, color = KeylineColors.Accent, fontSize = 14.sp, modifier = Modifier.testTag("kl-username-done")) }
        Button({ if (current == null) onSave(input) else confirm = true }, Modifier.fillMaxWidth().height(52.dp).testTag("kl-username-save"),
            enabled = !busy && newName != null && !same, shape = CircleShape, colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = KeylineColors.AccentInk, strokeWidth = 2.dp)
            else Text(if (current == null) "Save username" else "Change username", fontWeight = FontWeight.SemiBold)
        }
    }
    if (confirm && current != null && newName != null) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Change to ${Username.display(newName)}?") },
        text = { Text("People who know you as ${Username.display(current)} will need your new name to find you. Contacts you already have stay connected.\n\n" +
            "After the change, ${Username.display(current)} is released and someone else may claim it.") },
        confirmButton = { TextButton({ confirm = false; onSave(newName) }, Modifier.testTag("kl-username-confirm")) { Text("Change username") } },
        dismissButton = { TextButton({ confirm = false }, Modifier.testTag("kl-username-cancel")) { Text("Cancel") } },
        modifier = Modifier.testTag("kl-username-dialog"))
}


/** "Your username is discoverable" / why not, with Retry. Shown on the Username screen while the profile is Public. */
@Composable
fun DirectoryStatusLine(st: pc.android.UsernameSync.Status, onRetry: () -> Unit) {
    val (text, color) = when (st) {
        is pc.android.UsernameSync.Status.Discoverable -> "Your username ${Username.display(st.name)} is discoverable (confirmed by ${st.relays} directory servers)." to KeylineColors.Accent
        is pc.android.UsernameSync.Status.Taken -> "${Username.display(st.name)} was claimed earlier by someone else, so people searching for it won't find you. Choose another username." to KeylineColors.Red
        is pc.android.UsernameSync.Status.Failed -> st.why to KeylineColors.Red
        pc.android.UsernameSync.Status.NoName -> "Choose a username so people can find you." to KeylineColors.Amber
        pc.android.UsernameSync.Status.Working -> "Checking the directory…" to KeylineColors.Muted
        pc.android.UsernameSync.Status.Anonymous -> "Anonymous: people can't search for you. Share your QR or switch to Public." to KeylineColors.Amber
        pc.android.UsernameSync.Status.Unknown -> "Not checked with the directory yet. Keyline checks each time it opens while you're online (a Tor proxy must run on this phone)." to KeylineColors.Muted
    }
    Column(Modifier.fillMaxWidth().testTag("kl-dir-status")) {
        Text(text, color = color, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.testTag("kl-dir-status-text"))
        if (st is pc.android.UsernameSync.Status.Failed) TextButton(onRetry, Modifier.testTag("kl-dir-status-retry")) { Text("Retry now", color = KeylineColors.Accent) }
    }
}
