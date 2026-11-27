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
import pc.android.ui.NumberPickerScreen
import pc.android.ui.PcTheme
import pc.pstn.MockNumberDirectoryProvider
import java.io.File

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class NumberPickerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    // Keyline 2.0: Get a number is hidden in the app (KeylineFeatures.GET_A_NUMBER off); these tests still cover the hidden code.
    @org.junit.Before fun showHiddenGetANumber() { pc.android.KeylineFeatures.getANumberForTests = true }
    @org.junit.After fun hideGetANumberAgain() { pc.android.KeylineFeatures.getANumberForTests = false }
    private fun waitText(t: String) = rule.waitUntil(5_000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun settings_opens_number_picker_without_preview_labels() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = IdentityRepository(File(ctx.noBackupFilesDir, "id" + System.nanoTime()), SoftWrapper()); repo.create()
        rule.setContent { PcTheme { PrivateNumberApp(repo, null, MockNumberDirectoryProvider()) } }
        rule.onNodeWithTag("pc-open-settings").performClick()
        rule.onNodeWithText("Get a number").assertExists()
        rule.onNodeWithTag("pc-open-numbers").performScrollTo().performClick()
        rule.onNodeWithTag("kl-get-number").assertExists()
        rule.onNodeWithTag("kl-partner-maya").assertExists()
        assertTrue(rule.onAllNodesWithText("\$2.99", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Coming soon", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Preview", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun area_code_list_shows_price_and_order_load_more() {
        val picked = mutableListOf<String>()
        rule.setContent { PcTheme { NumberPickerScreen(MockNumberDirectoryProvider(), {}, country = "US", onPick = { picked += it.e164 }) } }
        rule.onNodeWithTag("pc-numbers-banner").assertExists()
        rule.onNodeWithTag("pc-areacode-input").performTextInput("212")
        waitText("25 of 100 available")
        rule.onNodeWithTag("pc-numbers-example", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("pc-numbers-price", useUnmergedTree = true).assertExists()
        val statuses = rule.onAllNodesWithTag("pc-number-status", useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(statuses.isNotEmpty())
        val statusTexts = statuses.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { t -> t.text } }
        assertTrue(statusTexts.toString(), statusTexts.all { it == "$2.99/mo" })
        assertTrue(rule.onAllNodesWithText("Coming soon", substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Admin:", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("NOT PRIVATE", useUnmergedTree = true).fetchSemanticsNodes().size >= 2) // banner + rows
        // No carrier brand names anywhere on the number screens (no carrier deals; the provider is internal).
        listOf("Telnyx", "Twilio", "Vonage", "Plivo", "Bandwidth", "DIDWW", "route-").forEach { c ->
            assertTrue(c, rule.onAllNodesWithText(c, substring = true, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) }
        rule.onAllNodesWithTag("pc-number-row").onFirst().performClick()
        assertEquals(1, picked.size); assertTrue(picked[0].startsWith("+1212555"))
        rule.onNodeWithTag("pc-numbers-list").performScrollToNode(hasTestTag("pc-numbers-more"))
        rule.onNodeWithText("Load more · 25 of 100 shown").assertExists()
        rule.onNodeWithTag("pc-numbers-more").performClick()
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("pc-numbers-list").performScrollToNode(hasTestTag("pc-numbers-more")) }.isSuccess &&
            rule.onAllNodesWithText("Load more · 50 of 100 shown").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun invalid_area_code_shows_hint_and_no_numbers() {
        rule.setContent { PcTheme { NumberPickerScreen(MockNumberDirectoryProvider(), {}) } }
        rule.onNodeWithTag("pc-areacode-input").performTextInput("911")
        rule.onNodeWithText("Not a US area code").assertExists()
        assertTrue(rule.onAllNodesWithTag("pc-number-row").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("pc-areacode-input").performTextClearance(); rule.onNodeWithTag("pc-areacode-input").performTextInput("808")
        waitText("of 100 available"); rule.onAllNodesWithText("Honolulu, HI", substring = true, useUnmergedTree = true).onFirst().assertExists()
    }
}
