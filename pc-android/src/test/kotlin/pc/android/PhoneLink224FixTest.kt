package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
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
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme

/** 2.2.24: state-code search, JMP HTTP errors, "Change" on the selected number, no Return in port-in number fields. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class PhoneLink224FixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val sample = listOf(JmpTel("+12165550142", "(216) 555-0142", "Cleveland, OH"), JmpTel("+16145550187", "(614) 555-0187", "Columbus, OH"))

    @Test fun state_codes_are_fetchable_typed_text_keeps_3() {
        assertTrue(JmpTels.fetchable("OH")); assertTrue(JmpTels.fetchable("CA")); assertTrue(JmpTels.fetchable("oh")); assertTrue(JmpTels.fetchable("ON"))
        assertFalse(JmpTels.fetchable("ZZ")); assertFalse(JmpTels.fetchable("5"))
        assertTrue(JmpTels.fetchable("571"))
        // Free-typed queries still need 3+ characters.
        assertFalse(JmpTels.searchable("OH")); assertFalse(JmpTels.searchable("57")); assertTrue(JmpTels.searchable("571"))
    }

    @Test fun state_tap_asks_jmp_and_lists_numbers() {
        var asked: String? = null
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnPickScreen(
                    search = { q -> asked = q; if (JmpTels.fetchable(q)) sample else emptyList() }, country = "US", region = "OH", areaCode = "",
                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                )
            } } }
        }
        rule.waitUntil(5_000L) { asked != null }
        assertEquals("OH", asked)
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-count").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-none").assertDoesNotExist()
    }

    @Test fun non_200_throws_instead_of_empty() {
        JmpTels.checkStatus(200)
        for (code in listOf(301, 403, 404, 429, 500, 503)) {
            try { JmpTels.checkStatus(code); fail("HTTP $code should throw") } catch (e: java.io.IOException) { }
        }
    }

    @Test fun change_clears_selected_number() {
        var picked by mutableStateOf<JmpTel?>(sample[0])
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnRegForm(move = false, picked = picked, unlocked = true, working = false, error = null, errorCode = null, submitted = false,
                    email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("") }, onShareLog = null,
                    onChangeNumber = { picked = null })
            } } }
        }
        rule.onNodeWithTag("kl-reg-selected").assertTextEquals("Selected: (216) 555-0142")
        rule.onNodeWithTag("kl-reg-change").assertTextEquals("Change").performClick()
        rule.waitForIdle()
        assertNull(picked)
        rule.onNodeWithTag("kl-reg-selected").assertTextEquals(REG_PICK_FIRST)
        rule.onNodeWithTag("kl-reg-change").assertDoesNotExist()
    }

    @Test fun port_in_number_drops_newlines() {
        assertEquals("2165550142", regOneLine("2165550142\n"))
        assertEquals("2165550142", regOneLine("216\r\n555\n0142"))
        GnRegMemory.clear()
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnRegForm(move = true, picked = null, unlocked = true, working = false, error = null, errorCode = null, submitted = false,
                    email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("") }, onShareLog = null)
            } } }
        }
        rule.onNodeWithTag("kl-reg-move-tel").performTextInput("2165550142\n")
        rule.waitForIdle()
        assertEquals("2165550142", GnRegMemory.moveTel)
        GnRegMemory.clear()
    }

    @Test fun jmp_phone_fields_detected() {
        assertTrue(jmpPhoneField(FormField("tel", FieldType.TEXT_SINGLE, "Phone number")))
        assertTrue(jmpPhoneField(FormField("q", FieldType.TEXT_MULTI, "Number to port")))
        assertFalse(jmpPhoneField(FormField("email", FieldType.TEXT_SINGLE, "Email")))
        assertFalse(jmpPhoneField(FormField("jid", FieldType.JID_SINGLE, "Number")))
    }
}
