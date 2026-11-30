package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.BioUnlockCopy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only: Settings top with the biometric unlock toggle, and the turn-off confirm dialog. Demo name Ava. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBiometricUnlock226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val ava = KeylineSamples.settings.copy(
        displayName = "Ava",
        handle = "ID +0 1111 2222 3333 4444",
        version = "KeyLine 2.2.6",
        versionName = "2.2.6",
        biometricUnlock = true,
    )

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settings(startOn: Boolean = true, openOffDialog: Boolean = false) {
        Assume.assumeTrue(out != null)
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var on by remember { mutableStateOf(startOn) }
                        Box(Modifier.fillMaxSize()) {
                            KeylineSettingsTab(ava.copy(biometricUnlock = on), SettingsActions(onBiometricUnlock = { on = it }))
                        }
                    }
                }
            }
        }
        if (openOffDialog) {
            rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).performClick()
            rule.waitForIdle()
        }
    }

    @Test fun a_settings_top_toggle_on() { settings(); capture("biolock-settings-on") }

    @Test fun b_turn_off_dialog() { settings(openOffDialog = true); capture("biolock-turn-off-dialog") }
}
