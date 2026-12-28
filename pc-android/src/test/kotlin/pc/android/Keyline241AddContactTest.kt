package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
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
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

/** KeyLine 2.2.41: home plus menu -> Add contact -> pick a platform. Robolectric, not a phone. Fictional 555-01xx numbers only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
class Keyline241AddContactTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("/workspace/kl2241-addcontact/pics").apply { mkdirs() }
    private val all = listOf(AddContactPlatform.KEYLINE, AddContactPlatform.MY_NUMBER, AddContactPlatform.WHATSAPP, AddContactPlatform.SIGNAL, AddContactPlatform.IMESSAGE)
    private val base2241 = listOf(AddContactPlatform.KEYLINE, AddContactPlatform.MY_NUMBER, AddContactPlatform.IMESSAGE)

    private fun tag(p: AddContactPlatform) = "kl-add-contact-" + p.name.lowercase().replace('_', '-')

    private fun home(platforms: List<AddContactPlatform> = all, onNewAction: (NewAction) -> Unit = {}) = rule.setContent {
        KeylineTheme {
            Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) {
                var tab by remember { mutableStateOf(HomeTab.CHATS) }; var q by remember { mutableStateOf("") }
                KeylineHomeScreen(KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = onNewAction,
                    chats = { query -> ChatRowsList(KeylineSamples.chats, query, {}, onSearchAction = {}) },
                    calls = { query -> CallsTab(KeylineSamples.calls, KeylineSamples.contacts, query) { _, _ -> } },
                    numbers = { NumbersTab() }, contacts = { query -> ContactsTab(KeylineSamples.contacts, query) }, settings = {},
                    addContactPlatforms = platforms, myNumberUnread = 0)
            }
        }
    }

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    private fun pressBack() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun add_contact_is_first_in_plus_menu_and_opens_picker() {
        home()
        rule.onNodeWithTag("kl-fab").performClick()
        rule.onNodeWithTag("kl-new-add-contact").assertIsDisplayed()
        rule.onNodeWithText(ADD_CONTACT_LABEL).assertIsDisplayed()
        val first = top("kl-new-add-contact")
        listOf("kl-new-chat", "kl-new-scan", "kl-new-private-group", "kl-new-public-group").forEach { assertTrue("$it stays below Add contact", top(it) > first) }
        // Existing rows are all still there.
        listOf("New chat", "Scan QR code", "New private group", "New public group").forEach { rule.onNodeWithText(it).assertExists() }
        capture("1-plus-menu-dark")
        rule.onNodeWithTag("kl-new-add-contact").performClick()
        rule.onNodeWithTag("kl-add-contact-list").assertIsDisplayed()
        rule.onNodeWithTag("kl-new-menu").assertDoesNotExist()
    }

    @Test fun picker_shows_each_row_with_its_exact_note() {
        home(all)
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-add-contact").performClick()
        val notes = mapOf(
            AddContactPlatform.KEYLINE to "Most private.",
            AddContactPlatform.MY_NUMBER to "Not private. Phone companies can read it.",
            AddContactPlatform.WHATSAPP to "Encrypted, but Meta sees who you talk to.",
            AddContactPlatform.SIGNAL to "Encrypted by Signal.",
            AddContactPlatform.IMESSAGE to "Goes through your Mac. Green texts aren't private.",
        )
        all.zipWithNext().forEach { (a, b) -> assertTrue("$a above $b", top(tag(a)) < top(tag(b))) }
        notes.forEach { (p, n) ->
            rule.onNodeWithTag(tag(p)).assertIsDisplayed()
            rule.onNodeWithTag(tag(p) + "-note", useUnmergedTree = true).assertTextEquals(n)
        }
        capture("2-picker-all-platforms-dark")
    }

    @Test fun build_without_whatsapp_and_signal_hides_their_rows() {
        assertEquals(base2241, addContactPlatforms(myNumber = true, bridges = listOf(AddContactPlatform.IMESSAGE)))
        assertEquals(listOf(AddContactPlatform.KEYLINE, AddContactPlatform.IMESSAGE), addContactPlatforms(myNumber = false, bridges = listOf(AddContactPlatform.IMESSAGE)))
        assertEquals(listOf(AddContactPlatform.KEYLINE), addContactPlatforms(myNumber = false, bridges = emptyList()))
        val expectedBridges = buildList {
            if (pc.android.bridges.whatsapp.WhatsAppBridgeFactory.AVAILABLE) add(AddContactPlatform.WHATSAPP)
            if (pc.android.bridges.signal.SignalBridgeFactory.AVAILABLE) add(AddContactPlatform.SIGNAL)
            add(AddContactPlatform.IMESSAGE)
            // Additional bridges appear only in builds that enable them (all off by default).
            if (pc.android.bridges.telegram.TelegramBridgeFactory.AVAILABLE) add(AddContactPlatform.TELEGRAM)
            if (pc.android.bridges.meta.MetaBridgeFactory.AVAILABLE) {
                add(AddContactPlatform.MESSENGER)
                add(AddContactPlatform.INSTAGRAM)
            }
            if (pc.android.bridges.gmessages.GoogleMessagesBridgeFactory.AVAILABLE) add(AddContactPlatform.GOOGLE_MESSAGES)
            if (pc.android.bridges.slack.SlackBridgeFactory.AVAILABLE) add(AddContactPlatform.SLACK)
            if (pc.android.bridges.meshcore.MeshCoreBridgeFactory.AVAILABLE) add(AddContactPlatform.MESHCORE)
        }
        assertEquals(expectedBridges, pc.android.bridgesentry.BridgesEntry.addContactPlatforms())
        home(addContactPlatforms(myNumber = true, bridges = listOf(AddContactPlatform.IMESSAGE)))
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-add-contact").performClick()
        rule.onNodeWithTag(tag(AddContactPlatform.KEYLINE)).assertExists()
        rule.onNodeWithTag(tag(AddContactPlatform.WHATSAPP)).assertDoesNotExist()
        rule.onNodeWithTag(tag(AddContactPlatform.SIGNAL)).assertDoesNotExist()
        rule.onNodeWithText("Coming soon", substring = true).assertDoesNotExist()
        capture("3-picker-2.2.41-build-dark")
    }

    @Test fun keyline_row_opens_what_new_chat_opens() {
        val actions = mutableListOf<NewAction>()
        home(onNewAction = { actions += it })
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-add-contact").performClick()
        rule.onNodeWithTag(tag(AddContactPlatform.KEYLINE)).performClick()
        assertEquals(listOf(NewAction.NEW_CHAT), actions)
        rule.onNodeWithTag("kl-add-contact").assertDoesNotExist()
    }

    @Test fun unlinked_bridge_opens_its_setup_and_back_returns_to_picker() {
        home(all, )
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-add-contact").performClick()
        rule.onNodeWithTag(tag(AddContactPlatform.IMESSAGE)).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-bridges-bb-setup").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-bridges-bb-setup").assertIsDisplayed()
        pressBack()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-add-contact-list").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-bridges-root").assertDoesNotExist()
        rule.onNodeWithTag("kl-bridges-hub").assertDoesNotExist()
    }

    @Test fun my_number_without_a_number_opens_my_number_setup() {
        home(all)
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-add-contact").performClick()
        rule.onNodeWithTag(tag(AddContactPlatform.MY_NUMBER)).performClick()
        rule.waitUntil(5_000) { pc.android.phonelinkentry.PhoneLinkEntry.openRequest.value || rule.onAllNodesWithTag("kl-add-contact").fetchSemanticsNodes().isEmpty() }
        // Home takes the request and shows My Number.
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-add-contact").fetchSemanticsNodes().isEmpty() }
        capture("5-my-number-setup-dark")
        pressBack()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-add-contact").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun flow(p: AddContactPlatform, saved: MutableList<AddContactInput> = mutableListOf(), ready: Boolean = true, linked: Boolean = true) =
        rule.setContent {
            KeylineTheme {
                var closed by remember { mutableStateOf(false) }
                if (!closed) AddContactFlow(onClose = { closed = true }, onKeyline = {}, platforms = all,
                    myNumberReady = { ready }, bridgeLinked = { linked },
                    saveMyNumber = { saved += it; true })
                else Surface(Modifier.fillMaxSize().testTag("kl-test-closed")) {}
            }
        }

    @Test fun number_validation_and_my_number_name_saved_and_thread_opened() {
        val saved = mutableListOf<AddContactInput>()
        pc.android.phonelinkentry.PhoneLinkEntry.pendingOpenForTest()
        flow(AddContactPlatform.MY_NUMBER, saved)
        rule.onNodeWithTag(tag(AddContactPlatform.MY_NUMBER)).performClick()
        rule.onNodeWithTag("kl-add-contact-address").assertIsDisplayed()
        capture("4-my-number-entry-dark")
        rule.onNodeWithTag("kl-add-contact-address").performTextInput("12")
        rule.onNodeWithTag("kl-add-contact-open").performClick()
        rule.onNodeWithTag("kl-add-contact-error").assertTextEquals(ADD_CONTACT_BAD_PHONE)
        assertTrue(saved.isEmpty())
        rule.onNodeWithTag("kl-add-contact-address").performTextClearance()
        rule.onNodeWithTag("kl-add-contact-address").performTextInput("(555) 010-0142")
        rule.onNodeWithTag("kl-add-contact-name").performTextInput("Test Person")
        rule.onNodeWithTag("kl-add-contact-open").performClick()
        rule.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals(AddContactInput("+15550100142", "Test Person"), saved.single())
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-test-closed").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(pc.android.phonelinkentry.PhoneLinkEntry.openRequest.value)
    }

    @Test fun imessage_accepts_email_or_phone_and_opens_that_chat() {
        assertEquals("+15550100142", addContactPhoneOrEmail("555-010-0142"))
        assertEquals("+15550100142", addContactPhoneOrEmail("+1 555 010 0142"))
        assertEquals("pat@example.com", addContactPhoneOrEmail(" Pat@Example.com "))
        assertNull(addContactPhoneOrEmail("not an address"))
        assertNull(addContactPhone("pat@example.com"))
        assertNull(addContactPhone("555 0100"))
        val chats = listOf(Triple("iMessage;-;+15550100199", "+15550100199", false), Triple("SMS;-;+15550100142", "+15550100142", false))
        assertEquals("iMessage;-;+15550100142", pc.android.bridgesentry.BridgesEntry.chatForImessageAddress(chats, "+15550100142"))
        assertEquals("iMessage;-;+15550100199", pc.android.bridgesentry.BridgesEntry.chatForImessageAddress(chats, "+15550100199"))
        val email = listOf(Triple("iMessage;-;pat@example.com", "pat@example.com", false))
        assertEquals("iMessage;-;pat@example.com", pc.android.bridgesentry.BridgesEntry.chatForImessageAddress(email, "pat@example.com"))
        flow(AddContactPlatform.IMESSAGE)
        rule.onNodeWithTag(tag(AddContactPlatform.IMESSAGE)).performClick()
        rule.onNodeWithTag("kl-add-contact-address").performTextInput("nope")
        rule.onNodeWithTag("kl-add-contact-open").performClick()
        rule.onNodeWithTag("kl-add-contact-error").assertTextEquals(ADD_CONTACT_BAD_PHONE_OR_EMAIL)
    }

    @Test fun back_goes_from_entry_to_list_to_home() {
        flow(AddContactPlatform.MY_NUMBER)
        rule.onNodeWithTag(tag(AddContactPlatform.MY_NUMBER)).performClick()
        rule.onNodeWithTag("kl-add-contact-address").assertIsDisplayed()
        pressBack()
        rule.onNodeWithTag("kl-add-contact-list").assertIsDisplayed()
        pressBack()
        rule.onNodeWithTag("kl-test-closed").assertExists()
    }

    @Test fun typed_my_number_name_shows_unless_phone_contact_has_one() {
        val saved = listOf("+15550100142" to "Test Person", "+15550100143" to "+15550100143", "+15550100144" to "Saved Name")
        val merged = pc.android.phonelink.JmpContacts.withSavedNames(mapOf("5550100144" to "Phone Name"), saved)
        assertEquals("Test Person", pc.android.phonelink.JmpContacts.title("+15550100142", merged))
        assertEquals("Phone Name", pc.android.phonelink.JmpContacts.title("+15550100144", merged))
        assertEquals(pc.android.phonelink.jmp.JmpAddress.pretty("+15550100143"), pc.android.phonelink.JmpContacts.title("+15550100143", merged))
    }
}

private fun pc.android.phonelinkentry.PhoneLinkEntry.pendingOpenForTest() { openRequest.value = false }
