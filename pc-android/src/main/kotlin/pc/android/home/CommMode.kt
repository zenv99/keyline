package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.net.ConnectionTransport
import pc.android.net.SecureCommsLinkProfile

/** Visual identity of a mode, kept separate so the enum stays plain Kotlin and easy to unit test. */
enum class CommModeIcon { SHIELD_LOCK, PHONE_SIM }

/**
 * The two ways Keyline can carry a conversation.
 *  - SECURE_COMMS: device keys, end-to-end encrypted, no phone number, nothing for a carrier to log.
 *  - NUMBER: ordinary calls/SMS over the user's carrier or ported number; the carrier sees who/when/how long.
 */
enum class CommMode(
    val label: String,
    val shortBadge: String,
    val caption: String,
    val privacyNotice: String,
    val composerHint: String,
    val callCta: String,
    val icon: CommModeIcon,
    val colorArgb: Long,
    val isEncrypted: Boolean,
    val carrierMetadataVisible: Boolean,
    val usesPhoneNumber: Boolean,
) {
    SECURE_COMMS(
        label = "SecureComms", shortBadge = "Secure",
        caption = "SecureComms · Device keys · No carrier metadata",
        privacyNotice = "End-to-end encrypted with device keys. No phone number is used and your carrier sees nothing.",
        composerHint = "Secure message (end-to-end encrypted)",
        callCta = "Secure call",
        icon = CommModeIcon.SHIELD_LOCK, colorArgb = 0xFF14D6A0, // emerald/teal
        isEncrypted = true, carrierMetadataVisible = false, usesPhoneNumber = false,
    ),
    NUMBER(
        label = "Number", shortBadge = "Number",
        caption = "Number · Carrier network · Metadata visible to carrier",
        privacyNotice = "Regular call/SMS over your phone number. Your carrier can see who you contact, when, and for how long.",
        composerHint = "SMS via phone number (not end-to-end encrypted)",
        callCta = "Call via number",
        icon = CommModeIcon.PHONE_SIM, colorArgb = 0xFFFF9F43, // warm amber/orange
        isEncrypted = false, carrierMetadataVisible = true, usesPhoneNumber = true,
    );

    val color: Color get() = Color(colorArgb)
    val other: CommMode get() = if (this == SECURE_COMMS) NUMBER else SECURE_COMMS

    companion object {
        val DEFAULT = SECURE_COMMS

        /** Restore a persisted value; anything unknown/missing falls back to SecureComms. */
        fun fromStored(name: String?): CommMode = entries.firstOrNull { it.name == name } ?: DEFAULT

        /**
         * Pick the mode for a target: SecureComms whenever the contact has a device key; Number only when
         * there is no device key but both sides can use the phone network. Otherwise SecureComms (invite them).
         */
        fun forTarget(hasDeviceKey: Boolean, hasPhoneNumber: Boolean, carrierNumberActive: Boolean): CommMode = when {
            hasDeviceKey -> SECURE_COMMS
            hasPhoneNumber && carrierNumberActive -> NUMBER
            else -> SECURE_COMMS
        }
    }
}

/** Result of a 1-tap switch: the new mode plus whether we must send the user to the Numbers tab first. */
data class CommModeSwitch(val mode: CommMode, val needsCarrierNumber: Boolean)

/** Plain state holder (persist via [CommMode.name]); default is always SecureComms. */
class CommModeState(initial: CommMode = CommMode.DEFAULT, var carrierNumberActive: Boolean = false) {
    var mode: CommMode = initial; private set
    fun select(m: CommMode): CommModeSwitch { mode = m; return CommModeSwitch(m, m == CommMode.NUMBER && !carrierNumberActive) }
    fun toggle(): CommModeSwitch = select(mode.other)
    fun autoSelectFor(hasDeviceKey: Boolean, hasPhoneNumber: Boolean): CommMode =
        CommMode.forTarget(hasDeviceKey, hasPhoneNumber, carrierNumberActive).also { mode = it }
}

const val NO_CARRIER_NUMBER_LINE = "No carrier number yet. Get or port one in Numbers to use Number mode."

/** Active mode for every calling/messaging surface below the shell. */
val LocalCommMode = compositionLocalOf { CommMode.DEFAULT }
val LocalConnectionTransport = compositionLocalOf { ConnectionTransport.WIFI }

fun CommModeIcon.vector(): ImageVector = when (this) { CommModeIcon.SHIELD_LOCK -> Icons.Default.Lock; CommModeIcon.PHONE_SIM -> Icons.Default.Phone }

