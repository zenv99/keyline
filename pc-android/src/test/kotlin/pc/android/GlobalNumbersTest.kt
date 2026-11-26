package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.home.GlobalNumberPicker
import pc.android.ui.NumberPickerScreen
import pc.pstn.CityCode
import pc.pstn.CountryCoverage
import pc.pstn.MockNumberDirectoryProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GlobalNumbersTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun text(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun search_india_by_dial_code_shows_restricted_and_quote() {
        rule.setContent { KeylineTheme { GlobalNumberPicker(onBack = {}, onBrowseArea = { _, _ -> }) } }
        rule.onNodeWithText("NOT PRIVATE — PSTN calls are not end-to-end encrypted", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-country-search-input").performTextInput("+91")
        rule.onNodeWithTag("kl-country-IN").assertExists()
        assertEquals("Restricted — Local Entity Required", text("kl-country-badge-IN"))
        assertEquals("Restricted · Local entity required", text("kl-country-status-IN"))
        assertTrue(rule.onAllNodesWithText("Admin:", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("kl-country-IN").performClick()
        rule.onNodeWithTag("kl-country-header-IN").assertExists()
        listOf("22" to "Mumbai", "11" to "Delhi", "80" to "Bengaluru", "40" to "Hyderabad", "44" to "Chennai", "33" to "Kolkata").forEach { (code, city) ->
            rule.onNodeWithTag("kl-global-numbers").performScrollToNode(hasTestTag("kl-city-IN-$code"))
            rule.onNodeWithText(city, useUnmergedTree = true).assertExists()
        }
        assertTrue(rule.onAllNodesWithText("Retail", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithText("Customer:", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun search_by_name_and_iso_shows_customer_status_not_admin_prices() {
        rule.setContent { KeylineTheme { GlobalNumberPicker(onBack = {}, onBrowseArea = { _, _ -> }) } }
        rule.onNodeWithTag("kl-country-count", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-country-search-input").performTextInput("United Kingdom")
        assertEquals("Available to order", text("kl-country-status-GB"))
        assertTrue(rule.onAllNodesWithText("Admin:", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("kl-country-search-input").performTextClearance(); rule.onNodeWithTag("kl-country-search-input").performTextInput("JP")
        rule.onNodeWithTag("kl-country-JP").assertExists()
        rule.onNodeWithTag("kl-country-search-input").performTextClearance(); rule.onNodeWithTag("kl-country-search-input").performTextInput("Atlantis")
        rule.onNodeWithTag("kl-country-empty", useUnmergedTree = true).assertExists()
    }

    @Test fun us_area_code_opens_example_inventory() {
        var browse by androidx.compose.runtime.mutableStateOf<Pair<CountryCoverage, CityCode>?>(null)
        rule.setContent { KeylineTheme {
            val dest = browse
            if (dest == null) GlobalNumberPicker(initialCountry = "CA", onBack = {}, onBrowseArea = { c, city -> browse = c to city })
            else NumberPickerScreen(MockNumberDirectoryProvider(), onBack = { browse = null }, country = dest.first.iso, initialAreaCode = dest.second.code)
        } }
        rule.onNodeWithTag("kl-city-CA-416").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("of 100 available", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Toronto, ON", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithText("Get a Canada number").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PoorConnectionPromptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun prompt_switch_and_dismiss() {
        var switched = 0; var dismissed = 0
        rule.setContent { KeylineTheme { pc.android.ui.PoorConnectionPrompt(pc.voice.CallQualityMonitor.Reason.PACKET_LOSS, onSwitch = { switched++ }, onDismiss = { dismissed++ }) } }
        rule.onNodeWithText(pc.android.ui.POOR_CONNECTION_TITLE, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Audio is dropping.", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("pc-poor-switch").performClick(); assertEquals(1, switched)
        rule.onNodeWithTag("pc-poor-dismiss").performClick(); assertEquals(1, dismissed)
    }

    @Test fun call_screen_shows_prompt_only_when_poor() {
        var poor by androidx.compose.runtime.mutableStateOf<pc.voice.CallQualityMonitor.Reason?>(null)
        rule.setContent { pc.android.ui.PcTheme(dark = true, dynamic = false) { pc.android.ui.CallPreviewScreen("Maya", false, false, null, {}, {}, initialScenario = 1,
            showPreviewControls = false, poorConnection = poor) } }
        assertTrue(rule.onAllNodesWithTag("pc-poor-connection").fetchSemanticsNodes().isEmpty())
        poor = pc.voice.CallQualityMonitor.Reason.RECONNECTS
        rule.onNodeWithTag("pc-poor-connection").assertExists()
        rule.onNodeWithText("The call keeps reconnecting.", substring = true, useUnmergedTree = true).assertExists()
    }
}
