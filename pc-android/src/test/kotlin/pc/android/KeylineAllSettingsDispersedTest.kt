package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import java.io.File

/**
 * Settings → Chats → "All settings" is removed and its options are spread over the matching settings pages.
 * Every option that was only reachable through All settings stays reachable, and opens the same screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineAllSettingsDispersedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun open(page: SettingsPage) {
        rule.onNodeWithTag(page.tag).performScrollTo().performClick()
        rule.onNodeWithTag("kl-set-page-header").assertExists()
    }
    private fun back() = rule.onNodeWithTag("kl-set-page-back").performClick()

    @Test fun all_settings_row_is_gone_and_moved_options_open_their_screens() {
        val hits = mutableListOf<String>()
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(
                    KeylineSamples.settings,
                    SettingsActions(
                        onPermanentLink = {}, onSendFeedback = {},
                        onCallSettings = { hits += "calls" }, onMigrateFrom = { hits += "migrate" },
                        onDeveloperTools = { hits += "developer" }, onShutdown = { hits += "shutdown" },
                        onDisappearingMessages = { hits += "disappearing" },
                    ),
                    paged = true,
                )
            }
        }
        rule.onNodeWithTag("kl-set-all").assertDoesNotExist()
        rule.onNodeWithText("All settings").assertDoesNotExist()

        open(SettingsPage.CHATS)
        rule.onNodeWithTag("kl-set-all").assertDoesNotExist()
        rule.onNodeWithTag("kl-set-disappearing").performScrollTo().performClick()
        back()

        open(SettingsPage.NOTIFICATIONS)
        rule.onNodeWithTag("kl-set-previews").assertExists()
        rule.onNodeWithTag("kl-set-notifications").assertExists()
        rule.onNodeWithTag("kl-set-calls").performScrollTo().performClick()
        back()

        open(SettingsPage.BACKUP)
        rule.onNodeWithTag("kl-set-backup").assertExists()
        rule.onNodeWithTag("kl-set-transfer").assertExists()
        rule.onNodeWithTag("kl-set-restore").assertExists()
        rule.onNodeWithTag("kl-set-chat-data").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-set-migrate-from").performScrollTo().performClick()
        back()

        open(SettingsPage.HELP)
        rule.onNodeWithTag("kl-set-about").assertExists()
        rule.onNodeWithTag("kl-set-legal").assertExists()
        rule.onNodeWithTag("kl-set-developer").performScrollTo().performClick()
        rule.onNodeWithTag("kl-set-shutdown").performScrollTo().performClick()
        // Send feedback stays the last row
        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        assert(tree.indexOf("kl-set-shutdown") < tree.indexOf("kl-set-feedback")) { "Send feedback stays last" }

        assertEquals(listOf("disappearing", "calls", "migrate", "developer", "shutdown"), hits)
    }

    @Test fun moved_options_keep_the_same_screens_and_guards_as_all_settings() {
        val host = File("../src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        val all = File("../src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/SettingsView.kt").readText()
        assertFalse("KeyLine no longer opens the All settings screen", host.contains("onAllSettings"))
        assertFalse(host.contains("SettingsView(chatModel"))
        // Calls: same CallSettingsView
        assert(host.contains("onCallSettings = { settingsModal { CallSettingsView(it, showSettingsModal) } }"))
        assert(all.contains("showSettingsModal { CallSettingsView(it, showModal) }"))
        // Move to a new phone: same unlock check and same MigrateFromDeviceView
        val migrate = "doWithAuth(generalGetString(MR.strings.auth_open_migration_to_another_device), generalGetString(MR.strings.auth_log_in_using_credential)) { ModalManager.fullscreen.showCustomModal { close -> MigrateFromDeviceView(close) } }"
        assert(all.contains(migrate.replaceFirst("doWithAuth", "withAuth"))) { "All settings migration guard" }
        assert(host.contains("onMigrateFrom = { $migrate }")) { "moved migration keeps the unlock check" }
        // Developer tools: same DeveloperView, chat console still asks to unlock
        assert(host.contains("onDeveloperTools = { settingsModal { DeveloperView(::doWithAuth) } }"))
        val dev = File("../src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/usersettings/DeveloperView.kt").readText()
        assert(dev.contains("withAuth(generalGetString(MR.strings.auth_open_chat_console)"))
        // Shutdown: same confirm dialog
        assert(host.contains("onShutdown = { keylineShutdownAppAlert() }"))
        val shut = File("../src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/usersettings/SettingsView.android.kt").readText()
        assert(shut.contains("internal fun keylineShutdownAppAlert() = shutdownAppAlert()"))
        assert(shut.contains("SettingsActionItem(painterResource(MR.images.ic_power_settings_new), stringResource(MR.strings.settings_shutdown), ::shutdownAppAlert)"))
    }
}
