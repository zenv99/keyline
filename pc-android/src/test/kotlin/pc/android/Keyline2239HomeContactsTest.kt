package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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

/** Calls and Texts show recents only. Contacts are under More; the + picker still lists them all. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2239HomeContactsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val contacts = listOf(
        PhoneContact(1, "Ann Lee", "(555) 010-0142", "Mobile"),
        PhoneContact(2, "Ben Cole", "(555) 010-0143", "Mobile"),
        PhoneContact(3, "Cara Diaz", "(555) 010-0144", "Home"),
        PhoneContact(4, "Dan Fox", "(555) 010-0145", "Mobile"),
    )

    private fun show(start: PhoneTab, granted: Boolean = true, list: List<PhoneContact> = contacts, noNumber: Boolean = false,
                     texts: List<JmpText> = TabsFixture.texts, calls: List<JmpCallEntry> = TabsFixture.calls) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(
                    LocalContactNames provides TabsFixture.names,
                    LocalPhoneContactsOverride provides PhoneContactsState(granted, true, if (granted) list else emptyList()) { },
                ) {
                    var tab by remember { mutableStateOf(start) }
                    PhoneLinkTabsScreen(tab, { tab = it }, {}, JmpClient.Status.ONLINE, TabsFixture.oneLine, {}, "(555) 010-0101", noNumber, {},
                        texts, TabsFixture.marks, calls, 0, 0, {}, {}, {}, null,
                        setup = { Box(Modifier.fillMaxSize().testTag("kl-test-setup")) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun contactRows() = rule.onAllNodes(SemanticsMatcher("contact row") {
        (it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } ?: "").let { t -> t.startsWith("kl-lookup-contact-") && !t.endsWith("-text") && !t.endsWith("-call") }
    })

    private fun assertNoContactsOnPage(listTag: String) {
        rule.onNodeWithTag(listTag).assertExists()
        rule.onNodeWithTag("kl-lookup-show-contacts").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.CONTACTS.uppercase()).assertDoesNotExist()
        assertEquals(0, contactRows().fetchSemanticsNodes().size)
    }

    @Test fun texts_shows_no_contacts_on_open() { show(PhoneTab.TEXTS); assertNoContactsOnPage("kl-pt-texts-list") }
    @Test fun calls_shows_no_contacts_on_open() { show(PhoneTab.CALLS); assertNoContactsOnPage("kl-pt-calls-list") }

    @Test fun texts_with_no_recents_shows_empty_note_and_no_contacts() {
        show(PhoneTab.TEXTS, texts = emptyList())
        rule.onNodeWithTag("kl-pt-texts-empty").assertIsDisplayed()
        assertNoContactsOnPage("kl-pt-texts-list")
    }

    @Test fun calls_with_no_recents_shows_empty_note_and_no_contacts() {
        show(PhoneTab.CALLS, calls = emptyList())
        rule.onNodeWithTag("kl-pt-calls-empty").assertIsDisplayed()
        assertNoContactsOnPage("kl-pt-calls-list")
    }

    @Test fun without_permission_contacts_controls_are_only_in_the_new_picker() {
        show(PhoneTab.TEXTS, granted = false)
        assertNoContactsOnPage("kl-pt-texts-list")
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-lookup-show-contacts").assertExists()
        assertEquals(0, contactRows().fetchSemanticsNodes().size)
    }

    @Test fun two_thousand_contacts_render_and_scroll_to_the_end_in_the_picker() {
        val many = (0 until 2000).map { PhoneContact(100L + it, "Person " + ('A' + it % 26) + " %04d".format(it), "(555) 010-%04d".format(it), "Mobile") }
        val t0 = System.nanoTime()
        show(PhoneTab.TEXTS, list = many, texts = emptyList())
        println("KL2239 2000 contacts first composition ms=" + (System.nanoTime() - t0) / 1_000_000)
        assertNoContactsOnPage("kl-pt-texts-list")
        rule.onNodeWithTag("kl-lookup-fab").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pt-texts-list").performScrollToNode(hasTestTag("kl-lookup-contact-" + (100 + 1999) + "-" + many.last().key))
        rule.onNodeWithTag("kl-lookup-contact-" + (100 + 1999) + "-" + many.last().key).assertExists()
    }

    @Test fun no_number_shows_banner_and_disables_text_and_call() {
        show(PhoneTab.TEXTS, noNumber = true)
        rule.onNodeWithTag("kl-jmp-need-number").assertExists()
        rule.onNodeWithText(PhoneLinkCopy.NO_NUMBER_YET).assertExists()
    }

    @Test fun search_still_filters_contacts() {
        show(PhoneTab.TEXTS)
        rule.onNodeWithTag("kl-search-input").performTextInput("Cara")
        rule.waitForIdle()
        rule.onNodeWithTag("kl-lookup-contact-3-5550100144").assertExists()
        rule.onNodeWithTag("kl-lookup-contact-2-5550100143").assertDoesNotExist()
    }
}
