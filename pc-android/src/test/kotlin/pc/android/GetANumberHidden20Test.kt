package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import java.io.File

/** Keyline 2.0 (Legal 27 Nov 2026): all four Get a number entry points are hidden; the code stays. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GetANumberHidden20Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun flag_stays_off() {
        assertFalse(KeylineFeatures.GET_A_NUMBER)
        assertFalse(KeylineFeatures.getANumber())
    }

    @Test fun home_has_no_numbers_tab_and_no_get_a_number_menu_item() {
        rule.setContent { KeylineSamples.Home(fabOpen = true) }
        rule.onNodeWithTag("kl-tab-numbers").assertDoesNotExist()
        listOf("kl-tab-calls", "kl-tab-chats", "kl-tab-contacts").forEach { rule.onNodeWithTag(it).assertExists() }
        rule.onNodeWithTag("kl-new-menu").assertExists()
        rule.onNodeWithTag("kl-new-chat").assertExists()
        rule.onNodeWithTag("kl-new-number").assertDoesNotExist()
        rule.onAllNodesWithText("Get a number").assertCountEquals(0)
        rule.onAllNodesWithText("Numbers").assertCountEquals(0)
    }

    @Test fun saved_numbers_tab_restored_shows_chats_not_numbers() {
        rule.setContent { KeylineSamples.Home(initialTab = HomeTab.NUMBERS) }
        rule.onNodeWithTag("kl-numbers-get").assertDoesNotExist()
        rule.onNodeWithTag("kl-fab-add-number").assertDoesNotExist()
    }

    @Test fun need_number_sheet_has_no_get_a_number_button() {
        rule.setContent { KeylineTheme { NeedKeylineNumberSheet(onGetNumber = { fail("hidden") }, onDismiss = {}) } }
        rule.onNodeWithTag("kl-need-number-sheet").assertExists()
        rule.onNodeWithTag("kl-need-number-get").assertDoesNotExist()
        rule.onNodeWithTag("kl-need-number-cancel").assertExists()
    }

    @Test fun get_a_number_screen_leaves_at_once() {
        var back = 0
        rule.setContent { KeylineTheme { GetANumberScreen(onBack = { back++ }, onReturnedFromPartner = {}) } }
        rule.waitForIdle()
        assertEquals(1, back)
        rule.onNodeWithTag("kl-get-number").assertDoesNotExist()
        rule.onAllNodesWithText("Maya", substring = true).assertCountEquals(0)
    }

    @Test fun app_wiring_is_gated() {
        val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val ui = File(mp, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(ui.contains("val openNumberPicker: () -> Unit = { if (pc.android.KeylineFeatures.GET_A_NUMBER) {"))
        assertTrue(ui.contains("numbers = { if (pc.android.KeylineFeatures.GET_A_NUMBER) NumbersTab("))
    }
}
