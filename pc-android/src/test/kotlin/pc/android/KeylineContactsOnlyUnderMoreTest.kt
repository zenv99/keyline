package pc.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import pc.android.home.*
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** Contacts live under More. Phone Link keeps only the picker for starting a new text or call. Made-up numbers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineContactsOnlyUnderMoreTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var screen by mutableStateOf("home")
    private var granted by mutableStateOf(true)
    private val opened = mutableListOf<String>()
    private val called = mutableListOf<String>()
    private val openedContacts = mutableListOf<ContactUi>()
    private val cm get() = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private val phone = listOf(
        ContactUi(0L, "Ann Lee", ContactPlace.PHONE, "p1", "(555) 555-0142"),
        ContactUi(0L, "Ben Cole", ContactPlace.SAVED, "+447700900123", "+447700900123"),
        ContactUi(0L, "+15555550144", ContactPlace.PHONE, "p3", "+15555550144"),
        ContactUi(0L, "Cara Mail", ContactPlace.PHONE, "e4", "cara@example.com"),
        ContactUi(5L, "Dan Keyline"),
    )
    private val lookup = listOf(
        PhoneContact(1, "Ann Lee", "(555) 555-0142", "Mobile"),
        PhoneContact(2, "Ben Cole", "+447700900123", "Mobile"),
    )

    private fun show(start: String = "home") {
        screen = start
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(
                    LocalContactNames provides TabsFixture.names,
                    LocalPhoneContactsOverride provides PhoneContactsState(granted, true, if (granted) lookup else emptyList()) {},
                ) {
                    key(screen) {
                        when (screen) {
                            "home" -> {
                                var tab by remember { mutableStateOf(HomeTab.CHATS) }
                                var q by remember { mutableStateOf("") }
                                Box {
                                    KeylineHomeScreen(
                                        KeylineSamples.me, tab, { tab = it }, q, { q = it },
                                        onProfile = {}, onNewAction = {}, showMyNumber = false,
                                        chats = {}, calls = {}, numbers = {},
                                        contacts = { query -> ContactsTab(phone, query, onOpen = { openedContacts.add(it) }) },
                                        settings = {}, mesh = {},
                                    )
                                }
                            }
                            "legacy" -> JmpTextsScreen(TabsFixture.texts, JmpClient.Status.ONLINE,
                                onOpen = { opened.add(it) }, onBack = {}, onCall = { called.add(it) })
                            else -> {
                                var tab by remember { mutableStateOf(if (screen == "calls") PhoneTab.CALLS else if (screen == "setup") PhoneTab.SETUP else PhoneTab.TEXTS) }
                                PhoneLinkTabsScreen(
                                    tab, { tab = it }, {}, JmpClient.Status.ONLINE, TabsFixture.oneLine, {}, "(555) 010-0101", false, {},
                                    TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 0, 0,
                                    { opened.add(it) }, { called.add(it) }, {},
                                    chooseContact = { Box(Modifier.testTag("kl-test-picker")) { Text("Choose contact") } },
                                    setup = { Text("Setup page") },
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun go(s: String) { rule.runOnIdle { screen = s }; rule.waitForIdle() }
    private fun clip(): String? = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    private fun setClip(s: String) { cm.setPrimaryClip(ClipData.newPlainText("test", s)) }

    private fun assertNoContactEntries() {
        val nodes = rule.onAllNodes(SemanticsMatcher("phone contact controls") {
            val t = it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } ?: ""
            t.startsWith("kl-lookup-contact-") || t == "kl-lookup-show-contacts" || t == "kl-test-picker" || t == "kl-contacts-choose"
        }, useUnmergedTree = true)
        assertEquals(0, nodes.fetchSemanticsNodes().size)
        rule.onNodeWithText(PhoneLinkCopy.CONTACTS.uppercase()).assertDoesNotExist()
        rule.onNodeWithText("Ann Lee").assertDoesNotExist()
        rule.onNodeWithText("Ben Cole").assertDoesNotExist()
    }

    private fun paste() {
        rule.onNodeWithTag("kl-search-input").performClick()
        rule.onNodeWithTag("kl-search-input").performSemanticsAction(SemanticsActions.PasteText)
        rule.waitForIdle()
    }

    @Test fun phone_link_texts_calls_and_setup_do_not_list_contacts() {
        show("texts")
        for (allowed in listOf(true, false)) {
            rule.runOnIdle { granted = allowed }
            go("texts")
            rule.onNodeWithTag("kl-pt-tab-texts").performClick(); rule.waitForIdle()
            assertNoContactEntries()
            rule.onNodeWithTag("kl-jmp-thread-+15555550101").assertExists()
            rule.onNodeWithTag("kl-pt-tab-calls").performClick(); rule.waitForIdle()
            assertNoContactEntries()
            assertTrue(rule.onAllNodesWithTag("kl-pt-call-row").fetchSemanticsNodes().isNotEmpty())
            rule.onNodeWithTag("kl-pt-tab-setup").performClick(); rule.waitForIdle()
            assertNoContactEntries()
            rule.onNodeWithText("Setup page").assertExists()
        }
        go("legacy")
        assertNoContactEntries()
    }

    @Test fun more_tab_still_shows_all_contacts() {
        show("home")
        rule.onNodeWithTag("kl-tab-contacts").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-contacts-list").assertIsDisplayed()
        phone.forEach { rule.onNodeWithText(it.name).assertExists() }
        rule.onNodeWithText("Ann Lee").performClick()
        assertEquals(listOf(phone[0]), openedContacts)
    }

    @Test fun new_text_and_new_call_pickers_find_contacts() {
        show("texts")
        for (s in listOf("texts", "calls")) {
            go(s)
            rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Ann Lee").assertExists()
            rule.onNodeWithText("Ben Cole").assertExists()
            rule.onNodeWithTag("kl-search-input").performTextInput("ann"); rule.waitForIdle()
            val tag = "kl-lookup-contact-1-5555550142"
            rule.onNodeWithTag(tag).assertExists()
            rule.onNodeWithText("Ben Cole").assertDoesNotExist()
            if (s == "texts") {
                rule.onNodeWithTag("$tag-text").performClick()
                assertEquals("+15555550142", opened.last())
            } else {
                rule.onNodeWithTag("$tag-call").performClick()
                assertEquals("+15555550142", called.last())
            }
        }
        rule.runOnIdle { granted = false }
        go("texts")
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-lookup-show-contacts").assertExists()
        rule.onNodeWithTag("kl-test-picker").assertExists()
    }

    @Test fun hold_contact_in_more_copies_only_its_number_and_shows_copied() {
        show("home")
        rule.onNodeWithTag("kl-tab-contacts").performClick(); rule.waitForIdle()
        val cases = listOf(
            Triple("Ann Lee", phone[0].detail, phone[0]),
            Triple("Ben Cole", phone[1].detail, phone[1]),
            Triple("+15555550144", phone[2].detail, phone[2]),
        )
        for ((name, number, c) in cases) {
            setClip("before")
            val target = when (c) {
                phone[1] -> rule.onNodeWithText("Saved number · " + number, useUnmergedTree = true)
                phone[0] -> rule.onNodeWithText("Phone · " + number, useUnmergedTree = true)
                else -> rule.onNodeWithText(name, useUnmergedTree = true)
            }
            target.performTouchInput { longClick() }
            rule.waitForIdle()
            assertEquals(number, clip())
            assertEquals("Copied", ShadowToast.getTextOfLatestToast())
        }
        assertTrue("copy never opens the contact", openedContacts.isEmpty())

        setClip("before")
        rule.onNodeWithText("Cara Mail").performTouchInput { longClick() }
        rule.onNodeWithText("Dan Keyline").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("before", clip())

    }

    @Test fun number_copied_in_more_pastes_into_new_text_and_call_fields() {
        show("home")
        rule.onNodeWithTag("kl-tab-contacts").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Ben Cole").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("+447700900123", clip())

        go("texts")
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        paste()
        rule.onNodeWithTag("kl-search-input").assertTextContains("+447700900123")
        assertTrue(opened.isEmpty() && called.isEmpty())
        rule.onNodeWithTag("kl-lookup-contact-2-447700900123-text").performClick()
        assertEquals(listOf("+447700900123"), opened)

        go("calls")
        paste()
        rule.onNodeWithTag("kl-search-input").assertTextContains("+447700900123")
        rule.onNodeWithTag("kl-lookup-contact-2-447700900123-call").performClick()
        assertEquals(listOf("+447700900123"), called)

        // A formatted number not in contacts, as copied from a web page or another contacts app.
        val formatted = String(charArrayOf('\u202A')) + "+1\u00A0555\u2011555\u20110188".replace("\u00A0", "\u202F") + String(charArrayOf('\u202C'))
        setClip(formatted)
        go("texts")
        paste()
        assertEquals(1, opened.size); assertEquals(1, called.size)
        rule.onNodeWithTag("kl-pt-text-number-text").performClick()
        assertEquals("+15555550188", opened.last())

        go("calls")
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        paste()
        rule.onNodeWithTag("kl-pt-call-number-call").performClick()
        assertEquals("+15555550188", called.last())

        setClip("(555) 555-0142")
        go("legacy")
        rule.onNodeWithTag("kl-jmp-new-number").performClick()
        rule.onNode(hasSetTextAction(), useUnmergedTree = true).performSemanticsAction(SemanticsActions.PasteText)
        rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-new-number").assertTextContains("(555) 555-0142")
        assertEquals(2, opened.size)
        rule.onNodeWithTag("kl-jmp-new").performClick()
        assertEquals("+15555550142", opened.last())
    }

    @Test fun pasted_extensions_and_emergency_numbers_are_still_refused() {
        assertEquals(NumberCheck.Emergency, PhoneNumbers.check("\u200E911"))
        assertEquals(NumberCheck.Extension, PhoneNumbers.check("555 555 0144 x12"))
        assertEquals(NumberCheck.NotANumber, PhoneNumbers.check("Ann Lee"))
        assertEquals("Ann Lee", PhoneNumbers.cleanPasted("Ann Lee"))
        assertNull(ContactNumberCopy.number(ContactUi(0L, "Id", ContactPlace.TELEGRAM, "1", "1234567890")))
        assertEquals("+15555550142", ContactNumberCopy.clean("\u2066+15555550142\u2069"))
    }
}
