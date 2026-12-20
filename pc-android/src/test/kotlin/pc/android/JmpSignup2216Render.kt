package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

/** RENDER-only screenshots of the 2.2.16 in-app sign-up (jmp-onb-*). Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class JmpOnboardRenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))
    private val noop = LinkOpener { }
    private fun show(st: JmpSignupState, status: JmpClient.Status = JmpClient.Status.SIGNED_OUT, who: String? = null) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            val ui = JmpOnboardUi(st, {}, {})
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                JmpOnboardCard(JmpStepUi(status, who, { _, _ -> }, {}, {}, {}, ui), ui)
            }
        } } }
    }
    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "jmp-onb-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun o1_get_number() { show(JmpSignupState()); rule.onNodeWithTag("kl-jmp-onb").performScrollTo(); capture("1-get-number") }
    @Test fun o2_notes() { show(JmpSignupState()); rule.onNodeWithTag("kl-jmp-onb-have").performScrollTo(); capture("2-notes") }
    @Test fun o3_working() { show(JmpSignupState(JmpSignupState.Phase.WORKING)); rule.onNodeWithTag("kl-jmp-onb-bring").performScrollTo(); capture("3-working") }
    @Test fun o4_error() { show(JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.NEEDS_WEB)); rule.onNodeWithTag("kl-jmp-onb-bring").performScrollTo(); capture("4-error-needs-web") }
    @Test fun o5_have_jabber() { show(JmpSignupState()); rule.onNodeWithTag("kl-jmp-onb-have").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-signin").performScrollTo(); capture("5-have-jabber") }
    @Test fun o6_signed_in() { show(JmpSignupState(JmpSignupState.Phase.DONE), JmpClient.Status.ONLINE, "k7q2m9x4p1ra@jabber.fr")
        rule.onNodeWithTag("kl-jmp-onb-bring").performScrollTo(); capture("6-signed-in-bring") }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class JmpOnboardRender320 : JmpOnboardRenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class JmpOnboardRender360 : JmpOnboardRenderBase("w360")
