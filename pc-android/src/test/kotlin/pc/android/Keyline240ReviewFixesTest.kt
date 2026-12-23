package pc.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.phonelink.PhoneLinkCopy
import pc.android.phonelink.ShareClipboard
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * 2.2.40 review fixes that need the new helpers: share code from the line's vault, list repair and retried list save, hidden characters
 * on join, the clipboard clearing, the share warning, the XEP-0077 error helpers. Made-up example.com data.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline240ReviewFixesTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"

    // ---- 4. the list copy of the password and the share code
    private fun lineRig(): Triple<JmpMultiVault, JmpLine, FakeJmpStream> {
        val mv = JmpMultiVault(Files.createTempDirectory("kl240r").toFile(), SoftWrapper())
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Front desk")
        val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; acceptPasswords = setOf(OLD) }
        return Triple(mv, line, s)
    }
    private fun clientFor(mv: JmpMultiVault, line: JmpLine, s: FakeJmpStream) =
        JmpClient(s, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, sleep = { _ -> kotlinx.coroutines.CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }

    @Test fun a_failed_list_save_is_retried_and_a_one_off_failure_changes_nothing() {
        val (mv, line, s) = lineRig(); val c = clientFor(mv, line, s); c.start(JmpNet())
        var calls = 0
        c.onPasswordCommit = { acc -> if (++calls < 3) throw IllegalStateException("disk"); mv.setPassword(line.id, acc.password) }
        s.passwordIqHook = { s.acceptPasswords = setOf(NEW) }
        assertEquals(JmpClient.PasswordChangeResult.DONE, runBlocking { c.changePassword(NEW) })
        assertEquals(3, calls)
        assertEquals(NEW, mv.lines().single().account.password); assertEquals(NEW, mv.vaultFor(line.id).account()!!.password)
    }

    @Test fun when_the_list_cannot_be_saved_the_share_code_still_carries_the_password_that_signs_in_and_the_list_is_repaired() {
        val (mv, line, s) = lineRig(); val c = clientFor(mv, line, s); c.start(JmpNet())
        c.onPasswordCommit = { _ -> throw IllegalStateException("disk") }   // every try fails
        s.passwordIqHook = { s.acceptPasswords = setOf(NEW) }
        assertEquals(JmpClient.PasswordChangeResult.DONE, runBlocking { c.changePassword(NEW) })
        assertEquals("the list copy is behind", OLD, mv.lines().single().account.password)
        val code = JmpSharedLine.decode(JmpSharedLine.encode(mv.shareInvite(line.id)!!))!!
        assertEquals("the code reads the vault, never the stale list", NEW, code.password)
        assertEquals("Front desk", code.label); assertEquals("+15555550142", code.number)
        assertTrue("the list is repaired from the vault", mv.syncListPassword(line.id))
        assertEquals(NEW, mv.lines().single().account.password)
        assertFalse("nothing left to repair", mv.syncListPassword(line.id))
    }

    @Test fun the_vault_is_saved_before_the_list() {
        val (mv, line, _) = lineRig()
        mv.setPassword(line.id, NEW)
        assertEquals(NEW, mv.vaultFor(line.id).account()!!.password); assertEquals(NEW, mv.lines().single().account.password)
        assertEquals(NEW, mv.currentAccount(line.id)!!.password)
    }

    // ---- 6. clipboard
    private fun code(jid: String, pw: String, num: String, label: String) = JmpSharedLine.encode(SharedLineInvite(jid, pw, num, label))
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val cm get() = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun copy(text: String, label: String = ShareClipboard.LABEL) = cm.setPrimaryClip(ClipData.newPlainText(label, text))
    private fun text() = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    @Test fun the_clipboard_is_cleared_after_the_time_if_it_still_holds_the_share_code() {
        val code = code("line1@example.com", "pw-1", "+15555550142", "x")
        copy(code); ShareClipboard.scheduleClear(ctx, code, 60_000L, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idleFor(59, TimeUnit.SECONDS); assertEquals("still there before the time", code, text())
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS); assertNull("cleared after the time", text())
    }
    @Test fun something_else_the_user_copied_in_the_meantime_is_left_alone() {
        val code = code("line1@example.com", "pw-1", "+15555550142", "x")
        copy(code); ShareClipboard.scheduleClear(ctx, code, 60_000L, Handler(Looper.getMainLooper()))
        copy("my shopping list", label = "text")
        shadowOf(Looper.getMainLooper()).idleFor(61, TimeUnit.SECONDS)
        assertEquals("my shopping list", text())
    }
    @Test fun the_same_label_with_other_text_is_left_alone_too() {
        val code = code("line1@example.com", "pw-1", "+15555550142", "x")
        copy(code); ShareClipboard.scheduleClear(ctx, code, 60_000L, Handler(Looper.getMainLooper()))
        copy("another code")
        shadowOf(Looper.getMainLooper()).idleFor(61, TimeUnit.SECONDS)
        assertEquals("another code", text())
    }

    // ---- 7. XEP-0077 helpers
    @Test fun only_plain_refusals_count_as_not_done() {
        for (c in listOf("not-allowed", "forbidden", "bad-request", "service-unavailable", "feature-not-implemented", "policy-violation")) assertTrue(c, JmpIbr.refusedForSure(c))
        for (c in listOf("internal-server-error", "resource-constraint", "undefined-condition", "remote-server-timeout", "recipient-unavailable", "error", "")) assertFalse(c, JmpIbr.refusedForSure(c))
        assertTrue(JmpIbr.tryServerAddress("service-unavailable")); assertFalse(JmpIbr.tryServerAddress("not-allowed"))
    }
}
