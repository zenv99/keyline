package chat.simplex.common.views.call

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource
import androidx.compose.material.Icon
import chat.simplex.common.PcBranding
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.chatModel
import chat.simplex.common.views.keyline.detectVpn
import kotlinx.coroutines.delay
import pc.security.PrivacyStatus

private val cream = Color(0xFFFFFFD8)
private val green = Color(0xFF6DD58C)
private val amber = Color(0xFFF5B942) // existing theme warning/amber (KeylineColors.Amber)
private val sheetSurface = Color(0xFF141923)
private const val HIDE_IP_SHOWN = "kl_hide_ip_flash_shown"

@Composable
fun KeylineCallIpBadge(call: Call) {
  if (!PcBranding.KEYLINE) return
  val vpnOn = KeylineCallFlash.previewVpnOn ?: (detectVpn() == PrivacyStatus.Vpn.ON)
  val relayOn = KeylineCallFlash.thisCallRelay ||
    chat.simplex.common.views.chat.KeylineTrusted.currentCallRelay(call.contact.contactId) // 2.2.10: Trusted contact = direct first
  val kind = when {
    vpnOn -> "vpn"
    relayOn -> "relay"
    else -> "none"
  }
  val (label, color, info) = when (kind) {
    "vpn" -> Triple("VPN on", green, false)
    "relay" -> Triple("Relay on", green, false)
    else -> Triple("IP visible", amber, true)
  }

  // First direct call without VPN: one local flash, then never again (the (i) still explains).
  LaunchedEffect(call.callUUID, vpnOn, relayOn, call.callState) {
    val ringing = call.callState == CallState.InvitationSent || call.callState == CallState.OfferReceived ||
      call.callState == CallState.WaitCapabilities || call.callState == CallState.InvitationAccepted
    if (!vpnOn && !relayOn && ringing) {
      val prefs = androidAppContext.getSharedPreferences("keyline_ui", Context.MODE_PRIVATE)
      if (!prefs.getBoolean(HIDE_IP_SHOWN, false)) {
        prefs.edit().putBoolean(HIDE_IP_SHOWN, true).apply()
        KeylineCallFlash.show(HIDE_IP_FLASH)
      }
    }
  }
  LaunchedEffect(KeylineCallFlash.line) {
    val t = KeylineCallFlash.line ?: return@LaunchedEffect
    delay(4000)
    if (KeylineCallFlash.line == t) KeylineCallFlash.clear()
  }

  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(
      Modifier.testTag("kl-proposed-ip-badge")
        .clip(RoundedCornerShape(50))
        .background(color.copy(alpha = 0.16f))
        .clickable(enabled = info || kind != "none") { KeylineCallFlash.showSheet = !KeylineCallFlash.showSheet }
        .padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(label, color = color, style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.SemiBold)
      if (info) {
        Spacer(Modifier.width(6.dp))
        Text("(i)", color = color, style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-ip-info"))
      }
    }
  }
}

@Composable
fun KeylineCallFlashAndSheet(flipCamera: (() -> Unit)? = null, showFlash: Boolean = true) {
  val flash = KeylineCallFlash.line
  if (flash != null && showFlash) {
    Text(
      flash,
      color = cream.copy(alpha = 0.85f),
      style = MaterialTheme.typography.body2,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).testTag("kl-call-flash"),
    )
  }
  if (KeylineCallFlash.showSheet) {
    Column(
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        .clip(RoundedCornerShape(20.dp)).background(sheetSurface)
        .padding(horizontal = 20.dp, vertical = 16.dp).testTag("kl-ip-info-sheet"),
    ) {
      Text(HIDE_IP_FLASH, color = cream, style = MaterialTheme.typography.body1)
      if (flipCamera != null) {
        Spacer(Modifier.height(12.dp))
        Row(
          Modifier.fillMaxWidth().clickable { flipCamera(); KeylineCallFlash.showSheet = false }.padding(vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(painterResource(MR.images.ic_flip_camera_android_filled), stringResource(MR.strings.icon_descr_flip_camera), tint = cream, modifier = Modifier.size(22.dp))
          Spacer(Modifier.width(12.dp))
          Text(stringResource(MR.strings.icon_descr_flip_camera), color = cream, style = MaterialTheme.typography.body1)
        }
      }
      Spacer(Modifier.height(16.dp))
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Use relay on this call", color = cream, style = MaterialTheme.typography.body1)
        Switch(
          checked = KeylineCallFlash.thisCallRelay,
          onCheckedChange = { on ->
            KeylineCallFlash.thisCallRelay = on
            if (on) {
              // Reverse of Faster call / klDirect: ICE restart this call to relay-only. UNTESTED on two devices.
              chatModel.callCommand.add(WCallCommand.KlRelay)
              KeylineCallFlash.show(MOVED_TO_RELAY_FLASH)
            }
          },
          modifier = Modifier.testTag("kl-this-call-relay"),
        )
      }
    }
  }
}

/**
 * KeyLine 2.2.10: small "Trusted" chip with a switch on the call screen. Same stored value as the contact
 * profile switch. It never renegotiates the current call; it applies from the next call.
 */
@Composable
fun KeylineCallTrustedChip(call: Call) {
  if (!PcBranding.KEYLINE) return
  chat.simplex.common.views.chat.KeylineTrusted.revision
  val chatId = "@${call.contact.contactId}"
  val trusted = chat.simplex.common.views.chat.KeylineTrusted.isTrusted(chatId)
  fun set(on: Boolean) {
    chat.simplex.common.views.chat.KeylineTrusted.toggle(chatId, on, call.remoteHostId)
    KeylineCallFlash.show(if (on) chat.simplex.common.views.chat.KeylineTrustedCopy.NEXT_CALL else "Not trusted from your next call.")
  }
  KeylineTrustedChipContent(trusted) { set(it) }
}

/** Stateless chip (also used by the render test). */
@Composable
fun KeylineTrustedChipContent(trusted: Boolean, set: (Boolean) -> Unit) {
  Row(
    Modifier.testTag("kl-call-trusted")
      .clip(RoundedCornerShape(50))
      .background(cream.copy(alpha = 0.12f))
      .clickable { set(!trusted) }
      .padding(start = 12.dp, end = 4.dp, top = 0.dp, bottom = 0.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(chat.simplex.common.views.chat.KeylineTrustedCopy.LABEL, color = if (trusted) green else cream.copy(alpha = 0.75f), style = MaterialTheme.typography.caption, fontWeight = FontWeight.SemiBold)
    Switch(
      checked = trusted,
      onCheckedChange = { set(it) },
      modifier = Modifier.scale(0.7f).testTag("kl-call-trusted-switch"),
      colors = androidx.compose.material.SwitchDefaults.colors(
        checkedThumbColor = green, checkedTrackColor = green.copy(alpha = 0.5f),
        uncheckedThumbColor = cream, uncheckedTrackColor = cream.copy(alpha = 0.45f), // off must be visible on the dark call screen (same cream as the text)
      ),
    )
  }
}
