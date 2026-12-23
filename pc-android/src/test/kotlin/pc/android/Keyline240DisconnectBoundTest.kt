package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 2.2.40 review: a close that hangs (the real Smack close took 5.0 s against a silent server) delays a new sign-in by a bounded time and
 * can never end the new stream, however late it finishes. Fake stream with real threads. The fake's [FakeJmpStream.detachOnClose] models the
 * real transport, which lets go of its stream before closing it.
 */
class Keyline240DisconnectBoundTest {
    private fun rig(): Pair<FakeJmpStream, JmpClient> {
        val s = FakeJmpStream().apply { own = "line1@example.com/keyline"; detachOnClose = true }
        val v = JmpVault(Files.createTempDirectory("kl240d").toFile(), SoftWrapper())
        val c = JmpClient(s, v, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }, sleep = { _ -> delay(20) }).also { it.externalKeepAlive = true }
        return s to c
    }
    private fun until(what: String, ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(15) }
        fail("timed out waiting for $what")
    }
    private val acc = JmpAccount("line1@example.com", "made-up-Pw-0001")

    @Test fun a_hung_close_delays_the_sign_in_by_a_bounded_time_and_does_not_block_it_forever() {
        val (s, c) = rig(); val release = CountDownLatch(1); val closing = CountDownLatch(1)
        s.disconnectHook = { closing.countDown(); release.await(30, TimeUnit.SECONDS) }
        val t0 = System.currentTimeMillis()
        c.signIn(acc)
        assertTrue(closing.await(2, TimeUnit.SECONDS))
        until("online although the close is still hung", 8_000) { c.status.value == JmpClient.Status.ONLINE }
        assertTrue("bounded, about 3 s", System.currentTimeMillis() - t0 < 6_000)
        assertEquals(1, s.connects)
        release.countDown()                      // the old close finishes late ...
        Thread.sleep(400)
        assertTrue("... and does not end the new stream", s.connected); assertEquals(JmpClient.Status.ONLINE, c.status.value)
    }

    @Test fun network_back_while_the_close_is_hung_still_reconnects() {
        val (s, c) = rig(); val release = CountDownLatch(1); val closing = CountDownLatch(1)
        s.disconnectHook = { closing.countDown(); release.await(30, TimeUnit.SECONDS) }
        c.signIn(acc); assertTrue(closing.await(2, TimeUnit.SECONDS))
        Thread.sleep(1200); c.onNetworkAvailable()
        until("online", 8_000) { c.status.value == JmpClient.Status.ONLINE }
        release.countDown(); Thread.sleep(300)
        assertTrue(s.connected)
    }

    @Test fun a_close_queued_behind_a_hung_one_is_skipped_when_a_newer_sign_in_has_begun() {
        val (s, c) = rig()
        c.signIn(acc); until("first online", 3_000) { c.status.value == JmpClient.Status.ONLINE }
        val release = CountDownLatch(1); val first = java.util.concurrent.atomic.AtomicBoolean(true)
        s.disconnectHook = { if (first.getAndSet(false)) release.await(30, TimeUnit.SECONDS) }   // only the first close hangs
        c.stop(); c.stop()                       // two closes queued, the first hangs
        c.start()                                // a new sign-in right behind them
        until("online again", 9_000) { c.status.value == JmpClient.Status.ONLINE }
        release.countDown(); Thread.sleep(500)
        assertTrue("no late close may end the new stream", s.connected); assertEquals(JmpClient.Status.ONLINE, c.status.value)
    }

    @Test fun stop_and_start_from_many_threads_never_corrupt_the_state() {
        val (s, c) = rig(); c.signIn(acc); until("online", 3_000) { c.status.value == JmpClient.Status.ONLINE }
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val ts = (1..4).map { k -> Thread { try { repeat(150) { i -> when ((i + k) % 3) { 0 -> c.stop(); 1 -> c.start(); else -> c.onNetworkAvailable() } } } catch (e: Throwable) { errors += e } } }
        ts.forEach { it.start() }; ts.forEach { it.join(20_000) }
        assertTrue("no exception: " + errors.firstOrNull(), errors.isEmpty())
        c.start()
        until("online after the storm", 9_000) { c.status.value == JmpClient.Status.ONLINE }
        Thread.sleep(300); assertTrue(s.connected)
    }
}
