package pc.android

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/** KeyLine 2.2.52: regression tests for the +0 ID chip, My Number "Invite to KeyLine", the stuck JMP banner, and contacts privacy copy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2252FixesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val thread = "+13055550142"
    private fun t(id: String, out: Boolean, state: JmpText.State, at: Long, body: String = "hi " + id) =
        JmpText(id, thread, out, body, at, state)

    // ---- 1. no copyable "ID +0 ..." chip on the profile QR sheet ----
    @Test fun profile_qr_sheet_has_no_copyable_plus_zero_id_chip() {
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me, onCopy = { _, _ -> }, onShare = {},
            onCreateLink = {}, onClose = {}) { } } }
        rule.onNodeWithContentDescription("My KeyLine QR code").assertExists()
        rule.onNodeWithTag("kl-copy-id").assertDoesNotExist()
        rule.onAllNodesWithText("ID +0", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(KeylineSamples.me.keylineId, substring = true).assertCountEquals(0)
    }

    // ---- 2. "Invite to KeyLine" opens the share sheet ----
    private fun send() = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, PhoneLinkCopy.INVITE_KEYLINE_TEXT) }

    @Test fun invite_share_sheet_opens_from_the_activity() {
        val act = rule.activity
        act.startActivity(inviteChooser(send(), fromActivity = true))
        val started = shadowOf(act).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_CHOOSER, started.action)
    }

    @Test fun invite_share_sheet_opens_from_a_non_activity_context() {
        val app: Application = RuntimeEnvironment.getApplication()
        // The fix: a non-Activity context gets the flag, so the sheet opens.
        app.startActivity(inviteChooser(send(), fromActivity = false))
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun invite_menu_item_uses_the_screen_context_not_the_app_context() {
        val src = listOf(java.io.File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
            java.io.File("../pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
            java.io.File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")).first { it.exists() }.readText()
        val block = src.substringAfter("onInviteKeyline = {").substringBefore("})\n")
        assertTrue(block.contains("actCtx.startActivity"))
        assertTrue(block.contains("pc.android.phonelink.inviteChooser(send, actCtx is android.app.Activity)"))
        assertFalse(block.contains("ctx.startActivity"))
        assertTrue(src.contains("val actCtx = LocalContext.current"))
    }

    // ---- 3. stuck JMP top banner ----
    private val abuse = JmpSendFail.Reason(JmpSendFail.Kind.OTHER, "blocked due to abuse")

    @Test fun banner_shows_the_reason_when_the_newest_outgoing_text_failed() {
        val texts = listOf(
            t("s1", true, JmpText.State.SENT, 1L),
            t("f1", true, JmpText.State.FAILED, 2L),
            t("i1", false, JmpText.State.RECEIVED, 3L),   // a later incoming text does not clear it
        )
        rule.setContent { KeylineTheme { JmpThreadScreen(thread, texts, JmpClient.Status.ONLINE, {}, {}, {}, failReasons = mapOf("f1" to abuse)) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertExists()
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.blockedText(abuse))
    }

    @Test fun banner_clears_once_a_newer_outgoing_text_succeeds_but_old_failed_bubble_keeps_its_note() {
        val texts = mutableStateOf(listOf(
            t("f1", true, JmpText.State.FAILED, 1L),
            t("s2", true, JmpText.State.SENT, 2L),
        ))
        rule.setContent { KeylineTheme { JmpThreadScreen(thread, texts.value, JmpClient.Status.ONLINE, {}, {}, {}, failReasons = mapOf("f1" to abuse)) } }
        rule.onNodeWithTag("kl-jmp-send-failed").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-fail-reason-f1", useUnmergedTree = true).assertExists()
        rule.runOnIdle { texts.value = texts.value + t("d3", true, JmpText.State.DELIVERED, 3L) }
        rule.onNodeWithTag("kl-jmp-send-failed").assertDoesNotExist()
        // and it comes back if the newest outgoing text fails again
        rule.runOnIdle { texts.value = texts.value + t("f4", true, JmpText.State.FAILED, 4L) }
        rule.onNodeWithTag("kl-jmp-send-failed").assertTextEquals(PhoneLinkCopy.TEXT_FAILED_BANNER)
    }

    @Test fun newest_outgoing_helper_counts_a_failed_hidden_caption_with_its_picture() {
        val pic = JmpText("p1", thread, true, "Sunset", 1L, JmpText.State.SENT,
            media = JmpMedia(JmpMedia.Kind.IMAGE, url = "https://upload.lines.test/get/p1.jpg", mime = "image/jpeg", captionSent = true))
        val cap = t("p1:cap", true, JmpText.State.FAILED, 2L, "Sunset")
        val list = listOf(pic, cap)
        val hidden = hiddenCaptionIds(list)
        assertEquals(setOf("p1:cap"), hidden)
        assertTrue(newestOutFailed(list, hidden))
        assertFalse(newestOutFailed(list + t("s3", true, JmpText.State.SENT, 3L), hidden))
    }

    // ---- 4. contacts privacy wording ----
    @Test fun contacts_prompts_say_private_on_your_device_only() {
        val want = "Private on your device only. We never collect or upload your contacts."
        assertEquals(want, PhoneLinkCopy.CONTACTS_ASK_BODY)
        assertEquals("Private on your device only.", PhoneLinkCopy.CONTACTS_STAY)
        rule.setContent { KeylineTheme {
            androidx.compose.foundation.layout.Column {
                ContactNamesExplainer({}, {})
                ShowPhoneContactsExplainer({}, {})
            }
        } }
        rule.onNodeWithTag("kl-contacts-explainer-text", useUnmergedTree = true).assertTextEquals(want)
        rule.onAllNodesWithText(want, useUnmergedTree = true).assertCountEquals(2)
    }

    // ---- 5. HOSS 2.2.51 follow-up: turning off App lock removes the passcodes ----
    @Test fun app_lock_off_dialog_says_passcodes_are_removed() {
        assertFalse(BioUnlockCopy.OFF_BODY.startsWith("Recommended"))
        assertTrue(BioUnlockCopy.OFF_BODY.contains("app passcode"))
        assertTrue(BioUnlockCopy.OFF_BODY.contains("self-destruct passcode"))
        assertTrue(BioUnlockCopy.OFF_BODY.contains("if set"))
    }
    // ---- steering: registration price caption when KeyLine is already unlocked ----
    @Test fun register_price_caption_drops_keyline_price_when_unlocked() {
        val unlocked = mutableStateOf(true)
        rule.setContent { KeylineTheme {
            GnRegForm(move = false, picked = null, unlocked = unlocked.value, working = false, error = null, errorCode = null, submitted = false,
                email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("x") }, onShareLog = null)
        } }
        rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("KeyLine unlocked · $4.99/mo JMP")
        rule.onAllNodesWithText("$2.00/mo KeyLine", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.runOnIdle { unlocked.value = false }
        rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("$2.00/mo KeyLine + $4.99/mo JMP")
        assertEquals("$2.00/mo KeyLine + $4.99/mo JMP", REG_PRICE_CAPTION)
    }
}

/** KeyLine 2.2.52: unlocked price caption, second-line price and extra-line code, setup step order, and Step 2 benefits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2252MoreTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun regForm(unlocked: Boolean, extraLine: Boolean) {
        rule.setContent { KeylineTheme {
            GnRegForm(move = false, picked = null, unlocked = unlocked, working = false, error = null, errorCode = null, submitted = false,
                email = "", onEmail = {}, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("x") }, onShareLog = null, extraLine = extraLine)
        } }
    }

    @Test fun register_price_caption_drops_keyline_price_when_unlocked() {
        regForm(unlocked = true, extraLine = false)
        rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("KeyLine unlocked · $4.99/mo JMP")
        rule.onAllNodesWithText("$2.00/mo KeyLine", substring = true, useUnmergedTree = true).assertCountEquals(0)
        assertEquals("$2.00/mo KeyLine + $4.99/mo JMP", REG_PRICE_CAPTION)
    }

    @Test fun register_price_caption_keeps_both_prices_when_not_unlocked() {
        regForm(unlocked = false, extraLine = false)
        rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("$2.00/mo KeyLine + $4.99/mo JMP")
    }

    @Test fun second_line_shows_the_245_extra_line_price_when_an_existing_line_is_present() {
        regForm(unlocked = true, extraLine = true)
        rule.onNodeWithTag("kl-reg-price", useUnmergedTree = true).assertTextEquals("KeyLine unlocked · $2.45/mo extra line on JMP")
        rule.onNodeWithTag("kl-reg-submit").assertTextContains("Get another for $2.45/mo")
        rule.onAllNodesWithText("$4.99/mo", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("$2.00/mo", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    // ---- extra-line code ----
    private val activate = DataForm("form", "Activate JMP", listOf("You've selected +15715125647 as your JMP number."),
        listOf(
            FormField("activation_method", FieldType.LIST_SINGLE, "Activate using", required = true, options = listOf(FormOption("Credit Card", "credit_card"), FormOption("Bitcoin", "bitcoin"), FormOption("Referral Code", "code"))),
            FormField("plan_name", FieldType.LIST_SINGLE, "Currency", required = true, options = listOf(FormOption("USD", "usd"))),
            FormField("code", FieldType.TEXT_SINGLE, "Optional referral code"),
        ))

    @Test fun extra_line_code_replaces_keylines_code_but_never_a_typed_code() {
        val v = mutableMapOf<String, List<String>>("code" to listOf(JmpGuide.OWNER_CODE))
        JmpGuide.applyExtraLineCode(activate, v, "pBRWZXGIQ", removed = false)
        assertEquals(listOf("pBRWZXGIQ"), v["code"])
        val typed = mutableMapOf<String, List<String>>("code" to listOf("MYCODE"))
        JmpGuide.applyExtraLineCode(activate, typed, "pBRWZXGIQ", removed = false)
        assertEquals(listOf("MYCODE"), typed["code"])
        val removed = mutableMapOf<String, List<String>>()
        JmpGuide.applyExtraLineCode(activate, removed, "pBRWZXGIQ", removed = true)
        assertNull(removed["code"])
        val bad = mutableMapOf<String, List<String>>()
        JmpGuide.applyExtraLineCode(activate, bad, "BRWZXGIQ", removed = false)   // not an extra-line code
        assertNull(bad["code"])
        val req = activate.copy(fields = listOf(FormField("code", FieldType.TEXT_SINGLE, "Your referral code", required = true)))
        val r = mutableMapOf<String, List<String>>()
        JmpGuide.applyExtraLineCode(req, r, "pBRWZXGIQ", removed = false)
        assertEquals(listOf("pBRWZXGIQ"), r["code"])
    }

    private val step = CommandStep("jabber:iq:register", "s1", CmdStatus.EXECUTING, activate, emptyList(), setOf(CmdAction.NEXT), CmdAction.NEXT, emptyList())

    private fun signup(load: (suspend () -> String?)?) {
        rule.setContent { KeylineTheme {
            GnJmpSignupScreen(tel = JmpTel("+15715125647", "(571) 512-5647", "Virginia"), ready = true, preparing = false, prepareError = null,
                onRetryPrepare = {}, run = { _, _, _ -> step }, savedPayUrl = "", payOpened = false, onPayUrl = {}, onPayOpened = {},
                onDone = {}, onPickAnother = {}, onBack = {}, previewStep = step, loadExtraLineCode = load)
        } }
    }

    private fun goToCodeQuestion() {
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").assertDoesNotExist()
        if (rule.onAllNodesWithTag("kl-gn-q-plan_name-usd").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag("kl-gn-q-plan_name-usd").performScrollTo().performClick(); rule.waitForIdle()
        }
    }

    @Test fun extra_line_code_is_filled_into_jmps_code_step() {
        signup { "pBRWZXGIQ" }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-gn-extra-line-paid").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-extra-line-none").assertDoesNotExist()
        goToCodeQuestion()
        // 2.2.58: the extra-line code is submitted silently and never shown.
        rule.onNodeWithTag("kl-gn-q-code").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-extra-line-paid").assertExists()
    }

    @Test fun no_extra_line_code_never_falls_back_to_a_new_deposit() {
        signup { null }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-gn-extra-line-none").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-gn-extra-line-none").assertTextEquals(PhoneLinkCopy.EXTRA_LINE_CODE_MISSING)
        rule.onNodeWithTag("kl-gn-jmp-deposit").assertDoesNotExist()
        goToCodeQuestion()
        rule.onNodeWithTag("kl-gn-q-next").assertIsNotEnabled()
        rule.onNodeWithTag("kl-gn-extra-line-retry").assertExists()
    }

    @Test fun first_line_signup_shows_no_extra_line_note() {
        signup(null)
        rule.onNodeWithTag("kl-gn-q-activation_method-credit_card").assertExists()
        rule.onNodeWithTag("kl-gn-extra-line-filled").assertDoesNotExist()
        rule.onNodeWithTag("kl-gn-extra-line-none").assertDoesNotExist()
    }

    // ---- setup order ----
    @Test fun setup_gets_a_number_before_connecting_phone_link_without_numbered_steps() {
        var got = false; var paid = false
        rule.setContent { KeylineTheme { JmpActivateScreen(null, onGetPhoneLink = { paid = true }, onMoveNumber = {}, onBack = {}, onGetNumber = { got = true }) } }
        rule.onNodeWithTag("kl-pl-step1").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-pl-step2").performScrollTo().assertExists()
        fun inStep(step: String, text: String) = rule.onAllNodes(hasAnyAncestor(hasTestTag(step)) and hasText(text), useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithText("Step 1", useUnmergedTree = true).assertCountEquals(0); assertTrue(rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-pl-step1")) and hasText("Get a number"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()); inStep("kl-pl-step1", "$4.99/mo, paid to JMP.")
        rule.onAllNodesWithText("Step 2", useUnmergedTree = true).assertCountEquals(0); inStep("kl-pl-step2", "Connect Phone Link")
        inStep("kl-pl-step2", "Brings the phone number into KeyLine's easy-to-use app. From $2.00/mo.")
        rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-pl-step1")) and hasText("Connect Phone Link"), useUnmergedTree = true).assertCountEquals(0)
        val y1 = rule.onNodeWithTag("kl-pl-step1").fetchSemanticsNode().positionInRoot.y
        val y2 = rule.onNodeWithTag("kl-pl-step2").fetchSemanticsNode().positionInRoot.y
        assertTrue("Get a number is above Connect Phone Link", y1 < y2)
        rule.onNodeWithTag("kl-pl-go-jmp").performScrollTo().performClick()
        assertTrue("Step 1 opens Get a number without paying first", got)
        assertFalse(paid)
    }

    @Test fun step_2_and_upgrade_page_show_the_benefits_including_number_lock() {
        rule.setContent { KeylineTheme { JmpActivateScreen(null, {}, {}, {}) } }
        PhoneLinkCopy.CONNECT_BENEFITS.forEachIndexed { i, b ->
            rule.onNodeWithTag("kl-pl-benefit-$i", useUnmergedTree = true).performScrollTo()
            rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-pl-benefit-$i")) and hasText(b), useUnmergedTree = true).assertCountEquals(1)
        }
        assertTrue(PhoneLinkCopy.CONNECT_BENEFITS.any { it.startsWith("Number Lock") })
        assertEquals(6, PhoneLinkCopy.CONNECT_BENEFITS.size)
        assertTrue(PhoneLinkCopy.CONNECT_BENEFITS.none { it.contains("lifetime") || Regex("\\bown\\b").containsMatchIn(it) })
        assertTrue(PhoneLinkCopy.SETUP_FINE_PRINT.contains("not end-to-end encrypted"))
    }

    @Test fun upgrade_page_shows_the_benefits_including_number_lock() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false) } }
        rule.onNodeWithTag("kl-pl-checkout-benefits").performScrollTo().assertExists()
        PhoneLinkCopy.CONNECT_BENEFITS.forEachIndexed { i, b ->
            rule.onNodeWithTag("kl-pl-benefit-$i", useUnmergedTree = true).performScrollTo()
            rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-pl-benefit-$i")) and hasText(b), useUnmergedTree = true).assertCountEquals(1)
        }
    }
}
