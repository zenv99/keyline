package pc.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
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
import pc.android.phonelinkentry.PhoneLinkEntry
import java.io.File

/** 2.2.39: invite link https://keyline.tech/invite#CODE fills a friend's referral code into phone number sign-up. Prefill only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2239InviteLinkTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dir get() = File(ctx.noBackupFilesDir, "phonelink")
    private val store get() = InviteCodeStore(dir)
    private val friend = "BQ2WXYZA"

    private val tel = JmpTel("+18065550142", "(806) 555-0142", "Amarillo, TX")
    private val C = "<command xmlns='http://jabber.org/protocol/commands' node='NODE' sessionid='s' status='completed'>"
    private fun codeStep(initial: String? = null) = JmpXml.parseCommand(C.replace("NODE", "jabber:iq:register") +
        "<x xmlns='jabber:x:data' type='form'><title>Activate JMP</title><field var='code' type='text-single' label='Optional referral code'>" +
        (if (initial != null) "<value>$initial</value>" else "") + "</field></x></command>").copy(status = CmdStatus.EXECUTING, actions = setOf(CmdAction.NEXT), defaultAction = CmdAction.NEXT)
    private val noop = LinkOpener { }

    private fun signup(run: suspend (CommandStep?, CmdAction?, Map<String, List<String>>) -> CommandStep = { _, _, _ -> error("unused") }) = rule.setContent { KeylineTheme {
        GnJmpSignupScreen(tel, ready = true, preparing = false, prepareError = null, onRetryPrepare = {}, run = run, savedPayUrl = "", payOpened = false,
            onPayUrl = {}, onPayOpened = {}, onDone = {}, onPickAnother = {}, onBack = {}, opener = noop, payOpener = noop, previewStep = codeStep())
    } }
    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun reset() { File(dir, InviteCodeStore.FILE).delete(); PhoneLinkEntry.openRequest.value = false }

    @Test fun valid_links_give_the_code() {
        listOf("https://keyline.tech/invite#$friend", "https://keyline.tech/invite/#$friend", "keyline://invite#$friend", "  https://keyline.tech/invite#$friend ")
            .forEach { assertEquals(it, friend, InviteLink.code(it)); assertTrue(InviteLink.isInviteLink(it)) }
        assertEquals("https://keyline.tech/invite#BQ2WXYZA", InviteLink.link(friend))
    }

    @Test fun bad_codes_wrong_host_or_path_and_long_or_script_input_are_ignored() {
        val bad = listOf(
            "https://keyline.tech/invite", "https://keyline.tech/invite#", "https://keyline.tech/invite#BQ2WXYZ", "https://keyline.tech/invite#BQ2WXYZAB",
            "https://keyline.tech/invite#bq2wxyza", "https://keyline.tech/invite#AQ2WXYZA", "https://keyline.tech/invite#BQ2WXYZ8", "https://keyline.tech/invite#BQ2WXYZ1",
            "https://keyline.tech/invite#BQ2WXYZ%41", "https://keyline.tech/invite?code=$friend#$friend", "https://keyline.tech/invite#$friend&x=1",
            "http://keyline.tech/invite#$friend", "https://keyline.tech.evil.example/invite#$friend", "https://evil.example/invite#$friend",
            "https://www.keyline.tech/invite#$friend", "https://unlock.keyline.tech/invite#$friend", "https://keyline.tech/invite/x#$friend",
            "https://keyline.tech/invitex#$friend", "https://keyline.tech/c#$friend", "keyline://invitex#$friend", "keyline://c#$friend",
            "https://keyline.tech/invite#<script>alert(1)</script>", "javascript:alert(1)//keyline.tech/invite#$friend",
            "https://keyline.tech/invite#" + "B" + "A".repeat(5000), "https://keyline.tech/invite#" + "B" + "A".repeat(56),
        )
        bad.forEach { assertNull(it.take(80), InviteLink.code(it)) }
        // Not an invite link at all: existing links keep their own handling.
        listOf("https://keyline.tech/c#i/s5/abc", "keyline://c#i/s5/abc", "https://unlock.keyline.tech/open#c=abc", "keyline://unlock#c=abc",
            "keyline://connect", "https://keyline.tech/g/abc", "https://keyline.tech/invitex#$friend").forEach { assertFalse(it, InviteLink.isInviteLink(it)) }
        // Damaged invite links are still claimed, so they are never treated as chat links.
        assertTrue(InviteLink.isInviteLink("https://keyline.tech/invite#<script>alert(1)</script>"))
    }

    @Test fun a_valid_link_saves_the_code_and_asks_for_sign_up_without_a_number() {
        reset()
        assertTrue(PhoneLinkEntry.handleLink("https://keyline.tech/invite#$friend", ctx))
        if (!PhoneLinkEntry.AVAILABLE) { assertNull("Phone Link off: ignored", store.code()); assertFalse(PhoneLinkEntry.openRequest.value); return }
        assertEquals(friend, store.code())
        assertTrue(PhoneLinkEntry.openRequest.value)
    }

    @Test fun app_scheme_link_from_the_open_button_works_and_a_bad_link_changes_nothing() {
        reset()
        assertTrue(PhoneLinkEntry.handleLink("keyline://invite#$friend", ctx))
        if (PhoneLinkEntry.AVAILABLE) assertEquals(friend, store.code()) else assertNull("Phone Link off: ignored", store.code())
        reset()
        assertTrue(PhoneLinkEntry.handleLink("https://keyline.tech/invite#<script>", ctx))
        assertNull(store.code()); assertFalse(PhoneLinkEntry.openRequest.value)
        assertFalse("contact links are not claimed here", PhoneLinkEntry.handleLink("https://keyline.tech/c#i/s5/abc", ctx))
        assertFalse(PhoneLinkEntry.handleLink("keyline://c#i/s5/abc", ctx))
    }

    @Test fun a_restart_keeps_the_code_and_remove_keeps_it_removed() {
        reset(); store.save(friend)
        assertEquals("new store object = after restart", friend, InviteCodeStore(dir).code())
        store.markRemoved()
        assertNull(InviteCodeStore(dir).code())
        store.save("BRWZXGIZ")
        assertEquals("a new link brings a code again", "BRWZXGIZ", InviteCodeStore(dir).code())
        reset()
    }

    @Test fun sign_up_shows_the_friends_code_without_the_owner_note_and_sends_nothing_by_itself() {
        reset(); store.save(friend)
        var sent = 0
        signup(run = { _, _, _ -> sent++; error("must not be sent") })
        rule.onNodeWithTag("kl-gn-q-code").assert(hasText(friend, substring = true))
        rule.onNodeWithTag("kl-gn-q-code").assert(!hasText(JmpGuide.OWNER_CODE, substring = true))
        assertFalse("no owner-credit note for a friend's code", shown("kl-gn-q-code-note"))
        rule.onNodeWithTag("kl-gn-q-code-remove").assertExists()
        rule.waitForIdle(); assertEquals(0, sent)
        pic("signup-friend-code")
        reset()
    }

    @Test fun without_a_link_the_owner_code_is_unchanged() {
        reset()
        signup()
        rule.onNodeWithTag("kl-gn-q-code").assert(hasText(JmpGuide.OWNER_CODE, substring = true))
        rule.onNodeWithTag("kl-gn-q-code-note").assertExists()
    }

    @Test fun remove_on_the_sign_up_screen_clears_the_friends_code_for_good() {
        reset(); store.save(friend)
        signup()
        rule.onNodeWithTag("kl-gn-q-code-remove").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-gn-q-code").assert(!hasText(friend, substring = true))
        rule.onNodeWithTag("kl-gn-q-code").assert(!hasText(JmpGuide.OWNER_CODE, substring = true))
        assertNull(InviteCodeStore(dir).code())
        reset()
    }

    @Test fun a_phone_with_a_number_is_left_alone() {
        // Source check: Robolectric has no AndroidKeyStore, so saved lines can't be created here.
        val f = listOf(File("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt"),
            File("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt")).first { it.isFile }.readText()
        val h = f.substring(f.indexOf("InviteLink.isInviteLink(raw)"), f.indexOf("JmpSharedLine.isShareLineLink(raw)"))
        assertTrue(h.contains("!hasNumberOrUnknown(ctx)"))
        val g = f.substring(f.indexOf("private fun hasNumberOrUnknown"), f.indexOf("private fun hasNumberOrUnknown") + 700)
        assertTrue(g.contains("JmpRuntime.anyPhoneNumber("))
        assertTrue("unreadable saved lines count as having a number", g.contains("noBackupFilesDir, \"jmp\").listFiles()?.isNotEmpty() ?: false }.getOrDefault(true)"))
        val o = f.substring(f.indexOf("val inviteReq by inviteOpen"), f.indexOf("val inviteReq by inviteOpen") + 500)
        assertTrue(o.contains("!runCatching { JmpRuntime.anyPhoneNumber(ctx) }.getOrDefault(true)) screen = 10"))
        listOf("unlock(", "store.", "selectLine", "removeLine", "signup.run").forEach { assertFalse(it, h.contains(it)) }
    }

    @Test fun invite_text_is_exact_and_keeps_the_code_written_out() {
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
    }

    @Test fun the_pages_open_button_intent_link_opens_keyline_with_the_code() {
        val link = "intent://invite#" + friend + "#Intent;scheme=keyline;package=tech.keyline.app;end"
        val i = android.content.Intent.parseUri(link, android.content.Intent.URI_INTENT_SCHEME)
        assertEquals("keyline://invite#$friend", i.dataString)
        assertEquals("tech.keyline.app", i.getPackage())
        assertEquals(android.content.Intent.ACTION_VIEW, i.action)
        assertEquals(friend, InviteLink.code(i.dataString!!))
        assertTrue(InviteLink.isInviteLink(i.dataString!!))
    }

    @Test fun the_manifest_sends_all_three_invite_forms_to_main_activity() {
        val m = listOf(File("../src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml"),
            File("src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml")).first { it.isFile }.readText()
        val start = m.indexOf("android:name=\".MainActivity\"")
        val end = m.indexOf("</activity>", start)
        val main = m.substring(start, end)
        assertTrue(main.contains("android:scheme=\"keyline\" android:host=\"invite\""))
        assertTrue(main.contains("android:path=\"/invite\""))
        assertTrue(main.contains("android:path=\"/invite/\""))
        assertFalse("no path without the leading slash", Regex("android:path=\"invite/?\"").containsMatchIn(m))
        // Every invite filter is a plain VIEW/BROWSABLE filter, never autoVerify.
        Regex("<intent-filter[^>]*>(?:(?!</intent-filter>).)*</intent-filter>", RegexOption.DOT_MATCHES_ALL).findAll(main)
            .map { it.value }.filter { it.contains("invite") }.forEach { f ->
                assertFalse(f, f.contains("autoVerify"))
                assertTrue(f, f.contains("android.intent.action.VIEW") && f.contains("android.intent.category.BROWSABLE"))
            }
    }

    @Test fun cold_start_and_already_open_both_pass_the_activity_to_link_handling() {
        val m = listOf(File("../src/simplex-chat/apps/multiplatform/android/src/main/java/chat/simplex/app/MainActivity.kt"),
            File("src/simplex-chat/apps/multiplatform/android/src/main/java/chat/simplex/app/MainActivity.kt")).first { it.isFile }.readText()
        val create = m.substring(m.indexOf("override fun onCreate("), m.indexOf("override fun onNewIntent("))
        val newIntent = m.substring(m.indexOf("override fun onNewIntent("), m.indexOf("override fun onNewIntent(") + 300)
        assertTrue("cold start", create.contains("processIntent(intent, this)"))
        assertTrue("already open", newIntent.contains("processIntent(intent, this)"))
        assertFalse(m.contains("processIntent(intent)"))
        assertTrue(m.contains("PhoneLinkEntry.handleLink(raw, ctx)"))
    }

    @Test fun phone_link_off_builds_ignore_invite_links() {
        val root = if (File("src/phonelink").isDirectory) File("src/phonelink") else File("pc-android/src/phonelink")
        listOf("entry-off", "entry-demo").forEach { d ->
            val s = File(root, "$d/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt").readText()
            assertTrue(d, s.contains("keyline://invite")); assertTrue(d, s.contains("https://keyline.tech/invite"))
        }
        val m = listOf(File("../src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml"),
            File("src/simplex-chat/apps/multiplatform/android/src/main/AndroidManifest.xml")).first { it.isFile }.readText()
        assertTrue(m.contains("android:scheme=\"keyline\" android:host=\"invite\""))
        assertTrue(m.contains("android:path=\"/invite\""))
        assertFalse("invite is not a verified link", Regex("""autoVerify="true">(?:(?!</intent-filter>).)*/invite""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(m))
    }

    private fun pic(name: String) {
        val out = System.getenv("KL2239_PIC_DIR") ?: return
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b)); File(out).mkdirs()
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
