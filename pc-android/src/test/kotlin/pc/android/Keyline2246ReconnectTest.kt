package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral checks for My Number recovery.
 * A stalled first connect must not hold the direct path for about 120 seconds.
 * A repeated callback for the same network must not restart an attempt already running.
 * A stream that still says connected after a network change must be checked.
 */
class Keyline2246ReconnectTest {
    @Test fun direct_fallback_does_not_repeat_smack_lookup() {
        val logs = mutableListOf<String>()
        val prevLog = JmpConnect.log
        val prevResolve = JmpConnect.systemResolve
        JmpConnect.log = { logs += it }
        JmpConnect.systemResolve = { throw UnknownHostException("no dns") }
        try {
            val started = System.nanoTime()
            try {
                JmpConnect.connectDirect("stream", "jabber.fr", JmpNet(), java.io.IOException("first smack failed"))
                fail("expected failure")
            } catch (_: Exception) {}
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("direct fallback should fail fast when system DNS fails, took ${ms}ms", ms < 5_000)
            assertTrue(logs.any { it.startsWith("stream system-dns failed:") })
            assertFalse(logs.any { it.contains("srv-connect") })
        } finally {
            JmpConnect.log = prevLog
            JmpConnect.systemResolve = prevResolve
        }
    }

    @Test fun tor_direct_fallback_does_not_resolve_on_the_phone() {
        val prev = JmpConnect.systemResolve
        var resolved = false
        JmpConnect.systemResolve = { resolved = true; listOf(InetAddress.getByName("127.0.0.1")) }
        try {
            val previous = java.io.IOException("tor failed")
            try {
                JmpConnect.connectDirect("stream", "jabber.fr", JmpNet("127.0.0.1", 9050), previous)
                fail("tor must not fall back to system DNS")
            } catch (e: Exception) {
                assertSame(previous, e)
            }
            assertFalse(resolved)
        } finally {
            JmpConnect.systemResolve = prev
        }
    }

    private class Scripted : JmpTransport {
        override var listener: JmpTransport.Listener? = null
        @Volatile override var connected = false
        val connects = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var block = false
        @Volatile var pingOk = true
        val pings = AtomicInteger()
        @Volatile var droppedKeepingResume = 0
        override fun connect(account: JmpAccount, net: JmpNet) {
            connects.incrementAndGet()
            entered.countDown()
            if (block) check(release.await(15, TimeUnit.SECONDS))
            connected = true
            listener?.onConnected(false)
        }
        override fun disconnect() { connected = false }
        override fun dropDeadKeepingResume() { droppedKeepingResume++; connected = false }
        override fun send(toJid: String, body: String, id: String) {}
        override fun setActive(active: Boolean) {}
        @Volatile var pingHold: CountDownLatch? = null
        override fun ping(): Boolean {
            pings.incrementAndGet()
            pingHold?.await(8, TimeUnit.SECONDS)
            return pingOk && connected
        }
        override fun iq(toJid: String, type: String, childXml: String, timeoutMs: Long): String = ""
    }

