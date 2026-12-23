package pc.android

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.util.DNSUtil
import org.jivesoftware.smack.util.dns.DNSResolver
import org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure
import org.minidns.dnsname.DnsName
import org.minidns.record.SRV

/**
 * KeyLine 2.2.40 round 4: the REAL JmpRuntime.replaceFromCode, with clients on Dispatchers.IO exactly as the app builds them
 * (not Unconfined, no copied loop), against the local test XMPP server (Prosody on 127.0.0.1:5222, made-up accounts).
 * The runtime's own client builder needs the Android Keystore and a licence file, which Robolectric lacks, so each line's client is
 * built exactly as JmpRuntime.buildClient builds it (Smack transport, Dispatchers.IO scope and IO dispatcher, licence on) and placed in
 * the runtime's client map; the encrypted storage uses the software wrapper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline240R4RuntimeReplaceIoTest {
    private val ctx: android.content.Context get() = ApplicationProvider.getApplicationContext()
    private val rnd = java.util.Random()
    private val net = JmpNet()
    private var savedProps: Map<String, String?> = emptyMap()
    private var savedDns: DNSResolver? = null
    private var started = false
    private lateinit var mv: JmpMultiVault

    private object LoopbackDns : DNSResolver(false) {
        override fun lookupSrvRecords0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableCollection<SRV> = mutableListOf()
        override fun lookupHostAddress0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    }

    private fun resetDefaultTrust(): Boolean = runCatching {
        val p = Class.forName("org.conscrypt.SSLParametersImpl")
        for (n in listOf("defaultX509TrustManager", "defaultParameters")) p.getDeclaredField(n).apply { isAccessible = true }.set(null, null)
        true
    }.getOrDefault(false)

    private fun serverUp(): Boolean = runCatching { java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)

    private fun setRuntime(name: String, value: Any?) { JmpRuntime::class.java.getDeclaredField(name).apply { isAccessible = true }.set(JmpRuntime, value) }
    @Suppress("UNCHECKED_CAST")
    private fun clients(): ConcurrentHashMap<String, JmpClient> = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }.get(JmpRuntime) as ConcurrentHashMap<String, JmpClient>

    @Before fun setUp() {
        assumeTrue("no local XMPP server on 127.0.0.1:5222 (run start-prosody.sh)", serverUp())
        val trust = System.getProperty("kl.local.xmpp.trust") ?: System.getenv("KL_LOCAL_XMPP_TRUST") ?: "/workspace/keyline-share-test/certs/localtest-trust.p12"
        assumeTrue("could not reset the JVM's default trust store", resetDefaultTrust())
        started = true
        savedProps = listOf("javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType", "javax.net.ssl.trustStorePassword").associateWith { System.getProperty(it) }
        System.setProperty("javax.net.ssl.trustStore", trust); System.setProperty("javax.net.ssl.trustStoreType", "PKCS12"); System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        SmackJmpTransport.setup(null)
        savedDns = DNSUtil.getDNSResolver(); DNSUtil.setDNSResolver(LoopbackDns)
        freshRuntime()
    }

    /** A new app start: empty runtime, same storage folder only when [dir] is given again. */
    private fun freshRuntime(dir: File = Files.createTempDirectory("kl240r4").toFile(), wrapper: SoftWrapper = SoftWrapper()) {
        clients().values.forEach { runCatching { it.stop() } }
        clients().clear()
        mv = JmpMultiVault(dir, wrapper)
        setRuntime("multiVault", mv)
        this.wrapper = wrapper; this.dir = dir
        // The runtime builds clients itself only on a phone (Android Keystore, licence file). Here each line's client is built the same
        // way as JmpRuntime.buildClient, with the software wrapper and the licence on, and put in the runtime's client map.
        for (l in mv.lines()) clients()[l.id] = buildLikeRuntime(l.id)
    }

    private fun buildLikeRuntime(lineId: String): JmpClient =
        JmpClient(SmackJmpTransport(ctx.applicationContext), mv.vaultFor(lineId), CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, licensed = { true }).also { c ->
            c.onPasswordCommit = { acc -> mv.setPassword(lineId, acc.password) }
        }

    /** The phone loses its route: its client connects through a SOCKS proxy on a closed port (signIn reuses the client's own net). */
    private fun offline(lineId: String) = client(lineId).start(JmpNet(socksHost = "127.0.0.1", socksPort = 9))
    private fun online(lineId: String) = client(lineId).start(net)

    private fun client(lineId: String): JmpClient = clients().getOrPut(lineId) { buildLikeRuntime(lineId) }
    private lateinit var wrapper: SoftWrapper
    private lateinit var dir: File

    @After fun tearDown() {
        clients().values.forEach { runCatching { it.stop() } }
        clients().clear()
        setRuntime("multiVault", null)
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
        val user = "r4" + java.lang.Long.toString(rnd.nextLong() and 0xffffffffffL, 36)
        val pw = JmpCreds.password(rnd)
        SmackJmpRegistrar(null).register("lines.test", user, pw, net)
        return JmpAccount("$user@lines.test", pw)
    }

    /** Changes the account password on the server, as the owner's Stop sharing does. */
    /** Changes the account password on the server, as the owner's Stop sharing does (from a separate owner client). */
    private fun rotate(acc: JmpAccount, newPw: String) {
        val v = JmpVault(Files.createTempDirectory("kl240r4owner").toFile(), SoftWrapper())
        v.saveAccount(acc)
        val o = JmpClient(SmackJmpTransport(null) { "owner001" }, v, CoroutineScope(SupervisorJob() + Dispatchers.IO), Dispatchers.IO, { true })
            .also { it.externalKeepAlive = true }
        try {
            o.start(net)
            until("owner online") { o.status.value == JmpClient.Status.ONLINE }
            assertEquals(JmpClient.PasswordChangeResult.DONE, kotlinx.coroutines.runBlocking { o.changePassword(newPw) })
        } finally { o.stop() }
    }

    private fun invite(acc: JmpAccount, pw: String) = JmpSharedLine.decode(JmpSharedLine.encode(SharedLineInvite(acc.bareJid, pw, "+15555550142", "Desk")))!!

    /** The joined phone holds [acc] with password [savedPw]; returns its line. */
    private fun savedLine(acc: JmpAccount, savedPw: String) = mv.addLine(JmpAccount(acc.jid, savedPw), "+15555550142", "Desk").also { client(it.id) }

    // ---- item 1: a phone kicked off (BAD_LOGIN) opens the owner's new code ----

    @Test fun bad_login_phone_replacing_with_the_new_code_is_reported_replaced() {
        val acc = newLine()
        val newPw = JmpCreds.password(rnd)
        val line = savedLine(acc, acc.password)
        val c = client(line.id)
        c.start(net)
        rotate(acc, newPw)   // owner stops sharing: the old password dies
        c.stop(); c.start(net)
        until("joined phone hits BAD_LOGIN") { c.status.value == JmpClient.Status.BAD_LOGIN }
        val r = JmpRuntime.replaceFromCode(ctx, invite(acc, newPw))
        assertEquals("valid new code must be reported replaced", JmpRuntime.ReplaceResult.REPLACED, r)
        assertEquals(newPw, mv.vaultFor(line.id).account()!!.password)
        assertNull(mv.vaultFor(line.id).candidate())
    }

    @Test fun stale_signed_out_or_locked_is_not_read_as_the_answer() {
        for (stale in listOf(JmpClient.Status.SIGNED_OUT, JmpClient.Status.LOCKED)) {
            val acc = newLine()
            val other = JmpCreds.password(rnd)
            val line = savedLine(acc, other)   // saved sign-in differs from the code, so the code is tried as a candidate
            val c = client(line.id)
            JmpClient::class.java.getDeclaredField("_status").apply { isAccessible = true }
                .let { (it.get(c) as kotlinx.coroutines.flow.MutableStateFlow<JmpClient.Status>).value = stale }
            val r = JmpRuntime.replaceFromCode(ctx, invite(acc, acc.password))
            assertEquals("stale $stale", JmpRuntime.ReplaceResult.REPLACED, r)
            assertEquals(acc.password, mv.vaultFor(line.id).account()!!.password)
        }
    }

    // ---- item 2: refused and not checked are distinct; the candidate is kept and retried ----

    @Test fun refused_code_is_refused_and_offline_code_is_not_checked_then_retried_when_back_online_and_after_restart() {
        val acc = newLine()
        val line = savedLine(acc, acc.password)
        val c = client(line.id)
        c.start(net)
        until("online") { c.status.value == JmpClient.Status.ONLINE }
        // refused: a dead password
        assertEquals(JmpRuntime.ReplaceResult.REFUSED, JmpRuntime.replaceFromCode(ctx, invite(acc, "dead-" + JmpCreds.password(rnd))))
        assertEquals(acc.password, mv.vaultFor(line.id).account()!!.password)
        assertNull("refused candidate dropped", mv.vaultFor(line.id).candidate())

        // not checked: the phone is offline (no route: a SOCKS proxy on a closed port)
        val ownerNew = JmpCreds.password(rnd)
        rotate(acc, ownerNew)
        offline(line.id)
        c.stop()
        val r = JmpRuntime.replaceFromCode(ctx, invite(acc, ownerNew), waitMs = 3_000L)
        assertEquals(JmpRuntime.ReplaceResult.NOT_CHECKED, r)
        assertEquals("saved sign-in kept", acc.password, mv.vaultFor(line.id).account()!!.password)
        assertEquals("candidate kept", ownerNew, mv.vaultFor(line.id).candidate()!!.password)

        // app restart while still offline, then back online: the kept candidate is tried and becomes the saved sign-in
        freshRuntime(dir, wrapper)
        online(line.id)
        val c2 = client(line.id)
        assertEquals("candidate survives the restart", ownerNew, mv.vaultFor(line.id).candidate()!!.password)
        c2.start(net)
        until("candidate signed in after restart") { c2.status.value == JmpClient.Status.ONLINE && mv.vaultFor(line.id).account()!!.password == ownerNew && mv.vaultFor(line.id).candidate() == null }
        assertNull(mv.vaultFor(line.id).candidate())
    }

    @Test fun not_checked_candidate_is_retried_when_the_phone_comes_back_online_without_restart() {
        val acc = newLine()
        val line = savedLine(acc, acc.password)
        val c = client(line.id)
        val ownerNew = JmpCreds.password(rnd)
        rotate(acc, ownerNew)
        offline(line.id)
        assertEquals(JmpRuntime.ReplaceResult.NOT_CHECKED, JmpRuntime.replaceFromCode(ctx, invite(acc, ownerNew), waitMs = 3_000L))
        assertEquals(ownerNew, mv.vaultFor(line.id).candidate()!!.password)
        online(line.id)
        c.start(net)   // back online: the connect loop runs again
        until("candidate signed in once online") { c.status.value == JmpClient.Status.ONLINE && mv.vaultFor(line.id).account()!!.password == ownerNew && mv.vaultFor(line.id).candidate() == null }
    }

    @Test fun same_password_code_is_same_and_success_is_replaced() {
        val acc = newLine()
        val line = savedLine(acc, acc.password)
        assertEquals(JmpRuntime.ReplaceResult.SAME, JmpRuntime.replaceFromCode(ctx, invite(acc, acc.password)))
        val newPw = JmpCreds.password(rnd)
        rotate(acc, newPw)
        assertEquals(JmpRuntime.ReplaceResult.REPLACED, JmpRuntime.replaceFromCode(ctx, invite(acc, newPw)))
        assertEquals(newPw, mv.vaultFor(line.id).account()!!.password)
    }
}
