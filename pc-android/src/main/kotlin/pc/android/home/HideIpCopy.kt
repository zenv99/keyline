package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * KeyLine 2.2.6 hide-my-IP copy and UI. Keep strings here so Legal (14.1) can edit them in one place.
 * Never use the words "anonymous", "untraceable" or "invisible".
 *
 * VPN_PLUG_TEXT is NOT Legal-approved yet: it needs the commission disclosure and a 14.1 review
 * before [SHOW_VPN_PLUG] can be true. No URL while the plug is hidden.
 */
object HideIpCopy {
    const val TOGGLE_LABEL = "I don't have a VPN, turn on relay to protect my IP."
    const val TOGGLE_SUBTITLE = "Calls go through a relay, so the person you call shouldn't see your IP. The relay operator still can."
    const val VPN_RECOMMEND = "We recommend keeping a VPN on at all times."
    const val SHOW_VPN_PLUG = false
    const val VPN_PLUG_TEXT = "Support KeyLine, get your VPN here from our affiliate."
    const val PROMPT_TITLE = "Do you use a VPN?"
    const val PROMPT_BODY = "If not, turn on relay so the person you call shouldn't see your IP. The relay operator still can, and calls may be a little slower. You can change this in Settings."
    const val PROMPT_PRIMARY = "Turn on relay"
    const val PROMPT_SECONDARY = "I use a VPN"

    const val RELAY_ROW_TAG = "kl-set-hide-ip-relay"
    const val RELAY_SWITCH_TAG = "kl-hide-ip-relay-switch"
    const val RECOMMEND_TAG = "kl-hide-ip-recommend"
    const val PLUG_TAG = "kl-hide-ip-vpn-plug"
    const val PROMPT_TAG = "kl-hide-ip-vpn-prompt"
    const val PROMPT_PRIMARY_TAG = "kl-hide-ip-prompt-relay"
    const val PROMPT_SECONDARY_TAG = "kl-hide-ip-prompt-vpn"
    const val PROMPT_VERSION_TAG = "kl-hide-ip-prompt-version"

    /**
     * First-use prompt: show once, then never again. Off by default for the relay itself.
     * [torOn] is for the call gate only (don't delay a Tor-only audio call); first app open may pass false.
     */
    fun shouldShowPrompt(relayOn: Boolean, promptShown: Boolean, torOn: Boolean = false): Boolean =
        !promptShown && !relayOn && !torOn
}

/** In-memory state for tests. Production applies the same transitions to webrtcPolicyRelay + the shown pref. */
class HideIpRelayState(relayOn: Boolean = false, promptShown: Boolean = false) {
    var relayOn: Boolean = relayOn
        private set
    var promptShown: Boolean = promptShown
        private set

    fun setRelay(on: Boolean) { relayOn = on }

    /** Primary button: turn on the same persisted relay setting as the Settings toggle, and never show again. */
    fun acceptTurnOnRelay() { relayOn = true; promptShown = true }

    /** Secondary button: leave relay off (the default) and dismiss the prompt for good. */
    fun acceptUseVpn() { promptShown = true }

    fun shouldShow(torOn: Boolean = false): Boolean =
        HideIpCopy.shouldShowPrompt(relayOn, promptShown, torOn)
}

/** 2.2.6: footer under the Privacy & security card (below the relay toggle), then the hidden affiliate plug slot. */
@Composable
fun HideIpRecommendFooter() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            HideIpCopy.VPN_RECOMMEND,
            color = KeylineColors.Muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag(HideIpCopy.RECOMMEND_TAG),
        )
        HideIpVpnPlugSlot()
    }
}

/** Material settings switch row: the whole row is the switch, TalkBack announces label + On/Off. */
@Composable
fun HideIpRelayRow(relayOn: Boolean, onRelay: (Boolean) -> Unit) {
    val state = if (relayOn) "On" else "Off"
    val cd = "${HideIpCopy.TOGGLE_LABEL}. ${HideIpCopy.TOGGLE_SUBTITLE}. $state"
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = relayOn, role = Role.Switch, onValueChange = onRelay)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .defaultMinSize(minHeight = 56.dp)
            .testTag(HideIpCopy.RELAY_ROW_TAG)
            .semantics(mergeDescendants = true) { contentDescription = cd; stateDescription = state },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(KeylineColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(KeylineIcons.Relay, null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                HideIpCopy.TOGGLE_LABEL,
                color = KeylineColors.Text,
                fontSize = 16.sp,
                lineHeight = 21.sp,
                modifier = Modifier.testTag("${HideIpCopy.RELAY_ROW_TAG}-label"),
            )
            Text(
                HideIpCopy.TOGGLE_SUBTITLE,
                color = KeylineColors.Muted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.testTag("${HideIpCopy.RELAY_ROW_TAG}-sub"),
            )
        }
        Switch(
            checked = relayOn,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent),
            modifier = Modifier.testTag(HideIpCopy.RELAY_SWITCH_TAG).clearAndSetSemantics { },
        )
    }
}

/** Renders nothing while [HideIpCopy.SHOW_VPN_PLUG] is false. No URL. */
@Composable
fun HideIpVpnPlugSlot(modifier: Modifier = Modifier) {
    if (!HideIpCopy.SHOW_VPN_PLUG) return
    Text(
        HideIpCopy.VPN_PLUG_TEXT,
        color = KeylineColors.Muted,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag(HideIpCopy.PLUG_TAG),
    )
}

/** First-use VPN prompt: version, relay choice, recommend line, hidden plug. */
@Composable
fun HideIpVpnPrompt(version: String, onTurnOnRelay: () -> Unit, onUseVpn: () -> Unit, onDismiss: (() -> Unit)? = null) {
    Dialog(
        onDismissRequest = { onDismiss?.invoke() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = onDismiss != null),
    ) {
        HideIpVpnPromptContent(version, onTurnOnRelay, onUseVpn)
    }
}

@Composable
fun HideIpVpnPromptContent(version: String, onTurnOnRelay: () -> Unit, onUseVpn: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .padding(20.dp).testTag(HideIpCopy.PROMPT_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(version, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag(HideIpCopy.PROMPT_VERSION_TAG))
        Text(HideIpCopy.PROMPT_TITLE, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp)
        Text(HideIpCopy.PROMPT_BODY, color = KeylineColors.Text, fontSize = 15.sp, lineHeight = 21.sp)
        Button(
            onClick = onTurnOnRelay,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag(HideIpCopy.PROMPT_PRIMARY_TAG),
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(HideIpCopy.PROMPT_PRIMARY, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        TextButton(
            onClick = onUseVpn,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag(HideIpCopy.PROMPT_SECONDARY_TAG),
        ) {
            Text(HideIpCopy.PROMPT_SECONDARY, color = KeylineColors.Muted, fontSize = 15.sp)
        }
        Text(HideIpCopy.VPN_RECOMMEND, color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("${HideIpCopy.RECOMMEND_TAG}-prompt"))
        HideIpVpnPlugSlot()
    }
}
