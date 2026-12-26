package pc.android

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files

/**
 * KeyLine 2.2.38 round 2: blocked-text reason, codes taken only in JMP's real shapes, the one invite text, the sign-up code step,
 * Invite friends first, and Move a number here. JMP's replies below are the exact ones sgx-jmp sends (read from its source).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline238Round2Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val noop = LinkOpener { }
    private val wrapper = object : SeedWrapper {
        override fun wrap(raw: ByteArray): ByteArray = raw.copyOf()
        override fun unwrap(wrapped: ByteArray): ByteArray = wrapped.copyOf()
        override val hardwareBacked = false
        override val strongBox = false
    }
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun client(vault: JmpVault, stream: FakeJmpStream) =
        JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true })

    private val C = "<command xmlns='http://jabber.org/protocol/commands' node='NODE' sessionid='s' status='completed'>"
    private fun step(node: String, body: String) = JmpXml.parseCommand(C.replace("NODE", node) + body + "</command>")

    // JMP's exact sentences (sgx_jmp.rb "referral codes", forms/codes.rb, forms/subaccount.rb, parent_code_repo.rb)
    private val GROUP = "BQ2WXYZA"
    private val REFERRAL_PLAIN = "This code will provide credit equivalent to one month of service to anyone after they sign up and pay: $GROUP\n\n" +
        "You will receive credit equivalent to one month of service once their payment clears."
    private val REFERRAL_FORM_INSTR = "This code will provide credit equivalent to one month of service to anyone after they sign up and pay: $GROUP\n\n" +
        "These remaining codes are single use and give the person using them a free month of JMP service.\n\nYou will receive credit " +
        "equivalent to one month of service after someone uses any of your codes and their payment clears."
    private val SUB_INSTR = "To create a new phone number linked to your account balance, you can sign up for JMP using a new Jabber ID and the referral code below."
    private val SUB_ERROR = "Please contact support to create a subaccount"

    private fun referralPlain() = step("referral codes", "<note type='info'>" + REFERRAL_PLAIN + "</note>")
    private fun referralForm() = step("referral codes", "<x xmlns='jabber:x:data' type='result'><title>Unused Referral Codes</title><instructions>" + REFERRAL_FORM_INSTR + "</instructions>" +
        "<reported><field var='code' label='Invite Code'/></reported>" +
        "<item><field var='code'><value>7K3M9P2Q</value></field></item><item><field var='code'><value>X4N8R5T1</value></field></item></x>")
    private fun subaccountForm(code: String) = step("subaccount", "<x xmlns='jabber:x:data' type='result'><title>Create Subaccount</title><instructions>" + SUB_INSTR + "</instructions>" +
        "<field var='code' type='text-single' label='Referral Code'><value>" + code + "</value></field></x>")
    private fun subaccountError() = step("subaccount", "<note type='error'>" + SUB_ERROR + "</note>")

    // ---------------- 5. codes ----------------

    @Test fun plain_referral_reply_gives_only_the_reusable_code_never_a_word_from_the_sentence() {
        val s = referralPlain()
        assertEquals(GROUP, JmpCodeExtract.reusableCode(s))
        assertEquals(listOf(GROUP), JmpCodeExtract.referralCodes(s))
        listOf("provide", "equivalent", "service", "anyone", "contact", "credit", "payment").forEach { assertFalse(it, JmpCodeExtract.referralCodes(s).contains(it)) }
    }

    @Test fun referral_form_gives_the_reusable_code_and_only_the_code_column_as_one_time_codes() {
        val r = JmpCodeExtract.referral(referralForm())
        assertEquals(GROUP, r.reusable)
        assertEquals(listOf("7K3M9P2Q", "X4N8R5T1"), r.oneTime)
        assertNull(r.message)
        assertEquals(listOf(GROUP, "7K3M9P2Q", "X4N8R5T1"), JmpCodeExtract.referralCodes(referralForm()))
    }

    @Test fun a_word_or_wrong_shape_is_never_the_reusable_code() {
        val noCode = step("referral codes", "<note type='info'>This code will provide credit equivalent to one month of service to anyone after they sign up and pay: provide</note>")
        assertNull(JmpCodeExtract.reusableCode(noCode)); assertTrue(JmpCodeExtract.referralCodes(noCode).isEmpty())
        // shape is B and exactly 7 of A-Z or 2-7; 0, 1, 8, 9, lower case and other lengths are not codes
        listOf("BQ2WXYZ", "BQ2WXYZAB", "bq2wxyza", "BQ2WXYZ1", "AQ2WXYZA", "BQ2WXYZ8").forEach {
            assertNull(it, JmpCodeExtract.reusableCode(step("referral codes", "<note type='info'>pay: $it</note>")))
        }
    }

    @Test fun an_error_note_means_no_code_at_all() {
        val e = step("referral codes", "<note type='error'>Please contact support: https://jmp.chat/faq#support $GROUP</note>")
        assertTrue(JmpCodeExtract.referralCodes(e).isEmpty()); assertNotNull(JmpCodeExtract.referral(e).message)
    }

    @Test fun extra_line_code_only_from_the_code_field_in_its_exact_shape() {
        assertEquals("p$GROUP", JmpCodeExtract.lineCode(subaccountForm("p$GROUP")))
        assertNull(JmpCodeExtract.lineMessage(subaccountForm("p$GROUP")))
        assertNull("no p", JmpCodeExtract.lineCode(subaccountForm(GROUP)))
        assertNull("a word", JmpCodeExtract.lineCode(subaccountForm("contact")))
        // JMP's sentence has the word "contact" nowhere in a field: no code field means no code
        assertNull(JmpCodeExtract.lineCode(step("subaccount", "<x xmlns='jabber:x:data' type='result'><title>t</title><instructions>$SUB_INSTR</instructions></x>")))
        // the error JMP gives a new line, with "contact" in it
        val e = subaccountError()
        assertNull(JmpCodeExtract.lineCode(e)); assertEquals(SUB_ERROR, JmpCodeExtract.lineMessage(e))
    }

    @Test fun refer_card_with_a_code_has_one_copy_invite_and_one_share_with_the_same_text() {
        rule.setContent { KeylineTheme { ReferFriendCard(GROUP) } }
        rule.onNodeWithTag("kl-jmp-refer-code-0").assertTextEquals(GROUP)
        rule.onNodeWithTag("kl-jmp-refer-copy-0").assertTextEquals("Copy invite")
        rule.onNodeWithTag("kl-jmp-refer-share-0").assertTextEquals("Share")
        rule.onNodeWithTag("kl-jmp-refer-copy-0").performClick()
        val cm = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = cm.primaryClip!!.getItemAt(0).text.toString()
        rule.onNodeWithTag("kl-jmp-refer-share-0").performClick()
        val chooser = shadowOf(rule.activity).nextStartedActivity
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val shared = send.getStringExtra(Intent.EXTRA_TEXT)!!
        assertEquals(copied, shared); assertEquals(PhoneLinkCopy.referShareText(GROUP), copied)
    }

    @Test fun the_invite_text_is_exactly_the_approved_words_with_the_code_filled_in() {
        val want = "Take back your privacy with KeyLine. The app is completely free.\n\n" +
            "- Private, encrypted chats and calls with other KeyLine users\n" +
            "- No email or phone number needed to sign up\n\n" +
            "If you want, you can get a new phone number or bring your existing one over for \$6.99 a month.\n\n" +
            "- Unlimited texts, including international\n" +
            "- Lock your phone number to help stop hackers from stealing it and your login codes\n\n" +
            "Use my code and we both get a free month of phone service once you pay.\n\n" +
            "Android only for now. Get it here: https://keyline.tech/invite#BQ2WXYZA\n" +
            "After you install, tap the link again and my code is filled in: BQ2WXYZA"
        assertEquals(want, PhoneLinkCopy.referShareText("BQ2WXYZA"))
        val t = PhoneLinkCopy.referShareText("BQ2WXYZA")
        assertFalse("never says Phone Link is private", t.contains("Phone Link", ignoreCase = true))
        assertFalse(Regex("lifetime|your number", RegexOption.IGNORE_CASE).containsMatchIn(t))
        assertEquals("the wording lives in one place", 1, File("src/phonelink/kotlin/pc/android/phonelink").let { d -> (d.takeIf { it.exists() } ?: File("pc-android/src/phonelink/kotlin/pc/android/phonelink"))
            .walkTopDown().filter { it.extension == "kt" }.count { it.readText().contains("Take back your privacy") } })
    }

    @Test fun refer_card_without_a_valid_code_has_no_copy_and_no_share_and_shows_jmps_words() {
        rule.setContent { KeylineTheme { ReferFriendCard(null, emptyList(), "JMP says: not now") } }
        assertFalse(shown("kl-jmp-refer-copy-0")); assertFalse(shown("kl-jmp-refer-share-0")); assertFalse(shown("kl-jmp-refer-code-0"))
        rule.onNodeWithTag("kl-jmp-refer-none").assertTextEquals("JMP says: not now")
    }

    @Test fun refer_card_with_only_one_time_codes_has_no_invite_buttons() {
        rule.setContent { KeylineTheme { ReferFriendCard(null, listOf("7K3M9P2Q")) } }
        assertFalse(shown("kl-jmp-refer-copy-0")); assertFalse(shown("kl-jmp-refer-share-0"))
        rule.onNodeWithTag("kl-jmp-refer-onetime-0").assertTextEquals("7K3M9P2Q"); rule.onNodeWithTag("kl-jmp-refer-onetime-copy-0").assertExists()
    }

    @Test fun add_line_card_with_an_error_shows_jmps_message_and_no_code_copy_or_sign_in_line() {
        rule.setContent { KeylineTheme { AddLineCard(JmpCodeExtract.lineCode(subaccountError()), JmpCodeExtract.lineMessage(subaccountError()), lineNew = false) } }
        rule.onNodeWithTag("kl-jmp-addline-none").assertTextEquals(SUB_ERROR)
        assertFalse(shown("kl-jmp-addline-code")); assertFalse(shown("kl-jmp-addline-copy")); assertFalse(shown("kl-jmp-addline-next")); assertFalse(shown("kl-jmp-addline-one-text"))
    }

    @Test fun add_line_card_on_a_still_new_line_adds_the_one_text_step() {
        rule.setContent { KeylineTheme { AddLineCard(null, SUB_ERROR, lineNew = true) } }
        rule.onNodeWithTag("kl-jmp-addline-none").assertTextEquals(SUB_ERROR)
        rule.onNodeWithTag("kl-jmp-addline-one-text").assertTextEquals(PhoneLinkCopy.CODE_NEW_LINE_STEP)
    }

    @Test fun add_line_card_with_a_code_has_copy_and_the_sign_in_line() {
        rule.setContent { KeylineTheme { AddLineCard("p$GROUP") } }
        rule.onNodeWithTag("kl-jmp-addline-code").assertTextEquals("p$GROUP"); rule.onNodeWithTag("kl-jmp-addline-copy").assertExists(); rule.onNodeWithTag("kl-jmp-addline-next").assertExists()
    }

    // ---------------- 4. blocked text ----------------

    private val OVER_LIMIT = "Please contact support: https://jmp.chat/faq#support"   // OverLimit, sgx_jmp.rb
    private val EXPIRED = "Your account is expired, please top up"                     // CustomerExpired, sgx_jmp.rb

    @Test fun classify_reads_jmps_refusals() {
        assertEquals(JmpSendFail.Kind.NEW_NUMBER, JmpSendFail.classify("policy-violation", OVER_LIMIT, personTextSeen = false)!!.kind)
        assertEquals(JmpSendFail.Kind.LIMIT, JmpSendFail.classify("policy-violation", OVER_LIMIT, personTextSeen = true)!!.kind)
        assertEquals(JmpSendFail.Kind.EXPIRED, JmpSendFail.classify("forbidden", EXPIRED, personTextSeen = true)!!.kind)
        assertEquals("Server couldn't deliver this right now.", JmpSendFail.classify("service-unavailable", null, false)?.jmpText); assertNull(JmpSendFail.classify(null, null, false))
        assertEquals("Please contact support", JmpSendFail.clean(OVER_LIMIT)); assertFalse(JmpSendFail.clean(OVER_LIMIT)!!.contains("http"))
    }

    @Test fun a_refused_text_keeps_the_reason_and_survives_a_restart_and_retry_clears_it() {
        val dir = Files.createTempDirectory("kl238r2").toFile()
        val vault = JmpVault(dir, wrapper); val stream = FakeJmpStream(); val c = client(vault, stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        val t = c.send("3055550142", "hello")!!
        stream.ackAll()
        stream.listener!!.onSendErrorFrom(t.id, "policy-violation", "+13055550142@cheogram.com", OVER_LIMIT)
        assertEquals(JmpText.State.FAILED, c.texts.value.single().state)
        assertEquals(JmpSendFail.Kind.NEW_NUMBER, c.failReasons.value[t.id]!!.kind)
        // a second client on the same files still knows why
        val again = client(JmpVault(dir, wrapper), FakeJmpStream())
        assertEquals(JmpSendFail.Kind.NEW_NUMBER, again.failReasons.value[t.id]!!.kind)
        c.retry(t.id)
        assertNull("retry clears the old reason", c.failReasons.value[t.id])
    }

    @Test fun after_a_person_has_texted_this_line_the_same_refusal_is_a_limit_not_a_new_line() {
        val stream = FakeJmpStream(); val c = client(JmpVault(Files.createTempDirectory("kl238r2b").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        stream.incoming("+14155550100@cheogram.com", "hi from a phone")
        val t = c.send("3055550142", "hello")!!
        stream.listener!!.onSendErrorFrom(t.id, "policy-violation", "+13055550142@cheogram.com", OVER_LIMIT)
        assertEquals(JmpSendFail.Kind.LIMIT, c.failReasons.value[t.id]!!.kind)
    }

    @Test fun a_refusal_never_blocks_sending_again_or_other_texts_and_jmp_support_is_not_counted_as_a_person() {
        val stream = FakeJmpStream(); val c = client(JmpVault(Files.createTempDirectory("kl238r2c").toFile(), wrapper), stream)
        c.signIn(JmpAccount("alex@example.com", "pw"))
        stream.incoming("cheogram.com", "Welcome to JMP!")   // from JMP itself
        assertFalse("JMP's own text is not a person", JmpLinePhone.receivedFromPhone(c.texts.value))
        val t = c.send("3055550142", "hello")!!
        stream.listener!!.onSendErrorFrom(t.id, "policy-violation", "+13055550142@cheogram.com", OVER_LIMIT)
        val before = stream.sent.size
        c.send("3055550177", "second")!!
        assertEquals("a second text still goes out", before + 1, stream.sent.size)
        // an error that arrives for a JMP gateway text never gets a reason
        assertTrue(c.failReasons.value.keys.all { id -> c.texts.value.first { it.id == id }.thread != JmpAddress.SERVICE_THREAD })
    }

    @Test fun thread_shows_the_reason_in_plain_words_under_the_failed_text_and_in_the_banner() {
        val texts = listOf(JmpText("f1", "+13055550142", true, "hello", 1L, JmpText.State.FAILED))
        rule.setContent { KeylineTheme { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, {}, {}, {},
            failReasons = mapOf("f1" to JmpSendFail.Reason(JmpSendFail.Kind.NEW_NUMBER, "Please contact support"))) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_BLOCKED_NEW)
        rule.onNodeWithTag("kl-jmp-fail-reason-f1", useUnmergedTree = true).assertTextContains(PhoneLinkCopy.TEXT_BLOCKED_NEW, substring = true)
        assertTrue(PhoneLinkCopy.TEXT_BLOCKED_NEW.contains("one text from a person's normal phone"))
        rule.onNodeWithTag("kl-jmp-msg-f1").performClick()   // still tap to try again
    }

    @Test fun thread_without_a_reason_keeps_the_old_banner() {
        val texts = listOf(JmpText("f1", "+13055550142", true, "hello", 1L, JmpText.State.FAILED))
        rule.setContent { KeylineTheme { JmpThreadScreen("+13055550142", texts, JmpClient.Status.ONLINE, {}, {}, {}) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED_BANNER)
    }

    // ---------------- 7. sign-up code ----------------

    private val tel = JmpTel("+18065550142", "(806) 555-0142", "Amarillo, TX")
    private fun codeStep(initial: String?, required: Boolean = false) = step("jabber:iq:register",
        "<x xmlns='jabber:x:data' type='form'><title>Activate JMP</title><field var='code' type='text-single' label='" + (if (required) "Your referral code" else "Optional referral code") + "'>" +
            (if (required) "<required/>" else "") + (if (initial != null) "<value>$initial</value>" else "") + "</field></x>").copy(status = CmdStatus.EXECUTING, actions = setOf(CmdAction.NEXT), defaultAction = CmdAction.NEXT)

    private fun values(vararg kv: Pair<String, List<String>>) = mutableMapOf(*kv)

    @Test fun owner_code_goes_in_only_when_the_optional_code_field_is_empty() {
        val v = values(); JmpGuide.applyOwnerCode(codeStep(null).form, v, removed = false)
        assertEquals(listOf("BRWZXGIQ"), v["code"]); assertTrue(JmpGuide.isReusableCode(JmpGuide.OWNER_CODE))
        // a friend's code, an extra-line code, or anything typed already there always wins
        listOf("BQ2WXYZA", "pBQ2WXYZA", "typed").forEach { other ->
            val w = values("code" to listOf(other)); JmpGuide.applyOwnerCode(codeStep(null).form, w, removed = false); assertEquals(listOf(other), w["code"])
        }
        // removed by the user: not put back
        val r = values(); JmpGuide.applyOwnerCode(codeStep(null).form, r, removed = true); assertNull(r["code"])
        // the required "Your referral code" step (pay with a code) is never touched
        val q = values(); JmpGuide.applyOwnerCode(codeStep(null, required = true).form, q, removed = false); assertNull(q["code"])
        // a form without a code field
        val n = values(); JmpGuide.applyOwnerCode(DataForm("form", "x", emptyList(), emptyList()), n, false); assertTrue(n.isEmpty())
    }

    private fun signup(step: CommandStep, run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { _, _, _ -> error("unused") },
        loadInviteCode: (suspend () -> String?)? = null, onInvite: (String) -> Unit = {}, onPayUrl: (String) -> Unit = {}, onBack: () -> Unit = {}, onPickAnother: () -> Unit = {}) = rule.setContent { KeylineTheme {
        GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = run, savedPayUrl = "", payOpened = false,
            onPayUrl = onPayUrl, onPayOpened = {}, onDone = {}, onPickAnother = onPickAnother, onBack = onBack, opener = noop, payOpener = noop, previewStep = step,
            loadInviteCode = loadInviteCode, onInvite = onInvite)
    } }

    @Test fun code_step_is_prefilled_visible_explained_and_submitted_as_shown() {
        var sent: Map<String, List<String>>? = null
        signup(codeStep(null), run = { _, _, v -> sent = v; JmpXml.parseCommand(JmpFixtures.DONE) })
        rule.onNodeWithTag("kl-gn-q-code").assert(hasText("BRWZXGIQ", substring = true))
        rule.onNodeWithTag("kl-gn-q-code-note").assertTextEquals("KeyLine's owner also gets credit.")
        rule.onNodeWithTag("kl-gn-q-code-remove").assertExists()
        rule.onNodeWithTag("kl-gn-q-next").performClick(); rule.waitUntil(5_000) { sent != null }
        assertEquals(listOf("BRWZXGIQ"), sent!!["code"])
    }

    @Test fun a_friends_code_from_jmp_is_not_overwritten_and_shows_no_owner_note() {
        var sent: Map<String, List<String>>? = null
        signup(codeStep("BQ2WXYZA"), run = { _, _, v -> sent = v; JmpXml.parseCommand(JmpFixtures.DONE) })
        rule.onNodeWithTag("kl-gn-q-code").assert(hasText("BQ2WXYZA", substring = true))
        assertFalse(shown("kl-gn-q-code-note"))
        rule.onNodeWithTag("kl-gn-q-next").performClick(); rule.waitUntil(5_000) { sent != null }
        assertEquals(listOf("BQ2WXYZA"), sent!!["code"])
    }

    @Test fun removing_the_code_sends_nothing_and_it_is_not_put_back() {
        var sent: Map<String, List<String>>? = null
        signup(codeStep(null), run = { _, _, v -> sent = v; JmpXml.parseCommand(JmpFixtures.DONE) })
        rule.onNodeWithTag("kl-gn-q-code-remove").performClick()
        rule.onNodeWithTag("kl-gn-q-code").assert(!hasText("BRWZXGIQ", substring = true))
        assertFalse(shown("kl-gn-q-code-note")); assertFalse(shown("kl-gn-q-code-remove"))
        rule.onNodeWithTag("kl-gn-q-next").performClick(); rule.waitUntil(5_000) { sent != null }
        assertTrue(sent!!["code"].orEmpty().none { it.isNotBlank() })
    }

    @Test fun the_user_can_type_over_the_owner_code() {
        var sent: Map<String, List<String>>? = null
        signup(codeStep(null), run = { _, _, v -> sent = v; JmpXml.parseCommand(JmpFixtures.DONE) })
        rule.onNodeWithTag("kl-gn-q-code").performTextClearance(); rule.onNodeWithTag("kl-gn-q-code").performTextInput("BQ2WXYZA")
        assertFalse(shown("kl-gn-q-code-note"))
        rule.onNodeWithTag("kl-gn-q-next").performClick(); rule.waitUntil(5_000) { sent != null }
        assertEquals(listOf("BQ2WXYZA"), sent!!["code"])
    }

    @Test fun the_required_pay_with_a_code_step_is_not_prefilled() {
        signup(codeStep(null, required = true))
        rule.onNodeWithTag("kl-gn-q-code").assert(!hasText("BRWZXGIQ", substring = true)); assertFalse(shown("kl-gn-q-code-note"))
    }

    // ---------------- 8. invite before paying ----------------

    private val payStep = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, null,
        listOf(CmdNote("info", "Pay by credit card, save, then next here to continue: https://pay.jmp.chat/example/credit_cards?amount=15")),
        setOf(CmdAction.NEXT, CmdAction.PREV), CmdAction.NEXT, emptyList())

    @Test fun invite_friends_first_shows_only_with_a_valid_reusable_code_from_jmp() {
        var invited: String? = null; var urls = 0; var backs = 0; var others = 0
        signup(payStep, loadInviteCode = { GROUP }, onInvite = { invited = it }, onPayUrl = { urls++ }, onBack = { backs++ }, onPickAnother = { others++ })
        rule.waitUntil(5_000) { shown("kl-gn-payjmp-invite") }
        rule.onNodeWithTag("kl-gn-payjmp-invite").assertTextEquals("Invite friends first")
        rule.onNodeWithTag("kl-gn-payjmp-invite-note").assertTextEquals("Invite a friend, get a month free after they pay.")
        assertFalse("never a free line", PhoneLinkCopy.GN_INVITE_FIRST_NOTE.contains("line", ignoreCase = true) || PhoneLinkCopy.GN_INVITE_FIRST_NOTE.contains("free number", ignoreCase = true))
        rule.onNodeWithTag("kl-gn-payjmp-invite").performScrollTo().performClick()
        assertEquals(GROUP, invited)
        // the order is still there: the pay button is on screen, nothing was reset or left
        assertTrue(shown("kl-gn-payjmp-go")); assertEquals(0, backs); assertEquals(0, others)
    }

    private fun inviteHidden(loader: (suspend () -> String?)?) {
        signup(payStep, loadInviteCode = loader)
        rule.waitForIdle(); rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        assertFalse(shown("kl-gn-payjmp-invite")); assertFalse(shown("kl-gn-payjmp-invite-note")); assertTrue(shown("kl-gn-payjmp-go"))
    }
    @Test fun invite_hidden_when_nothing_asked() = inviteHidden(null)
    @Test fun invite_hidden_when_jmp_returns_no_code() = inviteHidden { null }
    @Test fun invite_hidden_when_the_answer_is_a_word() = inviteHidden { "provide" }
    @Test fun invite_hidden_when_the_answer_is_an_extra_line_code() = inviteHidden { "pBQ2WXYZA" }
    @Test fun invite_hidden_when_jmp_cannot_be_reached() = inviteHidden { throw java.io.IOException("offline") }

    // ---------------- 9. Move a number here ----------------

    @Test fun move_here_title_and_two_choices_before_any_form() {
        assertEquals("Move a number here", PhoneLinkCopy.PORT_IN)
        var started = 0
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = noop, onStartMove = { started++ }, canStartMove = true) } }
        rule.onNodeWithTag("kl-pl-move-start").performScrollTo().performClick()
        assertEquals("nothing starts (nothing goes to JMP) before a choice", 0, started)
        rule.onNodeWithTag("kl-pl-move-choice").assertExists()
        rule.onNodeWithTag("kl-pl-move-keep-both-sub").assertTextEquals("Adds a second line, \$2.45/month.")
        rule.onNodeWithTag("kl-pl-move-replace-sub").assertTextEquals("Takes 1–2 weeks.")
        rule.onNodeWithTag("kl-pl-move-fact-both").assertTextEquals("Both numbers work during the move.")
        rule.onNodeWithTag("kl-pl-move-fact-switch").assertTextEquals("At the switch, calls and texts are missed for 15–45 minutes.")
        // Keep both is not built: it can't be tapped and says so
        rule.onNodeWithTag("kl-pl-move-keep-both-soon").assertTextEquals("Coming soon"); rule.onNodeWithTag("kl-pl-move-keep-both").assertHasNoClickAction()
        assertEquals(0, started)
        rule.onNodeWithTag("kl-pl-move-replace-go").performClick(); assertEquals(1, started)
    }

    @Test fun move_screen_back_from_the_choice_returns_to_the_guide_without_starting() {
        var started = 0
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = noop, onStartMove = { started++ }, canStartMove = true) } }
        rule.onNodeWithTag("kl-pl-move-start").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-move-choice-back").performClick()
        rule.onNodeWithTag("kl-pl-move-screen").assertExists(); assertEquals(0, started)
    }

    @Test fun jmps_long_move_text_is_replaced_by_the_two_short_facts_on_the_form() {
        val lnp = "<command xmlns='http://jabber.org/protocol/commands' node='lnp' sessionid='p1' status='executing'><actions execute='next'><next/></actions>" +
            "<x xmlns='jabber:x:data' type='form'><title>Bring your own number to JMP</title><instructions>To confirm, you'd like to transfer in a number to your JMP account (your current JMP number will be replaced by the number you are transferring in).\n\nThis normally takes 1-2 weeks during which both your existing number and your current JMP number will continue to work as they do now.</instructions>" +
            "<field var='BillingTelephoneNumber' type='text-single' label='Phone number'><required/></field></x></command>"
        rule.setContent { KeylineTheme { JmpCommandScreen(PhoneLinkCopy.PORT_IN, JmpNodes.PORT_IN, { _, _, _ -> JmpXml.parseCommand(lnp) }, {}, noop) } }
        rule.waitUntil(5_000) { shown("kl-jmp-move-fact-both") }
        rule.onNodeWithTag("kl-jmp-move-fact-switch").assertTextEquals(PhoneLinkCopy.MOVE_FACT_SWITCH)
        assertFalse(shown("kl-jmp-instructions"))
        assertTrue(rule.onAllNodes(hasText("transfer in a number", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun new_copy_follows_the_copy_rules() {
        listOf(PhoneLinkCopy.TEXT_BLOCKED_NEW, PhoneLinkCopy.TEXT_BLOCKED_LIMIT, PhoneLinkCopy.TEXT_BLOCKED_EXPIRED, PhoneLinkCopy.REFER_COPY_INVITE, PhoneLinkCopy.REFER_SHARE,
            PhoneLinkCopy.CODE_NEW_LINE_STEP, PhoneLinkCopy.GN_CODE_OWNER_NOTE, PhoneLinkCopy.GN_CODE_REMOVE, PhoneLinkCopy.GN_INVITE_FIRST, PhoneLinkCopy.GN_INVITE_FIRST_NOTE,
            PhoneLinkCopy.MOVE_KEEP_BOTH, PhoneLinkCopy.MOVE_KEEP_BOTH_SUB, PhoneLinkCopy.MOVE_REPLACE, PhoneLinkCopy.MOVE_REPLACE_SUB, PhoneLinkCopy.MOVE_FACT_BOTH_WORK, PhoneLinkCopy.MOVE_FACT_SWITCH, PhoneLinkCopy.PORT_IN).forEach { s ->
            assertTrue(s, PhoneLinkCopy.ALL.contains(s)); assertTrue(s, s.length <= 120)
            assertFalse(s, Regex("your number|\\bown\\b|lifetime|cheogram|numberbarn|simplex|jabber", RegexOption.IGNORE_CASE).containsMatchIn(s))
            assertFalse(s, s.contains("jmp.chat/") || s.contains("http"))
        }
        assertEquals("Move a number here", PhoneLinkCopy.PORT_IN)
    }
}
