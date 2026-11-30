package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.BioUnlockCopy
import pc.android.home.BioUnlockLaunchAction
import pc.android.home.BioUnlockPolicy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions

/**
 * Default-on biometric unlock: policy for new vs existing installs, the Settings toggle near the
 * top, and the confirm dialog when turning it off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineBiometricUnlock226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun installKind_new_vs_upgrade() {
        assertEquals(BioUnlockCopy.KIND_NEW, BioUnlockPolicy.installKind(0))
        assertEquals(BioUnlockCopy.KIND_UPGRADE, BioUnlockPolicy.installKind(1))
        assertEquals(BioUnlockCopy.KIND_UPGRADE, BioUnlockPolicy.installKind(433))
    }

    @Test fun decide_new_install_enables_when_device_can_auth() {
        assertEquals(
            BioUnlockLaunchAction.ENABLE_SYSTEM,
            BioUnlockPolicy.decide(policyDone = false, lockOn = false, installKind = "new", canUseSystemAuth = true),
        )
    }

    @Test fun decide_new_install_prompts_when_no_credential() {
        assertEquals(
            BioUnlockLaunchAction.PROMPT_NO_CREDENTIAL,
            BioUnlockPolicy.decide(policyDone = false, lockOn = false, installKind = "new", canUseSystemAuth = false),
        )
    }

    @Test fun decide_upgrade_prompts_once_never_silently_enables() {
        assertEquals(
            BioUnlockLaunchAction.PROMPT_UPGRADE,
            BioUnlockPolicy.decide(policyDone = false, lockOn = false, installKind = "upgrade", canUseSystemAuth = true),
        )
        assertEquals(
            "no credential on an upgrade still prompts, and never auto-enables",
            BioUnlockLaunchAction.PROMPT_UPGRADE,
            BioUnlockPolicy.decide(policyDone = false, lockOn = false, installKind = "upgrade", canUseSystemAuth = false),
        )
        assertEquals(
            BioUnlockLaunchAction.NONE,
            BioUnlockPolicy.decide(policyDone = true, lockOn = false, installKind = "upgrade", canUseSystemAuth = true),
        )
    }

    @Test fun decide_already_on_is_none() {
        assertEquals(
            BioUnlockLaunchAction.NONE,
            BioUnlockPolicy.decide(policyDone = false, lockOn = true, installKind = "new", canUseSystemAuth = true),
        )
        assertEquals(
            BioUnlockLaunchAction.NONE,
            BioUnlockPolicy.decide(policyDone = true, lockOn = true, installKind = "upgrade", canUseSystemAuth = true),
        )
    }

    @Test fun off_copy_matches_legal() {
        assertEquals("Biometric unlock", BioUnlockCopy.TOGGLE_LABEL)
        assertEquals("Locks KeyLine after you leave the app.", BioUnlockCopy.TOGGLE_SUB)
        assertEquals("Turn off biometric unlock?", BioUnlockCopy.OFF_TITLE)
        assertEquals("Recommended. Encryption can't protect your chats if someone has your phone unlocked.", BioUnlockCopy.OFF_BODY)
        assertEquals("Turn off", BioUnlockCopy.OFF_CONFIRM)
        assertEquals("Keep on", BioUnlockCopy.OFF_DISMISS)
        assertFalse(BioUnlockCopy.OFF_BODY.contains("SimpleX") || BioUnlockCopy.OFF_BODY.contains("simplex"))
        assertTrue("off warning should stay short", BioUnlockCopy.OFF_BODY.length < 120)
        assertEquals(
            "Recommended. It locks KeyLine after you leave the app. Encryption can't protect your chats if someone has your phone unlocked.",
            BioUnlockCopy.UPGRADE_BODY,
        )
    }

    @Test fun toggle_is_on_by_default_near_the_top() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(KeylineSamples.settings.copy(displayName = "Ava", biometricUnlock = true), SettingsActions())
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).assertExists()
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOn()
        rule.onNodeWithText(BioUnlockCopy.TOGGLE_LABEL).assertIsDisplayed()
        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        val nameIdx = tree.indexOf("Ava")
        val bioIdx = tree.indexOf(BioUnlockCopy.TOGGLE_LABEL)
        val privacyIdx = tree.indexOf("App lock, screen protection, delivery receipts")
        assertTrue("profile name should appear", nameIdx >= 0)
        assertTrue("toggle should sit just under the profile card, before other privacy rows", bioIdx >= 0 && nameIdx < bioIdx && bioIdx < privacyIdx)
    }

    @Test fun turning_off_shows_confirm_and_keep_on_cancels() {
        var last: Boolean? = null
        rule.setContent {
            KeylineTheme {
                var on by remember { mutableStateOf(true) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", biometricUnlock = on),
                    SettingsActions(onBiometricUnlock = { last = it; on = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOn().performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.OFF_BODY).assertIsDisplayed()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DISMISS_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOn()
        assertEquals("Keep on must not turn the pref off", null, last)
    }

    @Test fun turning_off_and_confirming_calls_callback() {
        var last: Boolean? = null
        rule.setContent {
            KeylineTheme {
                var on by remember { mutableStateOf(true) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", biometricUnlock = on),
                    SettingsActions(onBiometricUnlock = { last = it; on = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_CONFIRM_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOff()
        assertEquals(false, last)
    }

    @Test fun turning_on_does_not_show_the_off_dialog() {
        var last: Boolean? = null
        rule.setContent {
            KeylineTheme {
                var on by remember { mutableStateOf(false) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", biometricUnlock = on),
                    SettingsActions(onBiometricUnlock = { last = it; on = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOff().performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BioUnlockCopy.SWITCH_TAG).assertIsOn()
        assertEquals(true, last)
    }
}
