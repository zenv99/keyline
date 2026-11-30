package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import pc.android.home.HideIpVpnPromptContent
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.android.ui.PcTheme
import java.io.File

/** RENDER-only screenshots of the 2.2.6 hide-my-IP Settings toggle and first-use prompt. Written when PC_SCREENSHOT_DIR is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineHideIp226Render {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val version = "KeyLine 2.2.6"
    // Demo profile only (Ava, not Ada).
    private val avaSettings = KeylineSamples.settings.copy(
        displayName = "Ava",
        handle = "ID +0 1111 2222 3333 4444",
        version = version,
    )

    private fun capture(name: String) {
        Assume.assumeTrue(out != null)
        rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settings(relayOn: Boolean, showPrompt: Boolean = false) {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        var relay by remember { mutableStateOf(relayOn) }
                        KeylineSettingsTab(
                            avaSettings.copy(hideIpRelay = relay),
                            SettingsActions(
                                onHideIpRelay = { relay = it },
                                showHideIpPrompt = showPrompt,
                                onHideIpPromptRelay = {},
                                onHideIpPromptUseVpn = {},
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test fun settings_toggle_off() {
        settings(relayOn = false)
        // 2.2.6: the toggle is in Privacy & security, under Extra security: Tor.
        rule.onNodeWithTag(HideIpCopy.RECOMMEND_TAG).performScrollTo()
        capture("226-hideip-off")
    }

    @Test fun settings_toggle_on() {
        settings(relayOn = true)
        rule.onNodeWithTag(HideIpCopy.RECOMMEND_TAG).performScrollTo()
        capture("226-hideip-on")
    }

    @Test fun first_use_vpn_prompt() {
        // Dialog draws in a separate window that Robolectric's decorView capture misses.
        // Overlay the same prompt content on Settings so the RENDER shows the Legal-final copy.
        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        Box(Modifier.fillMaxSize()) {
                            KeylineSettingsTab(
                                avaSettings.copy(hideIpRelay = false),
                                SettingsActions(),
                            )
                            Box(
                                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center,
                            ) { HideIpVpnPromptContent(version, onTurnOnRelay = {}, onUseVpn = {}) }
                        }
                    }
                }
            }
        }
        capture("226-hideip-prompt")
    }
}
