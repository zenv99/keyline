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

/** Opening screen: Keyline logo front and centre. No third-party names here (credits live in Settings → Legal). */
@Composable
fun KeylineWelcomeScreen(onGetStarted: () -> Unit, onRestore: (() -> Unit)? = null, versionLabel: String = "Keyline 1.3.7") {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0F1A24), KeylineColors.Obsidian, KeylineColors.Obsidian))).systemBarsPadding().testTag("kl-welcome")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.9f))
            Box(Modifier.size(168.dp).clip(RoundedCornerShape(40.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline, RoundedCornerShape(40.dp)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.keyline_logo), "Keyline logo", Modifier.size(150.dp).clip(RoundedCornerShape(34.dp)).testTag("kl-welcome-logo"))
            }
            Spacer(Modifier.height(28.dp))
            Text("Keyline", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
            Spacer(Modifier.height(8.dp))
            Text("Private calls and chats.\nNo phone number. No account.", fontSize = 18.sp, lineHeight = 26.sp, textAlign = TextAlign.Center, color = KeylineColors.Muted)
            Spacer(Modifier.height(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Point("End-to-end encrypted messages, voice and video")
                Point("Calls go over Tor first, so your IP stays hidden")
                Point("You choose who can find you")
            }
            Spacer(Modifier.weight(1f))
            Button(onGetStarted, Modifier.fillMaxWidth().height(56.dp).testTag("kl-get-started"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                Text("Create my account", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            if (onRestore != null) {
                Text("Already have Keyline? Restore", color = KeylineColors.Blue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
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
    INSTANT("Always-on background", "Keeps a private connection open on this phone so calls and messages arrive immediately. No Google, no push servers.", true),
    BATTERY_SAVER("Battery saver", "Wakes briefly every ~10 minutes to check. Calls and messages may be delayed. No Google, no push servers.", false),
    OFF("Off", "Only notifies you while Keyline is open.", false),
}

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
            Text("Always-on background is on, so calls and messages arrive even when Keyline is closed. It uses a private connection on this phone — no Google, no push servers.", color = KeylineColors.Muted, fontSize = 14.sp, lineHeight = 20.sp)
            Text("You can change this later in Settings → Advanced.", color = KeylineColors.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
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
