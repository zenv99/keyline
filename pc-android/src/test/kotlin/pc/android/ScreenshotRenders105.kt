package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.ui.*
import java.io.File

/**
 * Keyline 1.0.5 SIMULATED renders for the Tor-only / Legal review (only when PC_SCREENSHOT_DIR is set).
 * The badge sheet and onboarding are the real composables. The two alerts are a STAND-IN layout (material3 card) for the
 * upstream AlertManager.showAlertDialog (title, text, Cancel | OK); the text is the exact app string, the styling is not.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRenders105 {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable private fun SimAlert(title: String, text: String?, dismiss: String, confirm: String) =
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            Card(shape = RoundedCornerShape(25.dp)) {
                Column(Modifier.padding(24.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (text != null) { Spacer(Modifier.height(12.dp)); Text(text, style = MaterialTheme.typography.bodyMedium) }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        if (dismiss.isNotEmpty()) TextButton(onClick = {}) { Text(dismiss) } else Spacer(Modifier.width(1.dp))
                        TextButton(onClick = {}) { Text(confirm) }
                    }
                }
            }
        }

    @Test fun r1_badge_sheet_reasons() = shot("1.0.5-01-call-badge-sheet-reasons") {
        Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
            val inp = WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.HOST, true, false, 6000).copy(onionFellBack = true)
            val r = pc.security.BadgeEngine.evaluate(inp)
            PcCallSecurityOverlay(inp, "Mike", null, {}, {})
            Spacer(Modifier.height(32.dp)); BadgeExplanation(r, "Mike", null, null)
        }
    }

    @Test fun r2_tor_only_fail_alert() = shot("1.0.5-02-tor-only-fail-alert-SIMULATED") {
        SimAlert("Couldn't connect over Tor",
            "To keep your IP address hidden, voice calls never switch to a relay. Send a voice message instead. It's sent over Tor while Tor is on.",
            "Close", "Send voice message")
    }

    @Test fun r3_onboarding_line() = shot("1.0.5-03-onboarding") {
        pc.android.home.KeylineTheme { pc.android.home.KeylineWelcomeScreen({}, onRestore = {}, versionLabel = "KeyLine 1.0.5") }
    }

    @Test fun r4_video_notice() = shot("1.0.5-04-video-call-notice-SIMULATED") {
        SimAlert("Video calls use a relay that can see your IP address.", null, "Cancel", "OK")
    }

    // ---- 1.0.5 "Faster call (shows your IP)" ----
    /** SIMULATED: the call screen's pill (upstream DisabledBackgroundCallsButton shape) in the call-control colors, on an audio-call backdrop. */
    @Test fun r5_faster_call_button() = shot("1.0.5-05-faster-call-button-SIMULATED") {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF1C2833)), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            Row(Modifier.padding(bottom = 140.dp).background(androidx.compose.ui.graphics.Color.White.copy(0.2f), RoundedCornerShape(50))
                .padding(start = 14.dp, top = 4.dp, end = 14.dp, bottom = 4.dp)) {
                Text("Faster call (shows your IP)", color = androidx.compose.ui.graphics.Color(0xFFFFFFD8))
            }
        }
    }

    @Test fun r6_faster_call_confirm() = shot("1.0.5-06-faster-call-confirm-SIMULATED") {
        SimAlert("Faster call (shows your IP)",
            "This can make the call faster and clearer, but the person you're calling can see your IP address. It's fastest when they tap Faster call too. A trusted VPN hides your IP from the other person, but your VPN provider can see it, and a VPN may not stop WebRTC from leaking your real IP.",
            "Cancel", "OK")
    }

    @Test fun r7_faster_call_still_relay() = shot("1.0.5-07-faster-call-still-relay-SIMULATED") {
        SimAlert("Couldn't connect directly, so this call stays on a relay. The other person may need to tap Faster call too.", null, "", "OK")
    }

    @Test fun r8_badge_after_faster_call() = shot("1.0.5-08-call-badge-after-faster-call") {
        Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
            val inp = WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.HOST, WebRtcCallMapping.Candidate.RELAY, true, false, 6000).copy(ipSharedWithPeer = true)
            PcCallSecurityOverlay(inp, "Mike", null, {}, {})
            Spacer(Modifier.height(32.dp)); BadgeExplanation(pc.security.BadgeEngine.evaluate(inp), "Mike", null, null)
        }
    }

    @Test fun r9_badge_custom_relay_servers() {
        pc.security.BadgeEngine.Copy.customRelayServers = true
        try {
            shot("1.0.5-09-call-badge-custom-relay-servers") {
                Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
                    val inp = WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, false, 6000)
                    PcCallSecurityOverlay(inp, "Mike", null, {}, {})
                    Spacer(Modifier.height(32.dp)); BadgeExplanation(pc.security.BadgeEngine.evaluate(inp), "Mike", null, null)
                }
            }
        } finally { pc.security.BadgeEngine.Copy.customRelayServers = false }
    }
}
