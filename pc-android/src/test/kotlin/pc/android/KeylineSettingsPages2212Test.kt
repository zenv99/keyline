package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** 2.2.12: WhatsApp-style Settings (profile, Version, Check for updates, then one row per topic) and the Chats camera button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineSettingsPages2212Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun menu_order_then_a_topic_page_and_back() {
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onPermanentLink = {}), paged = true) } }
        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        val iProfile = tree.indexOf(KeylineSamples.settings.displayName)
        val iVersion = tree.indexOf("Version")
        val iCheck = tree.indexOf(UpdateCopy.ROW_TITLE)
        val iFirstTopic = tree.indexOf(SettingsPage.PRIVACY.title)
        assertTrue("profile, then Version, then Check for updates, then topics", iProfile in 0 until iVersion && iVersion < iCheck && iCheck < iFirstTopic)
        SettingsPage.entries.forEach { rule.onNodeWithTag(it.tag).performScrollTo().assertExists() }
        // topic rows are not on the menu itself
        rule.onNodeWithTag("kl-set-extra-tor").assertDoesNotExist()

        rule.onNodeWithTag(SettingsPage.PRIVACY.tag).performScrollTo().performClick()
        rule.onNodeWithTag("kl-set-page-header").assertExists()
        rule.onNodeWithTag("kl-set-biometric-unlock").assertExists()
        rule.onNodeWithTag("kl-set-permanent-link").assertExists()
        rule.onNodeWithTag("kl-set-version").assertDoesNotExist()

        rule.onNodeWithTag("kl-set-page-back").performClick()
        rule.onNodeWithTag("kl-set-version").assertExists()
        rule.onNodeWithTag(SettingsPage.NETWORK.tag).performScrollTo().performClick()
        rule.onNodeWithTag("kl-set-extra-tor").assertExists()
        rule.onNodeWithTag("kl-set-network").performScrollTo().assertExists()
    }

    @Test fun camera_on_chats_top_bar_opens_the_scanner() {
        var action: NewAction? = null
        rule.setContent { KeylineTheme { KeylineTopBar(KeylineSamples.me, HomeTab.CHATS, onProfile = {}, onScanQr = { action = NewAction.SCAN_QR }) } }
        rule.onNodeWithTag("kl-top-scan").assertExists().performClick()
        assertEquals(NewAction.SCAN_QR, action)
    }
}
