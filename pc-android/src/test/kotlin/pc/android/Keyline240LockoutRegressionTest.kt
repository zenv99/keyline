package pc.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.nio.file.Files

/**
 * 2.2.40 review: whatever the server does with a Stop sharing request, the owner keeps getting in. Written against the API that 2.2.40
 * started from, so the same file runs on the code before the fixes (where the late-apply cases lock the owner out).
 */
class Keyline240LockoutRegressionTest {
    private val OLD = "old-Password-0001"; private val NEW = "new-Password-0002"

    private class Rig(val stream: FakeJmpStream = FakeJmpStream(), val dir: java.io.File = Files.createTempDirectory("kl240l").toFile(), val wrapper: SoftWrapper = SoftWrapper()) {
        val vault = JmpVault(dir, wrapper)
        val client: JmpClient
        init {
            stream.own = "line1@example.com/keyline"; vault.saveAccount(JmpAccount("line1@example.com", "old-Password-0001"))
            client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
                sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        }
        fun online(): Rig { stream.acceptPasswords = setOf("old-Password-0001"); client.start(JmpNet()); check(client.status.value == JmpClient.Status.ONLINE); return this }
        fun reconnect() { stream.drop(); client.onNetworkAvailable() }
    }

    @Test fun the_server_answers_with_an_error_and_applies_the_change_late() {
        for (cond in listOf("internal-server-error", "resource-constraint", "not-allowed")) {
            val r = Rig().online()
            r.stream.passwordIqHook = { throw JmpIqException(cond, cond) }
            runBlocking { r.client.changePassword(NEW, waitMs = 1500) }
            r.stream.acceptPasswords = setOf(NEW); r.reconnect()
            assertEquals("$cond: the owner must not be locked out", JmpClient.Status.ONLINE, r.client.status.value)
            assertEquals(NEW, r.vault.account()!!.password)
        }
    }
    @Test fun the_answer_times_out_and_the_server_applies_the_change_late() {
        val r = Rig().online()
        r.stream.passwordIqHook = { throw java.util.concurrent.TimeoutException("no answer") }
        runBlocking { r.client.changePassword(NEW, waitMs = 1500) }
        r.stream.acceptPasswords = setOf(NEW); r.reconnect()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vault.account()!!.password)
    }
    @Test fun the_app_is_killed_after_the_old_password_worked_and_the_server_applies_the_change_late() {
        val r = Rig().online()
        r.stream.passwordIqHook = { throw java.util.concurrent.TimeoutException("no answer") }
        runBlocking { r.client.changePassword(NEW, waitMs = 1500) }
        r.client.stop()
        val c2 = JmpClient(r.stream, JmpVault(r.dir, r.wrapper), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true },
            sleep = { _ -> CompletableDeferred<Unit>().await() }).also { it.externalKeepAlive = true }
        c2.start(JmpNet()); assertEquals(JmpClient.Status.ONLINE, c2.status.value)
        r.stream.acceptPasswords = setOf(NEW); r.stream.drop(); c2.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, c2.status.value)
    }
    @Test fun a_password_typed_by_hand_is_tried_while_a_change_is_unsettled() {
        val r = Rig(); r.vault.savePasswordChange(JmpVault.PasswordChange(OLD, NEW)); r.stream.acceptPasswords = setOf("typed-Password-9")
        r.client.signIn(JmpAccount("line1@example.com", "typed-Password-9"))
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
    }
    @Test fun a_second_tap_while_the_first_is_unsettled_neither_sends_again_nor_loses_a_password() {
        val r = Rig().online()
        r.stream.passwordIqHook = { r.stream.acceptPasswords = setOf(NEW) }; r.stream.failConnects = 1000
        runBlocking { r.client.changePassword(NEW, waitMs = 300) }
        runBlocking { r.client.changePassword("other-Password-0003", waitMs = 300) }
        assertEquals(1, r.stream.passwordIqs.size)
        r.stream.failConnects = 0; r.client.onNetworkAvailable()
        assertEquals(JmpClient.Status.ONLINE, r.client.status.value); assertEquals(NEW, r.vault.account()!!.password)
    }
}
