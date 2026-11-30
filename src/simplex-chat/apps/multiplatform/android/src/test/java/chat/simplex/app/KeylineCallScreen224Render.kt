package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.Contact
import chat.simplex.common.model.LocalProfile
import chat.simplex.common.model.Profile
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.ui.theme.DEFAULT_PADDING_HALF
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.ui.theme.WarningOrange
import chat.simplex.common.views.call.AudioCallInfoView
import chat.simplex.common.views.call.Call
import chat.simplex.common.views.call.CallCapabilities
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.CallState
import chat.simplex.common.views.call.ConnectionInfo
import chat.simplex.common.views.call.RTCIceCandidate
import chat.simplex.common.views.call.RTCIceCandidateType
import chat.simplex.common.views.call.VIDEO_RELAY_NOTICE
import chat.simplex.common.views.helpers.CallAppBar
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.ProfileImage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.ui.PcCallSecurityOverlay
import pc.android.ui.PcTheme
import pc.android.ui.PrivacyCallUnverifiedLabel
import pc.android.ui.PrivacyVpnChip
import pc.security.CallSecurityInputs
import pc.security.PrivacyStatus
import pc.security.Transport
import java.io.File

/**
 * 2.2.4 proposal renders of the 2.2.3 call screen (outgoing ringing and active voice).
 * Real 2.2.3 composables and colours. Demo name Ava. RENDER only, UNTESTED on a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineCallScreen224Render {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-224-renders").apply { mkdirs() }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private val cream = Color(0xFFFFFFD8)
  private val callBg = Color(0xFF0B0F17)
  // Existing badge colours (BadgeEngine / PrivacyColors): no new colours.
  private val green = Color(0xFF6DD58C)
  private val grey = Color(0xFF9AA0A6)
  private val amber = Color(0xFFF5B942)
  private val sheetSurface = Color(0xFF141923)
  private val sheetText = Color(0xFFECF2FF)
  private val hideIpLine = "Turn on a VPN or relay to hide your IP."
  private val movedToRelayLine = "Call moved to relay"

  private fun ava(): Contact = Contact.sampleData.copy(
    localDisplayName = "Ava",
    profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "")
  )

  private fun ringingCall(): Call = Call(
    remoteHostId = null,
    userProfile = Profile.sampleData,
    contact = ava(),
    callUUID = "",
    callState = CallState.InvitationSent,
    initialCallType = CallMediaType.Audio,
    localCapabilities = CallCapabilities(encryption = true),
    hasSharedKey = true,
    androidCallState = {}
  )

  private fun activeCall(): Call = Call(
    remoteHostId = null,
    userProfile = Profile.sampleData,
    contact = ava(),
    callUUID = "",
    callState = CallState.Connected,
    initialCallType = CallMediaType.Audio,
    localCapabilities = CallCapabilities(encryption = true),
    hasSharedKey = true,
    connectionInfo = ConnectionInfo(
      RTCIceCandidate(RTCIceCandidateType.Host, "udp"),
      RTCIceCandidate(RTCIceCandidateType.Host, "udp")
    ),
    androidCallState = {}
  )

  private fun vpnSnap(on: Boolean): PrivacyStatus.Snapshot =
    PrivacyStatus.evaluate(
      PrivacyStatus.Inputs(
        vpn = if (on) PrivacyStatus.Vpn.ON else PrivacyStatus.Vpn.OFF,
        verified = PrivacyStatus.Verified.NOT_YET,
        contactName = "Ava",
        relayOn = false,
      )
    )

  @Composable
  private fun ControlCircle(label: String, size: Dp, background: Color = Color.White.copy(0.2f)) {
    Box(Modifier.background(background, CircleShape).size(size), contentAlignment = Alignment.Center) {
      Text(label, color = cream, style = MaterialTheme.typography.caption, fontWeight = FontWeight.SemiBold)
    }
  }

  @Composable
  private fun ControlRow(endOnly: Boolean) {
    BoxWithConstraints(Modifier.navigationBarsPadding().padding(start = 6.dp, end = 6.dp, bottom = DEFAULT_PADDING).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
      val size = ((maxWidth - DEFAULT_PADDING_HALF * 4) / 5).coerceIn(0.dp, 60.dp)
      val padding = ((minOf(420.dp, maxWidth) - size * 5) / 4).coerceAtLeast(0.dp)
      Row(horizontalArrangement = Arrangement.spacedBy(padding), verticalAlignment = Alignment.CenterVertically) {
        if (endOnly) {
          Spacer(Modifier.size(size)); Spacer(Modifier.size(size))
          ControlCircle("End", size, Color.Red)
          Spacer(Modifier.size(size)); Spacer(Modifier.size(size))
        } else {
          ControlCircle("Mic", size)
          ControlCircle("Snd", size)
          ControlCircle("End", size, Color.Red)
          Spacer(Modifier.size(size))
          ControlCircle("Vid", size)
        }
      }
    }
  }

  /** Proposed IP badge: green when this phone's VPN (or this-call relay) is on; theme amber + (i) when IP is visible. Own status only. */
  @Composable
  private fun ProposedIpBadge(kind: String) {
    val (label, color, info) = when (kind) {
      "vpn" -> Triple("VPN on", green, false)
      "relay" -> Triple("Relay on", green, false)
      else -> Triple("IP visible", amber, true)
    }
    Row(
      Modifier.testTag("kl-proposed-ip-badge")
        .clip(RoundedCornerShape(50))
        .background(color.copy(alpha = 0.16f))
        .padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(label, color = color, style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.SemiBold)
      if (info) {
        Spacer(Modifier.width(6.dp))
        Text("(i)", color = color, style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-ip-info"))
      }
    }
  }

  /** Current 2.2.3 voice-call overlay. */
  @Composable
  private fun BeforeScreen(call: Call, ringing: Boolean) {
    val inputs = if (ringing) {
      CallSecurityInputs(millisSinceStart = 1500, keyChanged = false)
    } else {
      CallSecurityInputs(transport = Transport.DIRECT, e2eConfirmed = true, iceSocketsOpen = true, keyChanged = false, millisSinceStart = 5000)
    }
    val snap = vpnSnap(on = false)
    Column(Modifier.fillMaxSize().background(callBg)) {
      CallAppBar(title = {}, onBack = {})
      PcTheme(dark = true, dynamic = false) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            PcCallSecurityOverlay(inputs, "Ava", null, {}, {})
            Spacer(Modifier.width(8.dp))
            PrivacyVpnChip(snap, onOpen = {})
          }
          PrivacyCallUnverifiedLabel(snap)
        }
      }
      Column(Modifier.padding(horizontal = DEFAULT_PADDING).weight(1f)) {
        Spacer(Modifier.fillMaxHeight().weight(1f))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
          ProfileImage(size = 192.dp, image = call.contact.profile.image, icon = call.contact.chatIconName)
          AudioCallInfoView(call)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
          Row(
            Modifier.padding(bottom = 24.dp)
              .background(WarningOrange.copy(0.3f), RoundedCornerShape(50))
              .padding(start = 14.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("No background calls", color = WarningOrange)
            Spacer(Modifier.width(8.dp))
            Text("×", color = WarningOrange, style = MaterialTheme.typography.subtitle1)
          }
        }
        ControlRow(endOnly = false)
      }
    }
  }

  /**
   * Proposed 2.2.4 overlay: name, status, end-call, IP badge.
   * [badge]: "none" theme amber+(i), "vpn" green, "relay" green after this-call relay toggle.
   * [flash]: first no-VPN ringing line, or "Call moved to relay" for the other side.
   */
  @Composable
  private fun AfterScreen(ringing: Boolean, badge: String, flash: String? = null, showSheet: Boolean = false) {
    Column(Modifier.fillMaxSize().background(callBg), horizontalAlignment = Alignment.CenterHorizontally) {
      Spacer(Modifier.height(36.dp))
      PcTheme(dark = true, dynamic = false) { ProposedIpBadge(badge) }
      Spacer(Modifier.weight(1f))
      ProfileImage(size = 192.dp, image = ava().profile.image, icon = ava().chatIconName)
      Spacer(Modifier.height(12.dp))
      Text("Ava", color = cream, style = MaterialTheme.typography.h2, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(if (ringing) "Ringing" else "00:42", color = cream, style = MaterialTheme.typography.body2, modifier = Modifier.testTag("kl-call-status"))
      Spacer(Modifier.weight(1f))
      if (flash != null) {
        Text(
          flash,
          color = cream.copy(alpha = 0.85f),
          style = MaterialTheme.typography.body2,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).testTag("kl-call-flash")
        )
      }
      if (showSheet) {
        Column(
          Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            .clip(RoundedCornerShape(20.dp)).background(sheetSurface)
            .padding(horizontal = 20.dp, vertical = 16.dp).testTag("kl-ip-info-sheet")
        ) {
          Text(hideIpLine, color = sheetText, style = MaterialTheme.typography.body1)
          Spacer(Modifier.height(16.dp))
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Use relay on this call", color = sheetText, style = MaterialTheme.typography.body1)
            Switch(checked = true, onCheckedChange = {}, modifier = Modifier.testTag("kl-this-call-relay"))
          }
        }
      }
      ControlRow(endOnly = false)  // Zen 12:45: keep Mic/Speaker/Video beside End
    }
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) { content() }
      }
    }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    act.finish()
  }

  @Test fun before_ringing() = shot("2.2.4-call-before-ringing-RENDER") { BeforeScreen(ringingCall(), ringing = true) }
  @Test fun before_active() = shot("2.2.4-call-before-active-RENDER") { BeforeScreen(activeCall(), ringing = false) }
  @Test fun after_ringing_novpn_flash() = shot("2.2.4-call-after-ringing-novpn-RENDER") { AfterScreen(ringing = true, badge = "none", flash = hideIpLine) }
  @Test fun after_active_vpn() = shot("2.2.4-call-after-active-vpn-RENDER") { AfterScreen(ringing = false, badge = "vpn") }
  @Test fun after_active_novpn() = shot("2.2.4-call-after-active-novpn-RENDER") { AfterScreen(ringing = false, badge = "none") }
  @Test fun after_info_sheet() = shot("2.2.4-call-after-info-sheet-RENDER") { AfterScreen(ringing = false, badge = "none", showSheet = true) }
  @Test fun after_toggler_relay() = shot("2.2.4-call-after-toggler-relay-RENDER") { AfterScreen(ringing = false, badge = "relay") }
  @Test fun after_peer_moved() = shot("2.2.4-call-after-peer-moved-RENDER") { AfterScreen(ringing = false, badge = "relay", flash = movedToRelayLine) }
}
