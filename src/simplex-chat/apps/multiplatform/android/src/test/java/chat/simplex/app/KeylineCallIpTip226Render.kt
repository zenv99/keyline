package chat.simplex.app

import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.Contact
import chat.simplex.common.model.LocalProfile
import chat.simplex.common.model.Profile
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.call.ActiveCallOverlayLayout
import chat.simplex.common.views.call.Call
import chat.simplex.common.views.call.CallCapabilities
import chat.simplex.common.views.call.CallMediaSources
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.CallState
import chat.simplex.common.views.call.ConnectionInfo
import chat.simplex.common.views.call.KeylineCallFlash
import chat.simplex.common.views.call.RTCIceCandidate
import chat.simplex.common.views.call.RTCIceCandidateType
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Sample call-screen renders for the no-VPN yellow IP tip (Ava is the contact, Sam the local user).
 * 14.1 cases: direct/no-VPN (tip on, IP visible badge), VPN on (no tip, VPN on badge),
 * relayed/no-VPN (no tip, Relayed: IP hidden from contact badge), and the relayed
 * badge sheet open (Ava in the approved sheet copy, no "Use relay on this call").
 * RENDER only, not a device capture. Written under KEYLINE_SCREENSHOT_DIR when set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineCallIpTip226Render {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-call-ip-tip-renders").apply { mkdirs() }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun contactAva(): Contact = Contact.sampleData.copy(
    localDisplayName = "Ava",
    profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "")
  )

  private fun userSam(): Profile = Profile.sampleData.copy(displayName = "Sam", fullName = "Sam")

  private fun ice(type: RTCIceCandidateType) = ConnectionInfo(
    RTCIceCandidate(type, "udp"),
    RTCIceCandidate(type, "udp"),
  )

  private fun call(relayed: Boolean): Call = Call(
    remoteHostId = null,
    userProfile = userSam(),
    contact = contactAva(),
    callUUID = "ava-sam-demo",
    callState = CallState.Connected,
    initialCallType = CallMediaType.Audio,
    localMediaSources = CallMediaSources(mic = true, camera = false),
    peerMediaSources = CallMediaSources(mic = true, camera = false),
    localCapabilities = CallCapabilities(encryption = true),
    hasSharedKey = true,
    connectionInfo = if (relayed) ice(RTCIceCandidateType.Relay) else ice(RTCIceCandidateType.Host),
    androidCallState = {}
  )

  private fun shot(name: String, vpn: Boolean, relayed: Boolean, showSheet: Boolean = false) {
    KeylineCallFlash.previewVpnOn = vpn
    KeylineCallFlash.thisCallRelay = false
    KeylineCallFlash.showSheet = showSheet
    KeylineCallFlash.clear()
    try {
      val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
      act.setContent {
        SimpleXTheme(darkTheme = true) {
          ActiveCallOverlayLayout(
            call = call(relayed),
            devices = emptyList<AudioDeviceInfo>(),
            currentDevice = mutableStateOf(null),
            enabled = true,
            dismiss = {},
            toggleAudio = {},
            selectDevice = {},
            toggleVideo = {},
            toggleSound = {},
            flipCamera = {}
          )
        }
      }
      repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120)) }
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
      v.draw(android.graphics.Canvas(bmp))
      File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
      cropAndZoom(bmp, name)
    } finally {
      KeylineCallFlash.previewVpnOn = null
      KeylineCallFlash.thisCallRelay = false
      KeylineCallFlash.showSheet = false
      KeylineCallFlash.clear()
    }
  }

  private fun cropAndZoom(bmp: Bitmap, name: String) {
    val w = bmp.width
    val h = bmp.height
    if (w < 8 || h < 8) return
    val tipTop = (h * 0.62f).toInt().coerceIn(0, h - 2)
    val tipH = (h - tipTop).coerceAtLeast(2)
    val tip = Bitmap.createBitmap(bmp, 0, tipTop, w, tipH)
    File(out, "$name-tip-crop.png").outputStream().use { tip.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val zoom = Bitmap.createScaledBitmap(tip, tip.width * 2, tip.height * 2, false)
    File(out, "$name-tip-zoom.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val headH = (h * 0.32f).toInt().coerceIn(2, h)
    File(out, "$name-header-crop.png").outputStream().use {
      Bitmap.createBitmap(bmp, 0, 0, w, headH).compress(Bitmap.CompressFormat.PNG, 100, it)
    }
    val sheetTop = (h * 0.45f).toInt().coerceIn(0, h - 2)
    val sheet = Bitmap.createBitmap(bmp, 0, sheetTop, w, (h - sheetTop).coerceAtLeast(2))
    File(out, "$name-sheet-crop.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val sheetZoom = Bitmap.createScaledBitmap(sheet, sheet.width * 2, sheet.height * 2, false)
    File(out, "$name-sheet-zoom.png").outputStream().use { sheetZoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun call_no_vpn_direct_shows_yellow_tip() =
    shot("keyline-call-ip-tip-no-vpn-direct-ava-sam-RENDER", vpn = false, relayed = false)

  @Test fun call_with_vpn_shows_nothing() =
    shot("keyline-call-ip-tip-vpn-ava-sam-RENDER", vpn = true, relayed = false)

  @Test fun call_no_vpn_relayed_shows_relayed_badge_no_tip() =
    shot("keyline-call-ip-tip-no-vpn-relayed-ava-sam-RENDER", vpn = false, relayed = true)

  @Test fun call_no_vpn_relayed_sheet_open() =
    shot("keyline-call-ip-tip-no-vpn-relayed-sheet-ava-sam-RENDER", vpn = false, relayed = true, showSheet = true)
}
