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
 * KeyLine 2.2.40 round 3 before/after proof. Uses only calls that exist in 34e54560, so it compiles and runs on both.
 * Fake stream, made-up example.com accounts.
 */
class Keyline240R3ProofTest {
    val OLD = "old-Password-0001"; val NEW = "new-Password-0002"; private val OTHER = "other-Password-0007"; private val WRONG = "wrong-Password-0009"

    inner class Rig {
        val dir = Files.createTempDirectory("kl240r3p").toFile()
        val mv = JmpMultiVault(dir, SoftWrapper())
        val line = mv.addLine(JmpAccount("line1@example.com", "old-Password-0001"), "+15555550142", "Desk")
        val stream = FakeJmpStream().apply { own = "line1@example.com/keyline" }
        var client = newClient()
        fun newClient() = JmpClient(stream, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also { c -> c.externalKeepAlive = true; c.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) } }
        fun restart() { client.stop(); client = newClient(); client.start(JmpNet()) }
        val vaultPw get() = mv.vaultFor(line.id).account()!!.password
        val listPw get() = mv.lines().first { it.id == line.id }.account.password
        fun openCode(pw: String) {
            val invite = JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com", pw, "+15555550142", "Desk")))!!
            mv.addLine(invite.toAccount(), invite.number, invite.label, true)
            client.signIn(invite.toAccount())
        }
        fun stopSharingDone() {
            stream.acceptPasswords = setOf(OLD); client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE)
            stream.passwordIqHook = { stream.acceptPasswords = setOf(NEW) }
            assertEquals(PasswordChangeResult.DONE, runBlocking { client.changePassword(NEW) })
        }
    }

    @Test fun old_code_opened_offline_after_stop_sharing_then_killed_keeps_the_working_password() {
        val r = Rig(); r.stopSharingDone()
        r.stream.failConnects = 1000
        r.openCode(OLD)
        r.restart()
        assertEquals("vault keeps the working password", NEW, r.vaultPw)
        assertEquals("list keeps the working password", NEW, r.listPw)
    }

    @Test fun old_code_opened_after_stop_sharing_and_refused_keeps_the_working_password_in_the_list_too() {
        val r = Rig(); r.stopSharingDone()
        r.openCode(OLD)
        assertEquals(NEW, r.vaultPw)
        assertEquals(NEW, r.listPw)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    @Test fun a_working_code_for_a_saved_line_still_replaces_the_sign_in() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.client.start(JmpNet())
        r.stream.acceptPasswords = setOf(OTHER)
        r.openCode(OTHER)
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals(OTHER, r.vaultPw)
        assertEquals(OTHER, r.listPw)
    }

    @Test fun wrong_typed_password_with_no_stop_sharing_does_not_replace_the_working_one() {
        val r = Rig(); r.stream.acceptPasswords = setOf(OLD); r.client.start(JmpNet())
        r.client.signIn(JmpAccount("line1@example.com", WRONG))
        assertEquals(OLD, r.vaultPw)
        r.restart(); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }

    @Test fun a_code_address_with_a_resource_is_refused() {
        assertNull(JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite("line1@example.com/keyline-1234abcd", "pw", "+15555550142", "Desk"))))
    }
}
