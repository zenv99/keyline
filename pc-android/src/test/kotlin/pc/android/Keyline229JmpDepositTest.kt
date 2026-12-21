package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File
import java.util.Base64

/**
 * KeyLine 2.2.29: JMP's first deposit is $20.00 (confirmed live Dec 21, 2026). Both the cost summary and the JMP
 * activation / payment screens show the exact amount and what it is for, and JMP's own live amount always wins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class Keyline229JmpDepositTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val tel = JmpTel("+13055550100", "(305) 555-0100", "Miami, FL")
    private val premium = tel.copy(extra = "+$50.00")
    private val noop = LinkOpener { }

    private fun activate(amount: String) = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("You've selected (305) 555-0100 as your JMP number.\nTo activate your account, you can either deposit ${"$"}$amount to your balance or enter your referral code if you have one."),
            listOf(FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"))))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    private val payStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun anyText(t: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(t, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun signup(step: CommandStep?, t: JmpTel = tel, savedDeposit: String = "", saved: MutableList<String>? = null) {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = t, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { _, _, _ -> error("preview") }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = step,
                savedDeposit = savedDeposit, onDeposit = { saved?.add(it) })
        } }
        rule.waitForIdle()
    }

    // ---- amounts ----
    @Test fun default_deposit_is_20() {
        assertEquals(20, GetNumberCosts.JMP_DEPOSIT_DOLLARS)
        assertEquals("$20.00", GetNumberCosts.deposit(""))
        assertEquals("$70.00", GetNumberCosts.deposit("+$50.00"))
        assertEquals("$20.00", GetNumberCosts.shown(null, ""))
        assertEquals("$20.00", GetNumberCosts.shown("", ""))
    }

    @Test fun live_amount_from_jmp_wins_over_default() {
        assertEquals("$20.00", JmpGuide.depositIn("To activate your account, you can either deposit $20.00 to your balance or enter your referral code"))
        assertEquals("$25.00", JmpGuide.depositIn("deposit $25 to your balance"))
        assertEquals("$20.00", JmpGuide.depositIn(activate("20.00")))
        assertEquals("$25.00", GetNumberCosts.shown("$25.00", ""))
        assertEquals("$75.00", GetNumberCosts.shown("$75.00", "+$50.00"))
        assertNull(JmpGuide.depositIn(payStep))
    }

    @Test fun breakdown_says_what_the_deposit_is_for() {
        assertEquals(listOf("Prepaid balance paid to JMP. No activation fee.", "Covers 4 months at $4.99/mo. $0.04 left on balance."),
            GetNumberCosts.depositLines("$20.00", ""))
        assertEquals(listOf("Prepaid balance paid to JMP. No activation fee.", "$20.00 deposit + $50.00 premium number."),
            GetNumberCosts.depositLines("$70.00", "+$50.00"))
        // A live amount that is not $20.00: no "covers 4 months" claim.
        assertEquals(listOf("Prepaid balance paid to JMP. No activation fee."), GetNumberCosts.depositLines("$25.00", ""))
        assertEquals(4 * 499, 2000 - 4)
    }

    @Test fun new_copy_has_no_banned_words_or_links() {
        val banned = Regex("(?i)your number|\\bown\\b|lifetime|cheogram|https?://")
        listOf(PhoneLinkCopy.GN_COST_KEYLINE, PhoneLinkCopy.GN_COST_KEYLINE_NOTE, PhoneLinkCopy.GN_COST_JMP, PhoneLinkCopy.GN_COST_JMP_NOTE,
            PhoneLinkCopy.GN_COST_DEPOSIT, PhoneLinkCopy.GN_COST_DEPOSIT_NOTE, PhoneLinkCopy.GN_COST_COVERS).forEach {
            assertFalse("'$it'", banned.containsMatchIn(it))
        }
    }

    // ---- saved progress stays compatible (never lose a sign-up in progress on update) ----
    @Test fun old_12_part_progress_still_loads_and_live_deposit_round_trips() {
        fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
        val old = listOf("GN1", "PAY_JMP", b64("+13055550100"), b64("(305) 555-0100"), b64("Miami, FL"), b64(""), "MONTHLY", "US", "FL", "305",
            b64("https://pay.jmp.chat/x"), "1").joinToString("|")
        val p = GetNumberProgress.decode(old)!!
        assertEquals(GetNumberStep.PAY_JMP, p.step)
        assertEquals("https://pay.jmp.chat/x", p.jmpPayUrl)
        assertTrue(p.jmpPayOpened)
        assertEquals("", p.jmpDeposit)
        val q = p.copy(jmpDeposit = "$20.00")
        assertEquals(q, GetNumberProgress.decode(q.encode()))
    }

    // ---- screens ----
    @Test fun cost_summary_shows_exact_20_and_what_each_charge_is_for() {
        rule.setContent { KeylineTheme { GnCostsScreen(tel, unlocked = false, onContinue = {}, onChange = {}, onBack = {}, opener = noop) } }
        rule.waitForIdle()
        assertTrue(anyText("KeyLine Phone Link"))
        assertTrue(anyText("$2/mo or $17.99/yr"))
        assertTrue(anyText("Paid to KeyLine."))
        assertTrue(shown("kl-gn-cost-deposit"))
        assertTrue(anyText("$20.00"))
        assertTrue(anyText("Prepaid balance paid to JMP. No activation fee."))
        assertTrue(anyText("Covers 4 months at $4.99/mo. $0.04 left on balance."))
        assertFalse(anyText("$15"))
    }

    @Test fun cost_summary_premium_and_saved_live_amount() {
        rule.setContent { KeylineTheme { GnCostsScreen(premium, unlocked = false, onContinue = {}, onChange = {}, onBack = {}, opener = noop) } }
        rule.waitForIdle()
        assertTrue(anyText("$70.00"))
        assertTrue(anyText("$20.00 deposit + $50.00 premium number."))
    }

    @Test fun cost_summary_renders_saved_live_amount() {
        rule.setContent { KeylineTheme { GnCostsScreen(tel, unlocked = false, onContinue = {}, onChange = {}, onBack = {}, opener = noop, liveDeposit = "$25.00") } }
        rule.waitForIdle()
        assertTrue(anyText("$25.00"))
        assertFalse(anyText("$20.00"))
    }

    @Test fun activation_screen_shows_jmp_live_amount() {
        signup(activate("20.00"))
        assertTrue(shown("kl-gn-jmp-deposit"))
        assertTrue(anyText("$20.00"))
        assertFalse(anyText("$15"))
    }

    @Test fun activation_screen_live_amount_other_than_default_wins() {
        signup(activate("25.00"))
        assertTrue(shown("kl-gn-jmp-deposit"))
        assertTrue(anyText("$25.00"))
        assertFalse(anyText("$20.00"))
    }

    @Test fun payment_screen_uses_captured_live_amount_and_button_shows_it() {
        val saved = mutableListOf<String>()
        signup(payStep, savedDeposit = "$25.00", saved = saved)
        assertTrue(shown("kl-gn-payjmp-amount"))
        assertTrue(anyText("$25.00"))
        assertTrue(anyText("Pay JMP $25.00"))
        assertFalse(anyText("$20.00"))
    }

    @Test fun payment_screen_falls_back_to_20() {
        signup(payStep)
        assertTrue(shown("kl-gn-payjmp-amount"))
        assertTrue(anyText("Pay JMP $20.00"))
        assertTrue(anyText("Covers 4 months at $4.99/mo. $0.04 left on balance."))
    }

    @Test fun payment_screen_falls_back_to_70_for_premium() {
        signup(payStep, t = premium)
        assertTrue(anyText("Pay JMP $70.00"))
    }

    @Test fun live_amount_from_activate_is_captured_and_reported_for_saving() = runBlocking {
        val saved = mutableListOf<String>()
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                run = { _, _, _ -> activate("20.00") }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, onDeposit = { saved.add(it) })
        } }
        rule.waitUntil(10_000) { saved.isNotEmpty() }
        assertEquals(listOf("$20.00"), saved)
        assertTrue(anyText("$20.00"))
    }

    private fun dealShown(tag: String) {
        assertTrue(shown(tag))
        assertTrue(anyText("What JMP includes for $4.99/mo"))
        assertTrue(anyText("Unlimited SMS & MMS"))
        assertTrue(anyText("~120 voice minutes/mo, US & Canada"))
        assertTrue(anyText("~$1 per ~115 min, off by default"))
        assertTrue(anyText("Voicemail: audio + text transcription"))
        assertTrue(anyText("No SIM. Optional Number Lock (port-out PIN)."))
        assertTrue(anyText("Free port-in: bring a US or Canada number later, no extra JMP fee"))
    }

    @Test fun deal_lines_are_exact_and_clean() {
        assertEquals(listOf("• Unlimited SMS & MMS (texts + pictures)", "• ~120 voice minutes/mo, US & Canada",
            "• Extra minutes: ~$1 per ~115 min, off by default", "• Voicemail: audio + text transcription",
            "• No SIM. Optional Number Lock (port-out PIN).", "• No 911 or emergency calls",
            "• Free port-in: bring a US or Canada number later, no extra JMP fee (replaces the starter number in 1–2 weeks)"), PhoneLinkCopy.GN_DEAL_LINES)
        assertEquals("KeyLine Phone Link is separate: $2/mo or $17.99/yr.", PhoneLinkCopy.GN_DEAL_KEYLINE)
        val banned = Regex("(?i)your number|\\bown\\b|lifetime|cheogram|https?://")
        (PhoneLinkCopy.GN_DEAL_LINES + PhoneLinkCopy.GN_DEAL_TITLE + PhoneLinkCopy.GN_DEAL_KEYLINE).forEach { assertFalse("'$it'", banned.containsMatchIn(it)) }
    }

    @Test fun cost_summary_explains_the_jmp_deal() {
        rule.setContent { KeylineTheme { GnCostsScreen(tel, unlocked = false, onContinue = {}, onChange = {}, onBack = {}, opener = noop) } }
        rule.waitForIdle()
        dealShown("kl-gn-costs-deal")
        assertTrue(anyText("KeyLine Phone Link is separate"))
    }

    @Test fun activation_screen_explains_the_jmp_deal() {
        signup(activate("20.00"))
        dealShown("kl-gn-jmp-deal")
        assertTrue(anyText("Covers 4 months at $4.99/mo. $0.04 left on balance."))
    }

    @Test fun payment_screen_explains_the_jmp_deal_before_paying() {
        signup(payStep)
        dealShown("kl-gn-payjmp-deal")
        assertTrue(anyText("Prepaid balance paid to JMP. No activation fee."))
        assertTrue(anyText("Pay JMP $20.00"))
    }

    private fun assertNull(x: Any?) = org.junit.Assert.assertNull(x)
}
