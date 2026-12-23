package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.JmpClient.PasswordChangeResult
import java.nio.file.Files

/**
 * 2.2.40 review: the owner of a line must never be locked out by Stop sharing, whatever order the server's answer, a late apply, an app
 * kill and a second tap arrive in. Fake stream, made-up example.com account.
 */
class Keyline240PasswordOrdersTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"; private val NEW2 = "new-Password-0003"
    private val DAY = 24L * 60 * 60 * 1000

    private class Rig(val stream: FakeJmpStream = FakeJmpStream(), val dir: java.io.File = Files.createTempDirectory("kl240o").toFile(), val wrapper: SoftWrapper = SoftWrapper()) {
        val vault = JmpVault(dir, wrapper)
        @Volatile var now = 1_000_000L
        var client: JmpClient
        init {
            stream.own = "line1@example.com/keyline"
            if (vault.account() == null) vault.saveAccount(JmpAccount("line1@example.com", "old-Password-0001"))
            client = newClient()
        }
        /** A new process: same files, same server, nothing in memory. */
        fun newClient(s: FakeJmpStream = stream) = JmpClient(s, JmpVault(dir, wrapper), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            clock = { now }, sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        fun online(): Rig { client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE); return this }
        /** The stream drops and comes back (a reconnect). */
        fun reconnect() { stream.drop(); client.onNetworkAvailable() }
    }
    private val serverError = { cond: String -> JmpIqException(cond, cond) }

    @Test fun late_apply_after_an_error_reply_the_new_password_still_signs_in() {
        for (cond in listOf("internal-server-error", "resource-constraint", "not-allowed")) {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { throw serverError(cond) }
            val res = runBlocking { r.client.changePassword(NEW, waitMs = 2000) }
            assertTrue("$cond: $res", res == PasswordChangeResult.UNCHANGED || res == PasswordChangeResult.UNSUPPORTED)
            assertNotNull("$cond: the requested password is kept as a fallback, not deleted", r.vault.passwordChange())
            r.stream.acceptPasswords = setOf(NEW)            // the server applies it now, late
            r.reconnect()
            assertEquals("$cond: owner is not locked out", JmpClient.Status.ONLINE, r.client.status.value)
            assertEquals(NEW, r.vault.account()!!.password)
            assertNull(r.vault.passwordChange())
        }
    }

    @Test fun late_apply_after_a_timeout() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw java.util.concurrent.TimeoutException("no answer") }
        assertEquals(PasswordChangeResult.UNCHANGED, runBlocking { r.client.changePassword(NEW, waitMs = 2000) })   // the old one still signs in
        r.stream.acceptPasswords = setOf(NEW)
        r.reconnect()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vault.account()!!.password)
    }

    @Test fun late_apply_after_the_old_password_worked_and_the_app_was_killed() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw java.util.concurrent.TimeoutException("no answer") }
        runBlocking { r.client.changePassword(NEW, waitMs = 2000) }
        r.client.stop()
        // The process dies. A new one starts from the files: the old password works, so nothing is lost and the request is still remembered.
        val c2 = r.newClient(); c2.start(JmpNet()); assertEquals(JmpClient.Status.ONLINE, c2.status.value)
        assertEquals(NEW, r.vault.passwordChange()!!.new)
        assertFalse("settled once the old password worked", r.vault.passwordChange()!!.unsettled)
        r.stream.acceptPasswords = setOf(NEW)
        r.stream.drop(); c2.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, c2.status.value); assertEquals(NEW, JmpVault(r.dir, r.wrapper).account()!!.password)
    }

    @Test fun answer_lost_but_the_server_applied_it_new_wins_and_nothing_is_left_over() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW); throw java.util.concurrent.TimeoutException("no answer") }
        assertEquals(PasswordChangeResult.DONE, runBlocking { r.client.changePassword(NEW, waitMs = 2000) })
        assertEquals(NEW, r.vault.account()!!.password); assertNull(r.vault.passwordChange())
        assertEquals("answer lost: the saved sign-in is refused first, then the new password works", listOf(OLD, OLD, NEW), r.stream.triedPasswords)
    }

    @Test fun after_an_applied_reply_the_new_password_is_tried_first_with_no_refused_sign_in() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }
        assertEquals(PasswordChangeResult.DONE, runBlocking { r.client.changePassword(NEW) })
        assertEquals(listOf(OLD, NEW), r.stream.triedPasswords)   // first sign-in (old) and the one after the change (new): no refused attempt
    }

    @Test fun a_second_stop_sharing_while_one_is_unsettled_sends_nothing_and_never_loses_either_password() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }          // applied, but the phone cannot sign in again right now
        r.stream.failConnects = 1000
        assertEquals(PasswordChangeResult.PENDING, runBlocking { r.client.changePassword(NEW, waitMs = 300) })
        assertTrue(r.vault.passwordChange()!!.unsettled)
        assertEquals("a second tap while one is unsettled only repeats the sign-in", PasswordChangeResult.PENDING, runBlocking { r.client.changePassword(NEW2, waitMs = 300) })
        assertEquals(1, r.stream.passwordIqs.size)
        assertEquals(NEW, r.vault.passwordChange()!!.new)
        r.stream.failConnects = 0; r.client.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vault.account()!!.password)
    }

    @Test fun a_second_stop_sharing_after_a_settled_first_one_keeps_both_requests_as_fallbacks() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw serverError("internal-server-error") }
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }                   // old works: settled, NEW kept quietly
        assertFalse(r.vault.passwordChange()!!.unsettled)
        r.stream.passwordIqHook = { throw java.util.concurrent.TimeoutException("no answer") }
        runBlocking { r.client.changePassword(NEW2, waitMs = 1000) }
        assertEquals(2, r.stream.passwordIqs.size)
        assertEquals(listOf(NEW2, NEW), r.vault.passwordChange()!!.pending)
        // The server applies the FIRST request late, after the second one was refused or lost: the owner still gets in.
        r.stream.acceptPasswords = setOf(NEW)
        r.reconnect()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vault.account()!!.password)
        assertEquals("the later request may still apply, so it stays", listOf(NEW2), r.vault.passwordChange()!!.pending)
        // ... and if it does:
        r.stream.acceptPasswords = setOf(NEW2); r.reconnect()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW2, r.vault.account()!!.password); assertNull(r.vault.passwordChange())
    }

    @Test fun fallbacks_are_dropped_a_day_after_the_request_and_only_after_a_sign_in_worked() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw serverError("internal-server-error") }
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
        r.now += DAY - 1000; r.reconnect()
        assertNotNull("not yet a day", r.vault.passwordChange())
        r.now += 2000; r.reconnect()
        assertNull("a day later and the old one works: dropped", r.vault.passwordChange())
    }

    @Test fun the_change_is_sent_to_the_account_first_then_to_the_server_if_that_is_not_a_service() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        var n = 0
        r.stream.passwordIqHook = { if (n++ == 0) throw serverError("service-unavailable") else r.stream.acceptPasswords = setOf(NEW) }
        assertEquals(PasswordChangeResult.DONE, runBlocking { r.client.changePassword(NEW) })
        assertEquals(listOf("line1@example.com", "example.com"), r.stream.passwordIqs.map { it.first.substringBefore('/') })
    }

    @Test fun a_plain_refusal_is_final_for_this_server_and_keeps_the_owner_online() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { throw serverError("not-allowed") }
        assertEquals(PasswordChangeResult.UNSUPPORTED, runBlocking { r.client.changePassword(NEW) })
        assertEquals(1, r.stream.passwordIqs.size); assertEquals("no reconnect", 1, r.stream.connects)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OLD, r.vault.account()!!.password)
        assertFalse(r.vault.passwordChange()!!.unsettled)
    }

    @Test fun a_typed_password_is_tried_first_and_the_request_stays_a_fallback() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); r.stream.acceptPasswords = setOf("typed-Password-9")
        r.client.signIn(JmpAccount("line1@example.com", "typed-Password-9"))
        assertEquals("typed-Password-9", r.stream.triedPasswords.first())
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals("the unsettled request is kept as a quiet fallback", listOf(NEW), r.vault.passwordChange()!!.pending)
        assertFalse(r.vault.passwordChange()!!.unsettled)
    }

    @Test fun passwords_in_the_saved_change_are_tried_only_after_the_saved_sign_in_is_refused_and_nothing_is_wiped() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); r.stream.acceptPasswords = setOf("somebody-else")
        r.vault.saveTexts(listOf(JmpText("m1", "+15555550199", false, "keep me", 1000L, JmpText.State.RECEIVED)))
        r.client.start(JmpNet())
        assertEquals(JmpClient.Status.BAD_LOGIN, r.client.status.value)
        assertEquals(listOf(OLD, NEW), r.stream.triedPasswords)
        assertEquals(OLD, r.vault.account()!!.password); assertEquals(1, r.vault.texts().size); assertNotNull(r.vault.passwordChange())
    }
}
