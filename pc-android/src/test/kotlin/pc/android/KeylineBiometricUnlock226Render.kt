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
import pc.android.home.BioUnlockChoice
import pc.android.home.BioUnlockCopy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.android.home.SettingsUi
import pc.android.ui.PcTheme
import java.io.File

/**
 * RENDER-only: Privacy & security with biometric unlock Off, Every open, and Once a day.
 * Demo names Ava and Sam.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBiometricUnlock226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun ava(choice: BioUnlockChoice = BioUnlockChoice.OFF) = KeylineSamples.settings.copy(
        displayName = "Ava",
        handle = "ID +0 1111 2222 3333 4444",
        version = "KeyLine 2.2.6",
        versionName = "2.2.6",
        bioUnlock = choice,
    )

    private fun sam(choice: BioUnlockChoice = BioUnlockChoice.ONCE_A_DAY) = KeylineSamples.settings.copy(
        displayName = "Sam",
        handle = "ID +0 5555 6666 7777 8888",
        version = "KeyLine 2.2.6",
        versionName = "2.2.6",
        bioUnlock = choice,
    )

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settings(ui: SettingsUi, openMenu: Boolean = false, openOffDialog: Boolean = false) {
        Assume.assumeTrue(out != null)
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var choice by remember { mutableStateOf(ui.bioUnlock) }
                        Box(Modifier.fillMaxSize()) {
                            KeylineSettingsTab(ui.copy(bioUnlock = choice), SettingsActions(onBioUnlock = { choice = it }))
                        }
                    }
                }
            }
        }
        if (openMenu || openOffDialog) {
            rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
            rule.waitForIdle()
        }
        if (openOffDialog) {
            rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).performClick()
            rule.waitForIdle()
        }
    }

    @Test fun a_privacy_off_ava() { settings(ava(BioUnlockChoice.OFF)); capture("biolock-privacy-off-ava") }

    @Test fun b_privacy_every_open_ava() { settings(ava(BioUnlockChoice.EVERY_OPEN)); capture("biolock-privacy-every-open-ava") }

    @Test fun c_privacy_once_a_day_sam() { settings(sam(BioUnlockChoice.ONCE_A_DAY)); capture("biolock-privacy-once-a-day-sam") }

    @Test fun d_choice_menu_once_a_day_sam() { settings(sam(BioUnlockChoice.ONCE_A_DAY), openMenu = true); capture("biolock-choice-menu-once-a-day-sam") }

    @Test fun e_turn_off_dialog_ava() { settings(ava(BioUnlockChoice.EVERY_OPEN), openOffDialog = true); capture("biolock-turn-off-dialog-ava") }
}
