package chat.simplex.common.views.call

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
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.chatModel
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.ui.theme.DEFAULT_PADDING_HALF
import chat.simplex.common.ui.theme.WarningOrange
import chat.simplex.common.views.keyline.detectVpn
import chat.simplex.common.views.keyline.vpnOnActiveNetwork
import kotlinx.coroutines.delay
import pc.security.PrivacyStatus

private val cream = Color(0xFFFFFFD8)
private val green = Color(0xFF6DD58C)
private val amber = Color(0xFFF5B942) // existing theme warning/amber (KeylineColors.Amber)
private val sheetSurface = Color(0xFF141923)

@Composable
fun KeylineCallIpBadge(call: Call) {
  if (!PcBranding.KEYLINE) return
  val vpnOn = KeylineCallFlash.previewVpnOn ?: (detectVpn() == PrivacyStatus.Vpn.ON)
  val relayed = callIsRelayed(
    thisCallRelay = KeylineCallFlash.thisCallRelay,
    relaySettingOn = appPrefs.webrtcPolicyRelay.get(),
    forceRelay = PcCallHooks.forceRelay?.invoke() == true,
    localCandidate = call.connectionInfo?.localCandidateType,
    remoteCandidate = call.connectionInfo?.remoteCandidateType,
  )
  val kind = when {
    vpnOn -> "vpn"
    relayed -> "relay"
    else -> "none"
  }
  val (label, color, info) = when (kind) {
    "vpn" -> Triple("VPN on", green, false)
    // Green, same as "VPN on". 14.1 approved this badge with no (i); the sheet uses [relayedSheetText].
    "relay" -> Triple(RELAYED_BADGE, green, false)
    else -> Triple("IP visible", amber, true)
  }

  // The persistent yellow [NO_VPN_RELAY_TIP] covers the no-VPN, no-relay case, so the old one-time cream flash is not shown.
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
fun KeylineCallFlashAndSheet(call: Call, flipCamera: (() -> Unit)? = null) {
  val vpnOn = KeylineCallFlash.previewVpnOn ?: vpnOnActiveNetwork()
  val relayed = callIsRelayed(
    thisCallRelay = KeylineCallFlash.thisCallRelay,
    relaySettingOn = appPrefs.webrtcPolicyRelay.get(),
    forceRelay = PcCallHooks.forceRelay?.invoke() == true,
    localCandidate = call.connectionInfo?.localCandidateType,
    remoteCandidate = call.connectionInfo?.remoteCandidateType,
  )
  if (showNoVpnRelayTip(vpnOn, relayed)) {
    // Same yellow/warning style as DisabledBackgroundCallsButton / GrantPermissionButton (WarningOrange pill).
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
      Row(
        Modifier
          .background(WarningOrange.copy(0.3f), RoundedCornerShape(50))
          .padding(horizontal = DEFAULT_PADDING, vertical = DEFAULT_PADDING_HALF)
          .testTag("kl-no-vpn-relay-tip"),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          NO_VPN_RELAY_TIP,
          color = WarningOrange,
          style = MaterialTheme.typography.body2,
          textAlign = TextAlign.Center,
        )
      }
    }
  }
  val flash = KeylineCallFlash.line
  if (flash != null && flash != HIDE_IP_FLASH) {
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
      Text(
        if (relayed) relayedSheetText(call.contact.displayName) else HIDE_IP_FLASH,
        color = cream,
        style = MaterialTheme.typography.body1,
      )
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
      // Relayed state: no "Use relay on this call" — the call is already relayed.
      if (!relayed) {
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
}