/**
 * Persistent, high-contrast mode bar: a two-segment pill (tap either side = switch) plus the caption and the
 * metadata disclosure line. If Number is active with no carrier number, a guide row links to the Numbers tab.
 */
@Composable
fun CommModeBar(mode: CommMode, onSelect: (CommMode) -> Unit, carrierNumberActive: Boolean, onOpenNumbers: () -> Unit, surfaceHint: String? = null, transport: ConnectionTransport = ConnectionTransport.WIFI) {
    val c = mode.color
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
        .background(c.copy(alpha = 0.12f)).border(1.5.dp, c, RoundedCornerShape(14.dp)).padding(8.dp).testTag("kl-commmode-bar")) {
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(KeylineColors.Surface).padding(3.dp)) {
            CommMode.entries.forEach { m ->
                val sel = m == mode
                Row(Modifier.weight(1f).clip(CircleShape).background(if (sel) m.color else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(m) }.padding(vertical = 7.dp)
                    .semantics { selected = sel; contentDescription = "${m.label} mode" + if (sel) ", active" else "" }
                    .testTag("kl-commmode-" + m.name.lowercase()),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(m.icon.vector(), null, Modifier.size(16.dp), tint = if (sel) KeylineColors.Obsidian else m.color)
                    Spacer(Modifier.width(6.dp))
                    Text(m.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (sel) KeylineColors.Obsidian else KeylineColors.Muted)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(mode.caption, color = c, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f).testTag("kl-commmode-caption"))
            TransportChip(transport)
        }
        Text(mode.privacyNotice, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("kl-commmode-notice"))
        val profile = if (mode == CommMode.SECURE_COMMS) SecureCommsLinkProfile.forTransport(transport) else SecureCommsLinkProfile.NORMAL
        if (mode == CommMode.SECURE_COMMS && profile.isLowBandwidth) {
            Text("SecureComms · " + profile.name + " · compact payloads, low-bitrate voice, no media auto-download",
                color = KeylineColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("kl-transport-profile"))
        }
        if (surfaceHint != null) Text(surfaceHint, color = KeylineColors.Text, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp).testTag("kl-commmode-hint"))
        if (mode == CommMode.NUMBER && !carrierNumberActive) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(KeylineColors.SurfaceHigh)
                .clickable(onClick = onOpenNumbers).padding(8.dp).testTag("kl-commmode-get-number"), verticalAlignment = Alignment.CenterVertically) {
                Text(NO_CARRIER_NUMBER_LINE, color = KeylineColors.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Open Numbers", color = c, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

/** Compact mode chip for composer / dialer / call headers. */
@Composable
fun CommModeChip(mode: CommMode, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(mode.color.copy(alpha = 0.18f)).border(1.dp, mode.color, CircleShape)
        .clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 4.dp).testTag("kl-commmode-chip"), verticalAlignment = Alignment.CenterVertically) {
        Icon(mode.icon.vector(), null, Modifier.size(14.dp), tint = mode.color); Spacer(Modifier.width(4.dp))
        Text(mode.shortBadge, color = mode.color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}


@Composable
fun TransportChip(transport: ConnectionTransport) {
    val accent = if (transport == ConnectionTransport.SATELLITE) KeylineColors.Amber else if (transport == ConnectionTransport.OFFLINE) KeylineColors.Muted else KeylineColors.Blue
    Row(Modifier.clip(CircleShape).background(accent.copy(alpha = 0.18f)).border(1.dp, accent, CircleShape)
        .padding(horizontal = 8.dp, vertical = 3.dp).testTag("kl-transport-indicator"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(accent)); Spacer(Modifier.width(6.dp))
        Text(transport.indicatorLabel, color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, modifier = Modifier.testTag("kl-transport-label"))
    }
}

@Composable
fun TransportIndicator(transport: ConnectionTransport, mode: CommMode) {
    val profile = if (mode == CommMode.SECURE_COMMS) SecureCommsLinkProfile.forTransport(transport) else SecureCommsLinkProfile.NORMAL
    Column {
        TransportChip(transport)
        if (mode == CommMode.SECURE_COMMS && profile.isLowBandwidth) {
            Text("SecureComms · " + profile.name, color = KeylineColors.Muted, fontSize = 11.sp, modifier = Modifier.testTag("kl-transport-profile"))
        }
    }
}
