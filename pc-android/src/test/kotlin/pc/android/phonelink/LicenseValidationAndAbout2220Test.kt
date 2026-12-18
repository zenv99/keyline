package pc.android.phonelink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.PlusLicenseStore
import pc.android.home.AboutKeylineScreen
import pc.android.home.AboutLicenseStatus
import pc.android.home.AboutLicenseUi
import pc.android.KeylineFeatures
import pc.android.home.KeylineTheme
import pc.android.SoftWrapper
import pc.license.PremiumLicense
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class LicenseValidationAndAbout2220Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_797_552_000L // Dec 18, 2026
    private val plusSeed = ByteArray(32) { (it + 11).toByte() }
    private val plusPub = PremiumLicense.publicKeyOf(plusSeed)
    private val retiredSeed = ByteArray(32) { (it + 77).toByte() }
    private val retiredPub = PremiumLicense.publicKeyOf(retiredSeed)
    private val plSeed = ByteArray(32) { (it + 33).toByte() }
    private val plPub = PremiumLicense.publicKeyOf(plSeed)

    @Test
    fun offline_license_validation_and_cross_paste_messages() {
        val plusFounder = PremiumLicense.mint(plusSeed, PremiumLicense.Tier.FOUNDER, 0L, "test-founder")
        val retiredFounder = PremiumLicense.mint(retiredSeed, PremiumLicense.Tier.FOUNDER, 0L, "old-founder")
        val plYearly = PhoneLinkLicense.mint(plSeed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L)

        val rPlus = PremiumLicense.verify(plusFounder, now, plusPub, listOf(retiredPub))
        assertTrue(rPlus is PremiumLicense.Result.Valid)

        val rPl = PhoneLinkLicense.verify(plYearly, now, plPub)
        assertTrue(rPl is PhoneLinkLicense.Result.Valid)
        assertEquals(PhoneLinkLicense.Plan.ONE_YEAR, (rPl as PhoneLinkLicense.Result.Valid).license.plan)

        val rRet = PremiumLicense.verify(retiredFounder, now, plusPub, listOf(retiredPub))
        assertTrue(rRet is PremiumLicense.Result.Invalid)
        assertEquals(PremiumLicense.REASON_RETIRED_KEY, (rRet as PremiumLicense.Result.Invalid).reason)
        assertTrue(PlusLicenseStore.message(rRet, now).contains("Nov 25"))

        val rCross1 = PhoneLinkLicense.verify(plusFounder, now, plPub)
        assertTrue(rCross1 is PhoneLinkLicense.Result.Invalid)
        assertEquals(PhoneLinkLicense.REASON_PLUS_KEY, (rCross1 as PhoneLinkLicense.Result.Invalid).reason)
        assertEquals(PhoneLinkCopy.CODE_IS_PLUS, PhoneLinkCopy.codeError(rCross1))

        val rCross2 = PremiumLicense.verify(plYearly, now, plusPub, listOf(retiredPub))
        assertTrue(rCross2 is PremiumLicense.Result.Invalid)
        assertEquals(PremiumLicense.REASON_PHONELINK_CODE, (rCross2 as PremiumLicense.Result.Invalid).reason)
        assertTrue(PlusLicenseStore.message(rCross2, now).contains("My Number"))

        val tmp = createTempDir("kl-lic-test")
        try {
            val plusStore = PlusLicenseStore(File(tmp, "pc-plus"), SoftWrapper(), { now }, plusPub)
            val plStore = PhoneLinkStore(File(tmp, "phonelink"), SoftWrapper(), { now }, plPub)
            assertTrue(plusStore.unlock(plusFounder) is PremiumLicense.Result.Valid)
            assertNull(plStore.current())
            assertTrue(plStore.unlock(plYearly) is PhoneLinkLicense.Result.Valid)
            assertEquals("Founder (Lifetime)", plusStore.status())
            assertTrue(plStore.current() is PhoneLinkLicense.Result.Valid)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun about_license_status_formatting_and_ui_even_when_plus_disabled() {
        assertFalse(KeylineFeatures.PLUS_ENABLED)
        assertEquals("KeyLine Plus · Founder (Lifetime)", AboutLicenseStatus.formatPlus("Founder (Lifetime)"))
        assertEquals("KeyLine Plus · Not unlocked", AboutLicenseStatus.formatPlus(null))
        assertEquals("My Number · Active until 2027-12-21", AboutLicenseStatus.formatPhoneLink("2027-12-21"))
        assertEquals("My Number · Expired 2026-01-01", AboutLicenseStatus.formatPhoneLink(null, "2026-01-01"))
        assertEquals("My Number · Not unlocked", AboutLicenseStatus.formatPhoneLink(null))

        val plusFounder = PremiumLicense.mint(plusSeed, PremiumLicense.Tier.FOUNDER, 0L, "test-founder")
        val tmp = createTempDir("kl-about-test")
        try {
            val plusStore = PlusLicenseStore(File(tmp, "pc-plus"), SoftWrapper(), { now }, plusPub)
            rule.setContent {
                KeylineTheme {
                    AboutKeylineScreen(
                        version = "KeyLine 2.2.20 test",
                        onBack = {},
                        license = AboutLicenseUi(
                            plusStatus = plusStore.status(),
                            phoneLinkStatus = AboutLicenseStatus.formatPhoneLink("2027-12-21"),
                            onEnterPlusKey = { raw ->
                                val r = plusStore.unlock(raw)
                                (r is PremiumLicense.Result.Valid) to PlusLicenseStore.message(r, now)
                            },
                        ),
                    )
                }
            }
            rule.onNodeWithTag("kl-about-plus-status").assertTextEquals("KeyLine Plus · Not unlocked")
            rule.onNodeWithTag("kl-about-phonelink-status").assertTextEquals("My Number · Active until 2027-12-21")
            rule.onNodeWithTag("kl-about-plus-toggle").performClick()
            rule.onNodeWithTag("kl-about-plus-input").performTextInput(plusFounder)
            rule.onNodeWithTag("kl-about-plus-unlock").performClick()
            rule.onNodeWithTag("kl-about-plus-status").assertTextEquals("KeyLine Plus · Founder (Lifetime)")
            rule.onAllNodesWithText(plusFounder, substring = true).assertCountEquals(0)

            (System.getProperty("kl.shots.dir") ?: System.getenv("KL_SHOTS_DIR"))?.let { dir ->
                rule.waitForIdle()
                val outDir = File(dir).apply { mkdirs() }
                val decor = rule.activity.window.decorView.findViewById<View>(android.R.id.content)
                val bmp = Bitmap.createBitmap(decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                decor.draw(Canvas(bmp))
                FileOutputStream(File(outDir, "about-license-status.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally {
            tmp.deleteRecursively()
        }
    }
}
