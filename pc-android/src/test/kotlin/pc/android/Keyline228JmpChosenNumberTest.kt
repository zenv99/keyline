
package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.jivesoftware.smack.packet.IQ
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.jxmpp.jid.impl.JidCreate
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.GnJmpSignupScreen
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.jmp.*

/**
 * KeyLine 2.2.28: the number picked in KeyLine is carried through Cheogram's + JMP's register command.
 * Forms copied from source: cheogram ConfigureDirectMessageRoute.hs @1c8346d (stage1 provider choice, jidDiscoveryOptIn)
 * and sgx-jmp @f11a4a2 (forms/tn_search.rb, forms/tn_list.rb, forms/registration/activate.rb, lib/registration.rb).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline228JmpChosenNumberTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val picked = JmpTel("+13055550142", "(305) 555-0142", "Miami, FL")

    companion object {
        const val C = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='executing'>"
        /** Cheogram stage1: provider choice. */
        const val PROVIDER = C + "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'><title>Register</title>" +
            "<field type='list-single' var='gateway-jid' label='Choose a phone number provider'><value>jmp.chat</value>" +
            "<option label='JMP'><value>jmp.chat</value></option><option label='Vonage SGX'><value>vonage.sgx.soprani.ca</value></option>" +
            "<option label='Twilio SGX'><value>twilio.sgx.soprani.ca</value></option></field>" +
            "<field type='hidden' var='http://jabber.org/protocol/commands#actions' label='Action'><value>next</value>" +
            "<option label='Next'><value>next</value></option><option label='No thanks'><value>cancel</value></option></field></x></command>"
        /** sgx-jmp tn_search.rb, exactly as sent (the "Action" list-single is the field Zen saw). */
        fun search(error: String? = null) = C + "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'>" +
            "<title>Search Telephone Numbers</title><instructions>" +
            (error ?: "You can search for a telephone number you like, for example by an area code (like 810) or a state code (like MI).") +
            "</instructions><field var='q' type='text-single' label='Search Telephone Numbers'><desc>Enter one of: area code; zip or postal code</desc></field>" +
            "<field label='Action' type='list-single' var='http://jabber.org/protocol/commands#actions'><value>next</value>" +
            "<option label='Search'><value>next</value></option><option label='Just Show Me Some Numbers'><value>feelinglucky</value></option>" +
            "<option label='Just Data, Please'><value>data_only</value></option></field></x>" +
            "<set xmlns='http://jabber.org/protocol/rsm'/></command>"
        /** sgx-jmp tn_list.rb. */
        fun list(vararg nums: String) = C + "<actions execute='next'><prev/><next/></actions><x xmlns='jabber:x:data' type='form'>" +
            "<title>Choose Telephone Number</title><instructions>Please choose one of the following numbers</instructions>" +
            "<field var='tel' type='list-single' label='Telephone Number'><required/>" +
            nums.joinToString("") { "<option label='" + it + "'><value>" + it + "</value></option>" } + "</field></x></command>"
        /** sgx-jmp FinishOrStartActivation: Fair Usage note, next only. */
        const val FUP = C + "<actions execute='next'><next/></actions><note type='info'>Note: By continuing to the next step, you agree to JMP's Fair Usage Policy</note></command>"
        /** sgx-jmp forms/registration/activate.rb. */
        const val ACTIVATE = C + "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'><title>Activate JMP</title>" +
            "<instructions>You've selected (305) 555-0142 as your JMP number.\nTo activate your account, you can either deposit $15.00 to your balance or enter your referral code if you have one.</instructions>" +
            "<field var='activation_method' type='list-single' label='Activate using'><required/>" +
            "<option label='Credit Card'><value>credit_card</value></option><option label='Bitcoin'><value>bitcoin</value></option>" +
            "<option label='Referral Code'><value>code</value></option></field>" +
            "<field var='plan_name' type='list-single' label='What currency should your account balance be in?'><required/>" +
            "<option label='Canadian Dollars'><value>CAD</value></option><option label='United States Dollars'><value>USD</value></option></field>" +
            "<field var='code' type='text-single' label='Optional referral code'/></x></command>"
        /** Cheogram jidDiscoveryOptIn after JMP completes. */
        const val DISCOVERY = C + "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'><title>Jabber ID Discoverability Opt-in</title>" +
            "<field type='boolean' var='allow_jid_discovery' label='Allow others to discover your Jabber ID based on your phone number'><value>true</value></field></x></command>"
        const val COMPLETE = "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='completed'>" +
            "<note type='info'>Your JMP account has been activated as (305) 555-0142</note><note type='info'>Registration complete.</note></command>"
        const val GONE = "The JMP number (305) 555-0142 is no longer available."
    }

    /** Scripted Cheogram + sgx-jmp register command. Records every submission. */
    private class Server(
        val inList: Boolean = true,
        val inExact: Boolean = true,
        val reserveFails: Boolean = false,
        val discovery: Boolean = false,
        val startsWithProvider: Boolean = true,
    ) {
        val sent = ArrayList<Triple<CmdAction?, String?, Map<String, List<String>>>>()
        var state = "start"
        fun parse(x: String) = JmpXml.parseCommand(x)
        val run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { prev, action, v ->
            sent += Triple(action, prev?.form?.title, v)
            val reply = if (prev == null) { state = "opened"; if (startsWithProvider) PROVIDER else search() }
            else if (action == CmdAction.CANCEL) "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='canceled'/>"
            else step(action, v)
            parse(reply)
        }
        private fun step(action: CmdAction?, v: Map<String, List<String>>): String = when (state) {
            "opened" -> { state = "search"; search() }
            "search" -> {
                val q = v["q"]?.firstOrNull().orEmpty()
                when {
                    q == "3055550" -> { state = "list"; if (inList) list("+13055550142", "+13055550177") else list("+13055550177", "+13055550199") }
                    q == "+13055550142" -> if (inExact && !reserveFails) { state = "fup"; FUP } else { state = "search"; search(GONE) }
                    else -> search("No numbers found, try another search.")
                }
            }
            "list" -> if (action == CmdAction.PREV) { state = "search"; search() }
                else if (v["tel"]?.firstOrNull() in listOf("+13055550142", "+13055550177") && !reserveFails) { state = "fup"; FUP }
                else { state = "search"; search(GONE) }
            "fup" -> { state = "activate"; ACTIVATE }
            "activate" -> { state = "activate"; ACTIVATE }
            else -> COMPLETE
        }
        fun submittedQ() = sent.mapNotNull { it.third["q"]?.firstOrNull() }
    }

    private suspend fun drive(s: Server) = JmpChosenRegister.drive(s.run(null, null, emptyMap()), picked.e164) { p, a, v -> s.run(p, a, v) }

    // ---- detection ----
    @Test fun real_search_form_with_action_field_is_recognised_as_search() {
        val f = JmpXml.parseCommand(search()).form!!
        assertTrue("real tn_search form has the Action list-single", f.fields.any { it.name == JmpChosenRegister.ACTIONS_VAR && it.type == FieldType.LIST_SINGLE })
        assertTrue(JmpPrefill.isSearchStep(f))
        assertTrue(JmpChosenRegister.isSearchForm(f))
        assertTrue(JmpChosenRegister.isIntermediate(JmpXml.parseCommand(search())))
        assertTrue(JmpChosenRegister.isIntermediate(JmpXml.parseCommand(PROVIDER)))
        assertTrue(JmpChosenRegister.isIntermediate(JmpXml.parseCommand(list("+13055550142"))))
        assertFalse(JmpChosenRegister.isIntermediate(JmpXml.parseCommand(ACTIVATE)))
        assertEquals("gateway-jid" to "jmp.chat", JmpPrefill.providerChoice(JmpXml.parseCommand(PROVIDER).form))
    }

    // ---- happy path ----
    @Test fun happy_path_provider_search_list_reserve_payment_step() = runBlocking {
        val s = Server()
        val r = drive(s)
        assertTrue("got " + r, r is JmpChosenRegister.Result.Show)
        val step = (r as JmpChosenRegister.Result.Show).step
        assertEquals("Activate JMP", step.form?.title)
        assertEquals(listOf("3055550"), s.submittedQ())
        assertTrue(s.sent.any { it.third["gateway-jid"] == listOf("jmp.chat") })
        assertTrue(s.sent.any { it.third["tel"] == listOf("+13055550142") })
        // the Action field is sent as "next" (Search), never feelinglucky / data_only
        assertTrue(s.sent.filter { it.third.containsKey("q") }.all { it.third[JmpChosenRegister.ACTIONS_VAR] == listOf("next") })
    }

    @Test fun happy_path_when_cheogram_goes_straight_to_jmp_search() = runBlocking {
        val s = Server(startsWithProvider = false)
        val r = drive(s)
        assertEquals("Activate JMP", (r as JmpChosenRegister.Result.Show).step.form?.title)
    }

    @Test fun picked_number_not_in_prefix_list_uses_exact_plus1_number() = runBlocking {
        val s = Server(inList = false)
        val r = drive(s)
        assertEquals("Activate JMP", (r as JmpChosenRegister.Result.Show).step.form?.title)
        assertEquals(listOf("3055550", "+13055550142"), s.submittedQ())
        assertTrue(s.sent.any { it.first == CmdAction.PREV })
    }

    // ---- unavailable ----
    @Test fun unavailable_everywhere_is_taken_and_never_shows_search() = runBlocking {
        val s = Server(inList = false, inExact = false)
        val r = drive(s)
        assertTrue("got " + r, r is JmpChosenRegister.Result.Taken)
        assertEquals(listOf("3055550", "+13055550142"), s.submittedQ())
    }

    @Test fun reserve_fails_after_choosing_from_list_is_taken() = runBlocking {
        val s = Server(reserveFails = true)
        val r = drive(s)
        assertTrue("got " + r, r is JmpChosenRegister.Result.Taken)
    }

    @Test fun unavailable_then_new_number_succeeds_without_loop() = runBlocking {
        val bad = Server(inList = false, inExact = false)
        assertTrue(drive(bad) is JmpChosenRegister.Result.Taken)
        val good = Server()
        val r = JmpChosenRegister.drive(good.run(null, null, emptyMap()), "+13055550177", ) { p, a, v -> good.run(p, a, v) }
        // 177 is in the list for the good server
        assertEquals("Activate JMP", (r as JmpChosenRegister.Result.Show).step.form?.title)
        assertTrue(good.sent.any { it.third["tel"] == listOf("+13055550177") })
    }

    // ---- UI ----
    private fun show(s: Server, onPick: () -> Unit = {}, onDone: () -> Unit = {}) {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = picked, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = s.run, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = onDone,
                onPickAnother = onPick, onBack = {})
        } }
    }
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun anyText(t: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(t, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun ui_happy_path_goes_straight_to_payment_choice_no_action_page() {
        val s = Server()
        show(s)
        rule.waitUntil(10_000) { shown("kl-gn-q-activation_method-credit_card") }
        assertFalse("Action page must never show", anyText("You can search for a telephone number"))
        assertFalse(anyText("Action"))
        assertFalse(anyText("Choose a phone number provider"))
        assertFalse(shown("kl-gn-taken"))
    }

    @Test fun ui_unavailable_shows_short_message_and_pick_another_returns_to_picker() {
        var picks = 0
        val s = Server(inList = false, inExact = false)
        show(s, onPick = { picks++ })
        rule.waitUntil(10_000) { shown("kl-gn-taken") }
        rule.onNodeWithTag("kl-gn-taken-text", useUnmergedTree = true).assertTextEquals("That number is no longer available. Pick another.")
        assertFalse(anyText("You can search for a telephone number"))
        assertFalse(anyText("Action"))
        assertFalse(anyText("The JMP number"))
        rule.onNodeWithTag("kl-gn-taken-retry", useUnmergedTree = true).performClick()
        rule.waitUntil(5_000) { picks == 1 }
        assertTrue(s.sent.any { it.first == CmdAction.CANCEL })
    }

    @Test fun ui_preview_of_raw_search_form_is_not_shown_raw() {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = picked, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { _, _, _ -> error("no call") }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                onPickAnother = {}, onBack = {}, previewStep = JmpXml.parseCommand(search()))
        } }
        rule.waitUntil(5_000) { shown("kl-gn-taken") }
        assertFalse(anyText("You can search for a telephone number"))
    }

    // ---- HOSS 2.2.27 hygiene N2 ----
    @Test fun authenticated_reply_filter_rejects_missing_from() {
        SmackJmpTransport.setup(null)
        val req = RawIq.request("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register'/>")
            .apply { to = JidCreate.from("cheogram.com"); type = IQ.Type.set }
        val noFrom = IQ.createResultIQ(req) as IQ
        noFrom.from = null
        assertFalse(SmackJmpRegistrar.replyFilter(req, allowNoFrom = false).accept(noFrom))
        assertTrue(SmackJmpRegistrar.replyFilter(req).accept(noFrom))
        val ok = IQ.createResultIQ(req) as IQ
        ok.from = JidCreate.from("cheogram.com/CHEOGRAM%jabber:iq:register")
        assertTrue(SmackJmpRegistrar.replyFilter(req, allowNoFrom = false).accept(ok))
    }
}

