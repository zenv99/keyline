package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/** Profile still shows versionName under the username. Settings shows the profile card first, then Version, then Check for updates; no version under the name. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class VersionUnderUsernameTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = SettingsUi(
        "Ava", "ID +0 0000 0000 0000 0000", null, NotifChoice.INSTANT, "Relays", "KeyLine 2.2.6",
        versionName = "2.2.6",
    )
    private val me = MeUi("Ava", "ID +0 0000 0000 0000 0000", "+0 0000 0000 0000 0000", null, versionName = "2.2.6")

    @Test fun settings_shows_version_at_bottom_not_under_username() {
        rule.setContent { KeylineTheme { KeylineSettingsTab(settings, SettingsActions()) } }
        rule.waitForIdle()
        rule.onNodeWithText("Ava").assertIsDisplayed()
        rule.onNodeWithText("ID +0 0000 0000 0000 0000").assertIsDisplayed()
        rule.onNodeWithTag("kl-set-version", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Version").assertIsDisplayed()
        rule.onNodeWithText("KeyLine 2.2.6").assertIsDisplayed()
        // The old under-name line was just "2.2.6" on kl-set-version; that tag is now the Version row.
        rule.onNodeWithTag("kl-set-version-sub", useUnmergedTree = true).assertTextEquals("KeyLine 2.2.6")
    }

    @Test fun profile_shows_version_under_username() {
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me, initialTab = ProfileSheetTab.MY_QR, onCopy = { _, _ -> }, onShare = {},
                    onCreateLink = {}, onClose = {}, scanner = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Ava").assertIsDisplayed()
        rule.onNodeWithTag("kl-profile-version", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("2.2.6")
    }

    @Test fun app_passes_branding_version_name() {
        val mp = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
        val ui = File(mp, "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(
            "Settings must pass the app versionName under the username",
            ui.contains("versionName = chat.simplex.common.PcBranding.VERSION_NAME"),
        )
        assertTrue(
            "Profile must pass the app versionName under the username",
            ui.contains("avatar(user?.image), versionName = chat.simplex.common.PcBranding.VERSION_NAME)"),
        )
    }

    @Test fun render_settings_version_at_top() {
        val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me, initialTab = ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {},
                    onCreateLink = {}, onClose = {}, onEditProfile = {},
                    settings = { KeylineSettingsTab(settings, SettingsActions()) }, scanner = {})
            }
        }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "version-at-top-settings-RENDER.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun render_profile_version_under_username() {
        val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(me, initialTab = ProfileSheetTab.MY_QR, onCopy = { _, _ -> }, onShare = {},
                    onCreateLink = {}, onClose = {}, onEditProfile = {}, scanner = {})
            }
        }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "version-under-username-profile-RENDER.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
