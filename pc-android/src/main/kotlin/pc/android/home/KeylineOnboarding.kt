package pc.android.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.R

/**
 * Keyline 2.0 welcome bullets (Legal, 27 Nov 2026). Checked against the code: voice calls go over Tor only when
 * both sides have Extra security: Tor on (MixedTorCall: one side on = relay with a note); video calls never use Tor (onion path is
 * audio-only, video is WebRTC via the relay); messages and files use the chat core's network config, which Tor mode points at Tor.
 */
const val WELCOME_E2E = "End-to-end encrypted chats and private groups. Encrypted calls between phones."
/** Legal's long version: 5 lines on a 360dp phone, orphaned "Tor." and pushed the last bullet into the button (RENDER 27 Nov). */
const val WELCOME_TOR_LONG = "Optional Extra security: Tor hides your IP address for messages and files, and for voice calls when you both turn it on. Video calls don't use Tor."
/** Shown: Legal's short version, used because the long one wrapped badly on small phones. */
const val WELCOME_TOR = "Optional Tor mode hides your IP for messages, and for voice calls when you both use it."

/** Opening screen: Keyline logo front and centre. No third-party names here (credits live in Settings → Legal). */
@Composable
fun KeylineWelcomeScreen(onGetStarted: () -> Unit, onRestore: (() -> Unit)? = null, versionLabel: String = "KeyLine 1.0.2") {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0F1A24), KeylineColors.Obsidian, KeylineColors.Obsidian))).systemBarsPadding().testTag("kl-welcome")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.9f))
            Box(Modifier.size(168.dp).clip(RoundedCornerShape(40.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline, RoundedCornerShape(40.dp)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.keyline_logo), "KeyLine logo", Modifier.size(150.dp).clip(RoundedCornerShape(34.dp)).testTag("kl-welcome-logo"))
            }
            Spacer(Modifier.height(28.dp))
            Text("KeyLine", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
            Spacer(Modifier.height(8.dp))
            Text("Private calls and chats.\nNo phone number. No account.", fontSize = 18.sp, lineHeight = 26.sp, textAlign = TextAlign.Center, color = KeylineColors.Muted)
            Spacer(Modifier.height(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Point(WELCOME_E2E)
                Point(WELCOME_TOR)
                Point("You choose who can find you.")
            }
            Spacer(Modifier.weight(1f))
            Button(onGetStarted, Modifier.fillMaxWidth().height(56.dp).testTag("kl-get-started"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                Text("Create my account", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            if (onRestore != null) {
                Text("Already have KeyLine? Restore", color = KeylineColors.Blue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 14.dp).clickable(onClick = onRestore).testTag("kl-restore-link"))
            }
            Text(versionLabel, fontSize = 12.sp, color = KeylineColors.Dim, modifier = Modifier.padding(top = 8.dp, bottom = 18.dp))
        }
    }
}

@Composable
private fun Point(t: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(22.dp).clip(CircleShape).background(KeylineColors.Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Lock, null, Modifier.size(13.dp), tint = KeylineColors.Accent)
    }
    Spacer(Modifier.width(12.dp)); Text(t, color = KeylineColors.Text, fontSize = 15.sp)
}

// ---------------- one-screen setup: relays + notifications ----------------

data class RelayPresetUi(val id: Long, val name: String, val description: String, val recommended: Boolean, val enabled: Boolean)

enum class NotifChoice(val title: String, val line: String, val recommended: Boolean) {
    INSTANT("Instant", "Messages and calls usually arrive right away. No Google push service.", true),
    BATTERY_SAVER("Battery saver", "Wakes briefly every ~10 minutes to check. Calls and messages may be delayed. No Google, no push servers.", false),
    OFF("Off", "Only notifies you while KeyLine is open.", false),
}

const val NOTIF_SETUP_INTRO = "Recommended: Instant. KeyLine stays connected for messages and calls, which uses some extra battery. Set battery to Unrestricted so Android doesn't stop it."
const val NOTIF_SETUP_NEXT = "Next, Android asks to allow notifications and to let KeyLine run in the background. Tap Allow on both. You can change this later in Settings → Notifications (Advanced)."
const val NOTIF_SETUP_OFF_NOTE = "With notifications off, KeyLine only tells you about messages and calls while it is open. You can change this later in Settings → Notifications (Advanced)."

@Composable
fun RecommendedPill(text: String = "Recommended", color: Color = KeylineColors.Accent): Unit =
    Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("kl-recommended"))

/**
 * Replaces the operator picker + conditions wall: recommended relays are pre-selected, always-on background
 * notifications are on automatically. One button. Relays and notification delivery can be changed later in Settings → Advanced.
 */
@Composable
fun KeylineSetupScreen(relays: List<RelayPresetUi>, notif: NotifChoice, onNotif: (NotifChoice) -> Unit, onConditions: () -> Unit,
                       onContinue: () -> Unit, busy: Boolean = false) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(22.dp).testTag("kl-setup"),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Almost done", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        Text("We picked the recommended settings. You can change them any time in Settings.", color = KeylineColors.Muted)
        SectionCard("Relays", KeylineIcons.Relay) {
            Text("Messages travel through two independent relay operators, so neither one sees who talks to whom.", color = KeylineColors.Muted, fontSize = 13.sp)
            relays.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(8.dp)); if (r.recommended) RecommendedPill()
                        }
                        Text(r.description, color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1)
                    }
                    Text(if (r.enabled) "On" else "Off", color = if (r.enabled) KeylineColors.Accent else KeylineColors.Dim, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        SectionCard("Notifications", KeylineIcons.Battery) {
            // 1.0.5: upstream onboarding pattern (pick a mode, Instant preselected), then the system prompts on Continue.
            Text(NOTIF_SETUP_INTRO, color = KeylineColors.Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("kl-setup-notif-intro"))
            NotifChoice.entries.forEach { NotifOption(it, it == notif) { onNotif(it) } }
            Text(if (notif == NotifChoice.OFF) NOTIF_SETUP_OFF_NOTE else NOTIF_SETUP_NEXT, color = KeylineColors.Dim, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 8.dp).testTag("kl-setup-notif-next"))
        }
        Text("Relay operators' privacy policy and conditions of use", color = KeylineColors.Blue, fontSize = 14.sp,
            modifier = Modifier.clickable(onClick = onConditions).padding(vertical = 4.dp).testTag("kl-conditions"))
        Button(onContinue, Modifier.fillMaxWidth().height(56.dp).testTag("kl-setup-continue"), enabled = !busy, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
            Text(if (busy) "Setting up…" else "Accept and continue", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun NotifOption(c: NotifChoice, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp))
        .background(if (selected) KeylineColors.SurfaceHigh else Color.Transparent)
        .border(1.dp, if (selected) KeylineColors.Accent.copy(alpha = 0.6f) else KeylineColors.Outline, RoundedCornerShape(14.dp))
        .clickable(onClick = onClick).padding(12.dp).testTag("kl-notif-${c.name.lowercase()}"), verticalAlignment = Alignment.Top) {
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(KeylineColors.Accent))
        Column(Modifier.padding(start = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold); if (c.recommended) { Spacer(Modifier.width(8.dp)); RecommendedPill() }
            }
            Text(c.line, color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
fun SectionCard(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
            Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Spacer(Modifier.height(6.dp)); content()
    }
}
