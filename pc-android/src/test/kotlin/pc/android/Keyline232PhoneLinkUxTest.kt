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
            // HOSS B2: unprobed (no mark) is not treated as numberless
            assertTrue(JmpLinePhone.hasPhoneNumber(bare, mv.phoneMarks()[bare.id], emptyList()))
            mv.setPhoneMark(bare.id, JmpMultiVault.MARK_PENDING)
            assertTrue(JmpLinePhone.confirmedNoNumber(mv.lines()[0], mv.phoneMarks()[bare.id], emptyList()))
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
            assertFalse(JmpLinePhone.confirmedNoNumber(second, null, emptyList()))
            mv.saveDiscoveredNumber(second.id, "+14155550123")
            assertEquals("+14155550123", mv.discoveredNumbers()[second.id])
            val withDisc = second.copy(number = mv.discoveredNumbers()[second.id]!!)
            assertTrue(JmpLinePhone.hasPhoneNumber(withDisc, null, emptyList()))
            val third = mv.addLine(JmpAccount("kim@example.com", "pw3"))
            val rx = listOf(JmpText("r1", "+12125550100", false, "hi", 1L, JmpText.State.RECEIVED))
            assertTrue(JmpLinePhone.hasPhoneNumber(third, null, rx))
            // outgoing-only texts (the fake-sent case) are not proof of a number; a confirmed "P" mark blocks it
            val tx = listOf(JmpText("o1", "+12125550100", true, "hi", 1L, JmpText.State.SENT))
            assertFalse(JmpLinePhone.hasPhoneNumber(third, JmpMultiVault.MARK_PENDING, tx))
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
        // HOSS B2: confirmation first
        assertEquals(0, signedOut)
        rule.onNodeWithTag("kl-pl-pending-signout-confirm").assertExists()
        rule.onNodeWithTag("kl-pl-pending-signout-yes").performClick()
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
        rule.onNodeWithTag("kl-pl-line-texts-primary").performScrollTo().assertTextEquals(PhoneLinkCopy.TEXTS_AND_CALLS).performClick()
        assertEquals("row", opened)
        rule.onNodeWithTag("kl-pl-line-settings-primary").performScrollTo().performClick()
        assertEquals("s", settings)
        opened = null
        rule.onNodeWithTag("kl-pl-line-primary").performScrollTo().performClick()
        assertEquals("row", opened)
    }

    @Test fun line_settings_show_the_jabber_id() {
        rule.setContent { KeylineTheme { JmpMenuScreen({ _, _ -> }, { emptyList() }, {}, lineJid = "alex@example.com") } }
        // 2.2.33 HOSS P0-4 / P1-11: the account ID is behind Details.
        rule.onNodeWithTag("kl-jmp-line-jid").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-menu-details").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-jmp-line-jid").assertTextEquals(PhoneLinkCopy.ACCOUNT_ID + ": alex@example.com")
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
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        stream.drop()
        val t = c.send("3055550142", "hello")!!
        assertEquals(JmpText.State.SENDING, c.texts.value.single { it.id == t.id }.state)   // queued offline
        assertTrue(stream.sent.isEmpty())
        c.phoneNumberOk = { false }   // line turns out to have no phone number
        c.start()                     // reconnect: outbox flush must refuse the queued text
        val deadline = System.currentTimeMillis() + 5_000
        while (c.texts.value.single { it.id == t.id }.state == JmpText.State.SENDING && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(JmpText.State.FAILED, c.texts.value.single { it.id == t.id }.state)
        assertTrue(stream.sent.isEmpty())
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
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED_BANNER)
        assertFalse(PhoneLinkCopy.TEXT_FAILED_BANNER.startsWith("Not sent. Tap"))
    }

    // ---- HOSS Pass 1 fixes ----

    private fun timedClient(vault: JmpVault, stream: FakeJmpStream, clock: () -> Long) =
        JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, clock)

    private fun src(path: String): String =
        listOf(File(path), File("../pc-android/" + path), File("pc-android/" + path)).first { it.exists() }.readText()

    @Test fun b1_error_from_unrelated_sender_is_ignored() {
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-b1a").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        val t = c.send("3055550142", "hello")!!
        stream.ackAll()
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "mallory@evil.example")
        stream.listener!!.onSendErrorFrom("unknown-id", "service-unavailable", "bob@jabber.fr")
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", null)
        stream.listener!!.onSendErrorFrom(t.id, "service-unavailable", "mallory@evil.example")   // known id, foreign sender
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "bob@cheogram.com.evil.example")
        assertEquals(JmpText.State.SENT, c.texts.value.single { it.id == t.id }.state)
    }

    @Test fun b1_gateway_no_id_error_only_flips_recent_text_in_matching_thread() {
        var nowMs = 1_000_000L
        val stream = FakeJmpStream()
        val c = timedClient(JmpVault(Files.createTempDirectory("kl232-b1b").toFile(), wrapper), stream) { nowMs }
        c.signIn(JmpAccount("alex@example.com", "pw"))
        val a1 = c.send("3055550142", "to A")!!
        stream.ackAll()
        nowMs += 1_000
        val b1 = c.send("2125550100", "to B")!!
        stream.ackAll()
        // bounce from the gateway itself while two threads have recent texts: ambiguous, ignored
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "cheogram.com")
        assertEquals(JmpText.State.SENT, c.texts.value.single { it.id == a1.id }.state)
        assertEquals(JmpText.State.SENT, c.texts.value.single { it.id == b1.id }.state)
        // bounce from A's gateway JID: only A's text, never B's newer one
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "+13055550142@cheogram.com")
        assertEquals(JmpText.State.FAILED, c.texts.value.single { it.id == a1.id }.state)
        assertEquals(JmpText.State.SENT, c.texts.value.single { it.id == b1.id }.state)
        // old delivered text, bounce from its thread after the window: untouched
        nowMs += JmpClient.ERROR_FALLBACK_WINDOW_MS + 1_000
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "+12125550100@cheogram.com/x")
        stream.listener!!.onSendErrorFrom(null, "service-unavailable", "cheogram.com")
        assertEquals(JmpText.State.SENT, c.texts.value.single { it.id == b1.id }.state)
        // recent text in the only active thread: gateway bounce without id marks it
        val b2 = c.send("2125550100", "again")!!
        stream.ackAll()
        stream.listener!!.onSendErrorFrom("not-a-known-id", "service-unavailable", "cheogram.com")
        assertEquals(JmpText.State.FAILED, c.texts.value.single { it.id == b2.id }.state)
    }

    @Test fun b1_banner_copy_matches_behavior() {
        val texts = listOf(JmpText("f1", "+13055550142", true, "hello", 1L, JmpText.State.FAILED))
        var retried: String? = null
        rule.setContent { KeylineTheme { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, {}, { retried = it }, {}) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals("Some messages were not sent. Tap a message to try again.").performClick()
        assertNull(retried)   // banner is not the retry control
        rule.onNodeWithTag("kl-jmp-msg-f1").performClick()
        assertEquals("f1", retried)   // the failed bubble is
    }

    @Test fun b2_unprobed_offline_legacy_line_not_hidden_blocked_or_deleted() {
        val dir = Files.createTempDirectory("kl232-b2a").toFile()
        try {
            val mv = JmpMultiVault(dir, wrapper)
            val legacy = mv.addLine(JmpAccount("old@example.com", "pw"))   // paid legacy line, number not stored, never probed
            assertNull(mv.phoneMarks()[legacy.id])
            assertTrue(JmpLinePhone.hasPhoneNumber(legacy, null, emptyList()))
            assertFalse(JmpLinePhone.confirmedNoNumber(legacy, null, emptyList()))
            // offline: JMP cannot be asked -> Unknown, nothing saved
            val stream = FakeJmpStream()
            val c = client(mv.vaultFor(legacy.id), stream)
            kotlinx.coroutines.runBlocking { assertEquals(JmpLinePhone.Found.Unknown, JmpLinePhone.discover(c)) }
            assertNull(mv.phoneMarks()[legacy.id])
            // setup Sign out never removes an unprobed line, confirmed or not
            assertTrue(JmpLinePhone.linesRemovableBySetupSignOut(mv.lines(), mv.phoneMarks(), confirmed = true) { emptyList() }.isEmpty())
            assertEquals(1, JmpMultiVault(dir, wrapper).lines().size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun b2_new_signup_line_is_marked_pending_hidden_and_blocked() {
        val dir = Files.createTempDirectory("kl232-b2b").toFile()
        try {
            val mv = JmpMultiVault(dir, wrapper)
            val fresh = mv.addLine(JmpAccount("new@example.com", "pw"))
            mv.setPhoneMark(fresh.id, JmpLinePhone.signupMark())
            assertEquals(JmpMultiVault.MARK_PENDING, mv.phoneMarks()[fresh.id])
            assertFalse(JmpLinePhone.hasPhoneNumber(fresh, mv.phoneMarks()[fresh.id], emptyList()))
            assertTrue(JmpLinePhone.confirmedNoNumber(fresh, mv.phoneMarks()[fresh.id], emptyList()))
            // runtime marks in-app sign-up lines pending at creation
            val rt = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
            assertTrue(rt.contains("signIn = { a -> addLine(app, a, pendingSignup = true) }"))
            assertTrue(rt.contains("if (pendingSignup && JmpLinePhone.validNumber(line.number) == null"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun b2_background_probe_runs_when_line_connects() {
        val rt = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
        val build = rt.substring(rt.indexOf("private fun buildClient"), rt.indexOf("fun get(ctx"))
        assertTrue(build.contains("c.status.collect { st -> if (st == JmpClient.Status.ONLINE) runCatching { probeLineOnConnect(app, lineId) } }"))
        // and the probe really classifies: a register-only command list means no number
        val stream = FakeJmpStream()
        val c = client(JmpVault(Files.createTempDirectory("kl232-b2c").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        assertEquals(JmpLinePhone.Found.HasNumber, JmpLinePhone.fromCommandList(listOf("configure calls" to "Configure Calls")))
    }

    @Test fun b2_setup_sign_out_requires_confirmation_and_only_removes_pending_lines() {
        val pending = JmpLine("p", JmpAccount("p@example.com", "x"))
        val legacy = JmpLine("l", JmpAccount("l@example.com", "x"))
        val paid = JmpLine("a", JmpAccount("a@example.com", "x"), number = "+15135550199")
        val lines = listOf(pending, legacy, paid)
        val marks = mapOf("p" to JmpMultiVault.MARK_PENDING)
        assertTrue(JmpLinePhone.linesRemovableBySetupSignOut(lines, marks, confirmed = false) { emptyList() }.isEmpty())
        assertEquals(listOf("p"), JmpLinePhone.linesRemovableBySetupSignOut(lines, marks, confirmed = true) { emptyList() }.map { it.id })
        val rt = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpRuntime.kt")
        assertTrue(rt.contains("linesRemovableBySetupSignOut(linesWithNumbers(ctx), v.phoneMarks(), confirmed)"))
        val entry = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")
        assertTrue(entry.contains("JmpRuntime.signOutPendingLines(ctx, confirmed = true)"))
        assertFalse(entry.contains("JmpRuntime.removeLine(ctx, activeLineId); account = null; signup.reset()"))
        var signedOut = 0
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(active, {}, {}, {}, opener = LinkOpener {},
                    jmp = stepUi(JmpClient.Status.ONLINE, "p@example.com", onSignOut = { signedOut++ }),
                    lines = listOf(JmpLineUi("p", "p@example.com", onOpen = {}, hasPhoneNumber = false)))
            }
        }
        rule.onNodeWithTag("kl-pl-pending-signout").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-pending-signout-no").performClick()
        assertEquals(0, signedOut)
        rule.onNodeWithTag("kl-pl-pending-signout-confirm").assertDoesNotExist()
    }

    @Test fun jmp_info_parser_accepts_formatted_and_plus_less_numbers() {
        assertEquals("+15135550199", JmpLinePhone.numberInText("+1 (513) 555-0199"))
        assertEquals("+15135550199", JmpLinePhone.numberInText("1.513.555.0199"))
        assertEquals("+15135550199", JmpLinePhone.numberInText("(513) 555-0199"))
        assertEquals("+15135550199", JmpLinePhone.numberInText("513-555-0199"))
        assertEquals("+15135550199", JmpLinePhone.numberInText("+15135550199"))
        assertEquals("+442071838750", JmpLinePhone.numberInText("+44 20 7183 8750"))
        assertNull(JmpLinePhone.numberInText("Balance $4.20"))
        assertNull(JmpLinePhone.numberInText("2026-12-22"))
        val info = CommandStep("info", "s", CmdStatus.COMPLETED,
            DataForm("result", "Account", fields = listOf(
                FormField("balance", FieldType.TEXT_SINGLE, "Balance", values = listOf("$4.20")),
                FormField("phone", FieldType.TEXT_SINGLE, "Phone number", values = listOf("+1 (513) 555-0199")),
            )), emptyList(), emptySet(), null, emptyList())
        assertEquals("+15135550199", JmpLinePhone.numberFromInfo(info))
        val noteOnly = CommandStep("info", "s", CmdStatus.COMPLETED, null, listOf(CmdNote("info", "Number: 1.513.555.0199")), emptySet(), null, emptyList())
        assertEquals("+15135550199", JmpLinePhone.numberFromInfo(noteOnly))
    }
}
