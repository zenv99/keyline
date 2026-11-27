package pc.android

import androidx.compose.runtime.*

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

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CommModeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun defaults_to_secure_comms() {
        assertEquals(CommMode.SECURE_COMMS, CommMode.DEFAULT)
        assertEquals(CommMode.SECURE_COMMS, CommModeState().mode)
        assertEquals(CommMode.SECURE_COMMS, CommMode.fromStored(null))
        assertEquals(CommMode.SECURE_COMMS, CommMode.fromStored("garbage"))
        assertEquals(CommMode.NUMBER, CommMode.fromStored("NUMBER"))
    }

    @Test fun toggle_switches_and_flags_missing_number() {
        val s = CommModeState()
        val sw = s.toggle(); assertEquals(CommMode.NUMBER, s.mode); assertTrue(sw.needsCarrierNumber)
        assertEquals(CommMode.SECURE_COMMS, s.toggle().mode)
        s.carrierNumberActive = true
        assertFalse(s.select(CommMode.NUMBER).needsCarrierNumber)
    }

    @Test fun device_key_targets_prefer_secure_comms() {
        assertEquals(CommMode.SECURE_COMMS, CommMode.forTarget(hasDeviceKey = true, hasPhoneNumber = true, carrierNumberActive = true))
        assertEquals(CommMode.NUMBER, CommMode.forTarget(false, true, true))
        assertEquals(CommMode.SECURE_COMMS, CommMode.forTarget(false, true, false))
        assertEquals(CommMode.SECURE_COMMS, CommMode.forTarget(false, false, true))
        val s = CommModeState(CommMode.NUMBER, carrierNumberActive = true)
        assertEquals(CommMode.SECURE_COMMS, s.autoSelectFor(hasDeviceKey = true, hasPhoneNumber = true)); assertEquals(CommMode.SECURE_COMMS, s.mode)
    }

    @Test fun labels_and_metadata() {
        val sc = CommMode.SECURE_COMMS; val n = CommMode.NUMBER
        assertEquals("SecureComms · Device keys · No carrier metadata", sc.caption)
        assertEquals("Number · Carrier network · Metadata visible to carrier", n.caption)
        assertTrue(sc.isEncrypted); assertFalse(sc.carrierMetadataVisible); assertFalse(sc.usesPhoneNumber)
        assertFalse(n.isEncrypted); assertTrue(n.carrierMetadataVisible); assertTrue(n.usesPhoneNumber)
        assertEquals(CommModeIcon.SHIELD_LOCK, sc.icon); assertEquals(CommModeIcon.PHONE_SIM, n.icon)
        assertNotEquals(sc.colorArgb, n.colorArgb)
        assertEquals("Secure call", sc.callCta); assertEquals("Call via number", n.callCta)
    }

    @Test fun one_tap_toggle_updates_ui_and_guides_to_numbers() {
        var mode by mutableStateOf(CommMode.SECURE_COMMS)
        var openedNumbers = 0
        rule.setContent { KeylineTheme {
            CommModeBar(mode, { mode = it }, carrierNumberActive = false, onOpenNumbers = { openedNumbers++ }, surfaceHint = "Calls: " + mode.callCta)
        } }
        rule.onNodeWithTag("kl-commmode-caption").assertTextEquals(CommMode.SECURE_COMMS.caption)
        rule.onNodeWithTag("kl-commmode-number").performClick()
        rule.onNodeWithTag("kl-commmode-caption").assertTextEquals(CommMode.NUMBER.caption)
        rule.onNodeWithTag("kl-commmode-notice").assertTextEquals(CommMode.NUMBER.privacyNotice)
        rule.onNodeWithTag("kl-commmode-hint").assertTextEquals("Calls: Call via number")
        rule.onNodeWithTag("kl-commmode-get-number").performClick()
        assertEquals(1, openedNumbers)
    }

    @Test fun chats_show_composer_hint_and_switch_back() {
        var mode by mutableStateOf(CommMode.SECURE_COMMS)
        rule.setContent { KeylineTheme {
            CommModeBar(mode, { mode = it }, carrierNumberActive = false, onOpenNumbers = {}, surfaceHint = "Composer: " + mode.composerHint)
        } }
        rule.onNodeWithTag("kl-commmode-hint").assertTextEquals("Composer: " + CommMode.SECURE_COMMS.composerHint)
        rule.onNodeWithTag("kl-commmode-number").performClick()
        rule.onNodeWithTag("kl-commmode-hint").assertTextEquals("Composer: " + CommMode.NUMBER.composerHint)
        rule.onNodeWithTag("kl-commmode-secure_comms").performClick()
        rule.onNodeWithTag("kl-commmode-caption").assertTextEquals(CommMode.SECURE_COMMS.caption)
    }
}
