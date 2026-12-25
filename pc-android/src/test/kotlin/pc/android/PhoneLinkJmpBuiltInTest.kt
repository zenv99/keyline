package pc.android

import androidx.activity.ComponentActivity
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneLinkJmpBuiltInTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private val opener = LinkOpener { opened += it }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L), now, pc.license.PremiumLicense.publicKeyOf(seed))

    private fun stepUi(status: JmpClient.Status = JmpClient.Status.SIGNED_OUT, who: String? = null, signIn: (String, String) -> Unit = { _, _ -> }) =
        JmpStepUi(status, who, signIn, {}, {}, {})

    @Test fun legal_notices_exact_text() {
        assertEquals("Phone service is provided and billed separately by JMP (MBOA Technology Co-operative), under JMP's terms. KeyLine is only the app you use it from.", PhoneLinkCopy.JMP_PROVIDER)
        assertEquals("By continuing, you sign up with JMP under JMP's terms and privacy policy.", PhoneLinkCopy.JMP_CONSENT)
        assertEquals("Calls and texts to regular phones are not end-to-end encrypted. Neither KeyLine nor JMP can call 911 — for emergencies, use your phone's regular dialer.", PhoneLinkCopy.JMP_NOT_E2E)
        assertEquals("This unlock pays for KeyLine software only. Phone service is sold and billed separately by JMP.", PhoneLinkCopy.UNLOCK_SOFTWARE_ONLY)
        assertEquals("Can't call 911 here — for emergencies, dial 911 using your phone's regular dialer. Neither KeyLine nor JMP supports 911.", PhoneLinkCopy.NO_911_NOTICE)
    }
    @Test fun setup_signs_in_and_shows_details() {
        var got: Pair<String, String>? = null
        rule.setContent { KeylineTheme { JmpActivateScreen(active, {}, {}, {}, opener = opener, jmp = stepUi { j, p -> got = j to p }) } }
        rule.onNodeWithTag("kl-pl-step3").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-step3-soon").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-no-911").assertExists()
        rule.onNodeWithTag("kl-jmp-signin-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-jid").performScrollTo().performTextInput("not a jid")
        rule.onNodeWithTag("kl-jmp-pw").performScrollTo().performTextInput("pw")
        rule.onNodeWithTag("kl-jmp-signin").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-jid-error", useUnmergedTree = true).assertExists(); assertNull(got)
        rule.onNodeWithTag("kl-jmp-jid").performTextClearance(); rule.onNodeWithTag("kl-jmp-jid").performTextInput("me@example.com")
        rule.onNodeWithTag("kl-jmp-signin").performScrollTo().performClick()
        assertEquals("me@example.com" to "pw", got)
        // 2.2.22 vc458: one 911 notice and one fine-print line at the bottom; no Details card.
        rule.onNodeWithTag("kl-jmp-details-toggle").assertDoesNotExist()
        rule.onAllNodesWithTag("kl-pl-no-911").assertCountEquals(1)
        rule.onNodeWithTag("kl-pl-footer-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-fine-print").performScrollTo().assertTextEquals(PhoneLinkCopy.SETUP_FINE_PRINT)
        rule.onNodeWithTag("kl-jmp-privacy").performScrollTo().performClick(); assertEquals(listOf("https://jmp.chat/privacy"), opened)
    }
    @Test fun locked_license_shows_unlock_first_and_unlock_screen_says_software_only() {
        rule.setContent { KeylineTheme { JmpActivateScreen(null, {}, {}, {}, opener = opener, jmp = stepUi()) } }
        rule.onNodeWithTag("kl-jmp-signin-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-locked").performScrollTo().assertTextEquals(PhoneLinkCopy.ST_LOCKED)
        rule.onNodeWithTag("kl-jmp-jid").assertDoesNotExist()
    }
    @Test fun signed_in_card() {
        rule.setContent { KeylineTheme { JmpActivateScreen(active, {}, {}, {}, opener = opener, jmp = stepUi(JmpClient.Status.ONLINE, "me@example.com")) } }
        // 2.2.32: a signed-in account with no active phone line is not shown as a Jabber card.
        rule.onNodeWithTag("kl-jmp-signed-in").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-texts").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.SETUP_TITLE).assertExists()
    }
    @Test fun texts_and_thread() {
        var openedThread: String? = null
        val texts = listOf(JmpText("a", "+13055550142", false, "Hi there", 1_000, JmpText.State.RECEIVED), JmpText("b", "+13055550142", true, "Hello", 2_000, JmpText.State.FAILED))
        rule.setContent { KeylineTheme { JmpTextsScreen(texts, JmpClient.Status.ONLINE, { openedThread = it }, {}) } }
        rule.onNodeWithTag("kl-jmp-by").assertTextEquals("By JMP")
        // 2.2.33 HOSS P1-7
        rule.onNodeWithTag("kl-jmp-texts-notice").assertTextEquals(PhoneLinkCopy.NO_911_SHORT)
        rule.onNodeWithText("+1 305-555-0142").assertExists(); rule.onNodeWithText("You: Hello").assertExists()
        rule.onNodeWithTag("kl-jmp-new-number").performTextInput("12")
        rule.onNodeWithTag("kl-jmp-new").performClick(); rule.onNodeWithTag("kl-jmp-new-number-error", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-jmp-new-number").performTextClearance(); rule.onNodeWithTag("kl-jmp-new-number").performTextInput("305 555 0199")
        rule.onNodeWithTag("kl-jmp-new").performClick(); assertEquals("+13055550199", openedThread)
    }

    /** 2.2.41: the My Number message box is an Android EditText (keyboard Send / dictation send), so tests type into it directly. */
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

    @Test fun thread_sends_and_retries() {
        val sent = mutableListOf<String>(); val retried = mutableListOf<String>()
        val texts = listOf(JmpText("b", "+13055550142", true, "Hello", 2_000, JmpText.State.FAILED))
        rule.setContent { KeylineTheme { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, { sent += it }, { retried += it }, {}) } }
        rule.onNodeWithTag("kl-jmp-msg-b").performClick(); assertEquals(listOf("b"), retried)   // 2.2.32: banner repeats the same text
        rule.onNodeWithTag("kl-jmp-msg-input").assertExists()
        rule.runOnUiThread { jmpInput().text.append("On my way") }   // typed into the box
        rule.waitForIdle()
        assertEquals("On my way", jmpInput().text.toString())
        rule.onNodeWithTag("kl-jmp-send").performClick(); assertEquals(listOf("On my way"), sent)
    }
    @Test fun command_screen_renders_jmp_forms_and_needs_a_tap_for_each_step() {
        val stream = FakeJmpStream().apply { connected = true }
        val calls = mutableListOf<CmdAction?>()
        val run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { prev, action, values ->
            calls += action
            JmpXml.parseCommand(stream.iq("cheogram.com", "set", if (prev == null) JmpXml.commandRequest(JmpNodes.REGISTER, action = CmdAction.EXECUTE) else JmpXml.commandRequest(JmpNodes.REGISTER, prev.sessionId, action, prev.form, values)))
        }
        val linkOpened = mutableListOf<String>()
        rule.setContent { KeylineTheme { JmpCommandScreen(PhoneLinkCopy.GET_NUMBER, JmpNodes.REGISTER, run, {}, opener, linkOpener = { linkOpened += it }) } }
        rule.waitForIdle()
        // 2.2.33 HOSS P0-4: KeyLine title, not JMP's raw form title.
        rule.onNodeWithText("Search Telephone Numbers").assertDoesNotExist(); rule.onNodeWithText(PhoneLinkCopy.GET_NUMBER).assertExists()
        // 2.2.33 HOSS P1-11: provider line is not on command screens.
        rule.onNodeWithTag("kl-jmp-by").assertExists(); rule.onNodeWithTag("kl-jmp-provider").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-consent").performScrollTo().assertExists()
        rule.onNodeWithText("Numbers are from JMP.").assertExists()
        assertEquals(1, calls.size)                                       // nothing submitted without a tap
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-missing").assertExists(); assertEquals(1, calls.size)   // required field blocks
        rule.onNodeWithTag("kl-jmp-f-q").performScrollTo().performTextInput("305")
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("305"), stream.lastSubmit["q"])
        rule.onNodeWithText("(305) 555-0177").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-prev").assertExists()
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("+13055550177"), stream.lastSubmit["tel"])
        rule.onNodeWithTag("kl-jmp-open-link").performScrollTo().performClick()
        // 2.2.35: the link goes to linkOpener (production: PayTab Custom Tab, so browser autofill works; PayTab itself falls back to
        // the in-app sheet when no Custom Tab browser exists). It no longer opens the embedded in-app sheet directly (2.2.33), and the
        // legal-link opener stays untouched. This assertion replaced the old InAppPages.url check on purpose.
        assertEquals(emptyList<String>(), opened)
        assertEquals(listOf("https://pay.jmp.chat/example-session"), linkOpened)
        assertNull(pc.android.phonelink.InAppPages.url.value)
        rule.onNodeWithTag("kl-jmp-primary").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Your JMP account is set up.").assertExists(); rule.onNodeWithTag("kl-jmp-close").assertExists()
        assertEquals(listOf(null, CmdAction.NEXT, CmdAction.NEXT, CmdAction.NEXT), calls)
    }
    @Test fun command_error_shows_retry() {
        rule.setContent { KeylineTheme { JmpCommandScreen("x", "lnp", { _, _, _ -> throw java.io.IOException("down") }, {}, opener) } }
        rule.waitForIdle(); rule.onNodeWithTag("kl-jmp-error").assertTextEquals(PhoneLinkCopy.FORM_OFFLINE); rule.onNodeWithTag("kl-jmp-retry").assertExists()
    }
    @Test fun move_screen_start_button_only_when_signed_in() {
        var started = false
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = opener, onStartMove = { started = true }, canStartMove = true) } }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        // 2.2.38: Start the move first shows the two choices; nothing is started (nothing goes to JMP) until Replace this number.
        rule.onNodeWithTag("kl-pl-move-start").performScrollTo().performClick(); assertFalse(started)
        rule.onNodeWithTag("kl-pl-move-replace-go").performScrollTo().performClick(); assertTrue(started)
    }
}
