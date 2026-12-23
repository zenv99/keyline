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
 * KeyLine 2.2.40 round 3: a sign-in that is not proven to work never destroys the last one that did.
 * Fake stream, made-up example.com accounts, no network.
 */
class Keyline240R3ReplaceAndCandidateTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"; private val DEAD = "dead-Password-0008"; private val WRONG = "wrong-Password-0009"
    private val DAY = 24L * 60 * 60 * 1000

    private class Rig(val stream: FakeJmpStream = FakeJmpStream(), val dir: java.io.File = Files.createTempDirectory("kl240r3").toFile(), val wrapper: SoftWrapper = SoftWrapper()) {
        val mv = JmpMultiVault(dir, wrapper)
        val line = mv.addLine(JmpAccount("line1@example.com", "old-Password-0001"), "+15555550142", "Desk")
        @Volatile var now = 1_000_000L
        var client: JmpClient
        val commits = mutableListOf<String>()
        init {
            stream.own = "line1@example.com/keyline"
            client = newClient()
        }
        fun newClient() = JmpClient(stream, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            clock = { now }, sleep = { _ -> CompletableDeferred<Unit>().await() }).also { c -> c.externalKeepAlive = true; c.onPasswordCommit = { a -> commits += a.password; mv.setPassword(line.id, a.password) } }
        fun online(): Rig { client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE); return this }
        fun restart() { client.stop(); client = newClient(); client.start(JmpNet()) }
        val vaultPw get() = mv.vaultFor(line.id).account()!!.password
        val listPw get() = mv.lines().first { it.id == line.id }.account.password
        /** The same storage calls as JmpRuntime.addLine + replace, for a code holding [pw]. */
        fun openCode(pw: String) {
            val code = JmpSharedLine.encode(SharedLineInvite("line1@example.com", pw, "+15555550142", "Desk"))
            val invite = JmpSharedLine.decode(code)!!
            mv.addLine(invite.toAccount(), invite.number, invite.label, true)
            client.signIn(invite.toAccount())
        }
    }

    private fun stoppedSharing(r: Rig) {
        r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }
        assertEquals(PasswordChangeResult.DONE, runBlocking { r.client.changePassword(NEW) })
        assertEquals(NEW, r.vaultPw)
    }

    @Test fun old_code_replace_offline_keeps_the_working_password_and_a_later_check_drops_the_dead_one() {
        val r = Rig(); stoppedSharing(r)
        r.stream.failConnects = 1000
        r.openCode(OLD)
        assertEquals(JmpClient.Status.OFFLINE, r.client.status.value)
        assertEquals(NEW, r.vaultPw); assertEquals(NEW, r.listPw)
        r.restart()   // killed while the check could not run: still the working one
        assertEquals(NEW, r.vaultPw)
        r.stream.failConnects = 0
        r.client.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(NEW, r.vaultPw); assertEquals(NEW, r.listPw)
        assertNull("the dead candidate is dropped once refused", r.mv.vaultFor(r.line.id).candidate())
    }

    @Test fun old_code_replace_refused_keeps_the_working_password_in_vault_and_list() {
        val r = Rig(); stoppedSharing(r)
        r.openCode(OLD)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(NEW, r.vaultPw); assertEquals(NEW, r.listPw)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vaultPw)
    }

    @Test fun legitimate_replace_with_a_working_code_still_replaces_and_the_share_code_follows() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        val OTHER = "other-Password-0007"
        r.stream.acceptPasswords = setOf(OTHER)   // the password was changed on the other phone, and its new code is opened here
        r.openCode(OTHER)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OTHER, r.vaultPw); assertEquals(OTHER, r.listPw)
        assertEquals(OTHER, r.mv.currentAccount(r.line.id)!!.password)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(OTHER, r.vaultPw)
    }

    @Test fun legitimate_replace_killed_before_the_check_finishes_later_takes_the_working_new_password() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        val OTHER = "other-Password-0007"
        r.stream.acceptPasswords = setOf(OTHER)
        r.stream.failConnects = 1000
        r.openCode(OTHER)
        assertEquals("nothing proven yet: the saved one stays", OLD, r.vaultPw)
        r.restart()
        assertEquals(OLD, r.vaultPw)
        r.stream.failConnects = 0
        r.client.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OTHER, r.vaultPw); assertEquals(OTHER, r.listPw)
    }

    @Test fun first_time_join_of_a_new_line_saves_it_at_once() {
        val dir = Files.createTempDirectory("kl240r3j").toFile()
        val mv = JmpMultiVault(dir, SoftWrapper())
        val l = mv.addLine(JmpAccount("team@example.com", "team-pw"), "+15555550100", "Team", replaceExisting = false)
        assertEquals("team-pw", mv.vaultFor(l.id).account()!!.password)
        assertNull(mv.vaultFor(l.id).candidate())
        val s = FakeJmpStream().apply { acceptPasswords = setOf("team-pw") }
        val c = JmpClient(s, mv.vaultFor(l.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        c.signIn(JmpAccount("team@example.com", "team-pw"))
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
    }

    @Test fun wrong_typed_password_with_no_stop_sharing_at_all_never_replaces_the_working_one() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OLD, r.vaultPw); assertEquals(OLD, r.listPw)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(OLD, r.vaultPw)
    }

    @Test fun wrong_typed_password_when_every_password_is_refused_ends_bad_login_and_keeps_the_saved_one() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.online()
        r.stream.acceptPasswords = setOf("changed-elsewhere")
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        assertEquals(JmpClient.Status.BAD_LOGIN, r.client.status.value)
        assertEquals(OLD, r.vaultPw)
        assertNull(r.mv.vaultFor(r.line.id).candidate())
    }

    @Test fun a_fallback_that_worked_is_saved_back_and_survives_the_24h_prune_and_restarts() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD)
        r.mv.vaultFor(r.line.id).savePasswordChange(JmpVault.PasswordChange(OLD, NEW, unsettled = false, atMs = r.now))
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals("the fallback that worked is saved back", OLD, r.vaultPw); assertEquals(OLD, r.listPw)
        r.now += DAY + 60_000
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OLD, r.vaultPw); assertEquals(OLD, r.listPw)
    }

    @Test fun an_unchecked_candidate_is_never_in_the_share_code() {
        val r = Rig(); stoppedSharing(r)
        r.stream.failConnects = 1000
        r.openCode(DEAD)
        val share = r.mv.shareInvite(r.line.id)!!
        assertEquals(NEW, share.password)
    }
}
