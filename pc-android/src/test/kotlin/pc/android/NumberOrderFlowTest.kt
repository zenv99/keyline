package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Ignore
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
    // Keyline 2.0: Get a number is hidden in the app (KeylineFeatures.GET_A_NUMBER off); these tests still cover the hidden code.
    @org.junit.Before fun showHiddenGetANumber() { pc.android.KeylineFeatures.getANumberForTests = true }
    @org.junit.After fun hideGetANumberAgain() { pc.android.KeylineFeatures.getANumberForTests = false }
    private fun store() = NumberOrderStore(File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "orders-" + System.nanoTime() + ".txt"))
    private fun text(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Ignore("Withdrawn KeyLine-sold number plans are not in the customer UI; see docs/internal/legacy-plans.md")
    @Test fun pick_us_number_order_is_saved_pending_never_active() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "picker", sellsTelecom = true, initialCountry = "US", orderStore = st) } }
        rule.onNodeWithTag("kl-global-numbers").performScrollToNode(hasTestTag("kl-city-US-212"))
        rule.onNodeWithTag("kl-city-US-212").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("pc-number-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithTag("pc-number-row").onFirst().performClick()
        rule.onNodeWithTag("kl-number-order").assertExists()
        assertEquals("$2.99/mo", text("kl-order-price"))
        rule.onNodeWithTag("kl-order-example", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-order-e911", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-tier-standard").assertIsSelected()
        rule.onNodeWithTag("kl-tier-perks-standard", useUnmergedTree = true).assertTextContains("100 minutes + 50 texts a month", substring = true)
        rule.onNodeWithTag("kl-pay-crypto").assertIsSelected()
        rule.onNodeWithTag("kl-pay-recommended", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-pay-card").assertExists()
        rule.onNodeWithTag("kl-checkout-summary").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-checkout-perks", useUnmergedTree = true).assertTextContains("Standard: 100 minutes + 50 texts a month", substring = true)
        rule.onNodeWithTag("kl-order-place").performScrollTo().performClick()
        assertEquals("Order received · Activation pending", text("kl-order-status"))
        rule.onNodeWithText("can't make or take calls", substring = true, useUnmergedTree = true).assertExists()
        val saved = st.load().orders
        assertEquals(1, saved.size); assertEquals("212", saved[0].areaCode); assertEquals("standard", saved[0].tierId); assertEquals(299, saved[0].monthlyCents); assertEquals("crypto", saved[0].payMethod); assertEquals(NumberOrderStatus.ACTIVATION_PENDING, saved[0].status); assertFalse(saved[0].canCall)
        rule.onNodeWithTag("kl-order-done").performScrollTo().performClick()
        rule.onNodeWithTag("kl-order-row-${saved[0].id}").assertExists()
        rule.onNodeWithTag("kl-numbers-add").assertExists()
        rule.onNodeWithTag("kl-number-menu-${saved[0].id}").performScrollTo().performClick()
        rule.onNodeWithTag("kl-number-burn-${saved[0].id}").performClick()
        rule.onNodeWithTag("kl-burn-dialog").assertExists()
        rule.onNodeWithText("permanent", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-burn-confirm").performClick()
        rule.onNodeWithTag("kl-burned-dialog").assertExists()
        rule.onNodeWithTag("kl-burned-get-new").assertExists()
        assertTrue(st.load().open.isEmpty())
        assertEquals(pc.pstn.NumberOrderStatus.BURNED, st.load().orders.single().status)
    }

    @Ignore("Withdrawn KeyLine-sold number plans are not in the customer UI; see docs/internal/legacy-plans.md")
    @Test fun non_nanp_country_orders_by_city_and_india_not_sold() {
        val st = store()
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "picker", sellsTelecom = true, initialCountry = "GB", orderStore = st) } }
        rule.onNodeWithTag("kl-global-numbers").performScrollToNode(hasTestTag("kl-city-GB-20"))
        rule.onNodeWithTag("kl-city-GB-20").performClick()
        assertEquals("$2.99/mo", text("kl-order-price")) // headline = lowest (Standard) price
        assertTrue(rule.onAllNodesWithTag("kl-order-e911", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) // E911 line is US/Canada only
        // Optional higher tier: customer picks Plus.
        assertEquals("$5.99/mo", text("kl-tier-price-plus")); assertEquals("$9.99/mo", text("kl-tier-price-premium"))
        rule.onNodeWithTag("kl-tier-plus").performScrollTo().performClick()
        rule.onNodeWithTag("kl-tier-plus").assertIsSelected()
        assertEquals("$2.99/mo", text("kl-order-price")) // headline stays the lowest price
        rule.onNodeWithTag("kl-tier-perks-plus", useUnmergedTree = true).assertTextContains("300 minutes + 100 texts a month", substring = true)
        rule.onNodeWithTag("kl-checkout-perks", useUnmergedTree = true).assertTextContains("Plus: 300 minutes + 100 texts a month", substring = true)
        rule.onNodeWithTag("kl-pay-crypto").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("kl-order-place").performScrollTo().performClick()
        val o = st.load().orders.single()
        assertEquals("GB", o.countryIso); assertEquals("plus", o.tierId); assertEquals(599, o.monthlyCents)
        assertEquals("crypto", o.payMethod)
        rule.onNodeWithText("Plus $5.99/mo", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Plus: 300 minutes + 100 texts a month", substring = true, useUnmergedTree = true).assertExists()
    }

    @Ignore("Withdrawn KeyLine-sold number plans are not in the customer UI; see docs/internal/legacy-plans.md")
    @Test fun browse_pins_us_canada_popular_then_az_with_index() {
        rule.setContent { KeylineTheme { NumbersTab(MockNumberDirectoryProvider(), initialPage = "picker", sellsTelecom = true, orderStore = store()) } }
        rule.onNodeWithTag("kl-numbers-from", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-country-price-US", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-country-pin-US").assertExists()
        rule.onNodeWithTag("kl-country-pin-CA").assertExists()
        val us = rule.onNodeWithTag("kl-country-pin-US").fetchSemanticsNode().boundsInRoot.top
        val ca = rule.onNodeWithTag("kl-country-pin-CA").fetchSemanticsNode().boundsInRoot.top
        assertTrue("US above Canada", us < ca)
        assertTrue(rule.onAllNodesWithText("Coming soon", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("kl-az-index").assertExists()
        rule.onNodeWithContentDescription("Jump to countries starting with S").assertExists()
        rule.onNodeWithTag("kl-az-S").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("kl-letter-header-S").assertIsDisplayed()
        // 'Q' has no country: jumps to 'R'.
        rule.onNodeWithTag("kl-az-Q").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("kl-letter-header-R").assertIsDisplayed()
        // Search still works and hides the index.
        rule.onNodeWithTag("kl-global-numbers").performScrollToNode(hasTestTag("kl-country-search-input"))
        rule.onNodeWithTag("kl-country-search-input").performTextInput("+63")
        rule.onNodeWithTag("kl-country-PH").assertExists()
        assertTrue(rule.onAllNodesWithTag("kl-az-index").fetchSemanticsNodes().isEmpty())
    }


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
        rule.onNodeWithTag("kl-partner-disclosure-maya").assertDoesNotExist()
        rule.onNodeWithTag("kl-partner-disclosure-airalo").assertDoesNotExist()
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
        rule.onNodeWithText("KeyLine did not sell or provide the number", substring = true, useUnmergedTree = true).assertExists()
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
