package pc.android

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.util.DNSUtil
import org.jivesoftware.smack.util.dns.DNSResolver
import org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.minidns.dnsname.DnsName
import org.minidns.record.SRV
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * KeyLine 2.2.40 round 5: reproduces HOSS latency cells (150ms/1s, 400ms/1s+3s, 1000ms/1s+3s+5s)
 * using real SmackJmpTransport, real JmpClient on Dispatchers.IO, real JmpRuntime.replaceFromCode,
 * local Prosody on 127.0.0.1:5222, and an in-process local SOCKS5 latency proxy (closed in tearDown).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline240R5LatencyMatrixTest {
    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()
    private val rnd = java.util.Random()
    private val directNet = JmpNet()
    private var savedProps: Map<String, String?> = emptyMap()
    private var savedDns: DNSResolver? = null
    private var started = false
    private lateinit var mv: JmpMultiVault
    private var proxy: LocalSocksDelayProxy? = null

    private object LoopbackDns : DNSResolver(false) {
        override fun lookupSrvRecords0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableCollection<SRV> = mutableListOf()
        override fun lookupHostAddress0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    }

    private class LocalSocksDelayProxy(private val targetPort: Int = 5222) {
        val oneWayMs = AtomicInteger(0)
        private val running = AtomicBoolean(true)
        private val server = ServerSocket(0, 32, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val port: Int get() = server.localPort
        private val sockets = CopyOnWriteArrayList<Socket>()
        init {
            Thread({
                while (running.get()) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    sockets += client
                    Thread({ handle(client) }, "r5-socks-conn").apply { isDaemon = true; start() }
                }
            }, "r5-socks-accept").apply { isDaemon = true; start() }
        }

        private fun handle(client: Socket) {
            var upstream: Socket? = null
            try {
                client.tcpNoDelay = true
                val cin = client.getInputStream(); val cout = client.getOutputStream()
                val ver = cin.read(); if (ver != 5) return
                val nm = cin.read(); if (nm <= 0) return
                readFully(cin, ByteArray(nm))
                cout.write(byteArrayOf(5, 0)); cout.flush()
                val req = ByteArray(4); readFully(cin, req)
                when (req[3].toInt() and 0xFF) {
                    1 -> readFully(cin, ByteArray(4))
                    3 -> { val len = cin.read(); readFully(cin, ByteArray(len)) }
                    4 -> readFully(cin, ByteArray(16))
                    else -> return
                }
                readFully(cin, ByteArray(2))
                val d = oneWayMs.get()
                if (d > 0) Thread.sleep(d.toLong())
                upstream = Socket("127.0.0.1", targetPort).apply { tcpNoDelay = true }
                sockets += upstream
                cout.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0)); cout.flush()
                val uin = upstream.getInputStream(); val uout = upstream.getOutputStream()
                val t1 = Thread({ pump(cin, uout) }, "r5-c2u").apply { isDaemon = true; start() }
                pump(uin, cout)
                t1.join(1000)
            } catch (_: Throwable) {
            } finally {
                runCatching { client.close() }
                runCatching { upstream?.close() }
            }
        }

        private fun readFully(ins: InputStream, buf: ByteArray) {
            var off = 0
            while (off < buf.size) {
                val n = ins.read(buf, off, buf.size - off)
                if (n < 0) throw java.io.EOFException()
                off += n
            }
        }

        private fun pump(ins: InputStream, out: OutputStream) {
            val q = java.util.concurrent.LinkedBlockingQueue<Pair<Long, ByteArray>>()
            val eof = ByteArray(0)
            val writer = Thread({
                try {
                    while (true) {
                        val (at, data) = q.take()
                        val wait = (at - System.nanoTime()) / 1_000_000L
                        if (wait > 0) Thread.sleep(wait)
                        if (data === eof) break
                        out.write(data); out.flush()
                    }
                } catch (_: Throwable) {}
            }, "r5-socks-delay").apply { isDaemon = true; start() }
            val buf = ByteArray(4096)
            try {
                while (running.get()) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    val d = oneWayMs.get().toLong()
                    q.put((System.nanoTime() + d * 1_000_000L) to buf.copyOf(n))
                }
            } catch (_: Throwable) {
            } finally {
                q.put(System.nanoTime() to eof)
                writer.join(2000)
            }
        }

        fun close() {
            running.set(false)
            runCatching { server.close() }
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
    }

    private fun resetDefaultTrust(): Boolean = runCatching {
        val p = Class.forName("org.conscrypt.SSLParametersImpl")
        for (n in listOf("defaultX509TrustManager", "defaultParameters")) p.getDeclaredField(n).apply { isAccessible = true }.set(null, null)
        true
    }.getOrDefault(false)

    private fun serverUp(): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)
    private fun setRuntime(name: String, value: Any?) { JmpRuntime::class.java.getDeclaredField(name).apply { isAccessible = true }.set(JmpRuntime, value) }
    @Suppress("UNCHECKED_CAST")
    private fun clients(): ConcurrentHashMap<String, JmpClient> = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>
    private fun wanted(c: JmpClient): Boolean = JmpClient::class.java.getDeclaredField("wanted").apply { isAccessible = true }.get(c) as Boolean

    @Before fun setUp() {
        assumeTrue("no local XMPP server on 127.0.0.1:5222", serverUp())
        val trust = System.getProperty("kl.local.xmpp.trust") ?: System.getenv("KL_LOCAL_XMPP_TRUST") ?: generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "keyline-share-test/certs/localtest-trust.p12") }.firstOrNull { it.exists() }?.absolutePath ?: ""
        assumeTrue("could not reset default trust store", resetDefaultTrust())
        started = true
        savedProps = listOf("javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType", "javax.net.ssl.trustStorePassword").associateWith { System.getProperty(it) }
        System.setProperty("javax.net.ssl.trustStore", trust); System.setProperty("javax.net.ssl.trustStoreType", "PKCS12"); System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        SmackJmpTransport.setup(null)
        savedDns = DNSUtil.getDNSResolver(); DNSUtil.setDNSResolver(LoopbackDns)
        proxy = LocalSocksDelayProxy(5222)
        freshRuntime()
    }

    private fun freshRuntime() {
        clients().values.forEach { runCatching { it.stop() } }
        clients().clear()
        mv = JmpMultiVault(Files.createTempDirectory("kl240r5lat").toFile(), SoftWrapper())
        setRuntime("multiVault", mv)
    }

    private fun buildClient(lineId: String): JmpClient =
        JmpClient(SmackJmpTransport(ctx.applicationContext), mv.vaultFor(lineId), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { true }).also { c ->
            c.onPasswordCommit = { acc -> mv.setPassword(lineId, acc.password) }
        }

    @After fun tearDown() {
        clients().values.forEach { runCatching { it.stop() } }
        clients().clear()
        setRuntime("multiVault", null)
        proxy?.close(); proxy = null
        if (!started) return
        savedProps.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
        resetDefaultTrust()
        DNSUtil.setDNSResolver(savedDns)
        JmpConnect.systemResolve = { h -> InetAddress.getAllByName(h).toList() }
    }

    private fun until(what: String, ms: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return; Thread.sleep(25) }
        fail("timed out waiting for $what")
    }

    private fun newLine(): JmpAccount {
        val user = "r5" + java.lang.Long.toString(rnd.nextLong() and 0xffffffffffL, 36)
        val pw = JmpCreds.password(rnd)
        SmackJmpRegistrar(null).register("lines.test", user, pw, directNet)
        return JmpAccount("$user@lines.test", pw)
    }

    private fun rotate(acc: JmpAccount, newPw: String) {
        val v = JmpVault(Files.createTempDirectory("kl240r5own").toFile(), SoftWrapper())
        v.saveAccount(acc)
        val o = JmpClient(SmackJmpTransport(null) { "owner005" }, v, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true })
            .also { it.externalKeepAlive = true }
        try {
            o.start(directNet)
            until("owner online") { o.status.value == JmpClient.Status.ONLINE }
            assertEquals(JmpClient.PasswordChangeResult.DONE, kotlinx.coroutines.runBlocking { o.changePassword(newPw) })
        } finally { o.stop() }
    }

    @Test fun hoss_failed_latency_cells_all_replace_cleanly_across_repeats() {
        val p = proxy!!
        val pnet = JmpNet(socksHost = "127.0.0.1", socksPort = p.port)
        val cells = listOf(150 to 1, 400 to 1, 400 to 3, 1000 to 1, 1000 to 3, 1000 to 5)
        val reps = 3
        val failures = mutableListOf<String>()
        for ((rtt, gapSec) in cells) {
            var passed = 0
            p.oneWayMs.set(rtt / 2)
            for (rep in 1..reps) {
                val acc = newLine()
                val oldPw = acc.password
                val newPw = JmpCreds.password(rnd)
                freshRuntime()
                val line = mv.addLine(JmpAccount(acc.jid, oldPw), "+15555550142", "Desk")
                val c = clients().getOrPut(line.id) { buildClient(line.id) }
                rotate(acc, newPw)
                c.start(directNet)
                until("BAD_LOGIN") { c.status.value == JmpClient.Status.BAD_LOGIN }
                c.start(pnet)
                Thread.sleep(gapSec * 1000L)
                val inv = JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite(acc.bareJid, newPw, "+15555550142", "Desk")))!!
                val res = JmpRuntime.replaceFromCode(ctx, inv, 30_000L)
                Thread.sleep(1500)
                val v = mv.vaultFor(line.id)
                val ok = res == JmpRuntime.ReplaceResult.REPLACED &&
                    c.status.value == JmpClient.Status.ONLINE &&
                    wanted(c) &&
                    v.account()?.password == newPw &&
                    v.candidate() == null
                if (ok) passed++ else failures += "rtt=$rtt gap=$gapSec rep=$rep res=$res status=${c.status.value} wanted=${wanted(c)} saved=${v.account()?.password == newPw} cand=${v.candidate() != null}"
                c.stop()
            }
            println("R5_LATENCY_CELL rtt=${rtt}ms gap=${gapSec}s passed=$passed/$reps")
        }
        assertTrue("latency cell failures: $failures", failures.isEmpty())
    }
}
