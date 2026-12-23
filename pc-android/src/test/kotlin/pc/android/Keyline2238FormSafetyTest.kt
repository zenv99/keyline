package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/**
 * KeyLine 2.2.38 form safety: a reconnect only ever repeats the first load, nothing is sent without a tap, a submit that may
 * have reached JMP is never resent by itself, and what the user typed survives a reconnect. Deterministic: fake run and ready.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline2238FormSafetyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val noop = LinkOpener { }
    private val MAYBE_TAG = "kl-jmp-may-have-sent"
    private val GN_MAYBE_TAG = "kl-gn-may-have-sent"

    private val lnpForm = CommandStep(JmpNodes.PORT_IN, "p1", CmdStatus.EXECUTING,
        DataForm("form", "Bring your own number to JMP", listOf("x"), listOf(FormField("BillingTelephoneNumber", FieldType.TEXT_SINGLE, "Phone number", required = true))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** Moves the paused main looper (where the screen's delays and coroutines run) forward, then lets compose settle. */
    private fun pump(ms: Long = 300L) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); rule.waitForIdle() }
    private fun settle() { repeat(3) { pump(300L); rule.mainClock.advanceTimeBy(300) } }

    /** Records every call as (prev != null, action). A "submit" is a call with a form loaded and a NEXT/COMPLETE action. */
    private class Fake(val form: CommandStep) {
        val calls = ArrayList<Pair<Boolean, CmdAction?>>()
        @Volatile var failMode: String? = null     // "drop" = IOException, "reject" = JMP error reply
        @Volatile var gate: CompletableDeferred<Unit>? = null
        val submits get() = calls.count { it.first && (it.second == CmdAction.NEXT || it.second == CmdAction.COMPLETE) }
        val loads get() = calls.count { !it.first }
        suspend fun run(prev: CommandStep?, a: CmdAction?, v: Map<String, List<String>>): CommandStep {
            calls += (prev != null) to a
            if (prev != null && (a == CmdAction.NEXT || a == CmdAction.COMPLETE)) {
                gate?.await()
                when (failMode) {
                    "drop" -> throw java.io.IOException("connection lost")
                    "reject" -> throw JmpIqException("service-unavailable", "x")
                }
            }
            if (a == CmdAction.CANCEL) return CommandStep(form.node, form.sessionId, CmdStatus.CANCELED, null, emptyList(), emptySet(), null, emptyList())
            return form
        }
    }

    private var ready by mutableStateOf(true)
    private var connects = 0

    private fun cmd(f: Fake, waitMs: Long, node: String = JmpNodes.PORT_IN) {
        rule.setContent { KeylineTheme {
            JmpCommandScreen("Move", node, { p, a, v -> f.run(p, a, v) }, {}, noop, ready = ready, onConnect = { connects++ }, waitTimeoutMs = waitMs)
        } }
    }
    private val num = "kl-jmp-f-BillingTelephoneNumber"
    private fun typeNumber() { rule.onNodeWithTag(num).performScrollTo().performTextInput("2165550142") }
    private fun loaded(f: Fake) { rule.waitUntil(5_000) { f.loads == 1 && shown("kl-jmp-primary") }; rule.waitForIdle() }
    private fun dropAndTimeout() { ready = false; rule.waitUntil(5_000) { shown("kl-jmp-error") } }

    @Test fun filled_form_long_drop_and_reconnect_sends_nothing_and_keeps_values() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        dropAndTimeout()
        ready = true; settle()
        assertEquals("nothing may be sent by a reconnect", 0, f.submits)
        assertEquals(1, f.loads)
        rule.onNodeWithTag(num).assertTextContains("2165550142")
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        assertFalse("the connection error clears", shown("kl-jmp-error"))
        assertFalse("nothing was submitted, so no warning", shown(MAYBE_TAG))
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals("a tap submits exactly once", 1, f.submits)
    }

    @Test fun short_drop_with_form_loaded_leaves_button_usable_and_sends_nothing() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 60_000L); loaded(f); typeNumber()
        ready = false; settle(); ready = true; settle()
        assertEquals(0, f.submits); assertEquals(1, f.loads)
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        rule.onNodeWithTag(num).assertTextContains("2165550142")
        assertFalse(shown("kl-jmp-error")); assertFalse(shown(MAYBE_TAG))
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals(1, f.submits)
    }

    @Test fun drop_before_first_load_loads_once_on_reconnect() {
        ready = false; connects = 0; val f = Fake(lnpForm); cmd(f, 150L)
        rule.waitUntil(5_000) { shown("kl-jmp-error") }
        assertEquals(0, f.calls.size)
        ready = true; settle()
        assertEquals("one load on reconnect, calls=" + f.calls, 1, f.loads); assertEquals(1, f.calls.size); assertEquals(0, f.submits)
        assertTrue(shown("kl-jmp-primary"))
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
    }

    @Test fun short_drop_before_first_load_loads_once() {
        ready = false; connects = 0; val f = Fake(lnpForm); cmd(f, 60_000L); settle()
        assertEquals(0, f.calls.size)
        ready = true; rule.waitUntil(5_000) { f.loads == 1 && shown("kl-jmp-primary") }; settle()
        assertEquals(1, f.calls.size)
    }

    @Test fun lost_submit_is_not_resent_on_reconnect_and_warns_before_a_second_send() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        f.failMode = "drop"
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick()
        rule.waitUntil(5_000) { shown("kl-jmp-error") }
        assertEquals(1, f.submits)
        rule.onNodeWithTag(MAYBE_TAG).assertExists()
        // the connection drops further and comes back: still no automatic send
        dropAndTimeout(); ready = true; settle()
        assertEquals("not resent", 1, f.submits)
        rule.onNodeWithTag(MAYBE_TAG).assertExists()
        rule.onNodeWithTag(num).assertTextContains("2165550142")
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        // a deliberate tap sends it again, exactly once
        f.failMode = null
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals(2, f.submits)
    }

    @Test fun try_again_after_a_lost_submit_returns_to_the_form_and_does_not_send() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        f.failMode = "drop"
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick()
        rule.waitUntil(5_000) { shown("kl-jmp-error") }
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle()
        assertEquals("Try again must not send the submit twice", 1, f.submits)
        assertFalse(shown("kl-jmp-error"))
        rule.onNodeWithTag(MAYBE_TAG).assertExists()
        rule.onNodeWithTag(num).assertTextContains("2165550142")
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
    }

    @Test fun try_again_after_a_jmp_error_reply_returns_to_the_form_without_sending() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        f.failMode = "reject"
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick()
        rule.waitUntil(5_000) { shown("kl-jmp-error") }
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle()
        assertEquals(1, f.submits)
        assertFalse(shown("kl-jmp-error"))
        rule.onNodeWithTag(num).assertTextContains("2165550142")
    }

    @Test fun try_again_after_a_connection_error_with_a_form_loaded_reconnects_then_waits_for_a_tap() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        dropAndTimeout()
        val before = connects
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle()
        assertTrue("reconnect asked", connects > before)
        ready = true; settle()
        assertEquals(0, f.submits); assertEquals(1, f.loads)
        rule.onNodeWithTag(num).assertTextContains("2165550142")
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
    }

    @Test fun try_again_after_a_connection_error_with_a_form_loaded_while_online_only_returns_to_the_form() {
        // ready comes back during the same frame the error is shown: Try again, if it is still there, must not send.
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f); typeNumber()
        dropAndTimeout(); ready = true; settle()
        if (shown("kl-jmp-retry")) { rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle() }
        assertEquals(0, f.submits)
    }

    @Test fun try_again_before_the_first_load_loads_once() {
        ready = false; connects = 0; val f = Fake(lnpForm); cmd(f, 150L)
        rule.waitUntil(5_000) { shown("kl-jmp-error") }
        ready = true; settle()
        assertEquals(1, f.loads); assertEquals(0, f.submits)
    }

    @Test fun no_second_submit_while_one_is_in_flight() {
        ready = true; connects = 0; val f = Fake(lnpForm); f.gate = CompletableDeferred(); cmd(f, 150L); loaded(f); typeNumber()
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick()
        rule.waitUntil(5_000) { f.submits == 1 }
        // a drop and a timeout while the request is out must not unlock the button
        dropAndTimeout(); ready = true; settle()
        rule.onNodeWithTag("kl-jmp-primary").assertIsNotEnabled()
        assertEquals(1, f.submits)
        f.gate!!.complete(Unit); settle()
        assertEquals(1, f.submits)
    }

    @Test fun empty_required_fields_reconnect_shows_no_missing_warning_and_sends_nothing() {
        ready = true; connects = 0; val f = Fake(lnpForm); cmd(f, 150L); loaded(f)
        dropAndTimeout(); ready = true; settle()
        assertEquals(0, f.submits); assertEquals(1, f.loads)
        assertFalse("nobody tapped submit, so no missing warning", shown("kl-jmp-missing"))
        assertFalse(shown("kl-jmp-error"))
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        // a tap with the required field empty is the user's own and does show the warning, still without sending
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertTrue(shown("kl-jmp-missing")); assertEquals(0, f.submits)
    }

    private val confirm = CommandStep(JmpNodes.PORT_IN, "p2", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Confirm replacing the current JMP number.")), setOf(CmdAction.COMPLETE), CmdAction.COMPLETE, emptyList())

    @Test fun confirm_step_with_no_required_fields_is_never_sent_on_reconnect() {
        ready = true; connects = 0; val f = Fake(confirm); cmd(f, 150L); loaded(f)
        dropAndTimeout(); ready = true; settle()
        assertEquals("a confirm step must wait for a tap", 0, f.submits)
        assertFalse(shown("kl-jmp-error"))
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        // short drop too
        ready = false; settle(); ready = true; settle()
        assertEquals(0, f.submits)
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals("a tap sends it exactly once", 1, f.submits)
    }

    @Test fun confirm_step_try_again_after_a_connection_error_does_not_send() {
        ready = true; connects = 0; val f = Fake(confirm); cmd(f, 150L); loaded(f)
        dropAndTimeout()
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle()
        ready = true; settle()
        if (shown("kl-jmp-retry")) { rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle() }
        assertEquals(0, f.submits)
    }

    @Test fun confirm_step_lost_submit_is_not_resent_and_warns() {
        ready = true; connects = 0; val f = Fake(confirm); cmd(f, 150L); loaded(f)
        f.failMode = "drop"
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals(1, f.submits); assertTrue(shown(MAYBE_TAG))
        ready = false; settle(); ready = true; settle()
        if (shown("kl-jmp-retry")) { rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); settle() }
        assertEquals(1, f.submits); assertTrue(shown(MAYBE_TAG))
    }

    // Every account command goes through the same screen (PhoneLinkEntry.kt: top ups, cards, plan, billing, 2nd line, Cancel Account).
    private val topUpForm = CommandStep("top up", "t1", CmdStatus.EXECUTING,
        DataForm("form", "Add credit", listOf("x"), listOf(FormField("amount", FieldType.TEXT_SINGLE, "Amount", required = true))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    private fun everyCommandNeverSendsOnReconnect(node: String, step: CommandStep): Fake {
        ready = true; connects = 0; val f = Fake(step); cmd(f, 150L, node); loaded(f)
        dropAndTimeout(); ready = true; settle()
        assertEquals(node + ": long drop then reconnect must not send", 0, f.submits); assertEquals(1, f.loads)
        assertFalse(shown("kl-jmp-error"))
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        ready = false; settle(); ready = true; settle()
        assertEquals(node + ": short drop then reconnect must not send", 0, f.submits)
        rule.onNodeWithTag("kl-jmp-primary").assertIsEnabled()
        return f
    }

    @Test fun terminate_account_is_never_sent_on_reconnect() {
        val f = everyCommandNeverSendsOnReconnect("terminate account", confirm)
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals("only a tap sends it, once", 1, f.submits)
    }

    @Test fun top_up_is_never_sent_on_reconnect() {
        everyCommandNeverSendsOnReconnect("top up", topUpForm)
    }

    @Test fun top_up_lost_submit_is_not_resent_after_a_long_drop() {
        ready = true; connects = 0; val f = Fake(topUpForm); cmd(f, 150L, "top up"); loaded(f)
        rule.onNodeWithTag("kl-jmp-f-amount").performScrollTo().performTextInput("20")
        f.failMode = "drop"
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); settle()
        assertEquals(1, f.submits); assertTrue(shown(MAYBE_TAG))
        dropAndTimeout(); ready = true; settle()
        assertEquals(1, f.submits)
        rule.onNodeWithTag("kl-jmp-f-amount").assertTextContains("20")
    }

    // ---- Get a number (GnJmpSignupScreen) ----
    private val tel = JmpTel("+13055550142", "(305) 555-0142", "Miami, FL")
    private fun activate() = Keyline228JmpChosenNumberTest.C +
        "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'><title>Activate JMP</title>" +
        "<instructions>You've selected (305) 555-0142 as your JMP number.\nTo activate your account, you can either deposit $15.00 to your balance or enter your referral code if you have one.</instructions>" +
        "<field var='activation_method' type='list-single' label='Activate using'><required/>" +
        "<option label='Credit Card'><value>credit_card</value></option><option label='Bitcoin'><value>bitcoin</value></option></field>" +
        "<field var='plan_name' type='list-single' label='What currency should your account balance be in?'><required/>" +
        "<option label='United States Dollars'><value>USD</value></option></field></x></command>"
    private val gnStep get() = JmpXml.parseCommand(activate())

    private fun gn(f: Fake, waitMs: Long) {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = tel, ready = ready, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { p, a, v -> f.run(p, a, v) }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, onConnect = { connects++ }, waitTimeoutMs = waitMs)
        } }
    }
    private fun gnLoaded(f: Fake) { rule.waitUntil(5_000) { f.loads >= 1 && shown("kl-gn-q-activation_method-credit_card") }; rule.waitForIdle() }
    private fun gnSubmit() {
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card", useUnmergedTree = true).performScrollTo().performClick()
        rule.waitUntil(5_000) { shown("kl-gn-q-plan_name-USD") || shown("kl-gn-jmp-error") }
        if (shown("kl-gn-q-plan_name-USD")) rule.onNodeWithTag("kl-gn-q-plan_name-USD", useUnmergedTree = true).performScrollTo().performClick()
    }
    private fun gnDrop() { ready = false; rule.waitUntil(5_000) { shown("kl-gn-jmp-error") } }

    @Test fun gn_long_drop_with_a_form_loaded_sends_nothing_and_keeps_the_answers() {
        ready = true; connects = 0; val f = Fake(gnStep); gn(f, 150L); gnLoaded(f)
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card", useUnmergedTree = true).performScrollTo().performClick()
        rule.waitUntil(5_000) { shown("kl-gn-q-plan_name-USD") }
        gnDrop(); ready = true; settle()
        assertEquals(0, f.submits)
        // still on the second question (the answer to the first was kept)
        assertTrue(shown("kl-gn-q-plan_name-USD"))
        if (shown("kl-gn-jmp-error-retry")) { rule.onNodeWithTag("kl-gn-jmp-error-retry", useUnmergedTree = true).performScrollTo().performClick(); settle() }
        assertEquals(0, f.submits)
        assertFalse(shown(GN_MAYBE_TAG))
    }

    @Test fun gn_try_again_after_a_connection_error_goes_back_to_the_form_without_sending() {
        ready = true; connects = 0; val f = Fake(gnStep); gn(f, 150L); gnLoaded(f)
        gnDrop()
        rule.onNodeWithTag("kl-gn-jmp-error-retry", useUnmergedTree = true).performScrollTo().performClick(); settle()
        ready = true; settle()
        if (shown("kl-gn-jmp-error-retry")) { rule.onNodeWithTag("kl-gn-jmp-error-retry", useUnmergedTree = true).performScrollTo().performClick(); settle() }
        assertEquals("Try again must not submit the form", 0, f.submits)
        assertEquals(1, f.loads)
    }

    @Test fun gn_drop_before_the_first_load_loads_once() {
        ready = false; connects = 0; val f = Fake(gnStep); gn(f, 150L)
        rule.waitUntil(5_000) { shown("kl-gn-jmp-error") }
        assertEquals(0, f.calls.size)
        ready = true; settle()
        assertEquals(1, f.loads); assertEquals(1, f.calls.size); assertTrue(shown("kl-gn-q-activation_method-credit_card"))
    }

    @Test fun gn_lost_submit_is_not_resent_by_reconnect_or_try_again_and_warns() {
        ready = true; connects = 0; val f = Fake(gnStep); gn(f, 150L); gnLoaded(f)
        f.failMode = "drop"; gnSubmit()
        rule.waitUntil(5_000) { shown("kl-gn-jmp-error") }
        assertEquals(1, f.submits)
        assertTrue("warning before a second send", shown(GN_MAYBE_TAG))
        ready = false; settle(); ready = true; settle()
        assertEquals("reconnect must not resend", 1, f.submits)
        if (shown("kl-gn-jmp-error-retry")) { rule.onNodeWithTag("kl-gn-jmp-error-retry", useUnmergedTree = true).performScrollTo().performClick(); settle() }
        assertEquals("Try again must not resend", 1, f.submits)
        assertTrue(shown(GN_MAYBE_TAG))
        assertTrue("back on the form", shown("kl-gn-q-plan_name-USD") || shown("kl-gn-q-activation_method-credit_card"))
        // a deliberate answer sends once more
        f.failMode = null
        if (shown("kl-gn-q-activation_method-credit_card")) gnSubmit() else rule.onNodeWithTag("kl-gn-q-plan_name-USD", useUnmergedTree = true).performScrollTo().performClick()
        settle()
        assertEquals(2, f.submits)
    }

    @Test fun gn_jmp_error_reply_then_try_again_sends_nothing() {
        ready = true; connects = 0; val f = Fake(gnStep); gn(f, 150L); gnLoaded(f)
        f.failMode = "reject"; gnSubmit()
        rule.waitUntil(5_000) { shown("kl-gn-jmp-error") }
        f.failMode = null
        rule.onNodeWithTag("kl-gn-jmp-error-retry", useUnmergedTree = true).performScrollTo().performClick(); settle()
        assertEquals("Try again must not resubmit", 1, f.submits)
    }
}
