package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.ui.PcTheme
import pc.android.ui.PlusUnlockScreen
import pc.license.PremiumLicense
import pc.license.PremiumLicense.Tier
import java.io.File

/** Test master key (NOT the real licensing key; that private key never leaves keys-local/). */
private val testSeed = ByteArray(32) { (it * 13 + 5).toByte() }
private val testPub = PremiumLicense.publicKeyOf(testSeed)
private const val NOW = 1_795_500_000L // 2026-11-24

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class PlusLicenseStoreTest {
    private val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "plus" + System.nanoTime())
    private fun store(w: SoftWrapper = SoftWrapper(), now: Long = NOW) = PlusLicenseStore(dir, w, { now }, testPub)

    @Test fun founder_key_unlocks_and_is_stored_wrapped() {
        val w = SoftWrapper(); val s = store(w); assertNull(s.status()); assertFalse(s.isPlus)
        val key = PremiumLicense.mint(testSeed, Tier.FOUNDER, 0)
        assertTrue(s.unlock("\n " + key + " \n") is PremiumLicense.Result.Valid)
        assertEquals("Founder (Lifetime)", s.status()); assertTrue(s.isPlus)
        val raw = File(dir, "plus.v1").readBytes()
        assertFalse("key must not be stored in clear", String(raw, Charsets.ISO_8859_1).contains("KL-PLUS"))
        assertEquals(1, w.wrapCalls)
        // another device's keystore key can't read it
        assertNull(store(SoftWrapper()).status())
        // still Plus after a "restart" with the same keystore key
        assertEquals("Founder (Lifetime)", PlusLicenseStore(dir, w, { NOW + 10 * 365 * 86_400L }, testPub).status())
    }

    @Test fun invalid_keys_are_rejected_and_never_saved() {
        val s = store()
        assertTrue(s.unlock("KL-PLUS-hello") is PremiumLicense.Result.Invalid)
        assertTrue(s.unlock(PremiumLicense.mint(ByteArray(32) { 1 }, Tier.FOUNDER, 0)) is PremiumLicense.Result.Invalid) // wrong master
        assertTrue(s.unlock(PremiumLicense.mint(testSeed, Tier.PLUS, NOW - 1)) is PremiumLicense.Result.Expired)
        assertFalse(File(dir, "plus.v1").exists()); assertNull(s.status())
    }

    @Test fun timed_key_shows_expiry_then_expires_and_tamper_is_ignored() {
        val w = SoftWrapper(); val k = PremiumLicense.mint(testSeed, Tier.PLUS, NOW + 365 * 86_400L)
        store(w).unlock(k); assertEquals("Plus (until 2027-11-24)", store(w).status())
        val later = store(w, NOW + 400 * 86_400L); assertFalse(later.isPlus); assertEquals("Plus (expired 2027-11-24)", later.status())
        File(dir, "plus.v1").writeBytes(w.wrap("KL-PLUS-forged".toByteArray())); assertNull(store(w).status())
        store(w).remove(); assertFalse(File(dir, "plus.v1").exists())
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PlusUnlockUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun customer_settings_hides_plus_row_when_flag_is_off() {
        assertFalse(pc.android.KeylineFeatures.PLUS_ENABLED)
        assertTrue(pc.android.KeylineFeatures.entitled(false))
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = IdentityRepository(File(ctx.noBackupFilesDir, "id" + System.nanoTime()), SoftWrapper()); repo.create()
        val plus = PlusLicenseStore(File(ctx.noBackupFilesDir, "plus" + System.nanoTime()), SoftWrapper(), { NOW }, testPub)
        rule.setContent { PcTheme { PrivateNumberApp(repo, plus) } }
        rule.onNodeWithTag("pc-open-settings").performClick()
        listOf("Unlock Plus", "KeyLine Plus", "Plus key", "Get a Plus key").forEach { banned ->
            rule.onNodeWithText(banned, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
        rule.onAllNodesWithTag("pc-open-plus").assertCountEquals(0)
        rule.onAllNodesWithTag("kl-set-plus").assertCountEquals(0)
    }

    @Test fun unlock_screen_paste_invokes_callback() {
        var last: String? = null
        rule.setContent { PcTheme { PlusUnlockScreen(null, null, false, onUnlock = { last = it }, onRemove = {}, onBack = {}) } }
        rule.onNodeWithTag("pc-plus-input").performTextInput("KL-PLUS-nope")
        rule.onNodeWithTag("pc-plus-unlock").performClick()
        assertEquals("KL-PLUS-nope", last)
    }

    @Test fun unlock_screen_shows_status_and_key_id() {
        rule.setContent { PcTheme { PlusUnlockScreen("Founder (Lifetime)", "Unlocked: Founder (Lifetime)", true, onUnlock = {}, onRemove = {}, onBack = {}, keyId = "founder-01") } }
        rule.onNodeWithTag("pc-plus-current").assertTextEquals("Founder (Lifetime)")
        rule.onNodeWithTag("pc-plus-keyid").assertTextEquals("Key ID: founder-01")
    }

    @Test fun plus_deeplink_prefills_key_and_does_not_unlock_until_confirm() {
        var unlocked = 0
        val key = "KL-PLUS-abcDEF_-123"
        rule.setContent { PcTheme { PlusUnlockScreen(null, null, false, onUnlock = { unlocked++ }, onRemove = {}, onBack = {}, initialCode = key) } }
        // Field is prefilled; unlock is not called until the user taps Unlock.
        rule.onNodeWithTag("pc-plus-input").assertTextContains(key, substring = true)
        assertEquals(0, unlocked)
        rule.onNodeWithTag("pc-plus-unlock").assertIsEnabled()
        rule.onNodeWithTag("pc-plus-unlock").performClick()
        assertEquals(1, unlocked)
    }
}
