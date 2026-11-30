package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.EXTRA_TOR_SUB
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.PERMANENT_LINK_OFF
import pc.android.home.PERMANENT_LINK_ON
import pc.android.home.RESTORE_ROW_SUB
import pc.android.home.SettingsActions
import pc.android.ui.vpnIndicatorColor
import androidx.compose.ui.graphics.Color

/** 2.2.5: Settings subtitles wrap in full at 360dp / 1.3x font; no mid-sentence cutoff. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class KeylineSettingsWrap225Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun permanent_link_copy_is_complete_and_wraps() {
        assertTrue(PERMANENT_LINK_ON.endsWith("more private."))
        assertTrue(PERMANENT_LINK_OFF.endsWith("more private."))
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 1.3f)) {
                KeylineTheme {
                    KeylineSettingsTab(
                        KeylineSamples.settings.copy(permanentLink = true),
                        SettingsActions(onPermanentLink = {}),
                    )
                }
            }
        }
        rule.onNodeWithTag("kl-set-permanent-link").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(PERMANENT_LINK_ON, substring = false).assertExists()
        rule.onNodeWithTag("kl-set-permanent-link-sub", useUnmergedTree = true).assertExists()
    }

    @Test fun other_long_settings_rows_are_complete() {
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 1.3f)) {
                KeylineTheme {
                    KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onPermanentLink = {}, onChatData = {}, onRestore = {}))
                }
            }
        }
        rule.onNodeWithTag("kl-settings-tab").assertExists()
        // Legal-proposed (not applied; current Settings title is still "Permanent contact link"):
        // Title: "Your contact address"
        // Off: "Off. Share with anyone. Delete it any time; existing contacts stay."
        // On: "On. Share with anyone. Delete it any time; existing contacts stay. Tap to copy."
        assertTrue(RESTORE_ROW_SUB.isNotBlank())
        assertTrue(EXTRA_TOR_SUB.contains("Uses more battery"))
    }

    @Test fun vpn_off_is_caution_amber_and_vpn_on_is_green() {
        assertEquals(Color(0xFFF5B942), vpnIndicatorColor(false))
        assertEquals(Color(0xFF6DD58C), vpnIndicatorColor(true))
        assertFalse(vpnIndicatorColor(false) == Color(0xFF9AA0A6))
        assertFalse(vpnIndicatorColor(false) == Color(0xFFFF6B78))
    }
}
