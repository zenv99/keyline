package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sign-in used to close the old stream in the background and connect at once; if that close ran late it ended the NEW stream and the
 * client kept saying ONLINE on a dead one. The close is now finished before the new connect starts. This test makes the close slow on
 * purpose, so the order is forced instead of left to chance. Fake stream, made-up account.
 */
class Keyline239SignInRaceTest {
    private fun client(stream: FakeJmpStream): JmpClient {
        stream.own = "line1@example.com/keyline"
        val vault = JmpVault(Files.createTempDirectory("kl239race").toFile(), SoftWrapper())
        return JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }, sleep = { _ -> kotlinx.coroutines.delay(20) }).also { it.externalKeepAlive = true }
    }
    private fun until(what: String, ms: Long = 5_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(10) }
        fail("timed out waiting for " + what)
    }

    @Test fun a_slow_close_from_sign_in_never_ends_the_new_stream_and_online_means_connected() {
        val stream = FakeJmpStream(); val c = client(stream)
        val release = CountDownLatch(1); val closeStarted = CountDownLatch(1)
        stream.disconnectHook = { closeStarted.countDown(); release.await(10, TimeUnit.SECONDS) }
        c.signIn(JmpAccount("line1@example.com", "made-up-Pw-0001"))
        assertTrue("the close started", closeStarted.await(5, TimeUnit.SECONDS))
        Thread.sleep(300)    // long enough for a connect that did not wait to finish while the close is still pending
        release.countDown()  // the slow close now ends
        until("signed in") { c.status.value == JmpClient.Status.ONLINE }
        Thread.sleep(300)
        assertTrue("the stream is up while the client says ONLINE", stream.connected)
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        assertEquals("connected once", 1, stream.connects)
    }

    @Test fun signing_in_again_while_connected_closes_the_old_stream_then_connects_once_more() {
        val stream = FakeJmpStream(); val c = client(stream)
        c.signIn(JmpAccount("line1@example.com", "made-up-Pw-0001")); until("first sign-in") { c.status.value == JmpClient.Status.ONLINE && stream.connected }
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        stream.disconnectHook = { Thread.sleep(200); order += "closed" }
        c.signIn(JmpAccount("line1@example.com", "made-up-Pw-0002"))
        until("second sign-in") { c.status.value == JmpClient.Status.ONLINE && stream.connected && stream.connects == 2 }
        Thread.sleep(400)
        assertEquals(listOf("closed"), order)
        assertTrue(stream.connected); assertEquals(JmpClient.Status.ONLINE, c.status.value)
        assertEquals("made-up-Pw-0002", stream.triedPasswords.last())
    }
}
