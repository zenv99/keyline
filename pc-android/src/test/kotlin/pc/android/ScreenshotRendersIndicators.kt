package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.ui.*
import pc.security.PrivacyStatus
import pc.security.PrivacyStatus as PS
import java.io.File

/**
 * SIMULATED Keyline 1.0.5 privacy-status renders. Demo names are fictional.
 * Only writes files when PC_SCREENSHOT_DIR or KEYLINE_SCREENSHOT_DIR is set; APK builds leave both unset.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRendersIndicators {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = (System.getenv("PC_SCREENSHOT_DIR") ?: System.getenv("KEYLINE_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, fontScale: Float = 1f, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                KeylineTheme { Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) { content() } }
            }
        }
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun quiet() = PS.evaluate(PS.Inputs(vpn = PS.Vpn.ON, tor = PS.Tor.ON_MESSAGES_AND_CALLS, battery = PS.Battery.UNRESTRICTED, notificationsAllowed = true, appLock = true, screenSecurityOn = true, preview = PS.Preview.HIDDEN))
    private fun alert() = PS.evaluate(PS.Inputs(vpn = PS.Vpn.OFF, tor = PS.Tor.CONFIGURED_NOT_CONNECTED, battery = PS.Battery.RESTRICTED, notificationsAllowed = false, appLock = true, screenSecurityOn = false, preview = PS.Preview.MESSAGE_TEXT, securityCodeChanged = true, verified = PS.Verified.CODE_CHANGED, contactName = "Alex Rivera"))
    private fun direct() = PS.evaluate(PS.Inputs(vpn = PS.Vpn.OFF, tor = PS.Tor.ON_MESSAGES_AND_CALLS, call = PS.CallPath.DIRECT_IP_VISIBLE, verified = PS.Verified.NOT_YET, contactName = "Sam Chen", battery = PS.Battery.UNRESTRICTED, appLock = true, screenSecurityOn = true))

    @Composable private fun FakeListBar(snapshot: PS.Snapshot, largeFont: Boolean = false) {
        Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(37.dp).clip(CircleShape).background(KeylineColors.Outline), contentAlignment = Alignment.Center) {
                    Text("AR", color = KeylineColors.Muted, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                Text("Your chats", color = KeylineColors.Text, fontSize = 17.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                PrivacyStatusChip(snapshot, onOpen = {}, largeFont = largeFont)
            }
            Text("SIMULATED · not a real phone", color = KeylineColors.Muted, fontSize = 9.sp, modifier = Modifier.padding(12.dp))
        }
    }

    @Composable private fun FakeCall(snapshot: PS.Snapshot, name: String, time: String) {
        Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(64.dp))
            Box(Modifier.size(96.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                Text(name.split(" ").map { it.first() }.joinToString(""), color = KeylineColors.Muted, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(16.dp))
            Text(name, color = KeylineColors.Text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(time, color = KeylineColors.Muted, fontSize = 14.sp)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = snapshot.callChip ?: ""
                if (label.isNotEmpty()) {
                    val r = if (snapshot.rollup == PS.Rollup.ALERT) {
                        pc.security.BadgeEngine.evaluate(pc.security.CallSecurityInputs(pc.security.Transport.DIRECT, false, null, true, false, true, millisSinceStart = 5000))
                    } else {
                        when (snapshot.callChip) {
                            PS.Copy.CALL_DIRECT -> pc.security.BadgeEngine.evaluate(pc.security.CallSecurityInputs(pc.security.Transport.DIRECT, true, null, true, false, false, millisSinceStart = 5000))
                            PS.Copy.CALL_RELAYED -> pc.security.BadgeEngine.evaluate(pc.security.CallSecurityInputs(pc.security.Transport.RELAY, true, null, true, false, false, millisSinceStart = 5000))
                            else -> pc.security.BadgeEngine.evaluate(pc.security.CallSecurityInputs(pc.security.Transport.ONION_DIRECT, true, true, false, false, false, millisSinceStart = 5000))
                        }
                    }
                    SecurityBadge(r, name)
                }
                Spacer(Modifier.width(8.dp))
                PrivacyVpnChip(snapshot, onOpen = {})
            }
            Spacer(Modifier.height(8.dp))
            PrivacyCallUnverifiedLabel(snapshot)
            Text("SIMULATED · not a real phone", color = KeylineColors.Muted, fontSize = 9.sp, modifier = Modifier.padding(top = 32.dp))
        }
    }

    @Test fun i01_chat_list_quiet() = shot("1.0.5-i01-chat-list-quiet-SIMULATED") { FakeListBar(quiet()) }
    @Test fun i02_chat_list_alert() = shot("1.0.5-i02-chat-list-alert-SIMULATED") { FakeListBar(alert()) }
    @Test fun i03_privacy_sheet() = shot("1.0.5-i03-privacy-sheet-SIMULATED") { PrivacyStatusSheet(alert(), onRow = {}, onFix = {}) }
    @Test fun i04_vpn_explainer() = shot("1.0.5-i04-vpn-explainer-SIMULATED") {
        val row = PS.evaluate(PS.Inputs(vpn = PS.Vpn.OFF)).now.single { it.id == PS.RowId.VPN }
        PrivacyExplainer(row, onFix = {})
    }
    @Test fun i05_call_tor_unverified() = shot("1.0.5-i05-call-tor-unverified-SIMULATED") {
        FakeCall(PS.evaluate(PS.Inputs(vpn = PS.Vpn.ON, tor = PS.Tor.ON_MESSAGES_AND_CALLS, call = PS.CallPath.SECURE_TOR, verified = PS.Verified.NOT_YET, contactName = "Alex Rivera")), "Alex Rivera", "03:12")
    }
    @Test fun i06_call_direct_vpn_off() = shot("1.0.5-i06-call-direct-vpn-off-SIMULATED") { FakeCall(direct(), "Sam Chen", "01:04") }
    @Test fun i07_chat_list_font_200() = shot("1.0.5-i07-your-chats-font-200-SIMULATED", fontScale = 2f) { FakeListBar(alert(), largeFont = true) }
    @Test fun i08_code_changed_sheet() = shot("1.0.5-i08-security-code-changed-SIMULATED") { PrivacyStatusSheet(alert(), onRow = {}, onFix = {}) }
}
