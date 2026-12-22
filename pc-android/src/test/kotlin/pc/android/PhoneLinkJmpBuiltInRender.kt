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
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only screenshots of the built-in JMP screens (jmp-*), at 320 dp and 360 dp. Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class JmpBuiltInRenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))
    private val noop = LinkOpener { }
    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { content() } } }
    }
    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "jmp-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val step = JmpStepUi(JmpClient.Status.SIGNED_OUT, null, { _, _ -> }, {}, {}, {})
    private val now2 = System.currentTimeMillis()
    private val texts = listOf(
        JmpText("1", "+13055550142", false, "Hi, is this the new number?", now2 - 3_600_000, JmpText.State.RECEIVED),
        JmpText("2", "+13055550142", true, "Yes, texting from KeyLine.", now2 - 3_500_000, JmpText.State.SENT),
        JmpText("3", "+13055550142", false, "Great, see you at 6.", now2 - 600_000, JmpText.State.RECEIVED),
        JmpText("4", "+13055550142", true, "On my way", now2 - 60_000, JmpText.State.SENDING),
        JmpText("5", "+14155550123", true, "Thanks!", now2 - 90_000_000, JmpText.State.SENT),
        JmpText("6", "JMP", false, "Your balance is $3.20.", now2 - 200_000_000, JmpText.State.RECEIVED))
    private fun cmd(vararg steps: String, title: String = "Get a number", node: String = JmpNodes.REGISTER): Unit = show {
        var i = 0
        JmpCommandScreen(title, node, { _, _, _ -> JmpXml.parseCommand(steps[minOf(i++, steps.size - 1)]) }, {}, noop)
    }

    @Test fun a1_setup_sign_in() { show { JmpActivateScreen(active, {}, {}, {}, opener = noop, jmp = step) }; rule.onNodeWithTag("kl-jmp-signin-toggle").performScrollTo().performClick(); rule.onNodeWithTag("kl-jmp-signin-card").performScrollTo(); capture("1-setup-sign-in") }
    @Test fun a2_setup_details() {
        show { JmpActivateScreen(active, {}, {}, {}, opener = noop, jmp = step) }
        rule.onNodeWithTag("kl-pl-footer-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-fine-print").performScrollTo(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-privacy").performScrollTo(); capture("2-setup-details")
    }
    @Test fun a3_setup_connected() { show { JmpActivateScreen(active, {}, {}, {}, opener = noop, jmp = JmpStepUi(JmpClient.Status.ONLINE, "me@example.com", { _, _ -> }, {}, {}, {})) }
        rule.onNodeWithTag("kl-pl-pending-signout").performScrollTo(); capture("3-setup-connected") }
    @Test fun a4_texts() { show { JmpTextsScreen(texts, JmpClient.Status.ONLINE, {}, {}) }; capture("4-texts") }
    @Test fun a5_thread() { show { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, {}, {}, {}) }; capture("5-thread") }
    @Test fun a6_menu() { show { JmpMenuScreen({ _, _ -> }, { listOf(JmpNodes.REGISTER to "Register", "lnp" to "#️⃣ Port in your number from another carrier", "configure calls" to "Configure Calls") }, {}, noop) }; capture("6-menu") }
    @Test fun a7_number_search() { cmd(JmpFixtures.TN_SEARCH); capture("7-number-search") }
    @Test fun a8_number_choice() { cmd(JmpFixtures.TN_LIST); capture("8-number-choice") }
    @Test fun a9_payment() { cmd(JmpFixtures.PAYMENT); rule.onNodeWithTag("kl-jmp-open-link").performScrollTo(); capture("9-payment-on-jmp") }
    @Test fun b1_port_in() { cmd(JmpFixtures.LNP, title = "Port in a number", node = JmpNodes.PORT_IN); capture("10-port-in-top") }
    @Test fun b2_port_in_bottom() { cmd(JmpFixtures.LNP, title = "Port in a number", node = JmpNodes.PORT_IN); rule.onNodeWithTag("kl-jmp-primary").performScrollTo(); capture("11-port-in-bottom") }
    @Test fun b3_move_start() { show { MoveNumberScreen(onBack = {}, opener = noop, onStartMove = {}, canStartMove = true) }; rule.onNodeWithTag("kl-pl-move-start").performScrollTo(); capture("12-move-start") }
    @Test fun b4_unlock_note() { show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-unlock-only").performScrollTo(); capture("13-unlock-software-only") }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class JmpBuiltInRender320 : JmpBuiltInRenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class JmpBuiltInRender360 : JmpBuiltInRenderBase("w360")
