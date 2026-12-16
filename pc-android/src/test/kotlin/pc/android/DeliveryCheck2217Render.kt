package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import java.io.File

/** KeyLine 2.2.17: Delivery check screen. Texts always checked; PNGs written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class DeliveryCheckRenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun rows(bad: Boolean) = listOf(
        DeliveryRow("Instant", true, tag = "kl-dc-instant"),
        DeliveryRow("Service running", true, tag = "kl-dc-service"),
        DeliveryRow("Unrestricted", true, tag = "kl-dc-battery"),
        DeliveryRow("Notifications allowed", true, tag = "kl-dc-allowed"),
        DeliveryRow("Channels on", true, tag = "kl-dc-channels"),
        DeliveryRow("Relay connected", !bad, if (bad) "0 on, 3 waiting" else "3 on", "kl-dc-relay"),
        DeliveryRow("Last message", null, if (bad) "6 h ago" else "2 min ago", "kl-dc-last-msg"),
        DeliveryRow("Last alert", !bad, if (bad) "no channel" else "2 min ago", "kl-dc-last-alert"),
        DeliveryRow("Last idle wake", !bad, if (bad) "none" else "9 min ago", "kl-dc-wake"))
    private fun show(bad: Boolean) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            DeliveryCheckScreen(rows(bad), {}, {}, {}, {})
        } } }
    }
    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "delivery-check-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun d1_all_green() {
        show(false)
        rule.onNodeWithText(DELIVERY_CHECK_TITLE).assertExists()
        rule.onNodeWithTag("kl-delivery-share").assertExists(); rule.onNodeWithTag("kl-delivery-test").assertExists()
        capture("1-ok")
    }
    @Test fun d2_relay_down() { show(true); rule.onNodeWithText("0 on, 3 waiting").assertExists(); capture("2-relay-down") }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class DeliveryCheckRender320 : DeliveryCheckRenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class DeliveryCheckRender360 : DeliveryCheckRenderBase("w360")
