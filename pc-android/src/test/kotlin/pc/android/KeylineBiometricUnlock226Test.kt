package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.BioUnlockChoice
import pc.android.home.BioUnlockCopy
import pc.android.home.BioUnlockPolicy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions

/**
 * Opt-in biometric unlock: Off / Every open / Once a day in Privacy & security,
 * off by default, short-delay migration, and the confirm dialog when turning it off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineBiometricUnlock226Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun value() = rule.onNodeWithTag(BioUnlockCopy.VALUE_TAG, useUnmergedTree = true)

    @Test fun fromPrefs_off_is_default_and_short_delays_map_to_every_open() {
        assertEquals(BioUnlockChoice.OFF, BioUnlockPolicy.fromPrefs(lockOn = false, delaySec = 30))
        assertEquals(BioUnlockChoice.OFF, BioUnlockPolicy.fromPrefs(lockOn = false, delaySec = 0))
        assertEquals(BioUnlockChoice.OFF, BioUnlockPolicy.fromPrefs(lockOn = false, delaySec = 86_400))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 0))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 10))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 30))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 60))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 180))
        assertEquals(BioUnlockChoice.EVERY_OPEN, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 600))
        assertEquals(BioUnlockChoice.ONCE_A_DAY, BioUnlockPolicy.fromPrefs(lockOn = true, delaySec = 86_400))
    }

    @Test fun migrateShortDelay_only_rewrites_leftover_short_values_when_on() {
        assertEquals(0, BioUnlockPolicy.migrateShortDelay(lockOn = true, delaySec = 30))
        assertEquals(0, BioUnlockPolicy.migrateShortDelay(lockOn = true, delaySec = 10))
        assertEquals(0, BioUnlockPolicy.migrateShortDelay(lockOn = true, delaySec = 600))
        assertNull(BioUnlockPolicy.migrateShortDelay(lockOn = true, delaySec = 0))
        assertNull(BioUnlockPolicy.migrateShortDelay(lockOn = true, delaySec = 86_400))
        assertNull(BioUnlockPolicy.migrateShortDelay(lockOn = false, delaySec = 30))
    }

    @Test fun shouldAskOnceADay_counts_24h_from_last_unlock_and_survives_process_restart() {
        val unlockElapsed = 10_000L
        val unlockWall = 1_700_000_000_000L
        // Same boot, 2 hours later (as after process death): stay unlocked.
        assertFalse(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = unlockElapsed,
                lastUnlockWallMs = unlockWall,
                nowElapsedMs = unlockElapsed + 2 * 3_600_000L,
                nowWallMs = unlockWall + 2 * 3_600_000L,
            ),
        )
        // Same boot, 24 hours later: ask again.
        assertTrue(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = unlockElapsed,
                lastUnlockWallMs = unlockWall,
                nowElapsedMs = unlockElapsed + 86_400_000L,
                nowWallMs = unlockWall + 86_400_000L,
            ),
        )
        // Reboot: elapsed-since-boot went backwards. Ask again, even if wall clock is under 24h.
        assertTrue(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = unlockElapsed + 3_600_000L,
                lastUnlockWallMs = unlockWall,
                nowElapsedMs = 5_000L,
                nowWallMs = unlockWall + 60_000L,
            ),
        )
        // Never unlocked.
        assertTrue(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = 0L,
                lastUnlockWallMs = 0L,
                nowElapsedMs = 50_000L,
                nowWallMs = unlockWall,
            ),
        )
        // Wall clock jumped 24h forward on the same boot.
        assertTrue(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = unlockElapsed,
                lastUnlockWallMs = unlockWall,
                nowElapsedMs = unlockElapsed + 60_000L,
                nowWallMs = unlockWall + 86_400_000L,
            ),
        )
        // Clock set back on the same boot: elapsed-realtime still governs, stay unlocked.
        assertFalse(
            BioUnlockPolicy.shouldAskOnceADay(
                lastUnlockElapsedMs = unlockElapsed,
                lastUnlockWallMs = unlockWall,
                nowElapsedMs = unlockElapsed + 60_000L,
                nowWallMs = unlockWall - 86_400_000L,
            ),
        )
    }

    @Test fun copy_matches_legal_and_flags_unused_upgrade_prompt() {
        assertEquals("App lock", BioUnlockCopy.TOGGLE_LABEL)
        assertEquals("Off", BioUnlockCopy.OPTION_OFF)
        assertEquals("Every open", BioUnlockCopy.OPTION_EVERY_OPEN)
        assertEquals("Once a day", BioUnlockCopy.OPTION_ONCE_A_DAY)
        assertEquals("KeyLine opens without asking.", BioUnlockCopy.SUB_OFF)
        assertEquals("Asks every time you open or return to KeyLine.", BioUnlockCopy.SUB_EVERY_OPEN)
        assertEquals("Asks for your fingerprint, face or screen lock once a day.", BioUnlockCopy.SUB_ONCE_A_DAY)
        assertFalse(BioUnlockCopy.SUB_ONCE_A_DAY.contains("stricter in lock settings"))
        assertEquals("You can make it stricter in lock settings.", BioUnlockCopy.SUB_ONCE_A_DAY_DROPPED)
        assertEquals("Turn off biometric unlock?", BioUnlockCopy.OFF_TITLE)
        assertEquals("Recommended. Encryption can't protect your chats if someone has your phone unlocked.", BioUnlockCopy.OFF_BODY)
        assertEquals("Turn off", BioUnlockCopy.OFF_CONFIRM)
        assertEquals("Keep on", BioUnlockCopy.OFF_DISMISS)
        assertFalse(BioUnlockCopy.OFF_BODY.contains("SimpleX") || BioUnlockCopy.OFF_BODY.contains("simplex"))
        assertTrue("off warning should stay short", BioUnlockCopy.OFF_BODY.length < 120)
        assertEquals(
            "Recommended. KeyLine asks for your fingerprint, face or screen lock once a day. Encryption can't protect your chats if someone has your phone unlocked.",
            BioUnlockCopy.UPGRADE_BODY,
        )
        assertEquals("Asks every time you open or return to KeyLine.", BioUnlockCopy.subtitle(BioUnlockChoice.EVERY_OPEN))
        assertEquals("Asks for your fingerprint, face or screen lock once a day.", BioUnlockCopy.subtitle(BioUnlockChoice.ONCE_A_DAY))
        assertEquals("KeyLine opens without asking.", BioUnlockCopy.subtitle(BioUnlockChoice.OFF))
    }

    @Test fun choice_is_off_by_default_first_in_privacy_and_security() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(KeylineSamples.settings.copy(displayName = "Ava"), SettingsActions())
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).assertExists()
        value().assertTextEquals("Off")
        rule.onNodeWithText(BioUnlockCopy.TOGGLE_LABEL).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.SUB_OFF).assertIsDisplayed()
        rule.onNodeWithText("Off.").assertDoesNotExist()
        val tree = rule.onRoot(useUnmergedTree = true).printToString()
        val nameIdx = tree.indexOf("Ava")
        val sectionIdx = tree.indexOf("PRIVACY & SECURITY")
        val bioIdx = tree.indexOf(BioUnlockCopy.TOGGLE_LABEL)
        val privacyIdx = tree.indexOf("App lock, screen protection, delivery receipts")
        assertTrue("profile name should appear", nameIdx >= 0)
        assertTrue("biometric row should be the first row in Privacy & security",
            sectionIdx >= 0 && bioIdx >= 0 && nameIdx < sectionIdx && sectionIdx < bioIdx && bioIdx < privacyIdx)
        assertFalse("short delays must not appear in the Settings UI", tree.contains("30 seconds") || tree.contains("10 minutes"))
    }

    @Test fun once_a_day_shows_approved_subtitle_without_stricter_sentence() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Sam", bioUnlock = BioUnlockChoice.ONCE_A_DAY),
                    SettingsActions(),
                )
            }
        }
        value().assertTextEquals("Once a day")
        rule.onNodeWithText(BioUnlockCopy.SUB_ONCE_A_DAY).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.SUB_ONCE_A_DAY_DROPPED).assertDoesNotExist()
    }

    @Test fun every_open_shows_open_or_return_subtitle() {
        rule.setContent {
            KeylineTheme {
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = BioUnlockChoice.EVERY_OPEN),
                    SettingsActions(),
                )
            }
        }
        value().assertTextEquals("Every open")
        rule.onNodeWithText(BioUnlockCopy.SUB_EVERY_OPEN).assertIsDisplayed()
    }

    @Test fun picking_every_open_from_off_calls_callback() {
        var last: BioUnlockChoice? = null
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(BioUnlockChoice.OFF) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = choice),
                    SettingsActions(onBioUnlock = { last = it; choice = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.MENU_TAG).assertIsDisplayed()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_EVERY_OPEN_TAG).performClick()
        assertEquals(BioUnlockChoice.EVERY_OPEN, last)
        value().assertTextEquals("Every open")
        rule.onNodeWithText(BioUnlockCopy.SUB_EVERY_OPEN).assertIsDisplayed()
    }

    @Test fun picking_off_shows_confirm_and_keep_on_cancels() {
        var last: BioUnlockChoice? = null
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(BioUnlockChoice.ONCE_A_DAY) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Sam", bioUnlock = choice),
                    SettingsActions(onBioUnlock = { last = it; choice = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.OFF_BODY).assertIsDisplayed()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DISMISS_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        value().assertTextEquals("Once a day")
        assertEquals("Keep on must not turn the pref off", null, last)
    }


    @Test fun picking_off_from_every_open_shows_the_turn_off_dialog() {
        var last: BioUnlockChoice? = null
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(BioUnlockChoice.EVERY_OPEN) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = choice),
                    SettingsActions(onBioUnlock = { last = it; choice = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.OFF_TITLE).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.OFF_BODY).assertIsDisplayed()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DISMISS_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        value().assertTextEquals("Every open")
        assertEquals("Keep on must not turn the pref off", null, last)
    }

    @Test fun picking_off_and_confirming_calls_callback() {
        var last: BioUnlockChoice? = null
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(BioUnlockChoice.EVERY_OPEN) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = choice),
                    SettingsActions(onBioUnlock = { last = it; choice = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_CONFIRM_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_DIALOG_TAG).assertDoesNotExist()
        value().assertTextEquals("Off")
        assertEquals(BioUnlockChoice.OFF, last)
    }

    @Test fun no_credential_notice_only_when_turning_on() {
        var last: BioUnlockChoice? = null
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(BioUnlockChoice.OFF) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = choice, canUseSystemAuth = false),
                    SettingsActions(onBioUnlock = { last = it; choice = it }),
                )
            }
        }
        rule.onNodeWithTag(BioUnlockCopy.NO_CREDENTIAL_TAG).assertDoesNotExist()
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_ONCE_A_DAY_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.NO_CREDENTIAL_TAG).assertIsDisplayed()
        rule.onNodeWithText(BioUnlockCopy.NO_CREDENTIAL_BODY).assertIsDisplayed()
        rule.onNodeWithTag(BioUnlockCopy.NO_CREDENTIAL_OK_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.NO_CREDENTIAL_TAG).assertDoesNotExist()
        value().assertTextEquals("Off")
        assertEquals(null, last)
    }
}
