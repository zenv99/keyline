package pc.android

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** 2.2.39 copy, select, share and paste in My Number texts. Robolectric, not a phone. Made-up 555 numbers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Keyline239CopyPasteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val peer = "+15555550101"
    private val cm get() = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val retried = mutableListOf<String>()
    private val sent = mutableListOf<String>()

    private val texts = listOf(
        JmpText("r1", peer, false, "Dinner at 7? Bring the map.", 1_000L, JmpText.State.RECEIVED),
        JmpText("s1", peer, true, "On my way", 2_000L, JmpText.State.SENT),
        JmpText("f1", peer, true, "Failed text body", 3_000L, JmpText.State.FAILED),
        JmpText("c1", peer, false, "Your verification code is 483920", 4_000L, JmpText.State.RECEIVED),
    )

    private fun thread(t: String = peer, list: List<JmpText> = texts) {
        rule.setContent { KeylineTheme { CompositionLocalProvider(LocalContactNames provides mapOf("5555550101" to "Ann Lee")) {
            JmpThreadScreen(t, list, JmpClient.Status.ONLINE, { sent.add(it) }, { retried.add(it) }, {}, onCall = {})
        } } }
    }

    private fun clip() = cm.primaryClip!!.getItemAt(0).text.toString()

    /** 2.2.41: the My Number message box is an Android EditText (keyboard Send / dictation send), so tests paste into it directly. */
    private fun jmpInput(): android.widget.EditText {
        fun find(v: android.view.View): android.widget.EditText? = when (v) {
            is android.widget.EditText -> v
            is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        val e = find(rule.activity.window.decorView)
        assertNotNull("My Number message box (EditText) should be on screen", e)
        return e!!
    }
    private fun hold(tag: String) { rule.onNodeWithTag(tag).performTouchInput { longClick() }; rule.waitForIdle() }

    @Test fun hold_and_copy_puts_the_exact_body_on_the_clipboard() {
        thread()
        for ((id, body) in listOf("r1" to "Dinner at 7? Bring the map.", "s1" to "On my way", "f1" to "Failed text body")) {
            hold("kl-jmp-msg-$id")
            rule.onNodeWithTag("kl-msg-copy-$id").assertIsDisplayed()
            rule.onNodeWithTag("kl-msg-select-$id").assertIsDisplayed()
            rule.onNodeWithTag("kl-msg-share-$id").assertIsDisplayed()
            rule.onNodeWithTag("kl-msg-copy-$id").performClick(); rule.waitForIdle()
            assertEquals(body, clip())
        }
        assertTrue("holding never retries", retried.isEmpty())
    }

    @Test fun hold_on_a_failed_text_does_not_retry_and_tap_still_does() {
        thread()
        hold("kl-jmp-msg-f1")
        assertTrue(retried.isEmpty())
        rule.onNodeWithTag("kl-msg-copy-f1").performClick(); rule.waitForIdle()
        assertTrue(retried.isEmpty())
        rule.onNodeWithTag("kl-jmp-msg-f1").performClick(); rule.waitForIdle()
        assertEquals(listOf("f1"), retried)
    }

    @Test fun share_opens_the_share_sheet_and_never_sends_a_text() {
        thread()
        hold("kl-jmp-msg-r1")
        rule.onNodeWithTag("kl-msg-share-r1").performClick(); rule.waitForIdle()
        val chooser = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("Dinner at 7? Bring the map.", send.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(sent.isEmpty())
    }

    @Test fun select_text_shows_the_body_in_a_selectable_field() {
        thread()
        hold("kl-jmp-msg-r1")
        rule.onNodeWithTag("kl-msg-select-r1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-msg-selectable-r1").assertIsDisplayed().assertTextEquals("Dinner at 7? Bring the map.")
        assertTrue(retried.isEmpty()); assertTrue(sent.isEmpty())
    }

    @Test fun service_thread_texts_can_be_copied_too() {
        val svc = listOf(JmpText("j1", JmpAddress.SERVICE_THREAD, false, "Your balance is 5.00", 1_000L, JmpText.State.RECEIVED))
        thread(JmpAddress.SERVICE_THREAD, svc)
        hold("kl-jmp-msg-j1")
        rule.onNodeWithTag("kl-msg-copy-j1").performClick(); rule.waitForIdle()
        assertEquals("Your balance is 5.00", clip())
    }

    @Test fun a_copied_login_code_is_marked_sensitive_and_ordinary_text_is_not() {
        thread()
        hold("kl-jmp-msg-c1"); rule.onNodeWithTag("kl-msg-copy-c1").performClick(); rule.waitForIdle()
        assertEquals("Your verification code is 483920", clip())
        if (android.os.Build.VERSION.SDK_INT >= 33) assertTrue(cm.primaryClip!!.description.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true)
        hold("kl-jmp-msg-r1"); rule.onNodeWithTag("kl-msg-copy-r1").performClick(); rule.waitForIdle()
        assertFalse(cm.primaryClip!!.description.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }

    @Test fun holding_the_back_button_never_copies() {
        thread()
        rule.onNodeWithTag("kl-jmp-thread-back").performTouchInput { longClick() }; rule.waitForIdle()
        assertNull(cm.primaryClip)
    }

    @Test fun holding_the_thread_title_copies_the_number_not_the_name() {
        thread()
        rule.onNodeWithText("Ann Lee").assertExists()
        hold("kl-jmp-thread-title-hold")
        assertEquals("+1 555-555-0101", clip())
    }

    private fun pasteInto(tag: String, text: String) {
        cm.setPrimaryClip(android.content.ClipData.newPlainText("t", text))
        rule.onNodeWithTag(tag).performClick()
        rule.onNode(hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.PasteText)
        rule.waitForIdle()
    }

    @Test fun multi_line_paste_in_the_message_box_stays_whole_and_is_not_sent() {
        thread()
        val multi = "Line one\nLine two\n\nLine four"
        rule.onNodeWithTag("kl-jmp-msg-input").assertExists()
        cm.setPrimaryClip(android.content.ClipData.newPlainText("t", multi))
        var pasted = false
        rule.runOnUiThread { pasted = jmpInput().onTextContextMenuItem(android.R.id.paste) }   // the Paste item of the long-press menu
        rule.waitForIdle()
        assertTrue("paste was handled by the box", pasted)
        val box = jmpInput().text.toString()
        assertTrue(box.contains("Line one"))
        assertTrue(box.contains("Line four"))
        assertEquals(multi, box)
        assertTrue("paste never sends", sent.isEmpty())
    }

    private val tabsOpened = mutableListOf<String>()
    private val tabsCalled = mutableListOf<String>()

    @Composable private fun tabsContent() {
        KeylineTheme {
            CompositionLocalProvider(
                LocalContactNames provides TabsFixture.names,
                LocalPhoneContactsOverride provides PhoneContactsState(true, true, emptyList()) {},
            ) {
                PhoneLinkTabsScreen(PhoneTab.CALLS, {}, {}, JmpClient.Status.ONLINE, TabsFixture.oneLine, {}, TabsFixture.oneLine.firstOrNull { it.selected }?.label, false, {},
                    TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 1, 2, { tabsOpened += it }, { tabsCalled += it }, {},
                    chooseContact = null, setup = {})
            }
        }
    }

    @Test fun message_box_offers_paste_and_the_number_search_accepts_a_formatted_paste() {
        val cfg = rule.onNodeWithTag("kl-jmp-msg-input")
        var showTabs by mutableStateOf(false)
        rule.setContent {
            if (!showTabs) KeylineTheme { CompositionLocalProvider(LocalContactNames provides mapOf("5555550101" to "Ann Lee")) {
                JmpThreadScreen(peer, texts, JmpClient.Status.ONLINE, { sent.add(it) }, { retried.add(it) }, {}, onCall = {})
            } } else tabsContent()
        }
        rule.waitForIdle()
        cfg.assertExists()
        val box = jmpInput()
        assertTrue("the box can be edited", box.onCheckIsTextEditor() && box.isEnabled)
        assertTrue("long-press menu is available", box.isLongClickable)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("t", "pasted words"))
        var pasted = false
        rule.runOnUiThread { box.requestFocus(); pasted = box.onTextContextMenuItem(android.R.id.paste) }
        rule.waitForIdle()
        assertTrue("paste is allowed in the box", pasted)
        assertEquals("pasted words", jmpInput().text.toString())

        // The number search on the Calls tab accepts a pasted formatted number (same check as Keyline239LookupUiTest).
        rule.runOnUiThread { showTabs = true }
        rule.waitForIdle()
        cm.setPrimaryClip(android.content.ClipData.newPlainText("n", "(555) 555-0188"))
        rule.onNodeWithTag("kl-search-input").performSemanticsAction(SemanticsActions.PasteText); rule.waitForIdle()
        rule.onNodeWithTag("kl-pt-call-number").assertIsDisplayed()
        assertTrue("paste never calls or texts", tabsOpened.isEmpty() && tabsCalled.isEmpty())
        rule.onNodeWithTag("kl-pt-call-number-text").performClick()
        assertEquals(listOf("+15555550188"), tabsOpened)
    }
}
