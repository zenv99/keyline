package pc.android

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
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.ui.PcTheme
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * 2.2.25 fixes:
 * 1. Port-in (lnp) feature-not-implemented -> guided temporary-number flow (never raw feature-not-implemented).
 * 2. Stale / no-longer-available selected number detection (JmpTels.isAvailable + JmpPrefill.pickedMissing).
 * 3. Brief Name & Email note below the fields on Get a number + PhoneLinkCopy registration.
 * 4. GnJmpSignupScreen ONLINE wait/reconnect + real error mapping + resolved SOCKS proxy in JmpTels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w412dp-h915dp-xxhdpi")
class PhoneLink225FixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val sample = JmpTel("+12165550142", "(216) 555-0142", "Cleveland, OH")

    @Test fun port_in_feature_not_implemented_maps_to_temp_number_guidance() {
        val e = JmpIqException("feature-not-implemented", "feature-not-implemented")
        assertTrue(isFeatureNotImplemented("feature-not-implemented"))
        assertTrue(isFeatureNotImplemented("feature_not_implemented"))
        assertFalse(isFeatureNotImplemented("item-not-found"))

        val msg = jmpCommandError(e, JmpNodes.PORT_IN)
        assertEquals(PhoneLinkCopy.PORT_NEEDS_LINE, msg)
        assertFalse(msg.contains("feature-not-implemented", ignoreCase = true))

        // Non-port commands keep normal IQ error formatting.
        // 2.2.33 HOSS P1-12: no raw condition.
        assertFalse(jmpCommandError(e, JmpNodes.CALL_SETTINGS).contains("feature-not-implemented"))
    }

    @Test fun port_in_screen_shows_get_temp_number_button_on_feature_not_implemented() {
        var startedRegister = false
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                JmpCommandScreen(
                    title = PhoneLinkCopy.PORT_IN,
                    node = JmpNodes.PORT_IN,
                    run = { _, _, _ -> throw JmpIqException("feature-not-implemented", "feature-not-implemented") },
                    onBack = {},
                    ready = true,
                    onNeedsRegister = { startedRegister = true },
                )
            } } }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-port-get-temp").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-jmp-error").assertTextEquals(PhoneLinkCopy.PORT_NEEDS_LINE)
        rule.onNodeWithTag("kl-jmp-port-get-temp").assertTextContains(PhoneLinkCopy.GET_NUMBER).performClick()
        assertTrue(startedRegister)
    }

    @Test fun is_available_detects_present_taken_and_offline() {
        val present = JmpTels.stillListed(sample.e164, JmpNet()) { q, _, _ ->
            assertEquals("2165550", q)
            listOf(sample)
        }
        assertEquals(true, present)

        val taken = JmpTels.stillListed(sample.e164, JmpNet()) { _, _, _ ->
            listOf(JmpTel("+12165550199", "(216) 555-0199", "Cleveland, OH"))
        }
        assertEquals(false, taken)

        val empty = JmpTels.stillListed(sample.e164, JmpNet()) { _, _, _ -> emptyList() }
        assertEquals(false, empty)

        // Network errors return null (indeterminate) rather than falsely marking taken.
        val offline = JmpTels.stillListed(sample.e164, JmpNet()) { _, _, _ -> throw IOException("offline") }
        assertNull(offline)
    }

    @Test fun picked_missing_detects_jmp_unavailable_instructions_and_notes() {
        val unavailableForm = DataForm(
            type = "form",
            title = "Search Telephone Numbers",
            instructions = listOf("The JMP number +12165550142 is no longer available."),
            fields = listOf(FormField("q", FieldType.TEXT_SINGLE, "Search")),
        )
        assertTrue(JmpPrefill.pickedMissing(unavailableForm, sample.e164))

        val emptySearchForm = DataForm(
            type = "form",
            title = "Search Telephone Numbers",
            instructions = listOf("No numbers found, try another search."),
            fields = listOf(FormField("q", FieldType.TEXT_SINGLE, "Search")),
        )
        assertTrue(JmpPrefill.pickedMissing(emptySearchForm, sample.e164))

        val noteStep = listOf(CmdNote("error", "That number is not available."))
        assertTrue(JmpPrefill.pickedMissing(null, sample.e164, noteStep))

        val normalSearch = DataForm(
            type = "form",
            title = "Search Telephone Numbers",
            instructions = listOf("You can search for a telephone number you like."),
            fields = listOf(FormField("q", FieldType.TEXT_SINGLE, "Search")),
        )
        assertFalse(JmpPrefill.pickedMissing(normalSearch, sample.e164))
    }

    @Test fun socks_proxy_uses_resolved_local_address() {
        val p1 = JmpTels.socksProxy("127.0.0.1", 9050)
        assertEquals(Proxy.Type.SOCKS, p1.type())
        val a1 = p1.address() as InetSocketAddress
        assertFalse(a1.isUnresolved)
        assertEquals(9050, a1.port)

        val p2 = JmpTels.socksProxy("localhost", 9050)
        val a2 = p2.address() as InetSocketAddress
        assertFalse(a2.isUnresolved)
    }

    @Test fun gn_jmp_signup_shows_real_error() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnJmpSignupScreen(
                    tel = sample,
                    ready = true,
                    preparing = false,
                    prepareError = null,
                    onRetryPrepare = {},
                    run = { _, _, _ -> throw JmpIqException("service-unavailable", "service-unavailable") },
                    savedPayUrl = "",
                    payOpened = false,
                    onPayUrl = {},
                    onPayOpened = {},
                    onDone = {},
                    onPickAnother = {},
                    onBack = {},
                )
            } } }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-jmp-error-text").fetchSemanticsNodes().isNotEmpty() }
        // Must surface the real JMP error instead of blindly showing "Can't reach JMP. Check your connection."
        // 2.2.33 HOSS P1-12: plain error, no raw condition.
        rule.onNodeWithTag("kl-gn-jmp-error-text").assertTextEquals("JMP couldn't finish. Try again.")
    }

    @Test fun gn_jmp_signup_waits_for_online_and_reconnects_on_retry() {
        var connectCalls = 0
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnJmpSignupScreen(
                    tel = sample,
                    ready = false,
                    preparing = false,
                    prepareError = null,
                    onRetryPrepare = {},
                    run = { _, _, _ -> error("must not run while offline") },
                    savedPayUrl = "",
                    payOpened = false,
                    onPayUrl = {},
                    onPayOpened = {},
                    onDone = {},
                    onPickAnother = {},
                    onBack = {},
                    onConnect = { connectCalls++ },
                    waitTimeoutMs = 100L,
                )
            } } }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-jmp-error-text").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(connectCalls >= 1)
        val before = connectCalls
        // 2.2.33 HOSS P0-2: plain timeout card; "offline" wording when the phone has no network.
        assertTrue("timeout card", (rule.onAllNodesWithText(PhoneLinkCopy.FORM_OFFLINE).fetchSemanticsNodes().isNotEmpty() ||
            rule.onAllNodesWithText(PhoneLinkCopy.OFFLINE_PHONE).fetchSemanticsNodes().isNotEmpty() ))
        rule.onNodeWithTag("kl-gn-jmp-error-retry").performClick()
        rule.waitUntil(5_000L) { connectCalls > before }
        assertTrue(connectCalls > before)
    }

    @Test fun gn_reg_form_shows_brief_name_email_note_and_copy_registered() {
        rule.setContent {
            PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme {
                GnRegForm(
                    move = false, picked = sample, unlocked = true, working = false,
                    error = null, errorCode = null, submitted = false,
                    email = "", onEmail = {}, onSubmit = {},
                    onCode = { PhoneLinkLicense.Result.Invalid("") }, onShareLog = null,
                )
            } } }
        }
        rule.onNodeWithTag("kl-reg-name-note").assertTextEquals(PhoneLinkCopy.REG_NAME_NOTE)
        val all = PhoneLinkCopy.NEW_STRINGS
        assertTrue(PhoneLinkCopy.PORT_NEEDS_LINE in all)
        assertTrue(PhoneLinkCopy.GET_NUMBER in all)
        assertTrue(PhoneLinkCopy.REG_PICK_GONE in all)
        assertTrue(PhoneLinkCopy.REG_NAME_NOTE in all)
    }
}
