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
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.AppLockSetupAsk
import pc.android.home.AppLockSetupAskScreen
import pc.android.home.BioUnlockChoice
import pc.android.home.BioUnlockCopy
import pc.android.home.KeylineSettingsTab
import pc.android.home.KeylineTheme
import pc.android.home.SettingsActions
import pc.android.home.SettingsPage
import java.io.File

/**
 * Dec 28, 2026: startup lock screen with no way to unlock, and "App lock has no ability to take it off".
 * Plus the approved one-time App lock question at the end of setup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineAppLockStartupFixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun repoFile(rel: String): String {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, rel)
            if (f.isFile) return f.readText()
            d = d.parentFile
        }
        throw AssertionError("missing $rel")
    }

    private val appLock = "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/AppLock.kt"
    private val app = "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/App.kt"
    private val migrations = "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/platform/AppCommon.kt"
    private val home = "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt"

    // ---- Settings: turning App lock off (paged Settings, as in the app) ----

    private fun pagedPrivacy(start: BioUnlockChoice, onPick: (BioUnlockChoice) -> Unit) {
        rule.setContent {
            KeylineTheme {
                var choice by remember { mutableStateOf(start) }
                KeylineSettingsTab(
                    KeylineSamples.settings.copy(displayName = "Ava", bioUnlock = choice),
                    SettingsActions(onBioUnlock = { onPick(it); choice = it }),
                    paged = true,
                    initialPage = SettingsPage.PRIVACY,
                )
            }
        }
    }

    @Test fun paged_settings_turn_app_lock_off_from_every_open() {
        var last: BioUnlockChoice? = null
        pagedPrivacy(BioUnlockChoice.EVERY_OPEN) { last = it }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).assertIsDisplayed().performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_CONFIRM_TAG).assertIsDisplayed().performClick()
        assertEquals(BioUnlockChoice.OFF, last)
        rule.onNodeWithTag(BioUnlockCopy.VALUE_TAG, useUnmergedTree = true).assertTextEquals("Off")
    }

    @Test fun paged_settings_turn_app_lock_off_from_once_a_day() {
        var last: BioUnlockChoice? = null
        pagedPrivacy(BioUnlockChoice.ONCE_A_DAY) { last = it }
        rule.onNodeWithTag(BioUnlockCopy.ROW_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OPTION_OFF_TAG).performClick()
        rule.onNodeWithTag(BioUnlockCopy.OFF_CONFIRM_TAG).performClick()
        assertEquals(BioUnlockChoice.OFF, last)
        rule.onNodeWithTag(BioUnlockCopy.VALUE_TAG, useUnmergedTree = true).assertTextEquals("Off")
    }

    @Test fun turning_app_lock_off_does_not_need_another_biometric_check() {
        val src = repoFile(appLock)
        val disable = src.substringAfter("private fun disableLA() {").substringBefore("fun elapsedRealtime()")
        val keyline = disable.substringAfter("if (chat.simplex.common.PcBranding.KEYLINE) {").substringBefore("return")
        assertTrue("KeyLine turns the lock off directly", keyline.contains("pref") || keyline.contains("performLA.set(false)"))
        assertTrue(keyline.contains("performLA.set(false)"))
        assertTrue("turning off clears the locked state", keyline.contains("userAuthorized.value = true"))
        assertFalse("no biometric prompt when turning off in KeyLine", keyline.contains("authenticate("))
        val ui = repoFile(home)
        assertTrue(ui.contains("BioUnlockChoice.OFF -> AppLock.setPerformLA(false)"))
    }

    // ---- Lock screen always has a working Unlock ----

    @Test fun locked_screen_always_shows_unlock_button() {
        val src = repoFile(app)
        assertTrue(src.contains("performLA.get() && (AppLock.laFailed.value || chat.simplex.common.PcBranding.KEYLINE)"))
        val authView = src.substringAfter("fun AuthView() {").substringBefore("Box {")
        assertTrue(authView.contains("AppLock.runAuthenticate()"))
        assertTrue(authView.contains("MR.strings.auth_unlock"))
    }

    @Test fun app_lock_off_never_shows_a_lock_screen() {
        val src = repoFile(app)
        assertTrue(src.contains("AppLock.userAuthorized.value != true && (!chat.simplex.common.PcBranding.KEYLINE || chatModel.controller.appPrefs.performLA.state.value)"))
        val lock = repoFile(appLock)
        val recheck = lock.substringAfter("fun recheckAuthState() {")
        assertTrue(recheck.contains("!ChatController.appPrefs.performLA.get()"))
        assertTrue(recheck.substringBefore("if (ChatModel.showCallView.value)").contains("userAuthorized.value = true"))
    }

    @Test fun nothing_turns_app_lock_on_automatically() {
        val m = repoFile(migrations)
        assertFalse(m.contains("performLA.set(true)"))
        val ui = repoFile(home)
        // The only places that turn it on are the Settings choice and the setup question's Turn on.
        assertEquals(2, Regex("AppLock\\.setPerformLA\\(true\\)").findAll(ui).count())
        assertFalse("old default-on policy stays removed", ui.contains("ENABLE_SYSTEM"))
    }

    // ---- One-time setup question ----

    @Test fun setup_question_only_for_fresh_installs_and_only_once() {
        assertEquals(AppLockSetupAsk.PENDING, AppLockSetupAsk.initialState(appRanBefore = false))
        assertEquals(AppLockSetupAsk.DONE, AppLockSetupAsk.initialState(appRanBefore = true))
        assertTrue(AppLockSetupAsk.shouldShow("pending", setupComplete = true))
        assertFalse("not during setup itself", AppLockSetupAsk.shouldShow("pending", setupComplete = false))
        assertFalse("never again after answering", AppLockSetupAsk.shouldShow("done", setupComplete = true))
        assertFalse("existing installs are not asked", AppLockSetupAsk.shouldShow(null, setupComplete = true))
    }

    @Test fun migration_decides_once_before_marking_install_as_run() {
        val m = repoFile(migrations)
        val fn = m.substringAfter("fun keylineNoteAppLockSetupAsk(").substringBefore("fun runMigrations()")
        assertTrue(fn.contains("if (prefs.keylineAppLockSetupAsk.get() != null) return"))
        assertTrue(fn.contains("prefs.lastMigratedVersionCode.get() > 0"))
        val run = m.substringAfter("fun runMigrations() {")
        assertTrue(run.indexOf("keylineNoteAppLockSetupAsk()") < run.indexOf("val lastMigration"))
        assertFalse("migration never changes the lock", fn.contains("performLA"))
    }

    @Test fun setup_question_skip_keeps_lock_off_and_is_not_asked_again() {
        var state = "pending"
        var turnOn = 0
        rule.setContent {
            KeylineTheme {
                var s by remember { mutableStateOf(state) }
                if (AppLockSetupAsk.shouldShow(s, true)) AppLockSetupAskScreen(
                    onTurnOn = { s = "done"; state = s; turnOn++ },
                    onSkip = { s = "done"; state = s },
                )
            }
        }
        rule.onNodeWithTag(AppLockSetupAsk.TAG).assertIsDisplayed()
        rule.onNodeWithTag(AppLockSetupAsk.SKIP_TAG).assertIsDisplayed().performClick()
        rule.onNodeWithTag(AppLockSetupAsk.TAG).assertDoesNotExist()
        assertEquals("done", state)
        assertEquals(0, turnOn)
        assertFalse(AppLockSetupAsk.shouldShow(state, true))
    }

    @Test fun setup_question_turn_on_is_an_equal_choice() {
        var turnedOn = false
        rule.setContent {
            KeylineTheme { AppLockSetupAskScreen(onTurnOn = { turnedOn = true }, onSkip = {}) }
        }
        val on = rule.onNodeWithTag(AppLockSetupAsk.TURN_ON_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val skip = rule.onNodeWithTag(AppLockSetupAsk.SKIP_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals("same width", on.width, skip.width, 0.5f)
        assertEquals("same height", on.height, skip.height, 0.5f)
        rule.onNodeWithTag(AppLockSetupAsk.TURN_ON_TAG).performClick()
        assertTrue(turnedOn)
    }

    @Test fun setup_question_copy_is_short_and_plain() {
        assertEquals("Turn on", AppLockSetupAsk.TURN_ON)
        assertEquals("Skip", AppLockSetupAsk.SKIP)
        assertTrue(AppLockSetupAsk.BODY.length < 120)
        assertFalse(AppLockSetupAsk.BODY.contains("biometric", ignoreCase = true))
    }

    @Test fun home_marks_question_done_before_acting_and_skip_never_enables_lock() {
        val ui = repoFile(home)
        val block = ui.substringAfter("One-time App lock question").substringBefore("if (hideIpPrompt) KeylineTheme")
        assertTrue(block.contains("onSkip = { answered() }"))
        val turnOn = block.substringAfter("onTurnOn = {").substringBefore("onSkip")
        assertTrue(turnOn.indexOf("answered()") < turnOn.indexOf("setPerformLA(true)"))
    }

    @Test fun setup_turn_on_uses_once_a_day_and_says_when_there_is_no_screen_lock() {
        val ui = repoFile(home)
        val block = ui.substringAfter("One-time App lock question").substringBefore("if (hideIpPrompt) KeylineTheme")
        val turnOn = block.substringAfter("onTurnOn = {").substringBefore("onSkip")
        assertTrue("Dec 1: Once a day is the default when turning App lock on", turnOn.contains("laLockDelay.set(BioUnlockCopy.ONCE_A_DAY_SEC)"))
        assertFalse(turnOn.contains("EVERY_OPEN_SEC"))
        assertTrue("no screen lock shows the existing plain message", turnOn.contains("appLockSetupNoCredential = true"))
        assertTrue(block.contains("if (appLockSetupNoCredential) KeylineTheme {") && block.contains("BioUnlockNoCredentialDialog(onOk = { appLockSetupNoCredential = false })"))
        assertEquals("Set a screen lock first", BioUnlockCopy.NO_CREDENTIAL_TITLE)
    }
}
