package pc.android

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import pc.android.home.EsimDelivery
import pc.android.home.EsimInstallGuide
import pc.android.home.KeylineTheme
import pc.android.home.NumberOrderStore
import pc.android.home.NumbersTab
import pc.pstn.MockNumberDirectoryProvider
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EsimInstallGuideTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    // Keyline 2.0: Get a number is hidden in the app (KeylineFeatures.GET_A_NUMBER off); these tests still cover the hidden code.
    @org.junit.Before fun showHiddenGetANumber() { pc.android.KeylineFeatures.getANumberForTests = true }
    @org.junit.After fun hideGetANumberAgain() { pc.android.KeylineFeatures.getANumberForTests = false }
    private fun store() = NumberOrderStore(File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "orders-" + System.nanoTime() + ".txt"))

    @Test fun defaults_and_help_urls() {
        assertEquals(EsimDelivery.QR_CODE, EsimInstallGuide.defaultMethod("maya"))
        assertEquals(EsimDelivery.INSTALL_BUTTON, EsimInstallGuide.defaultMethod("airalo"))
        assertEquals(EsimDelivery.INSTALL_BUTTON, EsimInstallGuide.defaultMethod("saily"))
        assertFalse(EsimInstallGuide.sellsPhoneNumber("maya"))
        assertFalse(EsimInstallGuide.sellsPhoneNumber("airalo"))
        assertTrue(EsimInstallGuide.sellsPhoneNumber("saily"))
        assertEquals("https://help.maya.net/hc/en-us", EsimInstallGuide.helpUrl("maya"))
        assertEquals("https://www.airalo.com/help/", EsimInstallGuide.helpUrl("airalo"))
        assertEquals("https://support.saily.com/hc/en-us", EsimInstallGuide.helpUrl("saily"))
        assertEquals("Settings > Network & internet > eSIM support", EsimInstallGuide.GRAPHENE_PATH)
        assertEquals("https://grapheneos.org/usage#esim-support", EsimInstallGuide.GRAPHENE_SOURCE)
        assertTrue(EsimInstallGuide.QR_STEP.contains("another device"))
        assertFalse(EsimInstallGuide.QR_STEP.contains("On this phone, open the eSIM settings. Choose Use a QR code"))
    }

    @Test fun grapheneos_esim_support_is_step_1() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "maya", orderStore = st) } }
        rule.onNodeWithTag("kl-esim-step1", useUnmergedTree = true).assertTextContains("On GrapheneOS, turn on eSIM support first", substring = true)
        rule.onNodeWithTag("kl-esim-step1", useUnmergedTree = true).assertTextContains("Settings > Network & internet > eSIM support", substring = true)
        rule.onNodeWithTag("kl-esim-open-network").assertExists()
        rule.onNodeWithTag("kl-esim-graphene-source").assertExists()
        // Not a troubleshooting-only tip.
        rule.onNodeWithTag("kl-esim-if-not", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-esim-if-not").performScrollTo()
        rule.onAllNodesWithText("On GrapheneOS, turn on eSIM support first", substring = true, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test fun maya_qr_says_scan_from_another_device_and_does_not_add_a_number() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "maya", orderStore = st) } }
        rule.onNodeWithTag("kl-esim-guide").assertExists()
        rule.onNodeWithText("How did Maya Mobile give you your eSIM?", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("another device", substring = true)
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("You can't scan a code shown on this same screen", substring = true)
        rule.onNodeWithTag("kl-esim-open-settings").assertExists()
        rule.onNodeWithTag("kl-esim-continue").performScrollTo().performClick()
        // Maya is data-only: no Add your new number.
        rule.onNodeWithTag("kl-add-number").assertDoesNotExist()
        rule.onNodeWithTag("kl-numbers-tab").assertExists()
    }

    @Test fun did_you_buy_yes_on_saily_reaches_add_number() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "did_you_buy", initialAddPartnerId = "saily", orderStore = st) } }
        rule.onNodeWithTag("kl-did-you-buy").assertExists()
        rule.onNodeWithTag("kl-did-you-buy-question", useUnmergedTree = true).assertTextContains("Did you buy from Saily?", substring = true)
        rule.onNodeWithTag("kl-did-you-buy-yes").performClick()
        rule.onNodeWithTag("kl-esim-guide").assertExists()
        rule.onNodeWithTag("kl-esim-continue").performScrollTo().assertTextEquals("Continue")
        rule.onNodeWithTag("kl-esim-continue").performClick()
        rule.onNodeWithTag("kl-add-number").assertExists()
        rule.onNodeWithTag("kl-add-powered", useUnmergedTree = true).assertTextEquals("Powered by Saily")
    }

    @Test fun did_you_buy_not_yet_returns_home() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "did_you_buy", initialAddPartnerId = "airalo", orderStore = st) } }
        rule.onNodeWithTag("kl-did-you-buy-no").performClick()
        rule.onNodeWithTag("kl-numbers-tab").assertExists()
        rule.onNodeWithTag("kl-esim-guide").assertDoesNotExist()
        rule.onNodeWithTag("kl-add-number").assertDoesNotExist()
    }

    @Test fun airalo_defaults_to_install_button() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "airalo", orderStore = st) } }
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("install or set up eSIM button", substring = true)
        rule.onAllNodesWithTag("kl-esim-open-settings").assertCountEquals(0)
    }

    @Test fun activation_code_shows_paste_instructions() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "saily", orderStore = st) } }
        rule.onNodeWithTag("kl-esim-method-code").performScrollTo().performClick()
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("Use a code instead and paste your code", substring = true)
        rule.onNodeWithTag("kl-esim-open-settings").assertExists()
    }

    @Test fun open_esim_settings_uses_euicc_intent() {
        EsimInstallGuide.openEsimSettings(rule.activity)
        val started = Shadows.shadowOf(rule.activity).nextStartedActivity
        assertNotNull(started)
        assertTrue(
            started.action == EsimInstallGuide.ACTION_MANAGE_EMBEDDED
                || started.action == Settings.ACTION_WIRELESS_SETTINGS
        )
    }

    @Test fun need_help_installing_reopens_guide_from_list() {
        val st = store()
        val book = st.load()
        book.recordPartner("+1 212 555 0100", "saily", "Saily", 0, "Work")
        st.save(book)
        val id = st.load().held.single().id
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), orderStore = st) } }
        rule.onNodeWithTag("kl-esim-help-$id").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-esim-help-$id").performClick()
        rule.onNodeWithTag("kl-esim-guide").assertExists()
        rule.onNodeWithText("How did Saily give you your eSIM?", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-esim-continue").performScrollTo().performClick()
        rule.onNodeWithTag("kl-numbers-tab").assertExists()
        rule.onNodeWithTag("kl-add-number").assertDoesNotExist()
    }
}
