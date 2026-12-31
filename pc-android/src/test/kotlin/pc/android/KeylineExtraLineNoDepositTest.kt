package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CompletableDeferred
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
import java.io.File

/** 2.2.56 regression: adding a second number showed the first number's $20 deposit and payment choices. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineExtraLineNoDepositTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val tel = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val code = "pBRWZXGIQ"
    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP",
            listOf("You've selected (202) 516-6570 as your JMP number.\nTo activate your account, you can either deposit $20.00 to your balance or enter your referral code if you have one."),
            listOf(
                FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true,
                    options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"),
                        FormOption("Bitcoin Cash", "bch"), FormOption("Referral Code", "code"), FormOption("Mail or Interac e-Transfer", "mail"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true,
                    options = listOf(FormOption("Canadian Dollars", "CAD"), FormOption("United States Dollars", "USD"))),
                FormField("code", FieldType.TEXT_SINGLE, "Optional referral code")
            )),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val completed = CommandStep("jabber:iq:register", "s1", CmdStatus.COMPLETED, null, emptyList(), emptySet(), null, emptyList())

    private data class Sent(val prev: CommandStep?, val action: CmdAction?, val values: Map<String, List<String>>)
    private val sent = mutableListOf<Sent>()
    private val payUrls = mutableListOf<String>()
    private var done = 0

    private fun show(
        extra: Boolean = true,
        savedPay: String = "",
        opened: Boolean = false,
        initial: CommandStep = activate,
        load: suspend () -> String? = { code },
        t: JmpTel = tel,
        reply: (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { prev, _, _ -> if (prev == null) initial else completed },
    ) {
        rule.setContent {
            CompositionLocalProvider(LocalExtraLinePrice provides extra) {
                KeylineTheme {
                    Box(Modifier.fillMaxSize()) {
                        GnJmpSignupScreen(tel = t, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                            run = { prev, action, values -> sent += Sent(prev, action, values); reply(prev, action, values) },
                            savedPayUrl = savedPay, payOpened = opened, onPayUrl = { payUrls += it }, onPayOpened = {},
                            onDone = { done++ }, onPickAnother = {}, onBack = {},
                            opener = LinkOpener { payUrls += it }, payOpener = LinkOpener { payUrls += it },
                            savedDeposit = "$20.00",
                            loadExtraLineCode = if (extra) load else null,
                            extraLineOrder = extra)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitTag(tag: String) = rule.waitUntil(10_000) { has(tag) }
    private fun click(tag: String) { waitTag(tag); rule.onNodeWithTag(tag).performScrollTo().performClick(); rule.waitForIdle() }
    private fun texts() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text].map { t -> t.text } }

    private fun assertNoDeposit() {
        val all = texts()
        assertFalse(all.toString(), all.any { it.contains("$20") || it.contains("$70") || it.contains("JMP deposit") || it.contains("How will you pay") || it.contains("Pay JMP") })
        for (m in listOf("credit_card", "bitcoin", "bch", "code", "mail")) assertFalse(has("kl-gn-q-activation_method-$m"))
        assertFalse(has("kl-gn-jmp-deposit"))
        assertFalse(has("kl-gn-payjmp-amount"))
    }

    private fun screenshot(name: String) {
        val dir = System.getenv("KEYLINE_SCREENSHOT_DIR") ?: return
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { v.draw(android.graphics.Canvas(bmp)) }
        File(dir).mkdirs()
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun second_number_uses_existing_jmp_balance_without_deposit() {
        show()
        waitTag("kl-gn-extra-line-paid")
        waitTag("kl-gn-q-plan_name-USD")
        assertNoDeposit()
        click("kl-gn-q-plan_name-USD")
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-extra-line-paid").assertTextEquals("Paid from your JMP balance · $2.45/mo")
        assertNoDeposit()
        assertFalse(has("kl-gn-q-skip"))
        assertFalse(has("kl-gn-q-code-remove"))
        assertEquals("Nothing is activated before the final tap", 1, sent.size)
        screenshot("second-number-2257.png")
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        val submitted = sent.single { it.prev != null }
        assertEquals(CmdAction.NEXT, submitted.action)
        assertEquals(listOf("code"), submitted.values["activation_method"])
        assertEquals(listOf("USD"), submitted.values["plan_name"])
        assertEquals(listOf(code), submitted.values["code"])
        val xml = JmpXml.commandRequest("jabber:iq:register", "s1", submitted.action, activate.form, submitted.values)
        assertTrue(xml, xml.contains("<field var='activation_method'><value>code</value></field>"))
        assertTrue(xml, xml.contains("<field var='code'><value>$code</value></field>"))
        assertTrue(payUrls.isEmpty())
    }

    @Test fun code_arriving_late_is_used_and_currency_choice_is_kept() {
        val gate = CompletableDeferred<String?>()
        show(load = { gate.await() })
        waitTag("kl-gn-q-plan_name-CAD")
        assertNoDeposit()
        click("kl-gn-q-plan_name-CAD")
        rule.onNodeWithTag("kl-gn-q-next").assertIsNotEnabled()
        gate.complete(code)
        rule.waitUntil(10_000) { rule.onNodeWithTag("kl-gn-q-next").fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled).not() }
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        assertEquals(listOf("CAD"), sent.last().values["plan_name"])
        assertEquals(listOf(code), sent.last().values["code"])
    }

    @Test fun missing_code_can_be_retried_without_offering_a_deposit() {
        var calls = 0
        show(load = { calls++; if (calls == 1) null else code })
        waitTag("kl-gn-extra-line-none")
        assertNoDeposit()
        click("kl-gn-extra-line-retry")
        rule.waitUntil(10_000) { !has("kl-gn-extra-line-none") }
        assertEquals(2, calls)
        click("kl-gn-q-plan_name-USD")
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        assertEquals(listOf(code), sent.last().values["code"])
    }

    @Test fun payment_page_saved_by_2256_returns_to_shared_balance() {
        show(savedPay = "https://pay.jmp.chat/example/credit_cards", opened = true)
        waitTag("kl-gn-extra-balance-retry")
        assertNoDeposit()
        assertFalse(has("kl-gn-payjmp-paid"))
        assertTrue(sent.isEmpty())
        click("kl-gn-extra-balance-retry")
        waitTag("kl-gn-q-plan_name-USD")
        assertNoDeposit()
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        assertEquals(listOf(code), sent.last().values["code"])
        assertTrue(payUrls.isEmpty())
    }

    @Test fun unknown_extra_field_does_not_bring_back_deposit_or_payment_choices() {
        val f = activate.form!!
        val other = activate.copy(form = f.copy(fields = f.fields + FormField("other", FieldType.TEXT_SINGLE, "Other")))
        show(initial = other)
        waitTag("kl-jmp-f-other")
        waitTag("kl-gn-jmp-extra-line-note")
        assertNoDeposit()
        assertFalse(has("kl-jmp-f-activation_method"))
    }

    @Test fun jmp_low_balance_message_is_shown_without_requesting_a_deposit() {
        val low = activate.copy(form = DataForm("form", "Enter Referral Code", listOf("Account balance not enough to cover the activation"),
            listOf(FormField("code", FieldType.TEXT_SINGLE, "Your referral code", required = true))),
            actions = setOf(CmdAction.NEXT, CmdAction.PREV))
        show(reply = { prev, _, _ -> if (prev == null) activate else low })
        waitTag("kl-gn-extra-line-paid")
        click("kl-gn-q-plan_name-USD")
        waitTag("kl-gn-extra-line-paid")
        click("kl-gn-q-next")
        waitTag("kl-gn-extra-balance")
        assertFalse(texts().any { it.contains("Account balance not enough") })
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        assertNoDeposit()
        assertEquals(0, done)
    }

    @Test fun first_number_keeps_its_deposit_and_payment_choices() {
        show(extra = false)
        waitTag("kl-gn-jmp-deposit")
        assertTrue(texts().any { it.contains("$20.00") })
        click("kl-gn-q-activation_method-credit_card")
        click("kl-gn-q-plan_name-USD")
        click("kl-gn-q-next")
        rule.waitUntil(10_000) { done == 1 }
        assertEquals(listOf("credit_card"), sent.last().values["activation_method"])
        assertEquals(listOf(JmpGuide.OWNER_CODE), sent.last().values["code"])
    }

    @Test fun app_passes_extra_line_order_and_source_link_opens_current_source_tag() {
        val e = listOf(File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
            File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")).first { it.isFile }.readText()
        assertTrue(e.contains("extraLineOrder = gn.extraLine"))
        assertEquals("github.com/zenv99/keyline", KEYLINE_SOURCE_REPO)
        assertEquals("https://github.com/zenv99/keyline/tree/$KEYLINE_SOURCE_TAG", KEYLINE_SOURCE_URL)
    }
}
