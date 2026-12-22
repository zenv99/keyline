package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.35 (vc470): Move my number replacement note, Pay JMP "Other ways to pay", Custom Tab links on JMP commands. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline235PortAndPayUxTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val tel = JmpTel("+18065550142", "(806) 555-0142", "Amarillo, TX")
    private val noop = LinkOpener { }
    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("To activate your account, deposit $15.00 to your balance."),
            listOf(FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"),
                FormOption("Bitcoin", "bitcoin"), FormOption("Mail or Interac e-Transfer", "mail"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "usd"), FormOption("CAD", "cad"))))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val payStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards?amount=15")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
    private val payStepNoPrev = payStep.copy(actions = setOf(CmdAction.NEXT))

    // ---- 1. Move my number: replacement note under MOVE_AFTER ----
    @Test fun move_screen_shows_replacement_note_under_after_line() {
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = noop) } }
        assertEquals("Moving a number replaces the starter number on this line. To keep both, add a second line (\$2.45/mo on JMP).", PhoneLinkCopy.MOVE_REPLACES)
        rule.onNodeWithTag("kl-pl-move-replaces").assertTextEquals(PhoneLinkCopy.MOVE_REPLACES)
        val after = rule.onNodeWithTag("kl-pl-move-after").fetchSemanticsNode().boundsInRoot
        val rep = rule.onNodeWithTag("kl-pl-move-replaces").fetchSemanticsNode().boundsInRoot
        val step2 = rule.onNodeWithTag("kl-pl-move-step2").fetchSemanticsNode().boundsInRoot
        assertTrue("note sits right under MOVE_AFTER", rep.top >= after.bottom && rep.bottom <= step2.top)
    }
    @Test fun move_replacement_note_stays_for_every_source() {
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = noop) } }
        for (k in listOf("textnow", "google_voice", "other", "carrier")) {
            rule.onNodeWithTag("kl-pl-from-$k").performClick(); rule.waitForIdle()
            rule.onNodeWithTag("kl-pl-move-replaces").assertTextEquals(PhoneLinkCopy.MOVE_REPLACES)
        }
    }

    // ---- 2. Pay JMP: Other ways to pay ----
    @Test fun pay_jmp_shows_other_ways_note_and_button() {
        rule.setContent { KeylineTheme { GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = { _, _, _ -> error("preview") },
            savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = payStep) } }
        assertEquals("JMP also takes Bitcoin, Interac e-Transfer (Canada), or mail-in payment.", PhoneLinkCopy.GN_PAY_JMP_OTHER_NOTE)
        assertEquals("Other ways to pay", PhoneLinkCopy.GN_PAY_JMP_OTHER_BTN)
        rule.onNodeWithTag("kl-gn-payjmp-other-note").performScrollTo().assertTextEquals(PhoneLinkCopy.GN_PAY_JMP_OTHER_NOTE)
        rule.onNodeWithTag("kl-gn-payjmp-other").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-gn-payjmp-go").assertExists()   // existing pay button untouched
    }
    @Test fun other_ways_to_pay_goes_back_to_payment_choice_keeping_number() {
        val calls = mutableListOf<CmdAction?>(); var reset = 0
        rule.setContent { KeylineTheme { GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
            run = { _, a, _ -> calls += a; activate },
            savedPayUrl = "", payOpened = true, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = { fail("must keep the picked number") }, onBack = {},
            opener = noop, payOpener = noop, previewStep = payStep, onPayReset = { reset++ }) } }
        rule.onNodeWithTag("kl-gn-payjmp-other").performScrollTo().performClick()
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-q-activation_method-credit_card").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf<CmdAction?>(CmdAction.PREV), calls)   // same JMP session, one step back
        assertEquals(1, reset)
        rule.onNodeWithTag("kl-gn-payjmp-go").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-payjmp-paid").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-jmp-number", useUnmergedTree = true).assertTextEquals("(806) 555-0142")
    }
    @Test fun other_ways_to_pay_without_previous_restarts_the_command_cleanly() {
        val calls = mutableListOf<Pair<String?, CmdAction?>>(); var reset = 0
        rule.setContent { KeylineTheme { GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
            run = { p, a, _ -> calls += (p?.sessionId to a); activate },
            savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {},
            opener = noop, payOpener = noop, previewStep = payStepNoPrev, onPayReset = { reset++ }) } }
        rule.onNodeWithTag("kl-gn-payjmp-other").performScrollTo().performClick()
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-q-activation_method-credit_card").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, reset)
        assertEquals("preview steps have no live session to cancel; a fresh command starts", listOf<Pair<String?, CmdAction?>>(null to null), calls)
        rule.onNodeWithTag("kl-gn-payjmp-other").assertDoesNotExist()
    }

    // ---- 3. JMP command links: Custom Tab opener ----
    @Test fun command_link_uses_link_opener_not_in_app_sheet() {
        val linkStep = CommandStep("jabber:iq:register", "s9", CmdStatus.EXECUTING, null, emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT,
            listOf(JmpLink("https://pay.jmp.chat/topup-session", "Add credit")))
        val opened = mutableListOf<String>(); val legal = mutableListOf<String>()
        rule.setContent { KeylineTheme { JmpCommandScreen("Top up", JmpNodes.REGISTER, { _, _, _ -> linkStep }, {}, { legal += it }, linkOpener = { opened += it }) } }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-open-link").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-jmp-open-link").performScrollTo().performClick()
        assertEquals(listOf("https://pay.jmp.chat/topup-session"), opened)
        assertEquals(emptyList<String>(), legal)
        assertNull(InAppPages.url.value)
    }
    @Test fun pay_tab_rejects_non_https() {
        assertFalse(PayTab.open(rule.activity, "http://pay.jmp.chat/x"))
    }
}
