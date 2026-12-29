package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.ui.PcTheme

/** Call-screen circle: contact initials when the number has a name, a person icon otherwise, never the last two digits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-night-xhdpi")
class KeylineCallAvatarTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(names: Map<String, String>, state: JmpCall.State = JmpCall.State.FAILED) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
            CompositionLocalProvider(LocalContactNames provides names) {
                JmpCallScreen(JmpCall("s1", "+19374551032", true, state, error = if (state == JmpCall.State.FAILED) "Call failed. Check your connection and try again." else null),
                    onAccept = {}, onDecline = {}, onHangUp = {}, onMute = {}, onSpeaker = {}, onDigit = {}, onClose = {})
            }
        } } }
    }

    @Test fun named_contact_shows_initials_not_last_two_digits() {
        show(mapOf(JmpContacts.key("+19374551032") to "Dave Adams"))
        rule.onNodeWithTag("kl-jmp-call-name").assertTextEquals("Dave Adams")
        rule.onNodeWithTag("kl-jmp-call-avatar-initials").assertTextEquals("DA")
        rule.onNodeWithTag("kl-jmp-call-avatar-person").assertDoesNotExist()
        rule.onNodeWithText("32").assertDoesNotExist()
    }

    @Test fun unknown_number_shows_person_icon_not_digits() {
        show(emptyMap(), JmpCall.State.CALLING)
        rule.onNodeWithTag("kl-jmp-call-avatar-person").assertExists()
        rule.onNodeWithTag("kl-jmp-call-avatar-initials").assertDoesNotExist()
        rule.onNodeWithText("32").assertDoesNotExist()
    }

    @Test fun initials_rules() {
        assertEquals("DA", callAvatarInitials("Dave Adams"))
        assertEquals("DA", callAvatarInitials("  dave   q. adams "))
        assertEquals("D", callAvatarInitials("Dave"))
        assertEquals("AB", callAvatarInitials("(Ann) Brown"))
        assertNull(callAvatarInitials(null))
        assertNull(callAvatarInitials("   "))
        assertNull(callAvatarInitials("+1 937-451-1032"))
    }
}
