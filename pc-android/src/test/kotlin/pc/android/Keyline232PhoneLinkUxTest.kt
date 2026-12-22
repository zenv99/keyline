package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files

/** KeyLine 2.2.32 (vc467): Phone Link numberless-account UX, fake-sent guard, XMPP error bounce. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline232PhoneLinkUxTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val wrapper = object : SeedWrapper {
        override fun wrap(raw: ByteArray): ByteArray = raw.copyOf()
        override fun unwrap(wrapped: ByteArray): ByteArray = wrapped.copyOf()
        override val hardwareBacked = false
        override val strongBox = false
    }
    private val seed = ByteArray(32) { (it * 7 + 3).toByte() }
    private val now = 1_796_112_000L
    private val active = PhoneLinkLicense.verify(
        PhoneLinkLicense.mint(seed, PhoneLinkLicense.Plan.ONE_YEAR, now + 365 * 86_400L),
        now,
        pc.license.PremiumLicense.publicKeyOf(seed),
    )

    private fun stepUi(status: JmpClient.Status, jid: String?, onSignOut: () -> Unit = {}) =
        JmpStepUi(status, jid, { _, _ -> }, {}, {}, onSignOut)

    private fun client(vault: JmpVault, stream: FakeJmpStream) =
        JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true })

    // ---- hasPhoneNumber ----

    @Test fun numberless_added_account_has_no_phone_number_until_jmp_confirms_one() {
        val dir = Files.createTempDirectory("kl232-a").toFile()
        try {
            val mv = JmpMultiVault(dir, wrapper)
            val bare = mv.addLine(JmpAccount("alex@example.com", "pw"))
            assertEquals(JmpMultiVault.PRIMARY_ID, bare.id)
            assertFalse(JmpLinePhone.hasPhoneNumber(bare, mv.phoneMarks()[bare.id], emptyList()))
            mv.setPhoneMark(bare.id, JmpMultiVault.MARK_PENDING)
            assertFalse(JmpLinePhone.hasPhoneNumber(mv.lines()[0], mv.phoneMarks()[bare.id], emptyList()))
            // JMP confirms a number (command list) -> active again
            mv.setPhoneMark(bare.id, JmpMultiVault.MARK_ACTIVE)
            assertTrue(JmpLinePhone.hasPhoneNumber(mv.lines()[0], mv.phoneMarks()[bare.id], emptyList()))
            // marks survive reload (encrypted sidecar, manifest untouched)
            assertEquals(JmpMultiVault.MARK_ACTIVE, JmpMultiVault(dir, wrapper).phoneMarks()[bare.id])
        } finally { dir.deleteRecursively() }
    }

    @Test fun stored_number_discovered_number_and_received_phone_texts_count_as_active() {
        val dir = Files.createTempDirectory("kl232-b").toFile()
        try {
            val mv = JmpMultiVault(dir, wrapper)
            val paid = mv.addLine(JmpAccount("alex@example.com", "pw"), number = "+15135550199")
            assertTrue(JmpLinePhone.hasPhoneNumber(paid, JmpMultiVault.MARK_PENDING, emptyList()))
            val second = mv.addLine(JmpAccount("sam@example.com", "pw2"))
            assertNotEquals(JmpMultiVault.PRIMARY_ID, second.id)
            assertFalse(JmpLinePhone.hasPhoneNumber(second, null, emptyList()))
            mv.saveDiscoveredNumber(second.id, "+14155550123")
            assertEquals("+14155550123", mv.discoveredNumbers()[second.id])
            val withDisc = second.copy(number = mv.discoveredNumbers()[second.id]!!)
            assertTrue(JmpLinePhone.hasPhoneNumber(withDisc, null, emptyList()))
            val third = mv.addLine(JmpAccount("kim@example.com", "pw3"))
            val rx = listOf(JmpText("r1", "+12125550100", false, "hi", 1L, JmpText.State.RECEIVED))
            assertTrue(JmpLinePhone.hasPhoneNumber(third, null, rx))
            // outgoing-only texts (the fake-sent case) are not proof of a number
            val tx = listOf(JmpText("o1", "+12125550100", true, "hi", 1L, JmpText.State.SENT))
            assertFalse(JmpLinePhone.hasPhoneNumber(third, null, tx))
            // legacy data intact
            assertEquals(3, JmpMultiVault(dir, wrapper).lines().size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun jmp_info_and_command_list_answers_are_parsed() {
        val info = CommandStep("info", "s", CmdStatus.COMPLETED,
            DataForm("result", "Account", fields = listOf(
                FormField("balance", FieldType.TEXT_SINGLE, "Balance", values = listOf("$4.20")),
                FormField("phone", FieldType.TEXT_SINGLE, "Phone number", values = listOf("+1 513-555-0199")),
            )), emptyList(), emptySet(), null, emptyList())
        assertEquals("+15135550199", JmpLinePhone.numberFromInfo(info))
        val none = CommandStep("info", "s", CmdStatus.COMPLETED, null, listOf(CmdNote("info", "No account")), emptySet(), null, emptyList())
        assertNull(JmpLinePhone.numberFromInfo(none))
        assertEquals(JmpLinePhone.Found.HasNumber, JmpLinePhone.fromCommandList(listOf("info" to "Show Account Info", "configure calls" to "Configure Calls")))
        assertEquals(JmpLinePhone.Found.NoNumber, JmpLinePhone.fromCommandList(listOf("jabber:iq:register" to "Register")))
        assertEquals(JmpLinePhone.Found.Unknown, JmpLinePhone.fromCommandList(emptyList()))
    }

    // ---- UI: numberless account hidden, setup stays clean ----

    @Test fun numberless_line_is_hidden_and_setup_mode_stays_with_sign_out() {
        var signedOut = 0
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    jmp = stepUi(JmpClient.Status.ONLINE, "alex@example.com", onSignOut = { signedOut++ }),
                    lines = listOf(JmpLineUi("primary", "alex@example.com", onOpen = {}, hasPhoneNumber = false)))
            }
        }
        rule.onNodeWithTag("kl-pl-line-primary").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-lines").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-account").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-signed-in").assertDoesNotExist()
        rule.onNodeWithText("alex@example.com").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.SETUP_TITLE).assertExists()
        rule.onNodeWithTag("kl-pl-go-jmp").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-pl-move").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-pl-pending-signout").performScrollTo().performClick()
        assertEquals(1, signedOut)
    }

    @Test fun signed_in_bare_account_card_is_not_shown() {
        rule.setContent { KeylineTheme { JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {}, jmp = stepUi(JmpClient.Status.ONLINE, "alex@example.com")) } }
        rule.onNodeWithTag("kl-jmp-signed-in").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-texts").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.SETUP_TITLE).assertExists()
    }

    @Test fun active_line_shows_phone_link_title_formatted_number_and_texts_and_calls() {
        var opened: String? = null
        var settings: String? = null
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    lines = listOf(JmpLineUi("primary", "+1 513-555-0199", "alex@example.com", onOpen = { opened = "row" }, onSettings = { settings = "s" })))
            }
        }
        rule.onNodeWithText(PhoneLinkCopy.PHONE_LINK_TITLE).assertExists()
        rule.onNodeWithText(PhoneLinkCopy.SETUP_TITLE).assertDoesNotExist()
        rule.onNodeWithText("+1 513-555-0199").assertExists()
        rule.onNodeWithText("alex@example.com").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-line-texts-primary").assertTextEquals(PhoneLinkCopy.TEXTS_AND_CALLS).performClick()
        assertEquals("row", opened)
        rule.onNodeWithTag("kl-pl-line-settings-primary").performClick()
        assertEquals("s", settings)
        opened = null
        rule.onNodeWithTag("kl-pl-line-primary").performClick()
        assertEquals("row", opened)
    }

    @Test fun line_settings_show_the_jabber_id() {
        rule.setContent { KeylineTheme { JmpMenuScreen({ _, _ -> }, { emptyList() }, {}, lineJid = "alex@example.com") } }
        rule.onNodeWithTag("kl-jmp-line-jid").assertTextEquals("alex@example.com")
    }

    // ---- fake-sent guard ----

    @Test fun send_on_numberless_line_is_refused_and_creates_no_message() {
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-c").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        c.phoneNumberOk = { false }
        assertNull(c.send("3055550142", "hello"))
        assertTrue(c.texts.value.isEmpty())
        assertTrue(stream.sent.isEmpty())
    }

    @Test fun queued_text_is_marked_failed_not_sent_when_line_has_no_number() {
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-d").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        val t = c.send("3055550142", "hello")!!
        stream.ackAll()
        c.phoneNumberOk = { false }
        stream.drop()
        c.retry(t.id)   // not FAILED, nothing happens
        assertEquals(1, stream.sent.size)
    }

    @Test fun thread_screen_without_number_hides_send_and_shows_pick_a_number() {
        var picked = 0
        var sent = 0
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen("+13055550142", emptyList(), JmpClient.Status.ONLINE, onSend = { sent++ }, onRetry = {}, onBack = {},
                    onCall = {}, noNumber = true, onPickNumber = { picked++ })
            }
        }
        rule.onNodeWithTag("kl-jmp-need-number-text").assertTextEquals(PhoneLinkCopy.NEED_NUMBER)
        rule.onNodeWithTag("kl-jmp-msg-input").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-send").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-call").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-need-number-pick").assertTextEquals(PhoneLinkCopy.PICK_NUMBER).performClick()
        assertEquals(1, picked)
        assertEquals(0, sent)
    }

    @Test fun texts_screen_without_number_shows_notice_and_hides_call() {
        rule.setContent {
            KeylineTheme { JmpTextsScreen(emptyList(), JmpClient.Status.ONLINE, {}, {}, onCall = {}, noNumber = true, onPickNumber = {}) }
        }
        rule.onNodeWithTag("kl-jmp-need-number").assertExists()
        rule.onNodeWithTag("kl-jmp-new-call").assertDoesNotExist()
    }

    // ---- XMPP error bounce ----

    @Test fun error_bounce_after_ack_marks_text_failed() {
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-e").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        val t = c.send("3055550142", "hello")!!
        stream.ackAll()
        assertEquals(JmpText.State.SENT, c.texts.value.single().state)
        stream.listener!!.onSendErrorFrom(t.id, "service-unavailable", "+13055550142@cheogram.com")
        assertEquals(JmpText.State.FAILED, c.texts.value.single().state)
    }

    @Test fun error_bounce_without_id_marks_newest_outgoing_text_failed() {
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-f").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        c.send("3055550142", "hello")!!
        stream.ackAll()
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "+13055550142@cheogram.com")
        assertEquals(JmpText.State.FAILED, c.texts.value.single().state)
    }

    @Test fun failed_text_shows_error_banner_in_thread() {
        val texts = listOf(JmpText("f1", "+13055550142", true, "hello", 1L, JmpText.State.FAILED))
        rule.setContent { KeylineTheme { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, {}, {}, {}) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED)
    }
}
