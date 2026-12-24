package pc.android

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * 2.2.39: the status must follow the stream. A connect attempt that is still running when the loop is restarted
 * (phone network came back, stop/start, ensureConnecting) must not leave "Connecting" on a live stream, and the
 * status must never say Connected when the stream is down.
 */
class Keyline2239StatusRaceTest {
    /** Runs queued coroutines only when the test says so, so the order is fixed. */
    private class Manual : CoroutineDispatcher() {
        private val q = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { synchronized(q) { q.addLast(block) } }
        fun pending() = synchronized(q) { q.size }
        fun runNext() { val r = synchronized(q) { q.removeFirst() }; r.run() }
        fun runAll() { while (pending() > 0) runNext() }
    }

    /** Each connect() blocks until the test releases it, like a slow XMPP login. */
    private class SlowStream : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        @Volatile override var connected = false
        val entered = java.util.concurrent.atomic.AtomicInteger()
        val gates = mutableListOf<CountDownLatch>()
        val enteredLatch = mutableListOf<CountDownLatch>()
        var resumed = false
        @Volatile var skipped = 0
        @Synchronized private fun gate(n: Int): Pair<CountDownLatch, CountDownLatch> {
            while (gates.size <= n) { gates += CountDownLatch(1); enteredLatch += CountDownLatch(1) }
            return gates[n] to enteredLatch[n]
        }
        override fun connect(account: JmpAccount, net: JmpNet) {
            val n = entered.getAndIncrement()
            val (g, e) = gate(n)
            e.countDown()
            // Already signed in: Smack skips login and returns at once, so no authenticated callback.
            if (connected) { skipped++; return }
            check(g.await(20, TimeUnit.SECONDS)) { "connect $n never released" }
            if (connected) { skipped++; return }
            connected = true
            listener?.onConnected(resumed)
        }
        fun awaitEntered(n: Int) { check(gate(n).second.await(20, TimeUnit.SECONDS)) { "connect $n never started" } }
        fun release(n: Int) = gate(n).first.countDown()
        override fun disconnect() { connected = false }
        override fun send(toJid: String, body: String, id: String) {}
        override fun setActive(active: Boolean) {}
        override fun ping(): Boolean = connected
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = ""
    }

    private class Rig {
        val d = Manual()
        val s = SlowStream()
        val vault = JmpVault(Files.createTempDirectory("kl2239").toFile(), SoftWrapper()).apply { saveAccount(JmpAccount("user@example.test", "pw")) }
        val c = JmpClient(s, vault, CoroutineScope(SupervisorJob() + d), d, { true }).also { it.externalKeepAlive = true }
        val threads = mutableListOf<Thread>()
        /** Starts the next queued coroutine on its own thread (it may block inside connect). */
        fun runNextInThread() { val t = Thread { d.runNext() }; threads += t; t.start() }
        fun joinAll() = threads.forEach { it.join(20_000) }
        fun status() = c.status.value
    }

    private val ONLINE = JmpClient.Status.ONLINE

    @Test fun network_back_while_connecting_then_old_attempt_finishes_first() {
        val r = Rig()
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.c.onNetworkAvailable()                 // cancels loop 1 (still inside connect 0), queues loop 2
        r.s.release(0); r.joinAll()              // old attempt signs in: ONLINE
        assertEquals(ONLINE, r.status())
        r.d.runAll(); r.s.entered.get().let { if (it > 1) r.s.release(1) }
        r.d.runAll()
        assertTrue(r.s.connected)
        assertEquals("stream is up, status must be Connected", ONLINE, r.status())
    }

    @Test fun network_back_while_connecting_new_loop_runs_first_then_both_finish() {
        val r = Rig()
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.c.onNetworkAvailable()
        r.runNextInThread()                      // loop 2 starts its own connect 1
        r.s.awaitEntered(1)
        r.s.release(0); Thread.sleep(50)
        r.s.release(1); r.joinAll(); r.d.runAll()
        assertTrue(r.s.connected)
        assertEquals("stream is up, status must be Connected", ONLINE, r.status())
    }

    @Test fun stop_then_start_while_old_attempt_still_running() {
        val r = Rig()
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.c.stop()
        r.c.start()                              // new loop while connect 0 still blocked
        if (r.d.pending() > 0) r.runNextInThread()
        r.s.release(0); Thread.sleep(50)
        if (r.s.entered.get() > 1) { r.s.awaitEntered(1); r.s.release(1) }
        r.joinAll(); r.d.runAll()
        if (r.s.entered.get() > 1 && !r.s.connected) { r.s.release(1); r.joinAll(); r.d.runAll() }
        println("KL2239 stopstart connected=${r.s.connected} status=${r.status()} connects=${r.s.entered.get()}")
        if (r.s.connected) assertEquals("stream is up, status must be Connected", ONLINE, r.status())
        else assertNotEquals(ONLINE, r.status())
    }

    @Test fun ensure_connecting_after_restart_while_old_attempt_running() {
        val r = Rig()
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.c.onNetworkAvailable()
        r.c.ensureConnecting()
        r.s.release(0); r.joinAll()
        while (r.d.pending() > 0) { r.runNextInThread(); Thread.sleep(50); val n = r.s.entered.get(); for (i in 1 until n) r.s.release(i) }
        for (i in 1 until r.s.entered.get()) r.s.release(i)
        r.joinAll(); r.d.runAll()
        println("KL2239 ensure connected=${r.s.connected} status=${r.status()} connects=${r.s.entered.get()}")
        if (r.s.connected) assertEquals("stream is up, status must be Connected", ONLINE, r.status())
    }

    @Test fun resumed_stream_shows_connected() {
        val r = Rig()
        r.s.resumed = true
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.s.release(0); r.joinAll(); r.d.runAll()
        assertEquals(ONLINE, r.status())
    }

    @Test fun never_connected_when_stream_is_down() {
        val r = Rig()
        r.c.start(); r.runNextInThread(); r.s.awaitEntered(0)
        r.s.release(0); r.joinAll(); r.d.runAll()
        assertEquals(ONLINE, r.status())
        r.s.connected = false
        r.s.listener?.onDisconnected(java.io.IOException("reset"))
        assertNotEquals(ONLINE, r.status())
    }
}
