package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import pc.android.ui.PcTheme
import java.io.File

/** 1.0.2: Secure Keyboard recommendation card in Settings: copy, no price, link target, dismiss. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1500dp-night-xxhdpi")
class SecureKeyboard102Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @org.junit.Before fun showHiddenCard() { pc.android.home.KeylineTeamApps.secureKeyboardForTests = true }
    @org.junit.After fun hideCardAgain() { pc.android.home.KeylineTeamApps.secureKeyboardForTests = false }
    @Test fun card_hidden_in_the_app() { assertFalse(pc.android.home.KeylineTeamApps.SHOW_SECURE_KEYBOARD) }
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun card_copy_noPrice_dismiss() {
        rule.activity.getSharedPreferences("keyline_ui", 0).edit().clear().commit()
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            KeylineTheme { KeylineSettingsTab(SettingsUi("Maya Demo", "ID +0 1111 2222 3333 4444", null, NotifChoice.values().first(), "Relays", "KeyLine 1.0.2"), SettingsActions()) }
        } } }
        rule.onNodeWithText("Is your keyboard safe?").assertExists()
        rule.onNodeWithText(KeylineTeamApps.KEYBOARD_FACT, substring = true).assertExists()
        rule.onNodeWithText("Get a secure keyboard. Don't give every keypress to Google or Apple.", substring = true).assertExists()
        rule.onAllNodesWithText("$", substring = true).assertCountEquals(0)
        assertNull(KeylineTeamApps.KEYBOARD_PRICE)
        assertEquals("", KeylineTeamApps.KEYBOARD_URL) // 2.0.2: no outside company link; card hidden in the app
        rule.onNodeWithTag("kl-set-secure-keyboard").performScrollTo()
        capture("1.0.2-secure-keyboard-card")
        rule.onNodeWithTag("kl-secure-keyboard-dismiss").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Is your keyboard safe?").assertDoesNotExist()
        assertTrue(rule.activity.getSharedPreferences("keyline_ui", 0).getBoolean(KeylineTeamApps.KEYBOARD_DISMISSED_PREF, false))
    }

    /** 1.0.2: "More from our team": real Secure Keyboard logo and A+ Social's real features (from the team's software page). */
    @Test fun team_section_logo_and_aplus_features() {
        rule.activity.getSharedPreferences("keyline_ui", 0).edit().clear().commit()
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            KeylineTheme { KeylineSettingsTab(SettingsUi("Maya Demo", "ID +0 1111 2222 3333 4444", null, NotifChoice.values().first(), "Relays", "KeyLine 1.0.2"), SettingsActions()) }
        } } }
        rule.onNodeWithContentDescription("Secure Keyboard", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Auto-translate across 20 languages", substring = true).assertExists()
        rule.onNodeWithText("No swiping, no matching", substring = true).assertExists()
        rule.onAllNodesWithText("Google Play", substring = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-set-legal").performScrollTo()
        capture("1.0.2-more-from-our-team")
    }

    /** 1.0.2: weak-signal prompt on the call screen (fictional contact). */
    @Test fun call_weak_signal_prompt() {
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            pc.android.ui.CallPreviewScreen("Maya Demo", verified = false, keyChanged = false, alert = null, onAcceptNewKey = {}, onBack = {}, initialScenario = 1, showPreviewControls = false,
                poorConnection = pc.voice.CallQualityMonitor.Reason.RECONNECTS)
        } } }
        rule.onNodeWithText("Weak signal. Send a voice message or text until it improves.", useUnmergedTree = true).assertExists()
        capture("1.0.2-call-weak-signal")
        rule.onNodeWithTag("pc-poor-switch", useUnmergedTree = true).assertDoesNotExist() // the owner 11:11: no button
        rule.onAllNodesWithText("Message", useUnmergedTree = true).assertCountEquals(0)
    }
}
