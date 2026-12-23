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
 * HOSS 2.2.40 round 2: the owner stops sharing (it works), then opens their own OLD share code and confirms "Replace saved sign-in".
 * Same storage calls as JmpRuntime.addLine (list, then the line's client). Fake stream, made-up example.com account.
 */
class Keyline240HossR2OldCodeTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"
    @Test fun owner_opening_the_old_code_after_stop_sharing_must_not_lose_the_only_working_password() {
        val dir = Files.createTempDirectory("hoss240old").toFile(); val w = SoftWrapper()
        val mv = JmpMultiVault(dir, w)
        val line = mv.addLine(JmpAccount("line1@example.com", OLD), "+15555550142", "Desk")
        val oldCode = JmpSharedLine.encode(line)
        val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; acceptPasswords = setOf(OLD) }
        fun client() = JmpClient(s, mv.vaultFor(line.id), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true; it.onPasswordCommit = { a -> mv.setPassword(line.id, a.password) } }
        val c = client(); c.start(JmpNet()); assertEquals(JmpClient.Status.ONLINE, c.status.value)
        s.passwordIqHook = { s.acceptPasswords = setOf(NEW) }
        assertEquals(PasswordChangeResult.DONE, runBlocking { c.changePassword(NEW) })
        assertEquals(NEW, mv.vaultFor(line.id).account()!!.password)
        // the old code passes the code check and is confirmed as a replacement
        val invite = JmpSharedLine.decode(oldCode)!!
        mv.addLine(invite.toAccount(), invite.number, invite.label, true)
        c.signIn(invite.toAccount())
        println("R2OLD status=" + c.status.value + " vault=" + mv.vaultFor(line.id).account()!!.password + " list=" + mv.lines().first().account.password +
            " fallback=" + mv.vaultFor(line.id).passwordChange())
        c.stop(); val c2 = client(); c2.start(JmpNet())
        println("R2OLD restart status=" + c2.status.value)
        assertEquals("the owner must still get in", JmpClient.Status.ONLINE, c2.status.value)
    }
}
