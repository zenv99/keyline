package pc.android

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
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

/** 2.2.39 contact lookup on the Calls and Texts tabs. Robolectric, not a phone. Made-up contacts and 555 numbers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Keyline239LookupUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    class Spy { var opened: String? = null; var called: String? = null; var picked = 0 }

    val contacts = listOf(
        PhoneContact(1, "Émile Öztürk", "+1 555 555 0141", "Mobile"),
        PhoneContact(2, "Ann Lee", "(555) 555-0142", "Mobile"),
        PhoneContact(2, "Ann Lee", "555-555-0143", "Home"),
        PhoneContact(3, "Sam Rivera", "555 555 0101", "Mobile"),   // also a recent thread
        PhoneContact(4, "London Office", "+44 20 7946 0123", "Work"),
        PhoneContact(5, "Old Line", "555 555 0144 x12", "Work"),
    )

    private fun pickerSlot(on: Boolean): (@Composable (onNumber: (String) -> Unit) -> Unit)? =
        if (on) ({ Box(Modifier.testTag("kl-test-picker")) { Text("Choose contact") } }) else null

    fun show(spy: Spy, start: PhoneTab, granted: Boolean = true, list: List<PhoneContact> = contacts, noNumber: Boolean = false,
             lines: List<PhoneLineChip> = TabsFixture.oneLine, picker: Boolean = true,
             texts: List<JmpText> = TabsFixture.texts, calls: List<JmpCallEntry> = TabsFixture.calls) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(
                    LocalContactNames provides TabsFixture.names,
                    LocalPhoneContactsOverride provides PhoneContactsState(granted, true, if (granted) list else emptyList()) { spy.picked++ },
                ) {
                    var tab by remember { mutableStateOf(start) }
                    PhoneLinkTabsScreen(tab, { tab = it }, {}, JmpClient.Status.ONLINE, lines, {}, lines.firstOrNull { it.selected }?.label, noNumber, {},
                        texts, TabsFixture.marks, calls, 1, 2, { spy.opened = it }, { spy.called = it }, {},
                        chooseContact = pickerSlot(picker),
                        setup = { Box(Modifier.fillMaxSize().testTag("kl-test-setup")) })
                }
            }
        }
    }

    private fun search(q: String) { rule.onNodeWithTag("kl-search-input").performTextInput(q); rule.waitForIdle() }
    private fun rows(prefix: String) = rule.onAllNodes(hasTestTagStartingWith(prefix))
    private fun hasTestTagStartingWith(p: String) = SemanticsMatcher("tag starts $p") { (it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null } ?: "").let { t -> t.startsWith(p) && !t.endsWith("-text") && !t.endsWith("-call") } }

    @Test fun search_finds_contacts_by_name_with_accents_and_by_number_on_texts() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        search("emile")
        rule.onNodeWithText("Émile Öztürk").assertIsDisplayed()
        rule.onNodeWithTag("kl-search-input").performTextClearance()
        search("555 0142")
        rule.onNodeWithText("Ann Lee").assertIsDisplayed()
    }

    @Test fun someone_with_several_numbers_shows_each_number_with_its_label() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        search("ann")
        rule.onAllNodesWithText("Ann Lee").assertCountEquals(2)
        rule.onNodeWithText("+1 555-555-0142 · Mobile").assertExists()
        rule.onNodeWithText("+1 555-555-0143 · Home").assertExists()
        rule.onNodeWithTag("kl-lookup-contact-2-5555550143-call").performClick()
        assertEquals("+15555550143", spy.called)
    }

    @Test fun recent_matches_come_first_and_a_contact_already_recent_is_not_repeated() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        search("sam")
        rule.onNodeWithTag("kl-jmp-thread-+15555550101").assertExists()
        rule.onNodeWithTag("kl-lookup-contact-3-5555550101").assertDoesNotExist()
    }

    @Test fun text_and_call_buttons_route_to_the_right_number_on_both_tabs() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        search("emile")
        rule.onNodeWithTag("kl-lookup-contact-1-5555550141-text").performClick()
        assertEquals("+15555550141", spy.opened); assertNull(spy.called)
        rule.onNodeWithTag("kl-lookup-contact-1-5555550141-call").performClick()
        assertEquals("+15555550141", spy.called)
    }

    @Test fun row_tap_does_the_tabs_action_and_selecting_never_calls() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        search("emile")
        rule.onNodeWithTag("kl-lookup-contact-1-5555550141").performClick()
        assertEquals("+15555550141", spy.opened); assertNull("text tab row never calls", spy.called)
    }

    @Test fun row_tap_on_calls_calls_that_contact() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        search("london")
        rule.onNodeWithTag("kl-lookup-contact-4-442079460123").performClick()
        assertEquals("+442079460123", spy.called)
    }

    @Test fun a_typed_number_that_is_not_a_contact_offers_text_and_call() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        search("555 555 0188")
        rule.onNodeWithTag("kl-pt-text-number-text").assertIsDisplayed()
        rule.onNodeWithTag("kl-pt-text-number-call").assertIsDisplayed().performClick()
        assertEquals("+15555550188", spy.called)
    }

    @Test fun a_pasted_formatted_number_is_accepted_and_paste_never_calls_or_texts() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        val cm = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("n", "(555) 555-0188"))
        rule.onNodeWithTag("kl-search-input").performSemanticsAction(SemanticsActions.PasteText); rule.waitForIdle()
        rule.onNodeWithTag("kl-pt-call-number").assertIsDisplayed()
        assertNull(spy.called); assertNull(spy.opened)
        rule.onNodeWithTag("kl-pt-call-number-text").performClick()
        assertEquals("+15555550188", spy.opened)
    }

    @Test fun call_rows_in_recent_have_a_text_button_beside_call() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        rule.onAllNodesWithTag("kl-pt-call-text").assertCountEquals(3)
        rule.onAllNodesWithTag("kl-pt-call-text").onFirst().performClick()
        assertEquals("+15555550102", spy.opened); assertNull(spy.called)
    }

    @Test fun without_permission_show_contacts_asks_and_the_picker_stays() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, granted = false)
        rule.onNodeWithTag("kl-lookup-show-contacts").assertDoesNotExist()
        rule.onNodeWithTag("kl-test-picker").assertDoesNotExist()
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-lookup-show-contacts").assertIsDisplayed().performClick()
        assertEquals(1, spy.picked)
        rule.onNodeWithTag("kl-test-picker").assertExists()
        search("555 555 0188")
        rule.onNodeWithTag("kl-pt-text-number").assertIsDisplayed()
    }

    @Test fun granted_but_no_contacts_shown_is_honest_and_keeps_typed_numbers_and_picker() {
        val spy = Spy(); show(spy, PhoneTab.CALLS, granted = true, list = emptyList())
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-lookup-empty").assertTextEquals(PhoneLinkCopy.NO_CONTACTS_SHOWN)
        rule.onNodeWithTag("kl-test-picker").assertExists()
        search("555 555 0188")
        rule.onNodeWithTag("kl-pt-call-number").assertIsDisplayed()
    }

    @Test fun new_button_shows_all_contacts_a_to_z() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithText("A").assertExists()
        rule.onAllNodesWithText("Ann Lee").assertCountEquals(2)
        rule.onNodeWithText("London Office").assertExists()
    }

    @Test fun emergency_short_codes_and_extensions_show_a_reason_and_offer_no_action() {
        val spy = Spy(); show(spy, PhoneTab.CALLS)
        search("911")
        rule.onNodeWithTag("kl-lookup-typed-reason").assertTextEquals(PhoneLinkCopy.NUM_EMERGENCY)
        rule.onNodeWithTag("kl-pt-call-number").assertDoesNotExist()
        rule.onNodeWithTag("kl-search-input").performTextClearance()
        search("12345")
        rule.onNodeWithTag("kl-lookup-typed-reason").assertTextEquals(PhoneLinkCopy.NUM_SHORT_CODE)
        search("ann")
        rule.onNodeWithTag("kl-search-input").performTextClearance()
        search("old")
        rule.onNodeWithText("+44", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-lookup-contact-5-555555014412-call").assertDoesNotExist()
    }

    @Test fun no_actions_without_a_working_number() {
        val spy = Spy(); show(spy, PhoneTab.CALLS, noNumber = true)
        search("emile")
        rule.onNodeWithTag("kl-lookup-contact-1-5555550141-call").assertDoesNotExist()
        rule.onAllNodesWithTag("kl-pt-call-text").assertCountEquals(0)
    }

    @Test fun holding_a_texts_row_or_calls_row_copies_the_number_not_the_name() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS)
        val cm = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        rule.onNodeWithTag("kl-jmp-thread-+15555550101").performTouchInput { longClick() }; rule.waitForIdle()
        assertEquals("+1 555-555-0101", cm.primaryClip!!.getItemAt(0).text.toString())
        assertNull(spy.opened)
        rule.onNodeWithTag("kl-pt-tab-calls").performClick(); rule.waitForIdle()
        rule.onAllNodesWithTag("kl-pt-call-row").onFirst().performTouchInput { longClick() }; rule.waitForIdle()
        assertEquals("+1 555-555-0102", cm.primaryClip!!.getItemAt(0).text.toString())
        assertNull("hold never calls", spy.called)
    }

    @Test fun from_line_label_stays_visible_with_two_lines() {
        val spy = Spy(); show(spy, PhoneTab.TEXTS, lines = TabsFixture.twoLines)
        rule.onNodeWithTag("kl-pt-line-label").assertIsDisplayed()
        rule.onNodeWithTag("kl-pt-texts-not-private").assertIsDisplayed()
    }

    /** 2.2.39 (owner picture): the round + button must never sit over the last row, on Calls, Texts, recents and A to Z. */
    private fun assertLastRowClearsButton(listTag: String, lastText: String) {
        rule.onNodeWithTag(listTag).performScrollToNode(hasText(lastText)); rule.waitForIdle()
        val row = rule.onNodeWithText(lastText).fetchSemanticsNode().boundsInRoot
        val fab = rule.onNodeWithTag("kl-lookup-fab").fetchSemanticsNode().boundsInRoot
        assertTrue("last row bottom " + row.bottom + " is under the button top " + fab.top, row.bottom <= fab.top)
        rule.onNodeWithText(lastText).assertIsDisplayed()
    }

    private val many = (1..40).map { PhoneContact(100L + it, "Zed %02d".format(it), "555 555 %04d".format(2000 + it), "Mobile") }
    private fun allContactsClear(tab: PhoneTab, listTag: String) {
        show(Spy(), tab, list = many)
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        assertLastRowClearsButton(listTag, "Zed 40")
        rule.onNodeWithTag("kl-lookup-fab").assertIsDisplayed()
    }
    @Test fun the_last_contact_scrolls_clear_of_the_round_button_on_texts() = allContactsClear(PhoneTab.TEXTS, "kl-pt-texts-list")
    @Test fun the_last_contact_scrolls_clear_of_the_round_button_on_calls() = allContactsClear(PhoneTab.CALLS, "kl-pt-calls-list")

    private val ids = (1..25).map { "+1555555" + (3000 + it) }
    @Test fun the_last_recent_call_scrolls_clear_of_the_round_button() {
        show(Spy(), PhoneTab.CALLS, calls = ids.mapIndexed { i, n -> JmpCallEntry("c$i", n, JmpCallEntry.Dir.OUT, 1_000_000L + i) })
        assertLastRowClearsButton("kl-pt-calls-list", "+1 555-555-3001")
    }
    @Test fun the_last_recent_text_scrolls_clear_of_the_round_button() {
        show(Spy(), PhoneTab.TEXTS, texts = ids.mapIndexed { i, n -> JmpText("t$i", n, false, "Hello " + (100 + i), 1_000_000L + i, JmpText.State.RECEIVED) })
        assertLastRowClearsButton("kl-pt-texts-list", "Hello 100")
    }
}
