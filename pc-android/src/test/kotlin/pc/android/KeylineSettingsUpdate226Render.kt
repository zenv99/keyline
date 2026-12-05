package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.HideIpCopy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.KeylineUpdate.State
import pc.android.home.SettingsActions
import pc.android.home.UpdateCheckDialogContent
import pc.android.home.UpdateCopy
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only: Settings regroup (profile first, then Version, then Check for updates; relay under Tor in Network; About last) and the Check for updates dialog states. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineSettingsUpdate226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val ava = KeylineSamples.settings.copy(displayName = "Ava", handle = "ID +0 1111 2222 3333 4444", version = "KeyLine 2.2.6")

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settings(overlay: State? = null) {
        Assume.assumeTrue(out != null)
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        Box(Modifier.fillMaxSize()) {
                            KeylineSettingsTab(ava, SettingsActions(onPermanentLink = {}))
                            // Dialog windows are not in the decorView capture; overlay the same content (as the hide-IP prompt render).
                            if (overlay != null) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                                UpdateCheckDialogContent(overlay, onDownload = {}, onDismiss = {})
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun a_settings_top() { settings(); capture("2210-settings-top") }

    @Test fun b_network_relay_below_tor() {
        settings(); rule.onNodeWithTag(HideIpCopy.RECOMMEND_TAG).performScrollTo(); capture("2210-settings-network")
    }

    @Test fun c_about_bottom() {
        settings(); rule.onNodeWithTag("kl-set-legal").performScrollTo(); capture("2210-settings-about")
    }

    private fun dialog(s: State, name: String) {
        settings(s); rule.onNodeWithTag(UpdateCopy.ROW_TAG).performScrollTo(); capture(name)
    }

    @Test fun d_checking() = dialog(State.Checking, "226-update-checking")
    @Test fun e_up_to_date() = dialog(State.UpToDate("2.2.6"), "226-update-up-to-date")
    @Test fun f_available() = dialog(State.Available("2.2.7"), "226-update-available")
    @Test fun g_error() = dialog(State.Error, "226-update-error")
}
