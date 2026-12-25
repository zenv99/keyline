package pc.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
import pc.identity.SeedWrapper
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 2.2.41 end-to-end messaging test on the real local Prosody XMPP server (127.0.0.1:5222).
 * Uses real SmackJmpTransport, JmpClient, JmpVault, and a stand-in cheogram.com gateway account on Prosody.
 * Skipped when no local XMPP server is listening on 127.0.0.1:5222 or KL_PROSODY_CERT is unset.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline241LocalServerMediaTest {

    private object PlainWrapper : SeedWrapper {
        override val hardwareBacked = false
        override val strongBox = false
        override fun wrap(plain: ByteArray): ByteArray = plain
        override fun unwrap(blob: ByteArray): ByteArray = blob
    }

    private object LoopbackDns : DNSResolver(false) {
        override fun lookupSrvRecords0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableCollection<SRV> = mutableListOf()
        override fun lookupHostAddress0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: ConnectionConfiguration.DnssecMode): MutableList<InetAddress> =
            mutableListOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    }

    private val closers = mutableListOf<() -> Unit>()
    private var savedProps: Map<String, String?> = emptyMap()
    private var savedDns: DNSResolver? = null
    private var started = false

    private fun serverUp(): Boolean = runCatching { java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5222), 500); true } }.getOrDefault(false)

    private fun resetDefaultTrust() = runCatching {
        val p = Class.forName("org.conscrypt.SSLParametersImpl")
        for (n in listOf("defaultX509TrustManager", "defaultParameters")) p.getDeclaredField(n).apply { isAccessible = true }.set(null, null)
    }

    @Before fun setUp() {
        assumeTrue("no local XMPP server on 127.0.0.1:5222", serverUp())
        val trustPath = System.getenv("KL_LOCAL_XMPP_TRUST")?.takeIf { it.isNotBlank() }
        assumeTrue("KL_LOCAL_XMPP_TRUST env var not set", trustPath != null && File(trustPath).exists())
        savedProps = mapOf(
            "javax.net.ssl.trustStore" to System.getProperty("javax.net.ssl.trustStore"),
            "javax.net.ssl.trustStoreType" to System.getProperty("javax.net.ssl.trustStoreType"),
            "javax.net.ssl.trustStorePassword" to System.getProperty("javax.net.ssl.trustStorePassword"),
        )
        System.setProperty("javax.net.ssl.trustStore", trustPath!!)
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit")
        resetDefaultTrust()
        JmpConnect.systemResolve = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        SmackJmpTransport.setup(null)
        savedDns = DNSUtil.getDNSResolver()
        DNSUtil.setDNSResolver(LoopbackDns)
        started = true
    }

    @After fun tearDown() {
        if (!started) return
        closers.asReversed().forEach { runCatching { it() } }
        closers.clear()
        savedDns?.let { DNSUtil.setDNSResolver(it) }
        JmpConnect.systemResolve = { h -> InetAddress.getAllByName(h).toList() }
        for ((k, v) in savedProps) if (v == null) System.clearProperty(k) else System.setProperty(k, v)
        resetDefaultTrust()
    }

    private fun registerAccount(user: String, domain: String, pw: String): JmpAccount {
        SmackJmpRegistrar(null).register(domain, user, pw, JmpNet())
        return JmpAccount("$user@$domain", pw)
    }

    @Test fun real_prosody_oob_media_and_receipt_roundtrip() = runBlocking {
        val suffix = (System.nanoTime() and 0xFFFFFF).toString(16)
        val userAcc = registerAccount("u$suffix", "lines.test", "pw-$suffix")
        val gwNum = "+1555010" + String.format("%04d", (System.nanoTime() % 9000 + 1000).toInt())
        val gwAcc = registerAccount(gwNum, "cheogram.com", "gwpw-$suffix")

        val gwReceived = CopyOnWriteArrayList<Triple<String, String?, String?>>()
        val gwTransport = SmackJmpTransport(null) { "gw" }
        gwTransport.listener = object : JmpTransport.Listener {
            override fun onConnected(resumed: Boolean) {}
            override fun onDisconnected(error: Throwable?) {}
            override fun onMessage(fromJid: String, body: String, stanzaId: String?) {}
            override fun onAcked(stanzaId: String) {}
            override fun onSendError(stanzaId: String, condition: String?) {}
            override fun onMediaMessage(fromJid: String, body: String?, oobUrl: String?, oobDesc: String?, subject: String?, stanzaId: String?, mimeHint: String?, sizeHint: Long, nameHint: String?, isGroup: Boolean, groupAddresses: List<String>) {
                gwReceived += Triple(fromJid, body, oobUrl)
                // Gateway sends XEP-0184 delivery receipt back over real XMPP!
                if (stanzaId != null) {
                    gwTransport.sendElement(fromJid, "<received xmlns='urn:xmpp:receipts' id='$stanzaId'/>", "rcpt-$stanzaId")
                }
            }
        }
        gwTransport.connect(gwAcc, JmpNet())
        closers += { gwTransport.disconnect() }

        val dir = Files.createTempDirectory("kl241-e2e").toFile()
        val vault = JmpVault(dir, PlainWrapper).apply { saveAccount(userAcc) }
        val userTransport = SmackJmpTransport(null) { "phone" }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val client = JmpClient(userTransport, vault, scope, Dispatchers.IO, { true })
        userTransport.listener = client
        userTransport.connect(userAcc, JmpNet())
        closers += { userTransport.disconnect() }

        // 1. User sends a real text over Prosody -> gateway receives it and replies with XEP-0184 receipt -> DELIVERED!
        val sent = client.send(gwNum, "Hello over local Prosody")!!
        var delivered = false
        for (i in 0 until 40) {
            if (client.texts.value.firstOrNull { it.id == sent.id }?.state == JmpText.State.DELIVERED) { delivered = true; break }
            delay(150)
        }
        assertTrue("Expected DELIVERED via real XEP-0184 receipt over Prosody", delivered)

        // 2. Gateway sends a real OOB picture stanza over Prosody -> client receives it with media.url!
        val picUrl = "https://jmp.chat/media/e2e-pic.jpg"
        gwTransport.sendMedia(userAcc.bareJid, picUrl, picUrl, "gw-pic-1")
        var gotPic = false
        for (i in 0 until 40) {
            val item = client.texts.value.firstOrNull { it.id == "gw-pic-1" }
            if (item?.media?.kind == JmpMedia.Kind.IMAGE && item.media?.url == picUrl) { gotPic = true; break }
            delay(150)
        }
        assertTrue("Expected incoming OOB picture stanza over real Prosody", gotPic)
    }
}
