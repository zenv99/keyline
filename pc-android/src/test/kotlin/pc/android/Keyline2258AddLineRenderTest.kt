package pc.android

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File

/** Captures the extra-line screens at phone width. Name prefix from KEYLINE_ADDLINE_PREFIX (before / after). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2258AddLineRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val prefix = System.getenv("KEYLINE_ADDLINE_PREFIX") ?: "before"
    private val tel = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val code = "pBRWZXGIQ"
    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP",
            listOf("You've selected (202) 516-6570 as your JMP number.\nTo activate your account, you can either deposit \$20.00 to your balance or enter your referral code if you have one."),
            listOf(
                FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true,
                    options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"),
                        FormOption("Referral Code", "code"), FormOption("Mail or Interac e-Transfer", "mail"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true,
                    options = listOf(FormOption("Canadian Dollars", "CAD"), FormOption("United States Dollars", "USD"))),
                FormField("code", FieldType.TEXT_SINGLE, "Optional referral code")
            )),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val low = activate.copy(form = DataForm("form", "Enter Referral Code", listOf("Account balance not enough to cover the activation"),
        listOf(FormField("code", FieldType.TEXT_SINGLE, "Your referral code", required = true))),
        actions = setOf(CmdAction.NEXT, CmdAction.PREV))

    private fun insets() {
        val d = rule.activity.resources.displayMetrics.density
        rule.runOnUiThread {
            val wi = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
        }
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
    }

    private fun capture(name: String) {
        val d = rule.activity.resources.displayMetrics.density
        val v: View = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val c = android.graphics.Canvas(bmp)
            v.draw(c)
            c.drawRect(0f, 0f, v.width.toFloat(), 48 * d, android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
            c.drawText("9:41", 16 * d, 31 * d, paint)
        }
        val dir = File("/workspace/qa/keyline_balance").apply { mkdirs() }
        File(dir, "addline-" + prefix + "-" + name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun confirm() {
        rule.setContent { KeylineTheme { Box(Modifier.fillMaxSize()) {
            GnExtraLineConfirmScreen(tel, true, { code }, false, null, {}, {}, {})
        } } }
        rule.waitUntil(10_000) { has("kl-extra-line-code") || has("kl-extra-line-paid") }
        insets()
        rule.onNodeWithTag("kl-extra-line-note").assertTextEquals("Extra number on your JMP account. No extra KeyLine fee.")
        rule.onNodeWithTag("kl-extra-line-paid").assertTextEquals("Paid from your JMP balance")
        rule.onNodeWithTag("kl-extra-line-confirm-go").assertTextEquals("Continue")
        val shown = rule.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }.map { it.text }
        org.junit.Assert.assertEquals(shown.toString(), 1, shown.sumOf { Regex(Regex.escape("$2.45/mo")).findAll(it).count() })
        capture("confirm")
    }

    private fun signup(reply: (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep) {
        rule.setContent {
            CompositionLocalProvider(LocalExtraLinePrice provides true) {
                KeylineTheme { Box(Modifier.fillMaxSize()) {
                    GnJmpSignupScreen(tel = tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                        run = { prev, action, values -> reply(prev, action, values) },
                        savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {},
                        onDone = {}, onPickAnother = {}, onBack = {},
                        opener = LinkOpener { }, payOpener = LinkOpener { },
                        savedDeposit = "\$20.00", loadExtraLineCode = { code }, extraLineOrder = true,
                        loadBalance = { JmpBalanceState(JmpBalanceInfo(java.math.BigDecimal("3.20"), java.math.BigDecimal("4.99"), "2027-01-15", false, "Active", false, null, "USD"), java.math.BigDecimal("4.99"), true, true) },
                        onAddCredit = {})
                } }
            }
        }
        rule.waitForIdle()
    }

    @Test fun codeStep() {
        signup { prev, _, _ -> if (prev == null) activate else activate }
        rule.waitUntil(10_000) { has("kl-gn-q-plan_name-USD") }
        rule.onNodeWithTag("kl-gn-q-plan_name-USD").performScrollTo().performClick(); rule.waitForIdle()
        rule.waitUntil(10_000) { has("kl-gn-q-code") || has("kl-gn-extra-line-paid") }
        insets()
        capture("code-step")
    }

    @Test fun lowBalance() {
        signup { prev, _, _ -> if (prev == null) activate else low }
        rule.waitUntil(10_000) { has("kl-gn-q-plan_name-USD") }
        rule.onNodeWithTag("kl-gn-q-plan_name-USD").performScrollTo().performClick(); rule.waitForIdle()
        rule.waitUntil(10_000) { has("kl-gn-q-code") || has("kl-gn-extra-line-paid") }
        if (has("kl-gn-q-next")) { rule.onNodeWithTag("kl-gn-q-next").performScrollTo().performClick(); rule.waitForIdle() }
        rule.waitForIdle()
        Thread.sleep(500)
        insets()
        capture("low-balance")
    }
}
