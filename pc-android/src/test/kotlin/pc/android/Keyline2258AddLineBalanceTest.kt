package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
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
import java.math.BigDecimal

/** 2.2.58 regression: extra line shows no code field, and a low balance leads to the balance screen with Add credit and Try again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2258AddLineBalanceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val tel = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val code = "pBRWZXGIQ"
    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("You've selected (202) 516-6570 as your JMP number."),
            listOf(
                FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true,
                    options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"), FormOption("Referral Code", "code"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true,
                    options = listOf(FormOption("Canadian Dollars", "CAD"), FormOption("United States Dollars", "USD"))),
                FormField("code", FieldType.TEXT_SINGLE, "Optional referral code")
            )),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val low = activate.copy(form = DataForm("form", "Enter Referral Code", listOf("Account balance not enough to cover the activation"),
        listOf(FormField("code", FieldType.TEXT_SINGLE, "Your referral code", required = true))),
        actions = setOf(CmdAction.NEXT, CmdAction.PREV))
    private val payOnly = activate.copy(form = activate.form!!.copy(fields = activate.form!!.fields.map {
        if (it.name == "activation_method") it.copy(options = it.options.filter { o -> o.value != "code" }) else it
    }))
    private val completed = CommandStep("jabber:iq:register", "s1", CmdStatus.COMPLETED, null, emptyList(), emptySet(), null, emptyList())

    private data class Sent(val prev: CommandStep?, val action: CmdAction?, val values: Map<String, List<String>>)
    private val sent = mutableListOf<Sent>()
    private var done = 0
    private var addCredit = 0

    private fun has(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitTag(tag: String) = rule.waitUntil(10_000) { has(tag) }
    private fun click(tag: String) { waitTag(tag); rule.onNodeWithTag(tag).performScrollTo().performClick(); rule.waitForIdle() }
    private fun texts() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text].map { t -> t.text } }

    private fun noCodeField() {
        assertFalse("code field kl-gn-q-code", has("kl-gn-q-code"))
        assertFalse("code field kl-extra-line-code", has("kl-extra-line-code"))
        assertFalse("code text shown: " + texts(), texts().any { it.contains(code) })
        assertFalse(texts().any { it.contains("JMP code") })
    }

    private fun balance() = JmpBalanceState(
        JmpBalanceInfo(BigDecimal("3.20"), BigDecimal("4.99"), "2027-01-15", false, "Active", false, null, "USD"),
        BigDecimal("4.99"), true, true)

    private var balanceNow: () -> JmpBalanceState = { balance() }
    private var returnedToConfirm = 0

    private fun signup(reply: (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep) {
        rule.setContent {
            CompositionLocalProvider(LocalExtraLinePrice provides true) {
                KeylineTheme { Box(Modifier.fillMaxSize()) {
                    GnJmpSignupScreen(tel = tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                        run = { prev, action, values -> sent += Sent(prev, action, values); reply(prev, action, values) },
                        savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {},
                        onDone = { done++ }, onPickAnother = {}, onBack = {},
                        opener = LinkOpener { }, payOpener = LinkOpener { },
                        loadExtraLineCode = { code }, extraLineOrder = true,
                        loadBalance = { balanceNow() }, onAddCredit = { addCredit++ },
                        onReturnToConfirm = { returnedToConfirm++ })
                } }
            }
        }
        rule.waitForIdle()
    }

    private fun belowStatusBar(tag: String) {
        val top = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top.value
        assertTrue(tag + " top " + top, top >= 48f)
    }

    @Test fun confirm_screen_shows_no_code_field() {
        rule.setContent { KeylineTheme { Box(Modifier.fillMaxSize()) {
            GnExtraLineConfirmScreen(tel, true, { code }, false, null, {}, {}, {})
        } } }
        waitTag("kl-extra-line-paid")
        noCodeField()
        rule.onNodeWithTag("kl-extra-line-paid").assertTextEquals("Paid from your JMP balance")
        rule.onNodeWithTag("kl-extra-line-confirm-go").assertIsEnabled()
    }

    @Test fun code_step_shows_no_code_field_and_submits_code_silently() {
        signup { prev, _, _ -> if (prev == null) activate else completed }
        waitTag("kl-gn-q-plan_name-USD")
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        noCodeField()
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        val submitted = sent.single { it.prev != null }
        assertEquals(listOf("code"), submitted.values["activation_method"])
        assertEquals(listOf(code), submitted.values["code"])
    }

    @Test fun not_enough_balance_shows_balance_screen_with_add_credit_and_try_again() {
        var attempts = 0
        signup { prev, _, v ->
            when {
                prev == null -> activate
                v["plan_name"] != null && attempts == 0 -> { attempts++; low }
                else -> completed
            }
        }
        waitTag("kl-gn-q-plan_name-USD")
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        click("kl-gn-q-next")
        waitTag("kl-gn-extra-balance")
        rule.onNodeWithTag("kl-gn-extra-balance-title").assertTextEquals("Not enough balance to add this number.")
        rule.waitUntil(10_000) { texts().contains("$3.20") }
        rule.onNodeWithTag("kl-gn-extra-balance-amount").assertTextEquals("$3.20")
        assertFalse("raw JMP text", texts().any { it.contains("Account balance not enough") })
        assertFalse("no invented threshold", texts().any { it.contains("$15") || it.contains("$20") })
        rule.onNodeWithTag("kl-gn-extra-balance-more").assertTextEquals("More credit is needed.")
        noCodeField()
        belowStatusBar("kl-gn-extra-balance")
        for (t in texts()) {
            val l = t.lowercase()
            assertFalse(t, l.contains("your number") || Regex("\\bown\\b").containsMatchIn(l) || l.contains("lifetime"))
        }

        click("kl-gn-extra-balance-add")
        assertEquals(1, addCredit)

        // Try again only rechecks the balance. It never resends the activation.
        val before = sent.size
        click("kl-gn-extra-balance-retry")
        rule.waitForIdle()
        Thread.sleep(300)
        assertEquals("Try again sent nothing to JMP", before, sent.size)
        assertEquals(0, done)
        assertEquals("still low: stay on this screen", 0, returnedToConfirm)
        assertTrue(has("kl-gn-extra-balance"))
    }

    @Test fun try_again_returns_to_confirm_only_when_balance_is_no_longer_low_and_never_activates() {
        var attempts = 0
        signup { prev, _, v ->
            when {
                prev == null -> activate
                v["plan_name"] != null && attempts == 0 -> { attempts++; low }
                else -> completed
            }
        }
        waitTag("kl-gn-q-plan_name-USD")
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        click("kl-gn-q-next")
        waitTag("kl-gn-extra-balance")
        val before = sent.size

        // Still low: stay.
        click("kl-gn-extra-balance-retry")
        rule.waitForIdle(); Thread.sleep(300)
        assertEquals(0, returnedToConfirm)

        // Balance not available: stay.
        balanceNow = { JmpBalanceState.UNKNOWN }
        click("kl-gn-extra-balance-retry")
        rule.waitForIdle(); Thread.sleep(300)
        assertEquals(0, returnedToConfirm)
        assertTrue(has("kl-gn-extra-balance"))

        // Enough now: go back to the confirm screen, without sending the activation.
        balanceNow = { JmpBalanceState(
            JmpBalanceInfo(BigDecimal("22.00"), BigDecimal("4.99"), "2027-01-15", false, "Active", false, null, "USD"),
            BigDecimal("4.99"), true, false) }
        click("kl-gn-extra-balance-retry")
        rule.waitUntil(10_000) { returnedToConfirm == 1 }
        assertEquals("activation never sent without the confirm tap", before, sent.size)
        assertEquals(0, done)
    }

    @Test fun payment_only_form_shows_balance_screen() {
        signup { prev, _, _ -> if (prev == null) activate else payOnly }
        waitTag("kl-gn-q-plan_name-USD")
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        click("kl-gn-q-next")
        waitTag("kl-gn-extra-balance")
        rule.onNodeWithTag("kl-gn-extra-balance-add").assertExists()
        rule.onNodeWithTag("kl-gn-extra-balance-retry").assertExists()
        for (m in listOf("credit_card", "bitcoin")) assertFalse(has("kl-gn-q-activation_method-$m"))
        noCodeField()
    }
}
