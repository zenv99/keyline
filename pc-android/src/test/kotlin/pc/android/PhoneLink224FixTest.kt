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
        assertTrue(JmpTels.searchable("OH")); assertFalse(JmpTels.searchable("ZZ")); assertFalse(JmpTels.searchable("57")); assertTrue(JmpTels.searchable("571"))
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

    @Test fun command_screen_waits_for_online_then_sends() {
        var ready by mutableStateOf(false)
        var connects = 0
        var calls = 0
        // any command that shows JMP's own instructions (Move a number here replaces them on purpose, see Keyline238Round2Test)
        val okStep = CommandStep("customer_info", "s1", CmdStatus.EXECUTING,
            DataForm("form", "Port in", listOf("Enter your number"), listOf(FormField("tel", FieldType.TEXT_SINGLE, "Phone number"))),
            emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                JmpCommandScreen("Account info", "customer_info",
                    run = { _, _, _ -> calls++; okStep },
                    onBack = {}, opener = LinkOpener {},
                    ready = ready, onConnect = { connects++ }, waitTimeoutMs = 5_000L)
            } } }
        }
        rule.waitForIdle()
        assertEquals(1, connects)
        assertEquals(0, calls)
        rule.onNodeWithTag("kl-jmp-connecting", useUnmergedTree = true).assertTextEquals(PhoneLinkCopy.CONNECTING_JMP)
        ready = true
        rule.waitUntil(5_000L) { calls == 1 }
        rule.onNodeWithTag("kl-jmp-instructions").assertExists()
    }

    @Test fun command_screen_timeout_and_retry_reconnects() {
        var ready by mutableStateOf(false)
        var connects = 0
        var calls = 0
        val okStep = CommandStep(JmpNodes.PORT_IN, "s1", CmdStatus.COMPLETED, null, listOf(CmdNote("info", "Done")), emptySet(), null, emptyList())
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                JmpCommandScreen("Move my number", JmpNodes.PORT_IN,
                    run = { _, _, _ -> calls++; okStep },
                    onBack = {}, opener = LinkOpener {},
                    ready = ready, onConnect = { connects++ }, waitTimeoutMs = 150L)
            } } }
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300L, java.util.concurrent.TimeUnit.MILLISECONDS); rule.waitForIdle()
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-error").fetchSemanticsNodes().isNotEmpty() }
        // 2.2.33 HOSS P0-2: plain timeout card; "offline" wording when the phone has no network.
        assertTrue("timeout card", (rule.onAllNodesWithText(PhoneLinkCopy.FORM_OFFLINE).fetchSemanticsNodes().isNotEmpty() ||
            rule.onAllNodesWithText(PhoneLinkCopy.OFFLINE_PHONE).fetchSemanticsNodes().isNotEmpty() ))
        assertEquals(0, calls)
        assertTrue(connects >= 1)
        val before = connects
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue("Try again triggered reconnect (connects=$connects before=$before)", connects > before)
        ready = true
        rule.waitForIdle()
        rule.waitUntil(5_000L) { calls == 1 }
        assertTrue("Try again triggered reconnect", connects > before)
    }

    @Test fun command_error_maps_real_reasons() {
        // 2.2.33 HOSS P1-12: no raw condition in customer errors.
        assertEquals("JMP couldn't finish. Try again.", jmpCommandError(JmpIqException("service-unavailable", "dropped")))
        assertEquals(PhoneLinkCopy.FORM_TIMEOUT, jmpCommandError(java.net.SocketTimeoutException("read timed out")))
        assertEquals(PhoneLinkCopy.FORM_OFFLINE, jmpCommandError(java.io.IOException("broken pipe")))
        assertEquals(PhoneLinkCopy.ST_LOCKED, jmpCommandError(IllegalStateException("locked")))
    }

    @Test fun pitch_card_and_sales_copy_render_cleanly() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                PhoneLinkPitchCard()
            } } }
        }
        rule.onNodeWithTag("kl-pl-pitch-headline").assertTextEquals(PhoneLinkCopy.PITCH_HEADLINE)
        rule.onNodeWithTag("kl-pl-pitch-sub").assertTextEquals(PhoneLinkCopy.PITCH_SUB)
        PhoneLinkCopy.PITCH_BULLETS.indices.forEach { i -> rule.onNodeWithTag("kl-pl-pitch-b$i").assertExists() }
        PhoneLinkCopy.PITCH_TABLE_ROWS.indices.forEach { i -> rule.onNodeWithTag("kl-pl-pitch-row-$i").assertExists() }
        rule.onNodeWithTag("kl-pl-pitch-total").assertTextEquals("Total with JMP: $6.99/mo.")
        // All new sales copy is registered in PhoneLinkCopy.ALL and contains no banned prices.
        assertTrue(PhoneLinkCopy.PITCH_HEADLINE in PhoneLinkCopy.ALL)
        assertTrue(PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA in PhoneLinkCopy.ALL)
        assertTrue(PhoneLinkCopy.ALL.none { it.contains("$2.99") })
    }

    @Test fun setup_footer_compact_911_and_expandable_details() {
        val opened = mutableListOf<String>()
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                JmpActivateScreen(null, {}, {}, {}, opener = LinkOpener { opened += it })
            } } }
        }
        rule.onNodeWithTag("kl-pl-no-911-text").performScrollTo().assertTextEquals(PhoneLinkCopy.NO_911_SHORT)
        rule.onNodeWithTag("kl-pl-fine-print").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-footer-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-fine-print").performScrollTo().assertTextEquals(PhoneLinkCopy.SETUP_FINE_PRINT)
        rule.onNodeWithTag("kl-jmp-terms").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-privacy").performScrollTo().performClick()
        assertEquals(listOf(PhoneLinkCopy.JMP_URL, PhoneLinkCopy.JMP_PRIVACY_URL), opened)
    }
}
