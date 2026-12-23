package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 2.2.38: the Message Carbons set-up request (sent right after a fresh login) must never delay, time out or break connecting,
 * texting or the connection itself, whether the server is slow, has no carbons, or answers with an error. These tests run the
 * client on REAL background threads (not an inline test dispatcher), so a blocked carbons request would show up as a stuck connect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline238CarbonsSafetyTest {
    private class Rig(hook: ((String) -> Unit)?) {
        val stream = FakeJmpStream().also { it.own = "me@example.com/keyline"; it.carbonIqHook = hook }
        val vault = JmpVault(Files.createTempDirectory("kl238cs").toFile(), SoftWrapper()).also { it.saveAccount(JmpAccount("me@example.com", "pw")) }
        val client = JmpClient(stream, vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }).also { it.externalKeepAlive = true }
        fun until(ms: Long = 5000, cond: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(10) }; return cond() }
    }

    @Test fun a_slow_server_does_not_hold_up_going_online_or_texting() {
        val gate = CountDownLatch(1); val entered = CountDownLatch(1)
        val r = Rig { entered.countDown(); gate.await(20, TimeUnit.SECONDS) }
        val t0 = System.currentTimeMillis()
        r.client.start(JmpNet())
        assertTrue("online while the carbons request is still waiting", r.until { r.client.status.value == JmpClient.Status.ONLINE })
        assertTrue("connect did not wait for the carbons answer", System.currentTimeMillis() - t0 < 4000)
        assertTrue("the carbons request really was started and is still blocked", entered.await(2, TimeUnit.SECONDS)); assertFalse(r.client.carbonsOn)
        val sent = r.client.send("5555550142", "hello")
        assertNotNull("a text can be queued", sent)
        assertTrue("and goes out while the carbons request waits", r.until { r.stream.sent.isNotEmpty() })
        assertEquals(1, r.stream.connects)
        gate.countDown()
        assertTrue("carbons switch on once the server answers", r.until { r.client.carbonsOn })
        assertEquals(1, r.stream.connects); assertEquals(JmpClient.Status.ONLINE, r.client.status.value)
        r.client.stop()
    }

    private fun failsAndStaysOnline(label: String, hook: (String) -> Unit) {
        val r = Rig(hook)
        r.client.start(JmpNet())
        assertTrue("$label: online", r.until { r.client.status.value == JmpClient.Status.ONLINE })
        assertTrue("$label: the request was tried", r.until { r.stream.carbonIqs.isNotEmpty() })
        Thread.sleep(150)
        assertFalse("$label: carbons stay off", r.client.carbonsOn)
        assertEquals("$label: still online", JmpClient.Status.ONLINE, r.client.status.value)
        assertEquals("$label: no reconnect, no second connect", 1, r.stream.connects)
        assertTrue("$label: the stream is still connected", r.stream.connected)
        assertNotNull(r.client.send("5555550142", "hello")); assertTrue("$label: texting works", r.until { r.stream.sent.isNotEmpty() })
        r.client.stop()
    }

    @Test fun a_server_error_on_the_carbons_check_changes_nothing_else() = failsAndStaysOnline("disco error") { throw JmpIqException("feature-not-implemented", "no") }
    @Test fun a_timeout_on_the_carbons_check_changes_nothing_else() = failsAndStaysOnline("disco timeout") { throw SocketTimeoutException("timed out") }
    @Test fun an_error_when_switching_carbons_on_changes_nothing_else() = failsAndStaysOnline("enable error") { x -> if (x.startsWith("<enable")) throw JmpIqException("service-unavailable", "no") }
    @Test fun a_dropped_stream_during_the_carbons_check_is_not_a_crash() = failsAndStaysOnline("stream gone") { throw IllegalStateException("offline") }

    @Test fun a_server_without_carbons_is_online_and_asked_once() {
        val r = Rig(null); r.stream.carbonsAdvertised = false
        r.client.start(JmpNet())
        assertTrue(r.until { r.client.status.value == JmpClient.Status.ONLINE })
        assertTrue(r.until { r.stream.carbonIqs.size == 1 }); Thread.sleep(100)
        assertEquals("only the check, no enable", 1, r.stream.carbonIqs.size); assertEquals(0, r.stream.carbonsEnabled); assertFalse(r.client.carbonsOn)
        r.client.stop()
    }

    @Test fun carbons_use_their_own_short_timeout_and_never_the_command_path() {
        fun src(p: String) = listOf(java.io.File(p), java.io.File("pc-android/$p"), java.io.File("../pc-android/$p")).first { it.exists() }.readText()
        val c = src("src/phonelink/kotlin/pc/android/phonelink/jmp/JmpClient.kt")
        val body = c.substringAfter("fun enableCarbons()").substringBefore("override fun onCarbon")
        assertFalse("not the command retry path", body.contains("command(")); assertFalse(body.contains("awaitOnline"))
        assertTrue("15 s limit each", Regex("15_000").findAll(body).count() == 2)
        assertTrue("run off the connect path, errors swallowed", c.contains("scope.launch(io) { runCatching { enableCarbons() } }"))
    }
}
