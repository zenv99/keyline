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
import java.io.File

/** Easy "get a number" flow renders (Robolectric, not a phone). One PNG per screen, w320 and w360. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class GetNumberEasyRenderBase(private val w: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val noop = LinkOpener { }
    private fun show(body: @Composable () -> Unit) = rule.setContent {
        PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { KeylineTheme { body() } } }
    }
    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "jmpeasy-$w-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val tel = JmpTel("+18065550142", "(806) 555-0142", "Amarillo, TX")
    private val sample = listOf(tel, JmpTel("+18065550187", "(806) 555-0187", "Amarillo, TX"), JmpTel("+18065550203", "(806) 555-0203", "Lubbock, TX"),
        JmpTel("+18065550219", "(806) 555-0219", "Lubbock, TX"), JmpTel("+18065550266", "(806) 555-0266", "Canyon, TX"))
    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("You've selected +18065550142 as your JMP number.\nTo activate your account, you can either deposit $15.00 to your balance or enter your referral code if you have one."),
            listOf(FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"),
                FormOption("Bitcoin", "bitcoin"), FormOption("Bitcoin Cash", "bch"), FormOption("Referral Code", "code"), FormOption("Mail or Interac e-Transfer", "mail"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "usd"), FormOption("CAD", "cad"))),
                FormField("code", FieldType.TEXT_SINGLE, "Optional referral code"))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())
    private val payStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards?amount=15")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
    @Composable private fun signup(step: CommandStep?, payOpened: Boolean = false, prepareError: String? = null) = GnJmpSignupScreen(tel, ready = true, preparing = false,
        prepareError = prepareError, onRetryPrepare = {}, run = { _, _, _ -> error("preview") }, savedPayUrl = "", payOpened = payOpened,
        onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = step)

    @Test fun r01_pick_country() {
        show { GnPickScreen({ sample }, "US", "", "", { _, _, _ -> }, {}, {}, {}, {}, opener = noop) }
        rule.onNodeWithTag("kl-gn-country-US").assertExists(); rule.onNodeWithTag("kl-gn-country-CA").assertExists()
        rule.onNodeWithTag("kl-gn-bring").assertIsDisplayed(); rule.onNodeWithTag("kl-gn-have-code").assertIsDisplayed()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-region-TX")); rule.onNodeWithTag("kl-gn-region-TX").assertExists(); rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-direct")); rule.onNodeWithTag("kl-gn-direct").assertExists()
        capture("01-pick-country-state")
    }
    @Test fun r02_pick_canada() {
        show { GnPickScreen({ sample }, "CA", "", "", { _, _, _ -> }, {}, {}, null, {}, opener = noop) }
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-region-ON")); rule.onNodeWithTag("kl-gn-region-ON").assertExists()
        capture("02-pick-canada-province")
    }
    @Test fun r03_pick_area_code() {
        show { GnPickScreen({ sample }, "US", "TX", "", { _, _, _ -> }, {}, {}, null, {}, opener = noop) }
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-ac-806")); rule.onNodeWithTag("kl-gn-ac-806").assertExists()
        capture("03-pick-area-code")
    }
    @Test fun r04_pick_numbers() {
        show { GnPickScreen({ sample }, "US", "TX", "806", { _, _, _ -> }, {}, {}, null, {}, opener = noop) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-tel-+18065550142")); rule.onNodeWithTag("kl-gn-tel-+18065550142").assertExists()
        capture("04-pick-numbers")
    }
    @Test fun r05_pick_none() {
        show { GnPickScreen({ emptyList() }, "US", "TX", "512", { _, _, _ -> }, {}, {}, null, {}, opener = noop) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-none")); rule.onNodeWithTag("kl-gn-none").assertExists()
        capture("05-pick-none")
    }
    @Test fun r06_pick_offline() {
        show { GnPickScreen({ throw java.io.IOException("offline") }, "US", "TX", "806", { _, _, _ -> }, {}, {}, null, {}, opener = noop) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-pick-list").performScrollToNode(hasTestTag("kl-gn-pick-error-retry")); rule.onNodeWithTag("kl-gn-pick-error-retry").assertExists()
        capture("06-error-offline")
    }
    @Test fun r07_costs() {
        show { GnCostsScreen(tel, unlocked = false, onContinue = {}, onChange = {}, onBack = {}, opener = noop) }
        rule.onNodeWithTag("kl-gn-cost-deposit").assertExists(); rule.onNodeWithTag("kl-pl-no-911").assertExists()
        rule.onNodeWithTag("kl-gn-costs-go").performScrollTo().assertExists()
        capture("07-costs")
    }
    @Test fun r08_pay_keyline() {
        show { GnPayKeylineScreen(tel, PhoneLinkLicense.Plan.MONTHLY, {}, {}, { PhoneLinkLicense.Result.Invalid("x") }, {}) }
        rule.onNodeWithTag("kl-gn-pay-keyline-go").assertTextEquals(PhoneLinkCopy.GN_PAY_KEYLINE_GO_1M)
        capture("08-pay-keyline")
    }
    @Test fun r09_pay_keyline_waiting_with_code_backup() {
        show { GnPayKeylineScreen(tel, PhoneLinkLicense.Plan.MONTHLY, {}, {}, { PhoneLinkLicense.Result.Invalid("x") }, {}, startOpened = true, startCodeOpen = true) }
        rule.onNodeWithTag("kl-gn-pay-keyline-wait").assertExists(); rule.onNodeWithTag("kl-gn-code").assertExists()
        capture("09-pay-keyline-waiting")
    }
    @Test fun r10_jmp_question_pay_how() {
        show { signup(activate) }
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").assertExists()
        capture("10-jmp-question-how-to-pay")
    }
    @Test fun r11_jmp_question_referral() {
        show { signup(activate) }
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-q-plan_name-usd").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-q-skip").assertExists()
        capture("11-jmp-question-referral")
    }
    @Test fun r12_pay_jmp() {
        show { signup(payStep) }
        rule.onNodeWithTag("kl-gn-payjmp-go").assertExists(); rule.onNodeWithTag("kl-jmp-by").assertExists()
        capture("12-pay-jmp")
    }
    @Test fun r13_pay_jmp_back_from_page() {
        show { signup(payStep, payOpened = true) }
        rule.onNodeWithTag("kl-gn-payjmp-paid").assertExists()
        capture("13-pay-jmp-ive-paid")
    }
    @Test fun r14_setup_failed() {
        show { signup(null, prepareError = PhoneLinkCopy.GN_ERR_SETUP) }
        rule.onNodeWithTag("kl-gn-prepare-error-retry").assertExists()
        capture("14-error-setup")
    }
    @Test fun r15_done() {
        show { GnDoneScreen(tel.pretty, {}, {}, {}) }
        rule.onNodeWithTag("kl-gn-done-text").assertExists(); rule.onNodeWithTag("kl-gn-done-call").assertExists()
        capture("15-done")
    }
}

@Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi") class GetNumberEasyRender320 : GetNumberEasyRenderBase("w320")
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi") class GetNumberEasyRender360 : GetNumberEasyRenderBase("w360")
