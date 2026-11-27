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
import kotlin.random.Random

/** Keyline 2.0 vc419 : first launch skips the welcome screen; Restore moves to Settings; eSIM copy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeylineFirstRun20Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun neutral_random_name() {
        val names = (0 until 200).map { KeylineFirstRun.neutralDisplayName(Random(it)) }
        for (n in names) {
            assertTrue(n, Regex("^User [1-9][0-9]{3}$").matches(n))
            assertFalse(n.contains("KeyLine", true) || n.contains("SimpleX", true))
        }
        assertTrue("random, not one fixed name", names.toSet().size > 50)
    }

    @Test fun only_a_real_first_launch_auto_creates() {
        assertTrue(KeylineFirstRun.shouldAutoCreate(hasAnyUser = false, transferInProgress = false, failed = false))
        assertFalse("upgrade with a profile", KeylineFirstRun.shouldAutoCreate(hasAnyUser = true, transferInProgress = false, failed = false))
        assertFalse("transfer from old phone", KeylineFirstRun.shouldAutoCreate(hasAnyUser = false, transferInProgress = true, failed = false))
        assertFalse("after a failure: welcome screen", KeylineFirstRun.shouldAutoCreate(hasAnyUser = false, transferInProgress = false, failed = true))
        assertTrue(KeylineFirstRun.shouldAutoSetup(autoCreatedProfile = true))
        assertFalse("upgrades / half-done setups keep the setup screen", KeylineFirstRun.shouldAutoSetup(autoCreatedProfile = false))
    }

    @Test fun restore_is_in_settings() {
        var restored = 0
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onRestore = { restored++ })) } }
        rule.onNodeWithTag("kl-set-restore").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(RESTORE_ROW_TITLE).assertExists()
        rule.onNodeWithText(RESTORE_ROW_SUB).assertExists()
        rule.onNodeWithTag("kl-set-restore").performClick()
        assertEquals(1, restored)
    }

    @Test fun welcome_bullet_has_a_period() {
        rule.setContent { KeylineTheme { KeylineWelcomeScreen(onGetStarted = {}, onRestore = {}) } }
        rule.onNodeWithText("You choose who can find you.").assertExists()
    }
}