    private fun client(s: Scripted): JmpClient {
        val vault = JmpVault(Files.createTempDirectory("kl2246r").toFile(), SoftWrapper()).apply {
            saveAccount(JmpAccount("user@example.test", "pw"))
        }
        return JmpClient(s, vault, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true }).also { it.externalKeepAlive = true }
    }

    @Test fun duplicate_callback_for_same_network_does_not_restart_running_attempt() {
        val s = Scripted().apply { block = true }
        val c = client(s)
        c.start()
        assertTrue(s.entered.await(5, TimeUnit.SECONDS))
        c.onNetworkAvailable(7L)
        Thread.sleep(250)
        val before = s.connects.get()
        c.onNetworkAvailable(7L)
        Thread.sleep(200)
        c.onNetworkAvailable(7L)
        Thread.sleep(300)
        assertEquals("same network must not start another connect", before, s.connects.get())
        s.release.countDown()
        val end = System.currentTimeMillis() + 5_000
        while (c.status.value != JmpClient.Status.ONLINE && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        c.stop()
    }

    @Test fun network_change_checks_a_stream_that_still_says_connected() {
        val s = Scripted()
        val c = client(s)
        c.start()
        val end = System.currentTimeMillis() + 5_000
        while (!s.connected && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(s.connected)
        s.pingOk = false
        c.onNetworkAvailable(1L)
        val checked = System.currentTimeMillis() + 5_000
        while (s.pings.get() == 0 && System.currentTimeMillis() < checked) Thread.sleep(20)
        assertTrue("network change must ping a stream that still reports connected", s.pings.get() > 0)
        val dropped = System.currentTimeMillis() + 5_000
        while (s.droppedKeepingResume == 0 && System.currentTimeMillis() < dropped) Thread.sleep(20)
        assertTrue("dead stream must be dropped", s.droppedKeepingResume > 0)
        c.stop()
    }


    @Test fun second_network_change_during_ping_is_checked() {
        val s = Scripted()
        val c = client(s)
        c.start()
        val end = System.currentTimeMillis() + 5_000
        while (!s.connected && System.currentTimeMillis() < end) Thread.sleep(20)
        c.onNetworkAvailable(11L)
        Thread.sleep(150)
        val hold = CountDownLatch(1)
        s.pingHold = hold
        c.onNetworkAvailable(12L)
        val started = System.currentTimeMillis() + 5_000
        while (s.pings.get() < 1 && System.currentTimeMillis() < started) Thread.sleep(20)
        val during = s.pings.get()
        c.onNetworkAvailable(13L)
        hold.countDown()
        s.pingHold = null
        val again = System.currentTimeMillis() + 5_000
        while (s.pings.get() <= during && System.currentTimeMillis() < again) Thread.sleep(20)
        assertTrue("a second network change during a ping must be checked, pings=${s.pings.get()} during=$during", s.pings.get() > during)
        c.stop()
    }

    @Test fun same_network_drop_and_return_is_checked() {
        val s = Scripted()
        val c = client(s)
        c.start()
        val end = System.currentTimeMillis() + 5_000
        while (!s.connected && System.currentTimeMillis() < end) Thread.sleep(20)
        c.onNetworkAvailable(21L)
        val first = System.currentTimeMillis() + 5_000
        while (s.pings.get() == 0 && System.currentTimeMillis() < first) Thread.sleep(20)
        Thread.sleep(150)
        val before = s.pings.get()
        c.onNetworkLost(21L)
        Thread.sleep(150)
        c.onNetworkAvailable(21L)
        val back = System.currentTimeMillis() + 5_000
        while (s.pings.get() <= before + 1 && System.currentTimeMillis() < back) Thread.sleep(20)
        assertTrue("same network returning after a drop must be checked, pings=${s.pings.get()} before=$before", s.pings.get() > before + 1)
        c.stop()
    }

    @Test fun healthy_stream_stays_connected_after_network_change() {
        val s = Scripted()
        val c = client(s)
        c.start()
        val end = System.currentTimeMillis() + 5_000
        while (c.status.value != JmpClient.Status.ONLINE && System.currentTimeMillis() < end) Thread.sleep(20)
        s.pingOk = true
        c.onNetworkAvailable(2L)
        val checked = System.currentTimeMillis() + 5_000
        while (s.pings.get() == 0 && System.currentTimeMillis() < checked) Thread.sleep(20)
        Thread.sleep(200)
        assertTrue(s.connected)
        assertEquals(0, s.droppedKeepingResume)
        assertEquals(JmpClient.Status.ONLINE, c.status.value)
        c.stop()
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246StalledConnectTest {
    private object BlackholeDns : org.jivesoftware.smack.util.dns.DNSResolver(false) {
        override fun lookupSrvRecords0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableCollection<org.minidns.record.SRV> = mutableListOf()
        override fun lookupHostAddress0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1)))
    }

    @org.junit.Test fun stalled_first_attempt_reaches_direct_fallback_before_smack_timeout() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        val trust = System.getProperty("kl.local.xmpp.trust") ?: "/workspace/keyline-share-test/certs/localtest-trust.p12"
        val oldTrust = System.getProperty("javax.net.ssl.trustStore")
        System.setProperty("javax.net.ssl.trustStore", trust)
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        val prevResolve = JmpConnect.systemResolve
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prevLog = JmpConnect.log
        try {
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(BlackholeDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            JmpConnect.log = { logs += it }
            SmackJmpTransport.setup(null)
            val user = "stall" + System.nanoTime().toString().takeLast(8)
            val pw = "stall-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "stall1" }
            t.stallBeforeDirectMs = 2_000L
            val started = System.nanoTime()
            t.connect(JmpAccount("$user@localhost", pw), JmpNet())
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("connected", t.connected)
            assertTrue("stalled attempt should use direct fallback, logs=$logs", logs.any { it.contains("direct fallback started") || it.contains("direct-connect ok") })
            assertTrue("direct fallback started too late: ${ms}ms", ms < 20_000)
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
            JmpConnect.log = prevLog
            if (oldTrust == null) System.clearProperty("javax.net.ssl.trustStore") else System.setProperty("javax.net.ssl.trustStore", oldTrust)
        }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246ResumeTest {
    @org.junit.Test fun dropped_stream_can_resume_instead_of_fresh_login() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        val trust = "/workspace/keyline-share-test/certs/localtest-trust.p12"
        System.setProperty("javax.net.ssl.trustStore", trust)
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val prevResolve = JmpConnect.systemResolve
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        SmackJmpTransport.setup(null)
        val user = "resume" + System.nanoTime().toString().takeLast(8)
        val pw = "resume-Pw1-" + user
        SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
        val t = SmackJmpTransport(null) { "resume1" }
        val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
        val connected = CountDownLatch(1)
        t.listener = object : JmpTransport.Listener {
            override fun onConnected(resumedFlag: Boolean) { if (resumedFlag) resumed.set(true); connected.countDown() }
            override fun onDisconnected(error: Throwable?) {}
            override fun onMessage(fromJid: String, body: String, stanzaId: String?) {}
            override fun onAcked(stanzaId: String) {}
            override fun onSendError(stanzaId: String, condition: String?) {}
        }
        t.connect(JmpAccount("$user@localhost", pw), JmpNet())
        assertTrue(t.connected)
        val field = SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }
        val conn = field.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection
        conn.instantShutdown()
        val gone = System.currentTimeMillis() + 3_000
        while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
        assertFalse("stream should be down", t.connected)
        assertTrue("dropped stream should still be resumable", conn.isDisconnectedButSmResumptionPossible)
        t.connect(JmpAccount("$user@localhost", pw), JmpNet())
        assertTrue(t.connected)
        val same = field.get(t) === conn
        assertTrue("reconnect should reuse the resumable connection", same)
        t.disconnect()
        JmpConnect.systemResolve = prevResolve
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246ResumeFailureTest {
    private object AddrDns : org.jivesoftware.smack.util.dns.DNSResolver(false) {
        @Volatile var addr: ByteArray = byteArrayOf(127, 0, 0, 1)
        override fun lookupSrvRecords0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableCollection<org.minidns.record.SRV> = mutableListOf()
        override fun lookupHostAddress0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(addr))
    }

    private fun trust() {
        System.setProperty("javax.net.ssl.trustStore", "/workspace/keyline-share-test/certs/localtest-trust.p12")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
    }

    private fun localUp() = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)

    private fun connOf(t: SmackJmpTransport) =
        SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection

    private fun drop(t: SmackJmpTransport): org.jivesoftware.smack.tcp.XMPPTCPConnection {
        val conn = connOf(t)
        conn.instantShutdown()
        val gone = System.currentTimeMillis() + 3_000
        while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
        assertFalse("stream should be down", t.connected)
        assertTrue("dropped stream should still be resumable", conn.isDisconnectedButSmResumptionPossible)
        return conn
    }

    @org.junit.Test fun stalled_resume_keeps_the_same_stream_and_does_not_fresh_login() {
        org.junit.Assume.assumeTrue("no local XMPP server", localUp())
        trust()
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prevLog = JmpConnect.log
        try {
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            JmpConnect.log = { logs += it }
            SmackJmpTransport.setup(null)
            val user = "rstall" + System.nanoTime().toString().takeLast(8)
            val pw = "rstall-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rstall1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val conn = drop(t)
            val logStart = logs.size
            t.stallBeforeDirectMs = 2_000L
            AddrDns.addr = byteArrayOf(192.toByte(), 0, 2, 1)
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(AddrDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))) }
            val started = System.nanoTime()
            val failed = runCatching { t.connect(account, JmpNet()) }.isFailure
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("stalled resume should fail instead of logging in fresh", failed)
            assertTrue("stalled resume took too long: ${ms}ms", ms < 20_000)
            assertTrue("stalled resume must keep the same connection", connOf(t) === conn)
            assertTrue("stream should remain resumable", conn.isDisconnectedButSmResumptionPossible)
            assertFalse("stalled resume must not start a fresh direct login, logs=${logs.drop(logStart)}", logs.drop(logStart).any { it.contains("direct fallback started") || it == "stream direct-connect ok" })
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            t.connect(account, JmpNet())
            assertTrue(t.connected)
            assertTrue("later reconnect should resume the same stream", connOf(t) === conn)
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
            JmpConnect.log = prevLog
        }
    }

    @org.junit.Test fun failed_resume_keeps_the_same_stream_and_does_not_fresh_login() {
        org.junit.Assume.assumeTrue("no local XMPP server", localUp())
        trust()
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prevLog = JmpConnect.log
        try {
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            JmpConnect.log = { logs += it }
            SmackJmpTransport.setup(null)
            val user = "rfail" + System.nanoTime().toString().takeLast(8)
            val pw = "rfail-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rfail1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val conn = drop(t)
            val logStart = logs.size
            AddrDns.addr = byteArrayOf(127, 0, 0, 2)
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(AddrDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 2))) }
            val failed = runCatching { t.connect(account, JmpNet()) }.isFailure
            assertTrue("failed resume should stay a failure", failed)
            assertTrue("failed resume must keep the same connection", connOf(t) === conn)
            assertFalse("failed resume must not open a fresh direct login, logs=${logs.drop(logStart)}", logs.drop(logStart).any { it == "stream direct-connect ok" })
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            t.connect(account, JmpNet())
            assertTrue(t.connected)
            assertTrue("later reconnect should resume the same stream", connOf(t) === conn)
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
            JmpConnect.log = prevLog
        }
    }

    @org.junit.Test fun network_change_during_resume_keeps_the_resumable_stream() {
        org.junit.Assume.assumeTrue("no local XMPP server", localUp())
        trust()
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        try {
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            SmackJmpTransport.setup(null)
            val user = "rnet" + System.nanoTime().toString().takeLast(8)
            val pw = "rnet-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rnet1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val conn = drop(t)
            t.stallBeforeDirectMs = 4_000L
            AddrDns.addr = byteArrayOf(192.toByte(), 0, 2, 1)
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(AddrDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))) }
            val first = Thread { runCatching { t.connect(account, JmpNet()) } }.apply { isDaemon = true; start() }
            Thread.sleep(700)
            val second = Thread { runCatching { t.connect(account, JmpNet()) } }.apply { isDaemon = true; start() }
            Thread.sleep(500)
            assertTrue("network change during resume must keep the resumable connection", connOf(t) === conn)
            first.join(15_000)
            second.join(15_000)
            assertTrue("resume interrupted by a network change must still be resumable", conn.isDisconnectedButSmResumptionPossible)
            assertTrue("connection must still be the resumable stream", connOf(t) === conn)
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            t.connect(account, JmpNet())
            assertTrue(t.connected)
            assertTrue("reconnect after the network change should resume the same stream", connOf(t) === conn)
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
        }
    }

    @org.junit.Test fun conflict_forces_a_new_connection_even_if_the_old_stream_is_resumable() {
        org.junit.Assume.assumeTrue("no local XMPP server", localUp())
        trust()
        val prevResolve = JmpConnect.systemResolve
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        try {
            SmackJmpTransport.setup(null)
            val user = "rconf" + System.nanoTime().toString().takeLast(8)
            val pw = "rconf-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rconf1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val conn = drop(t)
            SmackJmpTransport::class.java.getDeclaredField("rotateResource").apply { isAccessible = true }.setBoolean(t, true)
            t.connect(account, JmpNet())
            assertTrue(t.connected)
            assertTrue("conflict must replace the resumable stream", connOf(t) !== conn)
            t.disconnect()
        } finally {
            JmpConnect.systemResolve = prevResolve
        }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246ResumeDnsTest {
    private object FailingDns : org.jivesoftware.smack.util.dns.DNSResolver(false) {
        override fun lookupSrvRecords0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableCollection<org.minidns.record.SRV> = mutableListOf()
        override fun lookupHostAddress0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            throw java.net.UnknownHostException("smack dns failed")
    }

    @org.junit.Test fun smack_dns_failure_during_resume_uses_system_dns_on_the_same_stream() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        System.setProperty("javax.net.ssl.trustStore", "/workspace/keyline-share-test/certs/localtest-trust.p12")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prevLog = JmpConnect.log
        try {
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            JmpConnect.log = { logs += it }
            SmackJmpTransport.setup(null)
            val user = "rdns" + System.nanoTime().toString().takeLast(8)
            val pw = "rdns-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rdns1" }
            val account = JmpAccount("$user@localhost", pw)
            val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
            t.listener = object : JmpTransport.Listener {
                override fun onConnected(resumedFlag: Boolean) { if (resumedFlag) resumed.set(true) }
                override fun onDisconnected(error: Throwable?) {}
                override fun onMessage(fromJid: String, body: String, stanzaId: String?) {}
                override fun onAcked(stanzaId: String) {}
                override fun onSendError(stanzaId: String, condition: String?) {}
            }
            t.connect(account, JmpNet())
            assertTrue(t.connected)
            val field = SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }
            val conn = field.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection
            conn.instantShutdown()
            val gone = System.currentTimeMillis() + 3_000
            while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
            assertFalse(t.connected)
            assertTrue(conn.isDisconnectedButSmResumptionPossible)
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(FailingDns)
            t.connect(account, JmpNet())
            assertTrue("resume should connect when Smack DNS fails, logs=$logs", t.connected)
            assertTrue("resume must keep the same connection", field.get(t) === conn)
            val resumedBy = System.currentTimeMillis() + 3_000
            while (!resumed.get() && System.currentTimeMillis() < resumedBy) Thread.sleep(20)
            assertTrue("resume should be a stream resumption, logs=$logs", resumed.get())
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
            JmpConnect.log = prevLog
        }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246ResumeDnsIsolationTest {
    private class RecordingDns : org.jivesoftware.smack.util.dns.DNSResolver(false) {
        val names = java.util.concurrent.CopyOnWriteArrayList<String>()
        val marker = InetAddress.getByAddress("other.example", byteArrayOf(203.toByte(), 0, 113, 9))
        override fun lookupSrvRecords0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableCollection<org.minidns.record.SRV> = mutableListOf()
        override fun lookupHostAddress0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableList<InetAddress> {
            names += name.toString()
            if (name.toString() == "localhost") throw java.net.UnknownHostException("smack dns failed")
            return mutableListOf(marker)
        }
    }

    @org.junit.Test fun resume_system_dns_does_not_change_unrelated_or_tor_lookups() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        System.setProperty("javax.net.ssl.trustStore", "/workspace/keyline-share-test/certs/localtest-trust.p12")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        val dns = RecordingDns()
        try {
            JmpConnect.systemResolve = { h ->
                if (h != "localhost" && h != "jabberfr.org") throw AssertionError("system DNS used for $h")
                listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            }
            SmackJmpTransport.setup(null)
            val user = "riso" + System.nanoTime().toString().takeLast(8)
            val pw = "riso-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "riso1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val field = SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }
            val conn = field.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection
            conn.instantShutdown()
            val gone = System.currentTimeMillis() + 3_000
            while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
            assertTrue(conn.isDisconnectedButSmResumptionPossible)
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(dns)
            val other = Thread {
                val end = System.currentTimeMillis() + 4_000
                while (System.currentTimeMillis() < end) {
                    val resolver = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
                    assertSame("resolver must stay the installed one", dns, resolver)
                    val got = resolver.lookupHostAddress(org.minidns.dnsname.DnsName.from("other.example"), mutableListOf(), org.jivesoftware.smack.ConnectionConfiguration.DnssecMode.disabled)
                    assertEquals("unrelated lookup must keep its own address", dns.marker, got.single())
                    Thread.sleep(20)
                }
            }.apply { isDaemon = true; start() }
            t.connect(account, JmpNet())
            other.join(6_000)
            assertTrue(t.connected)
            assertTrue("resume must keep the same connection", field.get(t) === conn)
            assertSame(dns, org.jivesoftware.smack.util.DNSUtil.getDNSResolver())

            val tor = SmackJmpTransport(null) { "riso-tor" }
            val closed = java.net.ServerSocket(0).use { it.localPort }
            runCatching { tor.connect(JmpAccount("probe@localhost", "x"), JmpNet("127.0.0.1", closed)) }
            assertSame("Tor connect must not replace the DNS resolver", dns, org.jivesoftware.smack.util.DNSUtil.getDNSResolver())
            val torCfgField = org.jivesoftware.smack.tcp.XMPPTCPConnection::class.java.getDeclaredField("config").apply { isAccessible = true }
            val torConn = field.get(tor) as? org.jivesoftware.smack.tcp.XMPPTCPConnection
            if (torConn != null) {
                val cfg = torCfgField.get(torConn) as org.jivesoftware.smack.ConnectionConfiguration
                assertTrue("Tor must keep its SOCKS socket factory", cfg.getSocketFactory() is SmackJmpTransport.SocksByNameFactory)
            }
            runCatching { tor.disconnect() }
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
        }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class Keyline2246ResumeHangDnsTest {
    private object HangingDns : org.jivesoftware.smack.util.dns.DNSResolver(false) {
        override fun lookupSrvRecords0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableCollection<org.minidns.record.SRV> {
            Thread.sleep(120_000)
            return mutableListOf()
        }
        override fun lookupHostAddress0(name: org.minidns.dnsname.DnsName, failures: MutableList<org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure>, mode: org.jivesoftware.smack.ConnectionConfiguration.DnssecMode): MutableList<InetAddress> {
            Thread.sleep(120_000)
            return mutableListOf()
        }
    }

    @org.junit.Test fun hanging_smack_dns_during_resume_recovers_on_the_same_stream() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        System.setProperty("javax.net.ssl.trustStore", "/workspace/keyline-share-test/certs/localtest-trust.p12")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        try {
            JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
            SmackJmpTransport.setup(null)
            val user = "rhang" + System.nanoTime().toString().takeLast(8)
            val pw = "rhang-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rhang1" }
            val account = JmpAccount("$user@localhost", pw)
            val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
            t.listener = object : JmpTransport.Listener {
                override fun onConnected(resumedFlag: Boolean) { if (resumedFlag) resumed.set(true) }
                override fun onDisconnected(error: Throwable?) {}
                override fun onMessage(fromJid: String, body: String, stanzaId: String?) {}
                override fun onAcked(stanzaId: String) {}
                override fun onSendError(stanzaId: String, condition: String?) {}
            }
            t.connect(account, JmpNet())
            val field = SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }
            val conn = field.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection
            conn.instantShutdown()
            val gone = System.currentTimeMillis() + 3_000
            while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
            assertTrue(conn.isDisconnectedButSmResumptionPossible)
            t.resumeDnsTimeoutMs = 1_000L
            t.resumeFallbackLimitMs = 12_000L
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(HangingDns)
            val started = System.nanoTime()
            t.connect(account, JmpNet())
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("hanging Smack DNS should recover within the limit, took ${ms}ms", ms < 20_000)
            assertTrue(t.connected)
            assertTrue("resume must keep the same connection", field.get(t) === conn)
            val resumedBy = System.currentTimeMillis() + 3_000
            while (!resumed.get() && System.currentTimeMillis() < resumedBy) Thread.sleep(20)
            assertTrue("stream should resume", resumed.get())
            t.disconnect()
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
        }
    }

    @org.junit.Test fun fallback_addresses_are_deduplicated_and_capped() {
        val t = SmackJmpTransport(null) { "cap1" }
        val m = SmackJmpTransport::class.java.getDeclaredMethod("dedupeCap", List::class.java).apply { isAccessible = true }
        val dup = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
        val many = mutableListOf<InetAddress>()
        repeat(3) { many += dup }
        for (i in 2..8) many += InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, i.toByte()))
        @Suppress("UNCHECKED_CAST")
        val out = m.invoke(t, many) as List<InetAddress>
        assertEquals(4, out.size)
        assertEquals(out.size, out.map { it.address.toList() }.toSet().size)
    }

    @org.junit.Test fun hanging_system_dns_keeps_the_resumable_stream_within_the_limit() {
        val up = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("no local XMPP server", up)
        System.setProperty("javax.net.ssl.trustStore", "/workspace/keyline-share-test/certs/localtest-trust.p12")
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        val prevResolve = JmpConnect.systemResolve
        val savedDns = org.jivesoftware.smack.util.DNSUtil.getDNSResolver()
        try {
            SmackJmpTransport.setup(null)
            val user = "rlim" + System.nanoTime().toString().takeLast(8)
            val pw = "rlim-Pw1-" + user
            SmackJmpRegistrar(null).register("localhost", user, pw, JmpNet())
            val t = SmackJmpTransport(null) { "rlim1" }
            val account = JmpAccount("$user@localhost", pw)
            t.connect(account, JmpNet())
            val field = SmackJmpTransport::class.java.getDeclaredField("conn").apply { isAccessible = true }
            val conn = field.get(t) as org.jivesoftware.smack.tcp.XMPPTCPConnection
            conn.instantShutdown()
            val gone = System.currentTimeMillis() + 3_000
            while (t.connected && System.currentTimeMillis() < gone) Thread.sleep(20)
            assertTrue(conn.isDisconnectedButSmResumptionPossible)
            t.resumeDnsTimeoutMs = 800L
            t.resumeFallbackLimitMs = 3_000L
            org.jivesoftware.smack.util.DNSUtil.setDNSResolver(HangingDns)
            JmpConnect.systemResolve = { Thread.sleep(120_000); emptyList() }
            val started = System.nanoTime()
            val failed = runCatching { t.connect(account, JmpNet()) }.isFailure
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("fallback should stop at the limit", failed)
            assertTrue("fallback exceeded limit: ${ms}ms", ms < 12_000)
            assertTrue("limit must keep the same stream", field.get(t) === conn)
            assertTrue("stream should stay resumable", conn.isDisconnectedButSmResumptionPossible)
            runCatching { t.disconnect() }
        } finally {
            if (savedDns != null) org.jivesoftware.smack.util.DNSUtil.setDNSResolver(savedDns)
            JmpConnect.systemResolve = prevResolve
        }
    }
}
