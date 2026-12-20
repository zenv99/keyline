package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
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

/** RENDER-only screenshots for 2.2.22 signup diagnostics failure screens (error code + Share log). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class JmpSignup2222DiagRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now,
        pc.license.PremiumLicense.publicKeyOf(seed),
    )
    private val noop = LinkOpener { }
    private val tel = JmpTel("+15135550199", "+1 (513) 555-0199", "Cincinnati, OH")

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "jmp-diag-w360-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun d1_gn_failure_with_code_and_share_log() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        GnJmpSignupScreen(
                            tel = tel, ready = false, preparing = false,
                            prepareError = PhoneLinkCopy.ONB_OFFLINE,
                            onRetryPrepare = {}, run = { _, _, _ -> error("unused") },
                            savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {},
                            onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop,
                            prepareErrorCode = JmpSignupCodes.CONN, onShareLog = {},
                        )
                    }
                }
            }
        }
        capture("gn-prepare-error")
    }

    @Test fun d2_onboard_save_failed_with_code_and_share_log() {
        val st = JmpSignupState(JmpSignupState.Phase.FAILED, JmpSignupReason.SAVE_FAILED, JmpSignupCodes.SAVE)
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        val ui = JmpOnboardUi(st, {}, {}, onShareLog = {})
                        androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                            JmpOnboardCard(JmpStepUi(JmpClient.Status.SIGNED_OUT, null, { _, _ -> }, {}, {}, {}, ui), ui)
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-jmp-onb-share-log").performScrollTo()
        capture("onb-save-failed")
    }
}
