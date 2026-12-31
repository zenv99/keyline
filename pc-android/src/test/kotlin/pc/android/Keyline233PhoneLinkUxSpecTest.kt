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

/** KeyLine 2.2.33 (vc468): HOSS My Number / Phone Link UI audit items (P0, P1, P2). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline233PhoneLinkUxSpecTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun src(path: String) =
        listOf(java.io.File(path), java.io.File("../pc-android/" + path), java.io.File("pc-android/" + path)).first { it.exists() }.readText()

    private val phonelink = "src/phonelink/"

    // ---- P0-1 banned phrase ----
    @Test fun banned_phrase_is_gone_from_phone_link_copy_and_tabs() {
        val phrase = "your " + "number"
        PhoneLinkCopy.ALL.forEach { assertFalse(it, it.contains(phrase, ignoreCase = true)) }
        assertFalse(src("src/main/kotlin/pc/android/home/KeylineTabs.kt").contains(phrase, ignoreCase = true))
        assertEquals("Ready to use", PhoneLinkCopy.DONE_READY)
    }

    // ---- P0-2 connecting / timeout ----
    @Test fun get_a_number_waits_about_60s_and_uses_connecting_copy() {
        val g = src(phonelink + "kotlin/pc/android/phonelink/GetNumberScreens.kt")
        assertTrue(g.contains("waitTimeoutMs: Long = 60_000L"))
        assertTrue(g.contains("PhoneLinkCopy.CONNECTING_JMP"))
        assertTrue(g.contains("onBackToNumbers"))
        val j = src(phonelink + "kotlin/pc/android/phonelink/JmpScreens.kt")
        assertTrue(j.contains("waitTimeoutMs: Long = 60_000L"))
        assertTrue(j.contains("onReconnect: (() -> Unit)? = null"))
        assertEquals("Connecting to JMP…", PhoneLinkCopy.CONNECTING_JMP)
        assertEquals("Can't connect to JMP right now.", PhoneLinkCopy.FORM_OFFLINE)
        assertEquals("You're offline. Check your connection.", PhoneLinkCopy.OFFLINE_PHONE)
    }

    @Test fun command_screen_timeout_shows_plain_card_and_retries() {
        var connects = 0
        var reconnects = 0
        rule.setContent {
            KeylineTheme {
                JmpCommandScreen("Move my number", JmpNodes.PORT_IN, run = { _, _, _ -> error("must not run") }, onBack = {},
                    opener = LinkOpener {}, ready = false, onConnect = { connects++ }, onReconnect = { reconnects++ }, waitTimeoutMs = 150L)
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-error").fetchSemanticsNodes().isNotEmpty() }
        val before = connects
        rule.onNodeWithTag("kl-jmp-retry").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(connects > before)
    }

    @Test fun get_a_number_timeout_card_offers_back_to_numbers_and_keeps_number() {
        var back = 0
        val tel = JmpTel("+13055550177", "(305) 555-0177", "Miami, FL", "")
        rule.setContent {
            KeylineTheme {
                GnJmpSignupScreen(tel = tel, ready = false, preparing = false, prepareError = null, onRetryPrepare = {},
                    run = { _, _, _ -> error("must not run") }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {},
                    onDone = {}, onPickAnother = {}, onBack = {}, onConnect = {}, waitTimeoutMs = 100L, onBackToNumbers = { back++ })
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-gn-jmp-error-text").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-jmp-number", useUnmergedTree = true).assertTextEquals("(305) 555-0177")
        rule.onNodeWithTag("kl-gn-jmp-error-secondary").performScrollTo().performClick()
        assertEquals(1, back)
    }

    @Test fun error_codes_and_share_log_are_debug_only() {
        val g = src(phonelink + "kotlin/pc/android/phonelink/GetNumberScreens.kt")
        assertTrue(g.contains("prepareErrorCode.takeIf { debugBuild() }"))
        assertTrue(src(phonelink + "kotlin/pc/android/phonelink/GnRegisterScreen.kt").contains("debugBuild()"))
        assertTrue(src(phonelink + "kotlin/pc/android/phonelink/JmpScreens.kt").contains("pc.android.BuildConfig.DEBUG"))
    }

    // ---- P0-3 no external browser ----
    @Test fun phone_link_never_opens_the_system_browser() {
        val root = listOf(java.io.File(phonelink), java.io.File("../pc-android/" + phonelink)).first { it.isDirectory }
        val hits = root.walk().filter { it.extension == "kt" && !it.path.contains("/demo/") && !it.path.contains("entry-demo") && !it.path.contains("entry-off") }
            .filter { it.readText().contains("openInSystemBrowser") }.map { it.name }.toList()
        assertEquals(emptyList<String>(), hits)
        InAppPages.show("https://example.com/terms")
        assertEquals("https://example.com/terms", InAppPages.url.value)
        InAppPages.show("http://insecure.example.com")
        assertEquals("https://example.com/terms", InAppPages.url.value)
        InAppPages.close()
        assertNull(InAppPages.url.value)
    }

    // ---- P0-4 jargon ----
    @Test fun jargon_is_replaced_with_plain_words() {
        assertEquals("Account ID", PhoneLinkCopy.SIGNIN_JID)
        assertEquals("Phone Link call", PhoneLinkCopy.CALL_TITLE)
        assertEquals("Line settings", PhoneLinkCopy.JMP_MENU)
        PhoneLinkCopy.ALL.forEach { assertFalse(it, it.contains("Jabber", ignoreCase = true)) }
        val k = src(phonelink + "kotlin/pc/android/phonelink/jmp/call/JmpCall.kt")
        assertFalse(k.contains("\"Call ended (\" + j.reason"))
        assertEquals(PhoneLinkCopy.ACCOUNT_ID, plainFieldLabel(FormField("jid", FieldType.JID_SINGLE, "Jabber ID")))
    }

    // ---- P0-5 flows ----
    @Test fun move_screen_connecting_state_has_no_step_3_text() {
        rule.setContent { KeylineTheme { MoveNumberScreen(onBack = {}, onStartMove = {}, canStartMove = false, onGetNumber = {}, moveConnecting = true) } }
        rule.onNodeWithTag("kl-pl-move-connecting", useUnmergedTree = true).assertExists()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_SIGNIN_FIRST).assertDoesNotExist()
    }

    @Test fun move_screen_without_line_offers_get_a_number() {
        var got = 0
        rule.setContent { KeylineTheme { MoveNumberScreen(onBack = {}, onStartMove = {}, canStartMove = false, onGetNumber = { got++ }, moveConnecting = false) } }
        rule.onNodeWithText(PhoneLinkCopy.MOVE_SIGNIN_FIRST).assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-move-get-number").performScrollTo().performClick()
        assertEquals(1, got)
    }

    @Test fun line_settings_remove_line_asks_first() {
        var removed = 0
        rule.setContent { KeylineTheme { JmpMenuScreen({ _, _ -> }, { emptyList() }, {}, onRemoveLine = { removed++ }) } }
        rule.onNodeWithTag("kl-jmp-remove-line").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(0, removed)
        rule.onNodeWithText(PhoneLinkCopy.REMOVE_LINE_Q).assertExists()
        rule.onNodeWithTag("kl-jmp-remove-line-yes").performClick(); rule.waitForIdle()
        assertEquals(1, removed)
        assertEquals("Remove this line from this phone? Texts stay with JMP.", PhoneLinkCopy.REMOVE_LINE_Q)
    }

    @Test fun cancel_account_asks_first() {
        val ran = mutableListOf<String>()
        rule.setContent { KeylineTheme { JmpMenuScreen({ n, _ -> ran += n }, { listOf("terminate account" to "Cancel Account") }, {}) } }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-cmd-terminate account").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-jmp-cmd-terminate account").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(ran.isEmpty())
        rule.onNodeWithTag("kl-jmp-cancel-account-yes").performClick(); rule.waitForIdle()
        assertEquals(listOf("terminate account"), ran)
    }

    @Test fun done_call_button_starts_a_call_and_calling_waits_while_connecting() {
        val e = src(phonelink + "entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(e.contains("ctx.startActivity(PhoneLinkCallActivity.dialIntent(ctx, n, activeLine?.id))"))   // 2.2.38: names the line
        assertFalse(e.contains("onCall = { clearGn(); screen = 3 }"))
        val a = src(phonelink + "entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        assertTrue(a.contains("PhoneLinkCopy.CALL_WAIT_CONNECTING"))
        assertTrue(a.contains("15_000L"))
        assertTrue(a.contains("onCallAgain"))
    }

    @Test fun invite_is_in_the_thread_overflow() {
        var invites = 0
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen("+15135550142", emptyList(), JmpClient.Status.ONLINE, onSend = {}, onRetry = {}, onBack = {}, onInviteKeyline = { invites++ })
            }
        }
        rule.onNodeWithTag("kl-jmp-invite-keyline").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-thread-more").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-invite-keyline").performClick()
        assertEquals(1, invites)
        assertEquals("Invite to KeyLine", PhoneLinkCopy.INVITE_KEYLINE)
    }

    // ---- P1 ----
    @Test fun unlock_screen_moves_pitch_under_details_and_defaults_to_monthly() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = LinkOpener {}) } }
        rule.onNodeWithTag("kl-pl-pitch").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-preview-strip").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-plan-1m-radio").assertIsSelected()
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-pitch").assertExists()
    }

    @Test fun deal_card_has_three_short_lines() {
        assertEquals(listOf("Unlimited texts", "~120 min/mo", "No 911"), PhoneLinkCopy.GN_DEAL_LINES)
    }

    @Test fun referral_and_add_line_codes_are_extracted_for_native_cards() {
        // 2.2.38: codes are only taken in JMP's real shapes (the old test used a made-up "AB12CD" in a fixed field, which was the guess).
        val step = CommandStep(JmpNodes.REFERRAL_CODES, "s", CmdStatus.COMPLETED, null,
            listOf(CmdNote("info", "This code will provide credit equivalent to one month of service to anyone after they sign up and pay: BQ2WXYZA")), emptySet(), null, emptyList())
        assertEquals(listOf("BQ2WXYZA"), JmpCodeExtract.referralCodes(step))
        assertTrue(JmpCodeExtract.isCodeCommand(JmpNodes.SUBACCOUNT))
        assertFalse(JmpCodeExtract.isCodeCommand(JmpNodes.PORT_IN))
        rule.setContent { KeylineTheme { ReferFriendCard("BQ2WXYZA") } }
        rule.onNodeWithTag("kl-jmp-refer-code-0").assertTextEquals("BQ2WXYZA")
        rule.onNodeWithTag("kl-jmp-refer-copy-0").assertExists()
        rule.onNodeWithTag("kl-jmp-refer-share-0").assertExists()
    }

    @Test fun active_lines_card_is_decluttered() {
        val s = src(phonelink + "kotlin/pc/android/phonelink/PhoneLinkScreens.kt")
        assertFalse(s.contains("Small(PhoneLinkCopy.LINE_TAP_HINT)"))
        assertTrue(s.contains("contentDescription = PhoneLinkCopy.LINE_SETTINGS"))
        assertEquals("Refer a friend · get a free month", PhoneLinkCopy.REFER_HOME_BUTTON)
    }
}
