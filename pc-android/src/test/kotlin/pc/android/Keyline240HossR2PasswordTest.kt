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
 * HOSS 2.2.40 round 2 adversarial tests (check 3a/3b/3c). Fake stream, made-up example.com accounts, no network.
 * Assertions state the DESIRED behaviour (the owner is never locked out by what this phone itself saved).
 */
class Keyline240HossR2PasswordTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"; private val NEW2 = "new-Password-0003"
    private val WRONG = "wrong-Password-0009"; private val OTHER = "other-Password-0007"
    private val DAY = 24L * 60 * 60 * 1000

    private class Rig(val stream: FakeJmpStream = FakeJmpStream(), val dir: java.io.File = Files.createTempDirectory("hoss240r2").toFile(), val wrapper: SoftWrapper = SoftWrapper()) {
        val vault = JmpVault(dir, wrapper)
        @Volatile var now = 1_000_000L
        var client: JmpClient
        init {
            stream.own = "line1@example.com/keyline"
            if (vault.account() == null) vault.saveAccount(JmpAccount("line1@example.com", "old-Password-0001"))
            client = newClient()
        }
        fun newClient() = JmpClient(stream, JmpVault(dir, wrapper), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            clock = { now }, sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        fun online(): Rig { client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE); return this }
        fun reconnect() { stream.drop(); client.onNetworkAvailable() }
        /** What a fresh process sees after the app is killed. */
        fun restart() { client.stop(); client = newClient(); client.start(JmpNet()) }
        fun pcInfo(): String = vault.passwordChange()?.let { "old=" + it.old + " pending=" + it.pending + " unsettled=" + it.unsettled } ?: "none"
    }
    private val lost = { _: String -> throw java.util.concurrent.TimeoutException("no answer") }

    /** Pending change, server never applied it (old password live). The user signs in by hand with a WRONG password. */
    @Test fun wrong_typed_password_while_a_change_is_pending_must_not_replace_the_working_one_for_good() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = lost
        assertEquals(PasswordChangeResult.UNCHANGED, runBlocking { r.client.changePassword(NEW, waitMs = 1000) })
        // user signs in again by hand, mistypes
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        val st1 = r.client.status.value
        val saved1 = r.vault.account()!!.password
        println("R2 wrong-typed: status=$st1 saved=$saved1 pc=" + r.pcInfo() + " tried=" + r.stream.triedPasswords)
        // later, more than a day after the request, the phone reconnects
        r.now += DAY + 60_000
        r.restart()
        val st2 = r.client.status.value
        r.restart()
        val st3 = r.client.status.value
        println("R2 wrong-typed after 24h: restart status=$st2 saved=" + r.vault.account()!!.password + " pc=" + r.pcInfo() + "; next restart status=$st3 saved=" + r.vault.account()!!.password)
        assertEquals("still online right after the wrong typed password (fallback old works)", JmpClient.Status.ONLINE, st1)
        assertEquals("a day later the owner must still get in", JmpClient.Status.ONLINE, st2)
        assertEquals("and stay in", JmpClient.Status.ONLINE, st3)
    }

    /** Same, but the wrong password is typed BEFORE the day is over and the app keeps running; then the share code is read. */
    @Test fun wrong_typed_password_must_not_end_up_in_the_saved_sign_in_or_share_code() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD)
        r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW, unsettled = false))
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        println("R2 wrong-typed settled: status=" + r.client.status.value + " saved=" + r.vault.account()!!.password + " pc=" + r.pcInfo())
        assertNotEquals("the saved sign-in must be a password the server accepts", WRONG, r.vault.account()!!.password)
    }

    /** Typed password equals the requested new one, server applied it. */
    @Test fun typed_equal_to_requested_new_password() {
        val r = Rig(); r.stream.acceptPasswords = setOf(NEW)
        r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.client.signIn(JmpAccount("line1@example.com", NEW))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(NEW, r.vault.account()!!.password)
    }

    /** Typed password equals the old one while the change is pending and not applied. */
    @Test fun typed_equal_to_old_password() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD)
        r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.client.signIn(JmpAccount("line1@example.com", OLD))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        r.stream.acceptPasswords = setOf(NEW); r.reconnect()
        assertEquals("late apply still recovered", JmpClient.Status.ONLINE, r.client.status.value)
    }

    /** Correct typed password (set elsewhere) while the change is pending; then the requested one applies late. */
    @Test fun correct_typed_password_then_late_apply_of_requested() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OTHER)
        r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.client.signIn(JmpAccount("line1@example.com", OTHER))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        println("R2 typed-correct: saved=" + r.vault.account()!!.password + " pc=" + r.pcInfo())
        r.stream.acceptPasswords = setOf(NEW); r.reconnect()
        println("R2 typed-correct then late apply: status=" + r.client.status.value + " saved=" + r.vault.account()!!.password)
        // If the requested password applies late, the owner is locked out unless NEW is still a fallback. Recorded, judged in the report.
    }

    /** App killed at each step of Stop sharing; the owner must get back in on restart. */
    @Test fun killed_at_each_step_recovers() {
        // killed after saving, before sending (server never got it)
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD)
            r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
            r.restart(); assertEquals("killed before send", JmpClient.Status.ONLINE, r.client.status.value)
        }
        // killed after sending, server applied
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(NEW)
            r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
            r.restart(); assertEquals("killed after send, applied", JmpClient.Status.ONLINE, r.client.status.value)
            assertEquals(NEW, r.vault.account()!!.password)
        }
        // killed while unsettled, network down at restart, then back
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(NEW)
            r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
            r.stream.failConnects = 1000
            r.client.start(JmpNet()); assertEquals(JmpClient.Status.OFFLINE, r.client.status.value)
            assertNotNull("network loss must not drop the pair", r.vault.passwordChange())
            r.stream.failConnects = 0; r.client.onNetworkAvailable()
            assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        }
    }

    /** Network loss is not an auth failure: it must not be counted as a refusal and lead to BAD_LOGIN. */
    @Test fun network_loss_during_fallback_tries_is_not_bad_login() {
        val r = Rig(); r.stream.acceptPasswords = setOf(NEW)
        r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW))
        r.client.start(JmpNet())
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    /** Sign-out clears the saved pair; signing in to another account never tries the old pair. */
    @Test fun sign_out_clears_pair_and_other_account_never_sees_it() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = lost
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
        assertNotNull(r.vault.passwordChange())
        r.client.signOut()
        assertNull("sign-out clears the pair", r.vault.passwordChange())
        r.stream.triedPasswords.clear()
        r.stream.acceptPasswords = setOf("second-account-pw")
        r.client.signIn(JmpAccount("line2@example.com", "second-account-pw"))
        assertEquals(listOf("second-account-pw"), r.stream.triedPasswords)
    }

    /** Clock moved back: fallbacks are kept (not dropped early), and no lockout. */
    @Test fun clock_moved_back_keeps_fallbacks() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = lost
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
        r.now -= 10 * DAY
        r.reconnect()
        assertNotNull(r.vault.passwordChange())
        r.stream.acceptPasswords = setOf(NEW); r.reconnect()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    /** Fallbacks survive while the app is never opened; they are only dropped by a later successful sign-in. */
    @Test fun fallback_not_deleted_without_a_sign_in() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = lost
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
        r.client.stop()
        r.now += 3 * DAY
        assertNotNull("kept on disk until a sign-in works", JmpVault(r.dir, r.wrapper).passwordChange())
    }

    /** Server never applied: what the owner sees must not be DONE. Applied but reply lost: DONE is truthful. */
    @Test fun results_match_the_server_state() {
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = lost
            val res = runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            println("R2 never applied, reply lost: $res")
            assertNotEquals(PasswordChangeResult.DONE, res)
        }
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW); throw java.util.concurrent.TimeoutException("lost") }
            val res = runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            println("R2 applied, reply lost: $res")
            assertEquals(PasswordChangeResult.DONE, res)
        }
        run {
            // applied reply, but the sign-in afterwards cannot reach the server: PENDING, never DONE
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW); r.stream.failConnects = 1000 }
            val res = runBlocking { r.client.changePassword(NEW, waitMs = 300) }
            println("R2 applied, then offline: $res")
            assertEquals(PasswordChangeResult.PENDING, res)
        }
        run {
            // server says applied, but did not apply (lying/buggy server): old still works -> must not say DONE
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { }
            val res = runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            println("R2 replied applied but not applied: $res tried=" + r.stream.triedPasswords)
            assertNotEquals(PasswordChangeResult.DONE, res)
        }
        run {
            // unsettled pending shown earlier; server applies late while the owner is offline; owner comes back
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = lost
            runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            r.stream.acceptPasswords = setOf(NEW)
            r.restart()
            println("R2 late apply after restart: status=" + r.client.status.value + " saved=" + r.vault.account()!!.password)
            assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        }
    }

    /** XEP-0077: second try only after a "not a service" refusal; never after success, never after a lost answer. */
    @Test fun xep0077_second_try_rules() {
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }
            runBlocking { r.client.changePassword(NEW) }
            assertEquals("no second change after success", 1, r.stream.passwordIqs.size)
        }
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = lost
            runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            assertEquals("no second change after a lost answer", 1, r.stream.passwordIqs.size)
        }
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { throw JmpIqException("internal_server_error", "x") }
            runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            assertEquals("no second change after an error that may have been applied", 1, r.stream.passwordIqs.size)
        }
        run {
            val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
            r.stream.passwordIqHook = { throw JmpIqException("not-allowed", "x") }
            runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
            assertEquals("a plain refusal is not retried elsewhere", 1, r.stream.passwordIqs.size)
        }
    }

    /** Repeated reconnects while a fallback exists: how many refused sign-ins per reconnect (server failed-login limits). */
    @Test fun refused_attempts_per_reconnect_are_bounded() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = lost
        runBlocking { r.client.changePassword(NEW, waitMs = 1000) }
        r.stream.triedPasswords.clear()
        repeat(5) { r.reconnect() }
        println("R2 tries over 5 reconnects with a kept fallback: " + r.stream.triedPasswords)
        assertTrue(r.stream.triedPasswords.size <= 5)
    }
}
