package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import java.io.File

/** Fictional demo identity for 1.3.7 screenshots (no real names, handles, IDs or QR codes). */
object Demo137 {
    // A made-up one-time invitation in Keyline form (random-looking, not a real link).
    const val ONE_TIME_LINK = "https://keyline.tech/c#i/demo-only-7Qx2Lm9ZpR4tW8vK1nB6yH3jF5sD0aGc"
    val me = MeUi("Maya Demo", "ID +0 1111 2222 3333 4444", "+0 1111 2222 3333 4444", ONE_TIME_LINK)
    val settings = SettingsUi("Maya Demo", "ID +0 1111 2222 3333 4444", null, NotifChoice.INSTANT, "Recommended: 2 relay operators", "KeyLine 1.3.7")
}

/** Keyline 1.3.7 renders (same Robolectric NATIVE method as the 1.3.6 screens). Written only when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRenders137 {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun set(content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
    }
    private fun back() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }

    // s01 (Settings -> Edit username): retired by the owner 27 Nov 2026 (usernames removed in 1.1.0).
    @Test fun s01_settings_no_username_row() { set { KeylineTheme { KeylineSettingsTab(Demo137.settings, SettingsActions()) } }
        rule.onNodeWithText("Edit username").assertDoesNotExist(); rule.onNodeWithText("Public profile").assertDoesNotExist() }

    // 2.2.4: A+ Social moved to the More tab (Social). Settings no longer has that row.
    // Assertions always run (not only when PC_SCREENSHOT_DIR is set) so the unit suite catches a regression.
    @Test fun s02_settings_aplus_row() {
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            KeylineTheme { KeylineSettingsTab(Demo137.settings, SettingsActions()) }
        } } }
        rule.onNodeWithTag("kl-set-aplus-social", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-set-team-apps", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-set-profile").assertExists()
        // 2.2.6: no standalone version / hide-my-IP card under the profile; relay toggle is in Privacy & security,
        // and Check for updates is in About at the bottom.
        rule.onNodeWithTag("kl-hide-ip-header", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag(HideIpCopy.RELAY_ROW_TAG).assertExists()
        rule.onNodeWithTag(UpdateCopy.ROW_TAG).assertExists()
        if (out != null) capture("1.3.7-02-settings")
    }

    @Test fun s03_backup() { set { KeylineTheme { KeylineBackupScreen("", "", {}, {}, onSave = {}, onBack = {}) } }; capture("1.3.7-03-backup") }

    @Test fun s04_invite_qr_onetime() { set { KeylineTheme { ProfileQrSheet(Demo137.me, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {}) {} } }
        runCatching { rule.onNodeWithTag("kl-onetime-hint", useUnmergedTree = true).performScrollTo() }; capture("1.3.7-04-invite-qr-one-time") }

    @Test fun s05_already_used() { set { KeylineTheme { UsedInviteDialog(onDismiss = {}) } }
        rule.onNodeWithText("This invite was already used").assertExists(); capture("1.3.7-05-invite-already-used") }

    /** Home with the same back wiring as the app (HomeHost tab handler + ModalManager-style modal handler on top). */
    @Composable private fun HomeWithBack(initialTab: HomeTab, profileOpen: Boolean) = KeylineTheme {
        var tab by remember { mutableStateOf(initialTab) }; var profile by remember { mutableStateOf(profileOpen) }; var q by remember { mutableStateOf("") }
        androidx.activity.compose.BackHandler(enabled = homeBackTarget(tab) != null) { tab = homeBackTarget(tab) ?: HomeTab.CHATS }
        KeylineHomeScreen(Demo137.me, tab, { tab = it }, q, { q = it }, onProfile = { profile = true }, onNewAction = {}, unreadChats = 0, missedCalls = 0,
            chats = { query -> ChatRowsList(DemoRows.chats, query, {}, onSearchAction = {}) },
            calls = { query -> CallsTab(KeylineSamples.calls, DemoRows.contacts, query) { _, _ -> } },
            numbers = { NumbersTab() }, contacts = { query -> ContactsTab(DemoRows.contacts, query) }, settings = {})
        if (profile) {
            androidx.activity.compose.BackHandler { profile = false }
            ProfileQrSheet(Demo137.me, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = { profile = false }) {}
        }
    }

    @Test fun s06_back_from_profile() { set { HomeWithBack(HomeTab.CHATS, profileOpen = true) }
        capture("1.3.7-06a-back-from-profile-before"); back(); rule.onNodeWithTag("kl-profile-sheet").assertDoesNotExist(); capture("1.3.7-06b-back-from-profile-after-chats") }

    @Test fun s07_back_from_tab() { set { HomeWithBack(HomeTab.CALLS, profileOpen = false) }
        capture("1.3.7-07a-back-from-calls-tab-before"); back(); capture("1.3.7-07b-back-from-calls-tab-after-chats") }
}

/** Fictional rows for the back-navigation shots. */
object DemoRows {
    val chats get() = KeylineSamples.chats
    val contacts get() = KeylineSamples.contacts
}
