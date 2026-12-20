package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.*
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pc.android.home.BACKUP_EXPLANATION
import pc.android.home.BackupPassphrase
import pc.android.home.KeylineBackupScreen
import pc.android.home.KeylineRestoreScreen
import pc.android.home.KeylineTheme
import pc.android.home.KeylineUnlockBackupScreen
import pc.android.home.RESTORE_EXPLANATION
import pc.identity.BackupCodec

@RunWith(RobolectricTestRunner::class)
class KeylineBackupTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // "CorrectHorseBatteryStaple!" is mixed case, has a symbol, length 26 → entropy well above 100.
    private val strong = "CorrectHorseBatteryStaple!"

    @Test fun passphrase_rejects_weak_and_requires_match() {
        assertFalse(BackupPassphrase.isStrongEnough("short"))
        assertFalse(BackupPassphrase.isStrongEnough("1234567"))          // 7 characters: too short
        assertTrue(BackupPassphrase.isStrongEnough("12345678"))           // exactly 8 characters: accepted
        assertTrue(BackupPassphrase.isStrongEnough("passwordpassword"))   // longer, lowercase only: accepted
        assertFalse(BackupPassphrase.isStrongEnough("pass word"))         // spaces still rejected
        assertEquals(8, BackupPassphrase.MIN_LENGTH)
        assertEquals("Use at least 8 characters.", BackupPassphrase.TOO_SHORT)
        assertFalse(BackupPassphrase.validCharset("has space"))
        assertFalse(BackupPassphrase.canExport(strong, "other"))
        assertTrue(BackupPassphrase.isStrongEnough(strong))
        assertTrue(BackupPassphrase.canExport(strong, strong))
        assertEquals(BackupPassphrase.Strength.STRONG, BackupPassphrase.strength(strong))
    }

    @Test fun restore_screen_has_both_options() {
        var transfer = 0; var open = 0; var back = 0
        rule.setContent { KeylineTheme { KeylineRestoreScreen({ transfer++ }, { open++ }, { back++ }) } }
        rule.onNodeWithText("Restore").assertExists()
        rule.onNodeWithText(RESTORE_EXPLANATION).assertExists()
        rule.onNodeWithText("Transfer from old phone").assertExists()
        rule.onNodeWithText("Open a backup file").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-restore-transfer").performClick(); assertEquals(1, transfer)
        rule.onNodeWithTag("kl-restore-open-backup").performClick(); assertEquals(1, open)
        rule.onNodeWithTag("kl-restore-back").performClick(); assertEquals(1, back)
    }

    @Test fun eight_character_password_encrypts_and_restores_and_seven_is_rejected() {
        val payload = pc.identity.BackupPayload(ByteArray(32) { 1 }, ByteArray(32) { 2 }, 1, 2)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { BackupCodec.encrypt("1234567".toCharArray(), payload) }
        for (p in listOf("12345678", "passwordpassword", strong)) {
            val f = BackupCodec.encrypt(p.toCharArray(), payload)
            assertArrayEquals(payload.identitySeed, BackupCodec.decrypt(p.toCharArray(), f).identitySeed)
        }
        // Backups made before this change (12+ character passwords) still open.
        val old = BackupCodec.encrypt("twelve chars".toCharArray(), payload)
        assertArrayEquals(payload.nostrSecret, BackupCodec.decrypt("twelve chars".toCharArray(), old).nostrSecret)
        assertEquals(8, BackupCodec.MIN_PASSPHRASE)
    }

    @Test fun backup_screen_accepts_eight_characters_and_rejects_seven() {
        var pass by mutableStateOf(""); var confirm by mutableStateOf(""); var saved = 0
        rule.setContent { KeylineTheme {
            KeylineBackupScreen(pass, confirm, { pass = it }, { confirm = it }, { saved++ }, {})
        } }
        rule.runOnIdle { pass = "1234567"; confirm = "1234567" }
        rule.onNodeWithText("Use at least 8 characters.").assertExists()
        rule.onNodeWithTag("kl-backup-save").assertIsNotEnabled()
        rule.runOnIdle { pass = "12345678"; confirm = "12345678" }
        rule.onNodeWithText("Use at least 8 characters.").assertDoesNotExist()
        rule.onNodeWithTag("kl-backup-strength").assertTextEquals("OK")
        rule.onNodeWithTag("kl-backup-save").assertIsEnabled()
        rule.onNodeWithTag("kl-backup-save").performClick(); assertEquals(1, saved)
    }

    @Test fun backup_screen_blocks_until_strong_passphrase_matches() {
        var pass by mutableStateOf(""); var confirm by mutableStateOf(""); var saved = 0
        rule.setContent { KeylineTheme {
            KeylineBackupScreen(pass, confirm, { pass = it }, { confirm = it }, { saved++ }, {})
        } }
        rule.onNodeWithText("Back up my account").assertExists()
        rule.onNodeWithText(BACKUP_EXPLANATION).assertExists()
        rule.onNodeWithTag("kl-backup-save").assertIsNotEnabled()
        rule.onNodeWithTag("kl-backup-pass").performTextInput("weak")
        rule.onNodeWithText("Use at least 8 characters.").assertExists()
        rule.onNodeWithTag("kl-backup-save").assertIsNotEnabled()
        rule.runOnIdle { pass = strong; confirm = "mismatch" }
        rule.onNodeWithText("The two passwords don't match.").assertExists()
        rule.onNodeWithTag("kl-backup-save").assertIsNotEnabled()
        rule.runOnIdle { confirm = strong }
        rule.onNodeWithTag("kl-backup-strength").assertExists()
        rule.onNodeWithTag("kl-backup-strength").assertTextEquals("OK")
        rule.onNodeWithTag("kl-backup-save").assertIsEnabled()
        rule.onNodeWithTag("kl-backup-save").performClick(); assertEquals(1, saved)
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun unlock_screen_needs_a_password() {
        var opened = 0
        var pass by mutableStateOf("")
        rule.setContent { KeylineTheme { KeylineUnlockBackupScreen(pass, { pass = it }, { opened++ }, {}) } }
        rule.onNodeWithTag("kl-unlock-open").assertIsNotEnabled()
        rule.runOnIdle { pass = strong }
        rule.onNodeWithTag("kl-unlock-open").assertIsEnabled()
        rule.onNodeWithTag("kl-unlock-open").performClick(); assertEquals(1, opened)
    }
}
