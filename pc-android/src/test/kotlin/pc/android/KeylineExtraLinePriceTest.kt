package pc.android

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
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
import java.io.File

/** Adding a second line shows $2.45/mo everywhere before a number is picked; the first line stays $4.99/mo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineExtraLinePriceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val normal = JmpTel("+12025166570", "(202) 516-6570", "Washington, DC")
    private val premium = JmpTel("+12025166571", "(202) 516-6571", "Washington, DC", "+$50.00")
    private val second = JmpTel("+12025166572", "(202) 516-6572", "Washington, DC")
    private val favs = listOf(JmpFavorite(normal, 2L), JmpFavorite(premium, 1L))

    private fun waitTag(tag: String) {
        try {
            rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            rule.onRoot(useUnmergedTree = true).printToLog("KeylineExtraLinePriceTest")
            throw e
        }
    }

    private fun price(tag: String, expected: String) {
        waitTag(tag)
        rule.onNodeWithTag(tag, useUnmergedTree = true).assertTextEquals(expected)
    }

    private fun texts(): List<String> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    private fun assertNoOtherPrice(extra: Boolean) {
        val wrong = if (extra) "$4.99" else "$2.45"
        val found = texts().filter { it.contains(wrong) }
        // The first-line details also describe the price of additional lines; that is not the first line's price.
        val unexpected = if (extra) found else found.filterNot { it == "Multiple lines, one unlock: add extra numbers ($2.45/mo each) with no extra KeyLine fee" }
        assertTrue("unexpected $wrong in $unexpected", unexpected.isEmpty())
    }

    private fun checkPicker(extra: Boolean) {
        val p = if (extra) "$2.45/mo" else "$4.99/mo"
        // 0 home, 1 state, 2 area code, 3 search, 4 older search, 5 state with no results
        val view = mutableStateOf(0)
        val emptyState = mutableStateOf(false)
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalExtraLinePrice provides extra) {
                    key(view.value) {
                        when (view.value) {
                            4 -> JmpPickNumberScreen(search = { listOf(normal, premium, second) }, onPick = {}, onBring = {}, onBack = {},
                                initialQuery = "202", favorites = favs)
                            else -> {
                                val v = view.value
                                GnPickScreen(
                                    search = { if (v == 5) emptyList() else listOf(normal, premium, second) },
                                    country = "US",
                                    region = if (v == 1 || v == 2 || v == 5) "DC" else "",
                                    areaCode = if (v == 2) "202" else "",
                                    initialQuery = if (v == 3) "2025166" else "",
                                    onPlace = { _, _, _ -> }, onPick = {}, onBring = {}, onHaveCode = null, onBack = {},
                                    favorites = favs, browse = remember { GnBrowseState(if (v == 3) "2025166" else "") },
                                )
                            }
                        }
                    }
                }
            }
        }

        price("kl-gn-saved-" + normal.e164 + "-price", p)
        price("kl-gn-saved-" + premium.e164 + "-price", p + " +$50")
        assertNoOtherPrice(extra)

        for (v in listOf(1, 2, 3)) {
            rule.runOnIdle { view.value = v }
            price("kl-gn-tel-" + normal.e164 + "-price", p)
            price("kl-gn-tel-" + second.e164 + "-price", p)
            price("kl-gn-tel-" + premium.e164 + "-price", p + " +$50")
            assertTrue(texts().toString(), texts().contains("Standard ($p)"))
            assertNoOtherPrice(extra)
            rule.onNodeWithTag("kl-gn-saved-chip").performClick()
            price("kl-gn-savedlist-" + normal.e164 + "-price", p)
            price("kl-gn-savedlist-" + premium.e164 + "-price", p + " +$50")
            assertNoOtherPrice(extra)
        }

        rule.runOnIdle { view.value = 5; emptyState.value = true }
        waitTag("kl-gn-saved-chip")
        rule.onNodeWithTag("kl-gn-saved-chip").performClick()
        price("kl-gn-savedlist-" + normal.e164 + "-price", p)
        assertNoOtherPrice(extra)

        rule.runOnIdle { view.value = 4 }
        price("kl-pick-price-" + normal.e164, p)
        price("kl-pick-price-" + premium.e164, p + " +$50")
        price("kl-pick-price-" + second.e164, p)
        rule.onNodeWithTag("kl-pick-saved-chip").performClick()
        price("kl-pick-saved-price-" + normal.e164, p)
        price("kl-pick-saved-price-" + premium.e164, p + " +$50")
        assertNoOtherPrice(extra)
    }

    @Test fun extra_line_shows_245_on_every_starred_state_area_and_search_row() = checkPicker(true)

    @Test fun first_line_still_shows_499_on_every_row() = checkPicker(false)

    private fun checkSelected(extra: Boolean) {
        val p = if (extra) "$2.45/mo" else "$4.99/mo"
        val view = mutableStateOf(0)
        rule.setContent {
            CompositionLocalProvider(LocalExtraLinePrice provides extra) {
                KeylineTheme {
                    key(view.value) {
                        when (view.value) {
                            0 -> GnCostsScreen(normal, unlocked = false, onContinue = {}, onChange = {}, onBack = {})
                            1 -> GnPayKeylineScreen(normal, PhoneLinkLicense.Plan.MONTHLY, {}, {}, { PhoneLinkLicense.Result.Invalid("x") }, {})
                            2 -> PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false,
                                payUrlFor = { "https://buy.stripe.com/live" }, opener = LinkOpener {}, claimNumber = normal.pretty)
                            3 -> PhoneLinkDetailsScreen(onBack = {}, opener = LinkOpener {})
                            4 -> GnRegForm(move = false, picked = normal, unlocked = false, working = false, error = null, errorCode = null,
                                submitted = false, email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("x") },
                                onShareLog = null, extraLine = extra)
                            5 -> GnRegForm(move = false, picked = normal, unlocked = true, working = false, error = null, errorCode = null,
                                submitted = false, email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("x") },
                                onShareLog = null, extraLine = extra)
                        }
                    }
                }
            }
        }
        for (v in 0..5) {
            rule.runOnIdle { view.value = v }
            rule.waitForIdle()
            if (v == 4) {
                rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("$2.00/mo KeyLine + $p JMP")
                rule.onNodeWithTag("kl-reg-submit").assertTextContains(if (extra) "Continue · $p" else "Continue")
            } else if (v == 5) {
                if (extra) rule.onNodeWithTag("kl-reg-submit").assertTextContains("Get another for $p")
                else rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals(REG_PRICE_CAPTION_UNLOCKED)
            } else if (v == 1 || v == 2) {
                val tag = if (v == 1) "kl-gn-pay-keyline-go" else "kl-pl-pay"
                val want = "Unlock to claim " + normal.pretty + (if (extra) " · $p" else "")
                rule.onNodeWithTag(tag).assertTextContains(want)
            } else {
                assertTrue("view $v: " + texts(), texts().any { it.contains(p) })
            }
            assertNoOtherPrice(extra)
        }
    }

    @Test fun extra_line_costs_and_unlock_buttons_show_245() = checkSelected(true)

    @Test fun first_line_costs_and_unlock_buttons_show_499() = checkSelected(false)

    @Test fun shared_helper_and_mode_condition() {
        assertEquals("$4.99/mo", GetNumberCosts.jmpMonthly(false))
        assertEquals("$2.45/mo", GetNumberCosts.jmpMonthly(true))
        assertTrue(GetNumberCosts.isExtraLine(hasJmpLine = true))
        assertFalse(GetNumberCosts.isExtraLine(hasJmpLine = false))
        assertFalse(GetNumberCosts.isExtraLine(hasJmpLine = true, move = true))
        assertEquals("$2.45/mo +$50", JmpPrefill.priceLabel("+$50.00", extraLine = true))
        assertEquals("$4.99/mo", JmpPrefill.priceLabel(""))
        assertEquals(GetNumberCosts.jmpMonthly(true), REG_SUBMIT_EXTRA_LINE.removePrefix("Get another for "))
        val extraDeposit = GetNumberCosts.depositLines("$20.00", "", extraLine = true)
        assertTrue(extraDeposit.toString(), extraDeposit.contains("Covers 8 months at $2.45/mo. $0.40 left on balance."))
        assertTrue(GetNumberCosts.depositLines("$20.00", "").contains(PhoneLinkCopy.GN_COST_COVERS))
        val copy = listOf(PhoneLinkCopy.gnStandardOnly(true), PhoneLinkCopy.gnCostJmpNote(true), PhoneLinkCopy.gnDealTitle(true),
            PhoneLinkCopy.unlockClaimCta(normal.pretty, true), NUMBER_CHOICE_ADD, NUMBER_CHOICE_REPLACE, replaceNumberConfirm(null))
        copy.forEach { assertFalse(it, Regex("(?i)your number|\\bown\\b|lifetime").containsMatchIn(it)) }
    }

    private fun entry() = listOf(
        File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
        File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
    ).first { it.isFile }.readText()

    @Test fun my_number_passes_existing_line_mode_to_the_whole_flow() {
        val e = entry()
        assertTrue(e.contains("LocalExtraLinePrice provides pc.android.phonelink.GetNumberCosts.isExtraLine(savedLines.isNotEmpty(), pc.android.phonelink.GnRegMemory.move)"))
        assertTrue(e.contains("extraLine = savedLines.isNotEmpty()"))
        assertTrue(e.contains("loadExtraLineCode = if (gn.extraLine && savedLines.isNotEmpty() && !pc.android.phonelink.GnRegMemory.move)"))
        val add = e.substringAfter("fun addNewNumber() {").substringBefore("fun replaceCurrentNumber()")
        assertTrue(add.contains("saveGn(GetNumberProgress(country = gn.country))"))
        assertTrue(add.contains("screen = 10"))
        assertTrue(add.contains("GnRegMemory.clear()"))
        for (forbidden in listOf("removeLine", "updateLineNumber", "selectLine", "signOut", "replaceFromCode", "addLine(")) {
            assertFalse("adding must not change existing lines: $forbidden", add.contains(forbidden))
        }
        val replace = e.substringAfter("fun replaceCurrentNumber() {").substringBefore("LaunchedEffect(screen, gn)")
        assertTrue(replace, replace.contains("screen = 2"))
        assertTrue(e.contains("2 -> MoveNumberScreen("))
        assertTrue(e.contains("runCmd(JmpNodes.PORT_IN"))
        assertTrue(e.contains("onAddNumber = { openAddNumber"))
    }

    private fun dialogTexts(): List<String> = rule.onAllNodes(
        hasAnyAncestor(isDialog()) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true
    ).fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    @Test fun choice_dialog_has_only_two_options_and_add_opens_245_picker_without_changing_existing_line() {
        val lines = mutableListOf("+13055550100")
        var screen by mutableStateOf("choice")
        var replaced = 0
        var loadedCode = 0
        rule.setContent {
            KeylineTheme {
                when (screen) {
                    "choice" -> NumberChoiceDialog("(305) 555-0100", onAdd = { screen = "pick" }, onReplace = { replaced++; screen = "replace" }, onDismiss = { screen = "home" })
                    "pick" -> CompositionLocalProvider(LocalExtraLinePrice provides GetNumberCosts.isExtraLine(lines.isNotEmpty())) {
                        Column {
                            Box(Modifier.weight(1f)) {
                                GnPickScreen(search = { listOf(normal, second) }, country = "US", region = "DC", areaCode = "202",
                                    onPlace = { _, _, _ -> }, onPick = { screen = "setup" }, onBring = {}, onHaveCode = null, onBack = {},
                                    favorites = favs)
                            }
                        }
                    }
                    "setup" -> GnJmpSignupScreen(tel = normal, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                        run = { _, _, _ -> codeStep() }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                        onPickAnother = {}, onBack = {}, loadExtraLineCode = { loadedCode++; "pBRWZXGIQ" }, previewStep = codeStep())
                    "replace" -> MoveNumberScreen(onBack = {}, onStartMove = {}, canStartMove = true)
                }
            }
        }
        assertEquals(listOf("Add new number", "Replace my number"), dialogTexts())
        val clickable = rule.onAllNodes(hasAnyAncestor(isDialog()) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        assertEquals(2, clickable.size)
        rule.onNodeWithText("Add new number").performClick()
        price("kl-gn-tel-" + normal.e164 + "-price", "$2.45/mo")
        price("kl-gn-tel-" + second.e164 + "-price", "$2.45/mo")
        assertNoOtherPrice(true)
        assertEquals(listOf("+13055550100"), lines)
        assertEquals(0, replaced)
        rule.onNodeWithTag("kl-gn-tel-" + normal.e164).performClick()
        waitTag("kl-gn-extra-line-paid")
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-jmp-deposit").assertDoesNotExist()
        if (rule.onAllNodesWithTag("kl-gn-q-plan_name-usd").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag("kl-gn-q-plan_name-usd").performScrollTo().performClick(); rule.waitForIdle()
        }
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        rule.onNodeWithTag("kl-extra-line-code").assertDoesNotExist()
        assertTrue(loadedCode > 0)
        assertEquals(listOf("+13055550100"), lines)
    }

    private fun codeStep(): CommandStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("You've selected +12025166570 as your JMP number."),
            listOf(
                FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"), FormOption("Referral Code", "code"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "usd"))),
                FormField("code", FieldType.TEXT_SINGLE, "Optional referral code"),
            )), emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    @Test fun replace_requires_confirmation_then_opens_existing_move_flow() {
        var screen by mutableStateOf("choice")
        var replaced = 0
        rule.setContent {
            KeylineTheme {
                if (screen == "choice") NumberChoiceDialog("(305) 555-0100", onAdd = { screen = "pick" },
                    onReplace = { replaced++; screen = "replace" }, onDismiss = { screen = "home" })
                else MoveNumberScreen(onBack = {}, onStartMove = {}, canStartMove = true)
            }
        }
        rule.onNodeWithText("Replace my number").performClick()
        assertEquals(0, replaced)
        rule.onNodeWithTag("kl-number-replace-text").assertTextEquals("Replace (305) 555-0100? The old number will be removed.")
        rule.onNodeWithTag("kl-number-replace-cancel").performClick()
        assertEquals(0, replaced)
        assertEquals(listOf("Add new number", "Replace my number"), dialogTexts())
        rule.onNodeWithText("Replace my number").performClick()
        rule.onNodeWithTag("kl-number-replace-yes").performClick()
        assertEquals(1, replaced)
        rule.onNodeWithTag("kl-pl-move-screen").assertExists()
    }

    @Test fun held_number_screen_uses_the_same_two_choices_when_adding_a_line() {
        var added = 0
        var replaced = 0
        var used = 0
        val held = JmpXml.parseCommand("<command xmlns='http://jabber.org/protocol/commands' node='jabber:iq:register' sessionid='c1' status='completed'>" +
            "<note type='info'>You are already registered with JMP number +13055550142</note></command>")
        rule.setContent {
            CompositionLocalProvider(LocalExtraLinePrice provides true) {
                KeylineTheme {
                    GnJmpSignupScreen(tel = normal, ready = true, preparing = false, prepareError = null, onRetryPrepare = {},
                        run = { _, _, _ -> held }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {},
                        onPickAnother = {}, onBack = {}, onUseHeld = { used++ },
                        onAddFromHeld = { added++ }, onReplaceFromHeld = { replaced++ }, currentNumber = "(305) 555-0142")
                }
            }
        }
        waitTag("kl-number-choice")
        assertEquals(listOf("Add new number", "Replace my number"), dialogTexts())
        rule.onNodeWithTag("kl-gn-held-use").assertDoesNotExist()
        rule.onNodeWithText("Change number").assertDoesNotExist()
        rule.onNodeWithText("Add new number").performClick()
        assertEquals(1, added)
        assertEquals(0, replaced)
        assertEquals(0, used)
    }

    private val lightTheme = mutableStateOf(false)

    private fun simulateInsets() {
        val d = rule.activity.resources.displayMetrics.density
        rule.runOnUiThread {
            val wi = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            fun walk(v: View) {
                androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) walk(v)
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        simulateInsets()
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        val base = rule.activity.window.decorView
        val w = base.width
        val h = base.height
        val d = rule.activity.resources.displayMetrics.density
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {
            val c = android.graphics.Canvas(bmp)
            base.draw(c)
            val views = android.view.inspector.WindowInspector.getGlobalWindowViews()
            for (v: View in views) {
                if (v !== base && v.visibility == View.VISIBLE) {
                    c.drawColor(android.graphics.Color.argb(100, 0, 0, 0))
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    c.save()
                    c.translate(loc[0].toFloat(), loc[1].toFloat())
                    v.draw(c)
                    c.restore()
                }
            }
            val status = 48 * d
            c.drawRect(0f, 0f, w.toFloat(), status, android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
            c.drawText("9:41", 16 * d, status * 0.65f, paint)
        }
        val dir = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: (System.getProperty("java.io.tmpdir") + "/keyline-price245-shots")).apply { mkdirs() }
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (tag in listOf("kl-number-choice", "kl-number-replace-confirm")) {
            val nodes = rule.onAllNodesWithTag(tag).fetchSemanticsNodes()
            for (n in nodes) {
                val y = n.positionOnScreen.y
                assertTrue("$tag top $y must be below status bar", y >= 48 * d)
                assertTrue("$tag must be above navigation bar", y + n.size.height <= h - 24 * d)
            }
        }
    }

    private fun screenshots(light: Boolean) {
        lightTheme.value = light
        rule.setContent {
            val body: @Composable () -> Unit = {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                    NumberChoiceDialog("(305) 555-0100", onAdd = {}, onReplace = {}, onDismiss = {})
                }
            }
            if (light) pc.android.ui.PcTheme(dark = false, dynamic = false) { body() }
            else KeylineTheme { body() }
        }
        val mode = if (light) "light" else "dark"
        capture("number-choice-$mode.png")
        rule.onNodeWithText("Replace my number").performClick()
        capture("number-replace-confirm-$mode.png")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun choice_dialog_dark_screenshot() = screenshots(false)

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun choice_dialog_light_screenshot() = screenshots(true)
}
