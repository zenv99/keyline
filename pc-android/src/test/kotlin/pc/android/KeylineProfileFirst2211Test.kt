package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import java.io.File

/** KeyLine 2.2.11: the top-right profile picture opens Profile first; Settings is a tab from there. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineProfileFirst2211Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val link = "https://keyline.tech/i#one-time-sample"

    @Composable private fun sheet(open: Boolean) {
        if (open) KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(link = link), onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
            settings = { Text("SETTINGS-CONTENT") }, onEditProfile = {}) { } }
    }

    @Test fun opens_on_profile_and_settings_is_reachable() {
        rule.setContent { sheet(true) }
        rule.onNodeWithTag("kl-profile-avatar").assertExists()
        rule.onNodeWithTag("kl-edit-profile").assertExists()
        rule.onNodeWithTag("kl-sheet-settings").assertDoesNotExist()
        rule.onNodeWithTag("kl-sheet-tab-my_qr").assertTextEquals(PROFILE_TAB_LABEL)
        rule.onNodeWithTag("kl-sheet-tab-settings").performClick()
        rule.onNodeWithTag("kl-sheet-settings").assertExists()
        rule.onNodeWithText("SETTINGS-CONTENT").assertExists()
    }

    @Test fun profile_tab_is_first() {
        assertEquals(ProfileSheetTab.MY_QR, ProfileSheetTab.entries.first())
        assertEquals("Profile", PROFILE_TAB_LABEL)
    }

    /**
     * Android recreates the app while the sheet is open on Settings. 2.2.10 kept the tab with rememberSaveable, so the
     * restored sheet came back on Settings although it was opened for Profile. This must open on Profile.
     * (Fails on the 2.2.10 line `var tab by rememberSaveable { mutableStateOf(initialTab) }`.)
     */
    @Test fun restored_sheet_opens_on_profile_not_a_saved_settings_tab() {
        val restore = StateRestorationTester(rule)
        restore.setContent { sheet(true) }
        rule.onNodeWithTag("kl-sheet-tab-settings").performClick()
        rule.onNodeWithTag("kl-sheet-settings").assertExists() // the user was on Settings when Android recreated the app
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-sheet-settings").assertDoesNotExist()
        rule.onNodeWithTag("kl-profile-avatar").assertExists()
    }

    @Test fun wiring_top_bar_opens_profile_tab_and_tab_is_not_saveable() {
        val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val tabs = File(mp, "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
        assertTrue(tabs.contains("val ownTab = remember(initialTab) { mutableStateOf(initialTab) }")) // 2.2.12: caller-held tabState, still not saveable
        assertFalse(tabs.contains("var tab by rememberSaveable { mutableStateOf(initialTab) }"))
        val ui = File(mp, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(ui.contains("KeylineHomeScreen(me, tab, { tab = it }, query, { query = it }, onProfile = { openProfile(ProfileSheetTab.MY_QR) }"))
    }
}
