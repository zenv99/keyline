package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.performClick
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only screenshots of the Phone Link + JMP screens (not a phone). Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneLinkJmpRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }       // test key only
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now,
        pc.license.PremiumLicense.publicKeyOf(seed))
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
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun r1_upgrade_plan() { show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }; capture("pl-01-upgrade-plan") }
    @Test fun r1b_checkout_itemized() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo(); capture("pl-01b-checkout-itemized")
    }
    @Test fun r1c_checkout_bottom() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo(); capture("pl-01c-checkout-bottom")
    }
    @Test fun r1d_checkout_release_no_sales_yet() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = true, opener = noop) }
        rule.onNodeWithTag("kl-pl-pay").performScrollTo(); capture("pl-01d-checkout-release-placeholder")
    }
    @Test fun r8_upgrade_promo_slot() {
        val s = pc.android.phonelink.promo.PromoSession(MapPromoPrefs(), "render-a")
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop,
            promoSource = pc.android.phonelink.promo.HouseAdSource(null), promoSession = s) }
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist(); capture("pl-08-upgrade-promo-slot")   // 2.2.33: hidden
    }
    @Test fun r9_upgrade_promo_dismissed() {
        val s = pc.android.phonelink.promo.PromoSession(MapPromoPrefs(), "render-b")
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop,
            promoSource = pc.android.phonelink.promo.HouseAdSource(null), promoSession = s) }
        rule.onNodeWithTag("kl-promo-dismiss", useUnmergedTree = true).assertDoesNotExist()   // 2.2.33: hidden
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo(); capture("pl-09-upgrade-promo-dismissed")
    }
    @Test fun r1e_checkout_yearly_chosen() {
        show { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = noop) }
        rule.onNodeWithTag("kl-pl-plan-1y-row").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-pay").performScrollTo(); capture("pl-01e-checkout-yearly-chosen")
    }
    @Test fun r2_unlocked_receipt() { show { PhoneLinkCheckoutScreen(active, { _: String -> active }, {}, release = false, opener = noop) }; capture("pl-02-unlocked-receipt") }
    @Test fun r3_jmp_setup() { show { JmpActivateScreen(null, {}, {}, {}, opener = noop) }; capture("pl-03-jmp-setup") }
    @Test fun r3b_jmp_setup_bottom() {
        show { JmpActivateScreen(null, {}, {}, {}, opener = noop) }
        rule.onNodeWithTag("kl-pl-footer-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-fine-print").performScrollTo(); capture("pl-03b-jmp-setup-bottom")
    }
    @Test fun r4_jmp_setup_active() { show { JmpActivateScreen(active, {}, {}, {}, opener = noop) }; capture("pl-04-jmp-setup-active") }
    @Test fun r5_move_textnow() { show { MoveNumberScreen({}, MoveFrom.TEXTNOW, noop) }; capture("pl-05-move-textnow") }
    @Test fun r6_move_google_voice() { show { MoveNumberScreen({}, MoveFrom.GOOGLE_VOICE, noop) }; capture("pl-06-move-google-voice") }
    @Test fun r7_move_carrier() { show { MoveNumberScreen(onBack = {}, opener = noop) }; capture("pl-07-move-carrier-default") }
    @Test fun r7b_move_other() { show { MoveNumberScreen({}, MoveFrom.OTHER, noop) }; capture("pl-07b-move-other") }

    // Unlock-code screen (Dec 16, 2026): locked, error, unlocked.
    private val testSeed = File("/var/tmp/kl-phonelink-keys/TEST-ONLY-phonelink-unlock.seed").let { f -> if (f.exists()) f.readBytes() else ByteArray(32) { (it + 1).toByte() } }   // TEST key only
    private val pub = pc.license.PremiumLicense.publicKeyOf(testSeed)   // TEST public key, passed explicitly (the app trusts the real key)
    private fun unlockScreen(state: PhoneLinkLicense.Result?, store: PhoneLinkStore) = show {
        PhoneLinkCheckoutScreen(state, { store.unlock(it) }, {}, release = false, opener = noop)
    }
    @Test fun r10_unlock_locked() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "plr" + System.nanoTime()), SoftWrapper(), { now }, pub)
        unlockScreen(null, store); rule.onNodeWithTag("kl-pl-unlock").performScrollTo(); capture("pl-10-unlock-locked")
    }
    @Test fun r11_unlock_error() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "plr" + System.nanoTime()), SoftWrapper(), { now }, pub)
        unlockScreen(null, store)
        rule.onNodeWithTag("kl-pl-code").performScrollTo().performTextInput("7K2M-9QXA-0000-1111")
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-code-error", useUnmergedTree = true).performScrollTo(); capture("pl-11-unlock-error-not-valid")
    }
    @Test fun r11b_unlock_expired() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "plr" + System.nanoTime()), SoftWrapper(), { now }, pub)
        val old = PhoneLinkLicense.mint(testSeed, PhoneLinkLicense.Plan.MONTHLY, now - 86_400L)
        unlockScreen(PhoneLinkLicense.Result.Expired(PhoneLinkLicense.License(PhoneLinkLicense.Plan.MONTHLY, now - 86_400L, ByteArray(6))), store)
        rule.onNodeWithTag("kl-pl-code").performScrollTo().performTextInput(old)
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-code-error", useUnmergedTree = true).performScrollTo(); capture("pl-11b-unlock-error-expired")
    }
    @Test fun r12_unlock_unlocked() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "plr" + System.nanoTime()), SoftWrapper(), { now }, pub)
        val code = PhoneLinkLicense.mint(testSeed, PhoneLinkLicense.Plan.MONTHLY, now + 35 * 86_400L)
        unlockScreen(null, store)
        rule.onNodeWithTag("kl-pl-code").performScrollTo().performTextInput(code)
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-receipt-text").performScrollTo(); capture("pl-12-unlock-unlocked")
    }
    @Test fun r13_phone_link_after_unlock() { show { JmpActivateScreen(active, {}, {}, {}, opener = noop) }; capture("pl-13-phone-link-unlocked") }
}
