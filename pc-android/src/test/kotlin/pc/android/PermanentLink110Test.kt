package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

/** 1.1.0: the permanent (reusable) contact link is an opt-in Settings row, off by default, with no upstream brand wording. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class PermanentLink110Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun row_is_off_by_default_and_toggles() {
        val toggles = mutableListOf<Boolean>()
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onPermanentLink = { toggles += it })) } }
        rule.onNodeWithTag("kl-set-permanent-link").performScrollTo().assertExists()
        rule.onNodeWithText("Permanent contact link").assertExists()
        rule.onNodeWithText(PERMANENT_LINK_OFF).assertExists()
        rule.onNodeWithTag("kl-permanent-link-switch").assertIsOff().performClick()
        assertEquals(listOf(true), toggles)
    }

    @Test fun on_state_copies_and_says_many_uses() {
        var copied = 0
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings.copy(permanentLink = true),
            SettingsActions(onPermanentLink = {}, onCopyPermanentLink = { copied++ })) } }
        rule.onNodeWithTag("kl-permanent-link-switch").performScrollTo().assertIsOn()
        rule.onNodeWithText(PERMANENT_LINK_ON).performClick()
        assertEquals(1, copied)
    }

    @Test fun copy_has_no_upstream_brand_and_mentions_one_time() {
        for (t in listOf(PERMANENT_LINK_OFF, PERMANENT_LINK_ON)) {
            assertFalse(Regex("(?i)simple\\s?x").containsMatchIn(t))
            assertTrue(t.contains("many times")); assertTrue(t.contains("One-time invites are more private"))
        }
    }

    @Test fun row_hidden_without_action() {
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions()) } }
        rule.onNodeWithTag("kl-set-permanent-link").assertDoesNotExist()
    }
}
