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
        rule.onNodeWithTag("kl-sheet-tab-my_qr").assert(hasAnyDescendant(hasText(PROFILE_TAB_LABEL)))
        rule.onNodeWithTag("kl-sheet-tab-settings").performClick()
        rule.onNodeWithTag("kl-sheet-settings").assertExists()
        rule.onNodeWithText("SETTINGS-CONTENT").assertExists()
    }

    @Test fun profile_tab_is_first() {
        assertEquals(ProfileSheetTab.MY_QR, ProfileSheetTab.entries.first())
        assertEquals("Profile", PROFILE_TAB_LABEL)
    }

    @Test fun reopening_after_restore_shows_profile_not_settings() {
        val restore = StateRestorationTester(rule)
        var open by mutableStateOf(true)
        restore.setContent { sheet(open) }
        rule.onNodeWithTag("kl-sheet-tab-settings").performClick()
        rule.onNodeWithTag("kl-sheet-settings").assertExists()
        restore.emulateSavedInstanceStateRestore()
        open = false; rule.waitForIdle()
        open = true; rule.waitForIdle()
        rule.onNodeWithTag("kl-sheet-settings").assertDoesNotExist()
        rule.onNodeWithTag("kl-profile-avatar").assertExists()
    }

    @Test fun wiring_top_bar_opens_profile_tab_and_tab_is_not_saveable() {
        val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val tabs = File(mp, "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
        assertTrue(tabs.contains("var tab by remember(initialTab) { mutableStateOf(initialTab) }"))
        assertFalse(tabs.contains("var tab by rememberSaveable { mutableStateOf(initialTab) }"))
        val ui = File(mp, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(ui.contains("KeylineHomeScreen(me, tab, { tab = it }, query, { query = it }, onProfile = { openProfile(ProfileSheetTab.MY_QR) }"))
    }
}
