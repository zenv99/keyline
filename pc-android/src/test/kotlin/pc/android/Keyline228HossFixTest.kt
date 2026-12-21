
package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.GnJmpSignupScreen
import pc.android.phonelink.jmp.*
import java.io.File

/** KeyLine 2.2.28 HOSS fixes: B1 pending number, B2 move path, N1 immediate unavailable UI, N4 Fair Usage line, N5 discovery=false. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline228HossFixTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pickedB = JmpTel("+12025550100", "(202) 555-0100", "Washington, DC")

    private fun activateFor(pretty: String) = Keyline228JmpChosenNumberTest.C +
        "<actions execute='next'><next/></actions><x xmlns='jabber:x:data' type='form'><title>Activate JMP</title>" +
        "<instructions>You've selected " + pretty + " as your JMP number.\nTo activate your account, you can either deposit $15.00 to your balance or enter your referral code if you have one.</instructions>" +
        "<field var='activation_method' type='list-single' label='Activate using'><required/>" +
        "<option label='Credit Card'><value>credit_card</value></option><option label='Bitcoin'><value>bitcoin</value></option></field>" +
        "<field var='plan_name' type='list-single' label='What currency should your account balance be in?'><required/>" +
        "<option label='United States Dollars'><value>USD</value></option></field></x></command>"

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun anyText(t: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(t, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    // ---- B1 ----
    @Test fun reported_number_parsed_from_real_jmp_texts() {
        val a = JmpXml.parseCommand(activateFor("(305) 555-0142"))
        assertEquals("3055550142" to false, JmpChosenRegister.reportedNumber(a))
        val reg = JmpXml.parseCommand("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='completed'>" +
            "<note type='info'>You are already registered with JMP number +13055550142</note></command>")
        assertEquals("3055550142" to true, JmpChosenRegister.reportedNumber(reg))
        val act = JmpXml.parseCommand("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='completed'>" +
            "<note type='info'>Your JMP account has been activated as (305) 555-0142</note></command>")
        assertEquals("3055550142" to false, JmpChosenRegister.reportedNumber(act))
        assertEquals("(305) 555-0142", JmpChosenRegister.pretty10("3055550142"))
    }

    @Test fun pending_a_then_pick_b_stops_before_payment() = runBlocking {
        // JMP has pending A (+13055550142) for this account: register jumps straight past provider/search to Activate JMP for A.
        val sent = ArrayList<CmdAction?>()
        val run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { _, a, _ ->
            sent += a
            JmpXml.parseCommand(if (a == CmdAction.CANCEL) "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='canceled'/>" else activateFor("(305) 555-0142"))
        }
        val r = JmpChosenRegister.drive(run(null, null, emptyMap()), pickedB.e164) { p, a, v -> run(p, a, v) }
        assertTrue("got " + r, r is JmpChosenRegister.Result.Mismatch)
        assertEquals("3055550142", (r as JmpChosenRegister.Result.Mismatch).held)
        // same number: no mismatch
        val ok = JmpChosenRegister.drive(run(null, null, emptyMap()), "+13055550142") { p, a, v -> run(p, a, v) }
        assertTrue(ok is JmpChosenRegister.Result.Show)
    }

    @Test fun ui_pending_a_then_pick_b_shows_held_message_and_use_button() {
        var used: String? = null
        var changed = 0
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = pickedB, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { _, a, _ -> JmpXml.parseCommand(if (a == CmdAction.CANCEL) "<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='canceled'/>" else activateFor("(305) 555-0142")) },
                savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = { changed++ }, onBack = {},
                onUseHeld = { used = it })
        } }
        rule.waitUntil(10_000) { shown("kl-gn-held-text") }
        assertTrue(anyText("JMP is holding (305) 555-0142"))
        assertTrue(anyText("You picked (202) 555-0100"))
        assertFalse("payment choice must not show", shown("kl-gn-q-activation_method-credit_card"))
        rule.onNodeWithTag("kl-gn-held-use", useUnmergedTree = true).performClick()
        rule.waitUntil(5_000) { used != null }
        assertEquals("+13055550142", used)
    }

    // ---- N5: discovery=false ----
    @Test fun discovery_opt_in_is_answered_false() = runBlocking {
        val sent = ArrayList<Map<String, List<String>>>()
        var n = 0
        val run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { _, _, v ->
            sent += v; n++
            JmpXml.parseCommand(if (n == 1) Keyline228JmpChosenNumberTest.DISCOVERY else Keyline228JmpChosenNumberTest.COMPLETE)
        }
        val r = JmpChosenRegister.drive(run(null, null, emptyMap()), "+13055550142") { p, a, v -> run(p, a, v) }
        assertTrue(r is JmpChosenRegister.Result.Show)
        assertTrue((r as JmpChosenRegister.Result.Show).step.done)
        assertEquals(listOf("false"), sent[1]["allow_jid_discovery"])
    }

    // ---- N1: unavailable UI shows before cancel returns ----
    @Test fun ui_unavailable_message_shows_before_cancel_reply() {
        val cancelGate = CompletableDeferred<Unit>()
        var cancels = 0
        val run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { prev, a, v ->
            if (a == CmdAction.CANCEL) { cancels++; cancelGate.await(); JmpXml.parseCommand("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='canceled'/>") }
            else if (prev == null) JmpXml.parseCommand(Keyline228JmpChosenNumberTest.search(Keyline228JmpChosenNumberTest.GONE))
            else JmpXml.parseCommand(Keyline228JmpChosenNumberTest.search(Keyline228JmpChosenNumberTest.GONE))
        }
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = pickedB, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = run, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {})
        } }
        rule.waitUntil(10_000) { shown("kl-gn-taken") }
        assertFalse(shown("kl-gn-jmp-working"))
        rule.waitUntil(5_000) { cancels == 1 }
        assertFalse(cancelGate.isCompleted)
        cancelGate.complete(Unit)
    }

    // ---- N4: Fair Usage line shown on activation step ----
    @Test fun ui_activation_step_shows_fair_usage_line() {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = JmpTel("+13055550142", "(305) 555-0142", "Miami, FL"), ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { _, _, _ -> JmpXml.parseCommand(activateFor("(305) 555-0142")) },
                savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {})
        } }
        rule.waitUntil(10_000) { shown("kl-gn-jmp-fup") }
        assertTrue(anyText("Continuing agrees to JMP's Fair Usage Policy."))
    }

    // ---- B2: move / bring path never opens the raw register form ----
    @Test fun bring_my_number_path_never_opens_raw_register_screen() {
        val roots = listOf("src/phonelink", "../pc-android/src/phonelink").map(::File).filter { it.isDirectory }
        val entry = roots.map { File(it, "entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt") }.first { it.isFile }.readText()
        assertFalse("no raw register command screen", entry.contains("runCmd(JmpNodes.REGISTER"))
        assertTrue(entry.contains("hideBrowse = gn.hasNumber,"))
        val reg = roots.map { File(it, "kotlin/pc/android/phonelink/GnRegisterScreen.kt") }.first { it.isFile }.readText()
        assertFalse("move mode must also need a picked temporary number", reg.contains("!move && picked == null"))
    }
}
