package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.ProfileQrSheet
import pc.android.home.ProfileSheetTab
import pc.android.home.SettingsActions
import pc.android.ui.PcTheme
import java.io.File

/** KeyLine 2.2.12: Settings in its new order (render), and the sheet tab that survives a screen opened over it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2212SettingsRender {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val ava = KeylineSamples.settings.copy(displayName = "Ava", handle = "ID +0 1111 2222 3333 4444", version = "KeyLine 2.2.12")

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settings() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme { KeylineSettingsTab(ava, SettingsActions(onPermanentLink = {}, onSendFeedback = {})) }
                }
            }
        }
    }

    @Test fun a_top() { Assume.assumeTrue(out != null); settings(); capture("2.2.12-settings-1-top") }
    @Test fun b_middle() { Assume.assumeTrue(out != null); settings(); rule.onNodeWithTag("kl-set-chat-data").performScrollTo(); capture("2.2.12-settings-2-middle") }
    @Test fun c_bottom() { Assume.assumeTrue(out != null); settings(); rule.onNodeWithTag("kl-set-feedback").performScrollTo(); capture("2.2.12-settings-3-bottom") }

    /** The sheet's tab comes from the caller's state, so composing the sheet again (after a screen above it closes) keeps Settings. */
    @Test fun sheet_keeps_settings_tab_from_caller_state() {
        val tab = mutableStateOf(ProfileSheetTab.SETTINGS)
        rule.setContent {
            KeylineTheme {
                ProfileQrSheet(KeylineSamples.me, initialTab = ProfileSheetTab.MY_QR, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                    tabState = tab, settings = { KeylineSettingsTab(ava, SettingsActions()) }, scanner = {})
            }
        }
        rule.onNodeWithTag("kl-settings-tab").assertExists()
        assertEquals(ProfileSheetTab.SETTINGS, tab.value)
    }
}
