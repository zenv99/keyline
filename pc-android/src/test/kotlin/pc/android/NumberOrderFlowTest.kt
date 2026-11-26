package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.home.NumberOrderStore
import pc.android.home.NumbersTab
import pc.pstn.MockNumberDirectoryProvider
import pc.android.net.AffiliateLinks
import pc.pstn.NumberOrderStatus
import java.io.File

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class NumberOrderFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun store() = NumberOrderStore(File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "orders-" + System.nanoTime() + ".txt"))
    private fun text(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }





    @Test fun two_numbers_and_add_entry_and_burn_confirm_keep() {
        val st = store()
        val us = pc.pstn.GlobalCoverage.byIso("US")!!
        st.save(pc.pstn.NumberOrderBook(listOf(
            pc.pstn.NumberOrder("KN-AAAA1111", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0, tierId = "standard"),
            pc.pstn.NumberOrder("KN-BBBB2222", "GB", "United Kingdom", "+44", "20", "London", null, 599, 0, tierId = "plus"),
        )))
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), orderStore = st) } }
        rule.onNodeWithTag("kl-order-row-KN-AAAA1111").assertExists()
        rule.onNodeWithTag("kl-order-row-KN-BBBB2222").assertExists()
        rule.onNodeWithText("Add number", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-numbers-add").assertExists()
        // Keep number in the confirm dialog leaves both in place.
        rule.onNodeWithTag("kl-number-menu-KN-AAAA1111").performScrollTo().performClick()
        rule.onNodeWithTag("kl-number-burn-KN-AAAA1111").performClick()
        rule.onNodeWithTag("kl-burn-dialog").assertExists()
        rule.onNodeWithTag("kl-burn-keep").performClick()
        assertEquals(2, st.load().held.size)
        // Confirm burn, then Get a new number opens the picker.
        rule.onNodeWithTag("kl-number-menu-KN-BBBB2222").performScrollTo().performClick()
        rule.onNodeWithTag("kl-number-burn-KN-BBBB2222").performClick()
        rule.onNodeWithTag("kl-burn-confirm").performClick()
        assertEquals(1, st.load().held.size)
        rule.onNodeWithTag("kl-burned-get-new").performClick()
        rule.onNodeWithTag("kl-get-number").assertExists()
        rule.onNodeWithTag("kl-partner-maya").assertExists()
    }

    @Test fun affiliate_get_a_number_shows_partners_disclosure_no_keyline_prices() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "partners", orderStore = st) } }
        rule.onNodeWithTag("kl-get-number").assertExists()
        rule.onNodeWithText("Get a number").assertExists()
        rule.onNodeWithTag("kl-partner-maya").assertExists()
        rule.onNodeWithTag("kl-partner-airalo").assertExists()
        rule.onNodeWithTag("kl-partner-saily").assertExists()
        rule.onNodeWithTag("kl-partner-company-maya", useUnmergedTree = true).assertTextContains("Mobile Maya Inc", substring = true)
        rule.onNodeWithTag("kl-partner-company-airalo", useUnmergedTree = true).assertTextContains("AirGSM Pte. Ltd.", substring = true)
        rule.onNodeWithTag("kl-partner-company-saily", useUnmergedTree = true).assertTextContains("Nord Security", substring = true)
        rule.onNodeWithTag("kl-partner-powered-maya", useUnmergedTree = true).assertTextContains("Powered by Maya Mobile", substring = true)
        rule.onNodeWithTag("kl-partner-price-maya", useUnmergedTree = true).assertTextEquals("Price shown on partner site")
        rule.onNodeWithTag("kl-partner-disclosure-maya", useUnmergedTree = true).assertTextEquals(AffiliateLinks.DISCLOSURE)
        rule.onNodeWithTag("kl-partner-disclosure-airalo", useUnmergedTree = true).assertTextEquals(AffiliateLinks.DISCLOSURE)
        rule.onNodeWithTag("kl-partner-disclosure-saily", useUnmergedTree = true).assertTextEquals(AffiliateLinks.DISCLOSURE)
        rule.onNodeWithText("Data-only travel eSIMs in 165+ countries", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("US phone numbers and travel eSIMs", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("optional US number for calls and SMS", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Saily requires an ID and selfie check", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-partner-kyc-saily", useUnmergedTree = true).assertTextEquals("Needs ID + selfie (done by Saily)")
        rule.onAllNodesWithTag("kl-partner-kyc-maya").assertCountEquals(0)

        listOf("\$2.99", "\$5.99", "\$9.99", "\$0.007", "Stripe", "Telnyx", "SignalWire", "Plivo", "Twilio", "SimpleX", "Bitcoin", "Monero").forEach { banned ->
            assertTrue(banned, rule.onAllNodesWithText(banned, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun returning_from_partner_adds_labeled_number_to_the_list() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "add_saved", initialAddPartnerId = "maya", orderStore = st) } }
        rule.onNodeWithTag("kl-add-number").assertExists()
        rule.onNodeWithTag("kl-add-powered", useUnmergedTree = true).assertTextEquals("Powered by Maya Mobile")
        rule.onNodeWithText("Keyline did not sell or provide the number", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-add-number-disclosure", useUnmergedTree = true).assertTextEquals(AffiliateLinks.DISCLOSURE)
        rule.onNodeWithTag("kl-add-number-input").performTextInput("+1 212 555 0100")
        rule.onNodeWithTag("kl-add-number-label").performTextInput("Work")
        rule.onNodeWithTag("kl-add-number-save").performClick()
        rule.onNodeWithTag("kl-order-row-number-" + st.load().held.single().id, useUnmergedTree = true).assertTextContains("Work · +1 212 555 0100", substring = true)
        rule.onNodeWithText("Powered by Maya Mobile", substring = true, useUnmergedTree = true).assertExists()
        val saved = st.load().held.single()
        assertEquals("maya", saved.partnerId)
        assertEquals("Maya Mobile", saved.partnerName)
        assertEquals("+1 212 555 0100", saved.exampleNumber)
        assertEquals("Work", saved.label)
        assertEquals(0, saved.monthlyCents)
        listOf("\$2.99", "\$0.007").forEach { banned ->
            assertTrue(banned, rule.onAllNodesWithText(banned, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
    }
}
