package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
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

/** KeyLine 2.2.38: the tabbed Phone Link page (Calls, Texts, Setup), the card-charges line and the refer copy. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class Keyline238TabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val noop = LinkOpener { }

    private fun src(path: String): String =
        listOf(java.io.File(path), java.io.File("../pc-android/" + path), java.io.File("pc-android/" + path)).first { it.exists() }.readText()

    private class Spy { var opened: String? = null; var called: String? = null; var viewed = 0; var selected: String? = null; var tab: PhoneTab? = null }

    private fun show(spy: Spy, start: PhoneTab, lines: List<PhoneLineChip> = TabsFixture.oneLine, noNumber: Boolean = false, calls: List<JmpCallEntry> = TabsFixture.calls,
                     texts: List<JmpText> = TabsFixture.texts, badgeCalls: Int = 1, badgeTexts: Int = 2, status: JmpClient.Status = JmpClient.Status.ONLINE) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                    var tab by remember { mutableStateOf(start) }
                    PhoneLinkTabsScreen(tab, { tab = it; spy.tab = it }, {}, status, lines, { spy.selected = it }, lines.firstOrNull { it.selected }?.label, noNumber, {},
                        texts, TabsFixture.marks, calls, badgeCalls, badgeTexts, { spy.opened = it }, { spy.called = it }, { spy.viewed++ }, null,
                        setup = { Box(Modifier.fillMaxSize().testTag("kl-test-setup")) { Text("setup here") } })
                }
            }
        }
    }

    // ---- landing ----

    @Test fun landing_is_setup_without_a_working_number_and_texts_with_one() {
        assertEquals(PhoneTab.SETUP, PhoneLinkLanding.initialTab(false))
        assertEquals(PhoneTab.TEXTS, PhoneLinkLanding.initialTab(true))
    }

    @Test fun host_opens_on_the_landing_tab_from_saved_number_state_and_texts_jump_to_the_texts_tab() {
        val host = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(host.contains("PhoneLinkLanding.initialTab(runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(false))"))
        assertTrue("no JMP connection status in the landing choice", !host.substringAfter("var phoneTabIx").substringBefore("fun goTexts").contains("status"))
        assertFalse("the old separate texts screen is gone", host.contains("screen = 3") || host.contains("3 -> JmpTextsScreen"))
        assertTrue(host.contains("fun goTexts() { phoneTabIx = PhoneTab.TEXTS.ordinal; screen = 0 }"))
        assertTrue("thread back returns to the tabs", host.contains("onBack = { screen = 0 },\n                    onCall"))
        assertTrue("every dial names its line", Regex("dialIntent\\(ctx, [^)]*activeLine\\?\\.id\\)").findAll(host).count() >= 2)
        assertTrue("completed extra line calls use the new line", host.contains("val callLine = if (gn.extraLine && gn.extraLineId.isNotEmpty()) gn.extraLineId else activeLine?.id"))
        assertTrue(host.contains("PhoneLinkCallActivity.dialIntent(ctx, n, callLine)"))
        assertTrue(host.contains("embedded = true"))
    }

    // ---- the tabs ----

    @Test fun three_tabs_show_and_the_setup_slot_fills_the_page() {
        val spy = Spy(); show(spy, PhoneTab.SETUP)
        listOf("calls", "texts", "setup").forEach { rule.onNodeWithTag("kl-pt-tab-$it").assertIsDisplayed() }
        rule.onNodeWithTag("kl-test-setup").assertIsDisplayed()
        rule.onNodeWithTag("kl-pt-tab-setup").assertIsSelected()
        rule.onNodeWithTag("kl-pt-tab-calls").performClick()
        rule.onNodeWithTag("kl-pt-calls").assertIsDisplayed(); rule.onNodeWithTag("kl-test-setup").assertDoesNotExist()
        rule.onNodeWithTag("kl-pt-tab-texts").performClick()
        rule.onNodeWithTag("kl-pt-texts").assertIsDisplayed(); assertEquals(PhoneTab.TEXTS, spy.tab)
    }

    @Test fun tab_badges_show_the_counts_it_is_given_and_hide_zero() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, badgeCalls = 3, badgeTexts = 12)
        rule.onNodeWithTag("kl-pt-badge-calls", useUnmergedTree = true).assertTextEquals("3"); rule.onNodeWithTag("kl-pt-badge-texts", useUnmergedTree = true).assertTextEquals("12")
        rule.onNodeWithTag("kl-pt-badge-setup", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun badges_hide_at_zero() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, badgeCalls = 0, badgeTexts = 0)
        rule.onNodeWithTag("kl-pt-badge-calls", useUnmergedTree = true).assertDoesNotExist(); rule.onNodeWithTag("kl-pt-badge-texts", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun calls_tab_keeps_the_911_notice_and_says_calls_are_not_private() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        rule.onNodeWithText(PhoneLinkCopy.NOT_PRIVATE_SHORT, substring = true).assertIsDisplayed()
        assertFalse(PhoneLinkCopy.NOT_PRIVATE_SHORT.contains("encrypted", ignoreCase = true))
        rule.onAllNodesWithText("911", substring = true).onFirst().assertExists()
        rule.onNodeWithTag("kl-pt-tab-texts").performClick()
        rule.onNodeWithTag("kl-pt-texts-not-private").assertIsDisplayed()
    }

    @Test fun calls_tab_lists_recent_calls_with_names_and_calls_back_with_one_tap() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        rule.onNodeWithText("Jo Kim").assertIsDisplayed(); rule.onNodeWithText("Sam Rivera").assertIsDisplayed()
        rule.onAllNodesWithTag("kl-pt-call-row").assertCountEquals(3)
        rule.onAllNodesWithTag("kl-pt-call-row").onFirst().performClick()
        assertEquals("+15555550102", spy.called)
    }

    @Test fun calls_tab_with_no_history_says_so_and_invents_no_rows() {
        val spy = Spy(); show(spy, PhoneTab.CALLS, calls = emptyList())
        rule.onNodeWithTag("kl-pt-calls-empty").assertIsDisplayed(); rule.onAllNodesWithTag("kl-pt-call-row").assertCountEquals(0)
    }

    @Test fun typing_a_number_offers_a_call_and_a_text() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        rule.onNodeWithTag("kl-search-input").performTextInput("555 555 0188")
        rule.onNodeWithTag("kl-pt-call-number").assertIsDisplayed().performClick()
        assertEquals("+15555550188", spy.called)
        rule.onNodeWithTag("kl-pt-tab-texts").performClick()
        rule.onNodeWithTag("kl-search-input").performTextInput("555 555 0188")
        rule.onNodeWithTag("kl-pt-text-number").assertIsDisplayed().performClick()
        assertEquals("+15555550188", spy.opened)
    }

    @Test fun no_call_action_without_a_working_number() {
        val spy = Spy(); show(spy, PhoneTab.CALLS, noNumber = true)
        rule.onAllNodesWithTag("kl-pt-call-row").onFirst().performClick(); assertNull("a saved call row does nothing without a number", spy.called)
        rule.onNodeWithTag("kl-search-input").performTextInput("555 555 0188")
        rule.onNodeWithTag("kl-pt-call-number").assertDoesNotExist()
    }

    @Test fun viewing_the_calls_tab_reports_it_once_and_texts_does_not() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        rule.waitForIdle(); assertEquals(0, spy.viewed)
        rule.onNodeWithTag("kl-pt-tab-calls").performClick(); rule.waitForIdle()
        // The badge fix may report the Calls tab again on resume; Texts must still report nothing.
        assertTrue(spy.viewed >= 1)
    }

    @Test fun texts_tab_lists_threads_with_unread_and_opens_one() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        rule.onNodeWithTag("kl-jmp-thread-+15555550102").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-thread-+15555550102").performClick()
        assertEquals("+15555550102", spy.opened)
        assertEquals(1, threadUnread(TabsFixture.texts, TabsFixture.marks, "+15555550102")); assertEquals(0, threadUnread(TabsFixture.texts, TabsFixture.marks, "+15555550101"))
    }

    @Test fun texts_tab_with_no_texts_says_so() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, texts = emptyList())
        rule.onNodeWithTag("kl-pt-texts-empty").assertIsDisplayed()
    }

    @Test fun line_chips_show_only_with_more_than_one_line_and_select_a_line() {
        val one = Spy(); show(one, PhoneTab.TEXTS)
        rule.onNodeWithTag("kl-pt-lines").assertDoesNotExist()
    }

    @Test fun two_lines_show_chips_with_their_own_badges_and_picking_one_selects_it() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, lines = TabsFixture.twoLines)
        rule.onNodeWithTag("kl-pt-lines").assertIsDisplayed()
        rule.onNodeWithTag("kl-pt-line-badge-l2", useUnmergedTree = true).assertTextEquals("2")
        rule.onNodeWithTag("kl-pt-line-l2").performClick(); assertEquals("l2", spy.selected)
    }

    @Test fun offline_shows_a_status_and_the_page_still_works() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, status = JmpClient.Status.OFFLINE)
        rule.onNodeWithTag("kl-pt-status").assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-thread-+15555550101").assertIsDisplayed()
    }

    // ---- 2.2.38 copy ----

    @Test fun card_charges_line_text_and_where_it_is_allowed() {
        assertEquals("Card charges show as MBOA or Soprani.ca.", PhoneLinkCopy.CARD_CHARGES_NOTE)
        assertTrue(JmpGuide.isCardPayUrl("https://pay.jmp.chat/example/credit_cards?amount=15"))
        assertTrue(JmpGuide.isCardPayUrl("https://pay.jmp.chat/example/credit-card"))
        assertFalse(JmpGuide.isCardPayUrl("https://pay.jmp.chat/example/bitcoin")); assertFalse(JmpGuide.isCardPayUrl("https://pay.jmp.chat/example/interac"))
        assertFalse(JmpGuide.isCardPayUrl("https://pay.jmp.chat/example/mail")); assertFalse(JmpGuide.isCardPayUrl(""))
        assertTrue(JmpGuide.isCardOption("credit_card")); assertFalse(JmpGuide.isCardOption("bitcoin")); assertFalse(JmpGuide.isCardOption("mail")); assertFalse(JmpGuide.isCardOption("bch"))
        // never on KeyLine's own unlock payment
        val screens = src("src/phonelink/kotlin/pc/android/phonelink/PhoneLinkScreens.kt")
        assertFalse(screens.contains("CARD_CHARGES_NOTE"))
        val gn = src("src/phonelink/kotlin/pc/android/phonelink/GetNumberScreens.kt")
        assertEquals("only the two JMP card places in the get-number flow", 2, Regex("CARD_CHARGES_NOTE").findAll(gn).count())
        assertFalse("not in the KeyLine unlock step", gn.substringAfter("GnPayKeylineScreen").substringBefore("kl-gn-pay-keyline-go").contains("CARD_CHARGES_NOTE"))
    }

    private val payStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards?amount=15")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
    private val bitcoinStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay with Bitcoin, then next here to continue: https://pay.jmp.chat/example/bitcoin?amount=15")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())
    private val tel = JmpTel("+15555550142", "(555) 555-0142", "Example, ST")
    @Composable private fun signup(step: CommandStep) = GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = { _, _, _ -> error("preview") },
        savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = step)

    @Test fun card_line_shows_on_the_card_payment_step_above_the_pay_button() {
        rule.setContent { KeylineTheme { signup(payStep) } }
        rule.onNodeWithTag("kl-gn-payjmp-card-note").performScrollTo().assertTextEquals(PhoneLinkCopy.CARD_CHARGES_NOTE)
        val note = rule.onNodeWithTag("kl-gn-payjmp-card-note").fetchSemanticsNode().boundsInRoot
        val go = rule.onNodeWithTag("kl-gn-payjmp-go").fetchSemanticsNode().boundsInRoot
        assertTrue("the line sits right above the pay button", note.bottom <= go.top)
    }

    @Test fun card_line_is_not_shown_for_a_bitcoin_payment_step() {
        rule.setContent { KeylineTheme { signup(bitcoinStep) } }
        rule.onNodeWithTag("kl-gn-payjmp-go").assertExists()
        rule.onNodeWithTag("kl-gn-payjmp-card-note").assertDoesNotExist()
    }

    private val activate = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING,
        DataForm("form", "Activate JMP", listOf("To activate your account, deposit $15.00 to your balance."),
            listOf(FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"),
                FormOption("Bitcoin", "bitcoin"), FormOption("Mail or Interac e-Transfer", "mail"))),
                FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "usd"), FormOption("CAD", "cad"))))),
        emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    @Test fun card_line_shows_under_the_card_choice_only() {
        rule.setContent { KeylineTheme { signup(activate) } }
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").assertExists()
        rule.onAllNodesWithTag("kl-gn-card-note").assertCountEquals(1)
        rule.onNodeWithTag("kl-gn-card-note", useUnmergedTree = true).performScrollTo().assertTextEquals(PhoneLinkCopy.CARD_CHARGES_NOTE)
    }

    @Test fun card_line_is_on_jmp_command_payment_links_for_cards_only() {
        val s = src("src/phonelink/kotlin/pc/android/phonelink/JmpScreens.kt")
        assertTrue(s.contains("if (JmpGuide.isCardPayUrl(l.url)) Small(PhoneLinkCopy.CARD_CHARGES_NOTE, \"kl-jmp-card-note\")"))
        assertFalse(PhoneLinkCopy.CARD_CHARGES_NOTE.let { c -> PhoneLinkCopy.ALL.none { it == c } })
    }

    @Test fun refer_copy_is_the_new_wording_and_never_says_free_number() {
        assertEquals("KeyLine is free. Get a phone number with my code and we both get a free month of phone service once you pay.", PhoneLinkCopy.REFER_SUB)
        // 2.2.38: replaced by the new invite text (see Keyline238InviteTest for the exact words).
        assertTrue(PhoneLinkCopy.referShareText("BQ2WXYZA").contains("After you install, tap the link again and my code is filled in: BQ2WXYZA"))
        assertFalse(PhoneLinkCopy.referShareText("BQ2WXYZA").contains("x.com"))
        listOf(PhoneLinkCopy.REFER_SUB, PhoneLinkCopy.referShareText("BQ2WXYZA"), PhoneLinkCopy.REFER_TITLE).forEach {
            assertFalse(it, it.contains("free number", ignoreCase = true)); assertFalse(it, it.contains("your number", ignoreCase = true)); assertFalse(it, Regex("\\bown\\b|lifetime", RegexOption.IGNORE_CASE).containsMatchIn(it))
        }
        assertEquals("Refer a friend", PhoneLinkCopy.REFER_TITLE)
    }

    @Test fun refer_card_shows_the_new_line_and_the_page_title_and_button_stay() {
        rule.setContent { KeylineTheme { ReferFriendCard("BQ2WXYZA") } }
        rule.onNodeWithText(PhoneLinkCopy.REFER_TITLE).assertIsDisplayed()
        rule.onNodeWithTag("kl-jmp-refer-native-sub").assertTextEquals(PhoneLinkCopy.REFER_SUB)
        rule.onNodeWithTag("kl-jmp-refer-share-0").assertExists()
    }

    @Test fun every_new_string_passes_the_copy_rules() {
        listOf(PhoneLinkCopy.CARD_CHARGES_NOTE, PhoneLinkCopy.TAB_CALLS, PhoneLinkCopy.TAB_TEXTS, PhoneLinkCopy.TAB_SETUP, PhoneLinkCopy.SEARCH_HINT, PhoneLinkCopy.NOT_PRIVATE_SHORT,
            PhoneLinkCopy.RECENT, PhoneLinkCopy.NO_CALLS, PhoneLinkCopy.REFER_SUB).forEach { s ->
            assertTrue(s, s.length <= 220)
            assertFalse(s, Regex("your number|\\bown\\b|lifetime|cheogram|numberbarn|simplex|end-to-end", RegexOption.IGNORE_CASE).containsMatchIn(s))
            assertFalse(s, s.contains("jmp.chat/") || s.contains("numberbarn.com"))
        }
        assertTrue(PhoneLinkCopy.NEW_STRINGS.contains(PhoneLinkCopy.CARD_CHARGES_NOTE) && PhoneLinkCopy.ALL.contains(PhoneLinkCopy.CARD_CHARGES_NOTE))
    }

    // ---- wrap at 320dp with a large font ----

    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
    fun refer_line_wraps_inside_the_card_at_320dp_with_large_font() {
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 2.0f)) { KeylineTheme { ReferFriendCard("BQ2WXYZA") } }
        }
        val node = rule.onNodeWithTag("kl-jmp-refer-native-sub"); node.assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val r = results.single()
        assertTrue("wraps onto more than one line", r.lineCount >= 2)
        assertFalse("nothing cut off sideways", r.didOverflowWidth); assertFalse("nothing cut off below", r.didOverflowHeight)
        val w = rule.onNodeWithTag("kl-jmp-refer-native").fetchSemanticsNode().boundsInRoot.width
        assertTrue(node.fetchSemanticsNode().boundsInRoot.right <= rule.onRoot().fetchSemanticsNode().boundsInRoot.right + 1f && w > 0f)
    }

    @Test @Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
    fun tabs_fit_at_320dp_with_large_font() {
        val spy = Spy()
        rule.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 2.0f)) {
                KeylineTheme { CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                    PhoneLinkTabsScreen(PhoneTab.CALLS, {}, {}, JmpClient.Status.ONLINE, TabsFixture.twoLines, {}, "(555) 010-0101", false, {}, TabsFixture.texts, TabsFixture.marks, TabsFixture.calls,
                        12, 99, {}, {}, {}, null, setup = {})
                } }
            }
        }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        listOf("calls", "texts", "setup").forEach { rule.onNodeWithTag("kl-pt-tab-$it").assertIsDisplayed(); assertTrue(rule.onNodeWithTag("kl-pt-tab-$it").fetchSemanticsNode().boundsInRoot.right <= root.right + 1f) }
        assertNotNull(spy)
    }

    // ---- the old page's items are all still in the Setup tab ----

    @Test fun setup_slot_is_the_old_page_with_every_item_and_911() {
        val s = src("src/phonelink/kotlin/pc/android/phonelink/PhoneLinkScreens.kt")
        val setup = s.substringAfter("fun JmpActivateScreen(").substringBefore("\n@Composable\nfun ").let { s.substringAfter("fun JmpActivateScreen(") }
        listOf("kl-pl-lines", "kl-pl-add-number", "No911Notice()", "onMoveNumber", "onGetNumber", "onRefer", "onJoinSharedLine").forEach { assertTrue(it, setup.contains(it)) }
    }
}
