package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.nio.file.Files

/** Regression tests from HOSS 2.2.40 review (repro tests): Stop sharing left unfinished, then the user signs in by hand / a server applies the change late. Fakes only. Assertions state the DESIRED behaviour. */
class Keyline240PendingSignInTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"; private val RIGHT = "right-Password-0003"
    private fun rig(): Triple<FakeJmpStream, JmpVault, JmpClient> {
        val s = FakeJmpStream(); s.own = "line1@example.com/keyline"
        val v = JmpVault(Files.createTempDirectory("hoss240p").toFile(), SoftWrapper()); v.saveAccount(JmpAccount("line1@example.com", OLD))
        val c = JmpClient(s, v, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true }, sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        return Triple(s, v, c)
    }
    @Test fun control_manual_sign_in_works_when_no_change_is_pending() {
        val (s, _, c) = rig(); s.acceptPasswords = setOf(RIGHT)
        c.start(JmpNet()); assertEquals(JmpClient.Status.BAD_LOGIN, c.status.value)
        c.signIn(JmpAccount("line1@example.com", RIGHT)); assertEquals(JmpClient.Status.ONLINE, c.status.value)
    }
    @Test fun manual_sign_in_with_the_correct_password_works_while_a_change_is_pending() {
        val (s, v, c) = rig(); v.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); s.acceptPasswords = setOf(RIGHT)
        c.start(JmpNet()); assertEquals(JmpClient.Status.BAD_LOGIN, c.status.value)
        c.signIn(JmpAccount("line1@example.com", RIGHT))
        assertTrue("the typed password must be tried; tried=" + s.triedPasswords, RIGHT in s.triedPasswords)
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
    }
    @Test fun server_applies_the_change_late_after_the_old_password_worked_once() {
        val (s, v, c) = rig(); v.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); s.acceptPasswords = setOf(OLD)
        c.start(JmpNet()); assertEquals(JmpClient.Status.ONLINE, c.status.value)
        s.acceptPasswords = setOf(NEW); s.connected = false; c.onNetworkAvailable()
        assertEquals("the new password is still known to the phone; tried=" + s.triedPasswords, JmpClient.Status.ONLINE, c.status.value)
    }
}
