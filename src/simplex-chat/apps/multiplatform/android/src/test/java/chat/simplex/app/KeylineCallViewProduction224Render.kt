package chat.simplex.app

import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import chat.simplex.common.views.call.keylineVideoTop
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
import chat.simplex.common.views.call.KeylineCallFlash
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Production CallView (KeylineCallOverlayWhatsAppStyle via ActiveCallOverlayLayout). RENDER / UNTESTED on device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineCallViewProduction224Render {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-224-renders").apply { mkdirs() }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun ava(): Contact = Contact.sampleData.copy(
    localDisplayName = "Ava",
    profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "")
  )

  private fun call(state: CallState, video: Boolean): Call = Call(
    remoteHostId = null,
    userProfile = Profile.sampleData,
    contact = ava(),
    callUUID = "",
    callState = state,
    initialCallType = if (video) CallMediaType.Video else CallMediaType.Audio,
    localMediaSources = CallMediaSources(mic = true, camera = video),
    peerMediaSources = CallMediaSources(mic = true, camera = false),
    localCapabilities = CallCapabilities(encryption = true),
    hasSharedKey = true,
    androidCallState = {}
  )

  private fun shot(name: String, vpn: Boolean?, state: CallState, video: Boolean) {
    KeylineCallFlash.previewVpnOn = vpn
    try {
      val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
      act.setContent {
        SimpleXTheme(darkTheme = true) {
         Box(Modifier.fillMaxSize().background(Color.Black)) {
          // stand-in for the video: starts below the top strip, as in ActiveCallView
          if (video) Box(Modifier.fillMaxSize().padding(top = keylineVideoTop(true)).background(Color(0xFF3C6B57)))
          ActiveCallOverlayLayout(
            call = call(state, video),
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
      }
      repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(120)) }
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
      v.draw(android.graphics.Canvas(bmp))
      File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
      crop(bmp, name)
    } finally {
      KeylineCallFlash.previewVpnOn = null
    }
  }

  private fun crop(bmp: Bitmap, name: String) {
    val w = bmp.width
    val h = bmp.height
    if (w < 8 || h < 8) return
    // 2.2.12: the top strip, 3x zoom
    val topH = (h * 0.12f).toInt().coerceAtLeast(1)
    val top = Bitmap.createBitmap(bmp, 0, 0, w, topH)
    File(out, "$name-top-zoom.png").outputStream().use { Bitmap.createScaledBitmap(top, w * 3 / 2, topH * 3 / 2, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
    val barTop = (h * 0.78f).toInt().coerceIn(0, h - 2)
    File(out, "$name-bar-crop.png").outputStream().use {
      Bitmap.createBitmap(bmp, 0, barTop, w, h - barTop).compress(Bitmap.CompressFormat.PNG, 100, it)
    }
    val side = (w * 0.72f).toInt().coerceAtMost(h / 2)
    val ax = ((w - side) / 2).coerceAtLeast(0)
    val ay = ((h * 0.28f).toInt()).coerceAtMost(h - side)
    File(out, "$name-avatar-crop.png").outputStream().use {
      Bitmap.createBitmap(bmp, ax, ay, side.coerceAtMost(w - ax), side.coerceAtMost(h - ay)).compress(Bitmap.CompressFormat.PNG, 100, it)
    }
    // 2x zoom of the bar
    val bar = Bitmap.createBitmap(bmp, 0, barTop, w, h - barTop)
    val zoom = Bitmap.createScaledBitmap(bar, bar.width * 2, bar.height * 2, false)
    File(out, "$name-bar-zoom.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun production_ringing() = shot("2.2.4-call-production-ringing-RENDER", vpn = false, state = CallState.InvitationSent, video = false)
  @Test fun production_active_no_vpn() = shot("2.2.4-call-production-active-novpn-RENDER", vpn = false, state = CallState.Connected, video = false)
  @Test fun production_active_vpn() = shot("2.2.4-call-production-active-vpn-RENDER", vpn = true, state = CallState.Connected, video = false)
  @Test fun production_video_vpn() = shot("2.2.12-call-video-vpn-RENDER", vpn = true, state = CallState.Connected, video = true)
  @Test fun production_video_ip_visible() = shot("2.2.12-call-video-ipvisible-RENDER", vpn = false, state = CallState.Connected, video = true)
  @Test fun production_video() = shot("2.2.4-call-production-video-RENDER", vpn = false, state = CallState.Connected, video = true)
}
