package pc.android.bridges

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.whatsapp.WhatsAppConnector
import pc.android.bridges.whatsapp.WhatsAppEngine
import pc.android.bridges.whatsapp.WhatsAppEngineFactory
import pc.android.bridges.whatsapp.WhatsAppEventListener
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgePairingEvent
import pc.bridge.api.BridgeResult
import pc.bridge.api.MessageDeliveryStatus
import java.io.File
import java.nio.file.Files
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class WhatsAppConnectorTest {

    /**
     * Simulates the AES-256-XTS encrypted SQLite engine on JVM: encrypts persisted state with the
     * supplied 32-byte key on every write so zero plaintext bytes ever touch disk, and every write
     * is immediately durable across a simulated process kill.
     */
    private class FakeEncryptedWhatsAppEngine(
        val dbPath: String,
        dbKey: ByteArray,
        val listener: WhatsAppEventListener,
    ) : WhatsAppEngine {
        private val key = dbKey.copyOf().also { require(it.size == 32) { "32-byte key required" } }
        private val cipher = AesGcmBridgeCipher(key)
        var proxySet: String = ""
        var loggedIn: Boolean = false
        var connected: Boolean = false
        var unlinked: Boolean = false
        var closed: Boolean = false
        var pairingStarted: Boolean = false
        var lastPhoneForCode: String? = null
        var ratchetState: String = "initial"
        var sentTexts = mutableListOf<Pair<String, String>>()
        var sentImages = mutableListOf<Triple<String, ByteArray, String>>()
        var sentVoices = mutableListOf<Triple<String, ByteArray, Int>>()
        var markedReads = mutableListOf<Pair<String, String>>()
        var groupsJson: String = """[{"jid":"1203630001@g.us","name":"Family Chat"}]"""

        init {
            val f = File(dbPath)
            if (f.exists() && f.length() > 0L) {
                val plain = String(cipher.decrypt(f.readBytes()), Charsets.UTF_8)
                if (plain.startsWith("LOGGED_IN:")) {
                    loggedIn = true
                    ratchetState = plain.removePrefix("LOGGED_IN:")
                }
            }
        }

        private fun persistEncryptedState(tag: String) {
            File(dbPath).writeBytes(cipher.encrypt(tag.toByteArray(Charsets.UTF_8)))
        }

        fun advanceRatchetDurable(newState: String) {
            ratchetState = newState
            persistEncryptedState("LOGGED_IN:$newState")
        }

        override fun setProxy(proxyUrl: String) { proxySet = proxyUrl }
        override fun isLoggedIn(): Boolean = loggedIn
        override fun ownJid(): String = if (loggedIn) "15550001111@s.whatsapp.net" else ""

        override fun startQrPairing() {
            pairingStarted = true
            persistEncryptedState("PAIRING:qr")
            listener.onEventJson("""{"type":"qr","code":"2@fake-qr-token-001","timeoutSec":60}""")
        }

        override fun requestPairingCode(phoneNumber: String): String {
            lastPhoneForCode = phoneNumber
            persistEncryptedState("PAIRING:code")
            return "ABCD-1234"
        }

        override fun cancelPairing() { pairingStarted = false }
        override fun connect() {
            connected = true
            listener.onEventJson("""{"type":"connected"}""")
        }
        override fun disconnect() { connected = false }
        override fun logout() {
            loggedIn = false
            connected = false
            unlinked = true
        }
        override fun checkpoint() {}
        override fun close() { closed = true }

        override fun sendText(chatJid: String, text: String): String {
            sentTexts.add(chatJid to text)
            advanceRatchetDurable("ratchet-after-text-${sentTexts.size}")
            return """{"id":"out-txt-${sentTexts.size}","timestampMs":1700000001000}"""
        }

        override fun sendImage(chatJid: String, data: ByteArray, mimeType: String, caption: String): String {
            sentImages.add(Triple(chatJid, data, caption))
            return """{"id":"out-img-${sentImages.size}","timestampMs":1700000002000}"""
        }

        override fun sendVoice(chatJid: String, data: ByteArray, mimeType: String, durationSec: Int): String {
            sentVoices.add(Triple(chatJid, data, durationSec))
            return """{"id":"out-voice-${sentVoices.size}","timestampMs":1700000003000}"""
        }

        override fun markRead(chatJid: String, senderJid: String, idsCsv: String) {
            markedReads.add(chatJid to idsCsv)
        }

        override fun listGroupsJson(): String = groupsJson

        fun simulatePairSuccess() {
            loggedIn = true
            advanceRatchetDurable("ratchet-paired-v1")
            listener.onEventJson("""{"type":"pair_success","jid":"15550001111@s.whatsapp.net"}""")
            listener.onEventJson("""{"type":"connected"}""")
        }
    }

    private fun newStore(): EncryptedBridgeStore {
        val dir = Files.createTempDirectory("kl-wa-store-test").toFile()
        return EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 0x42 }))
    }

    private fun newAccount(useTor: Boolean = true) = BridgeAccount(
        id = WhatsAppConnector.DEFAULT_ACCOUNT_ID,
        kind = BridgeKind.WHATSAPP,
        label = "WhatsApp",
        endpoint = "",
        useTorProxy = useTor,
        createdAtMs = 1700000000000L,
    )

    private fun assertNoPlaintextInDir(dir: File, forbidden: List<String>) {
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val raw = String(f.readBytes(), Charsets.ISO_8859_1)
            forbidden.forEach { needle ->
                assertFalse("Plaintext '$needle' leaked into ${f.name}", raw.contains(needle))
            }
        }
    }

    @Test
    fun torProxyIsStrictlyEnforcedAndNeverSilentlyBypassed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work").toFile()
        var engineOpened = false
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, key, listener ->
                engineOpened = true
                FakeEncryptedWhatsAppEngine(path, key, listener)
            },
            ioDispatcher = dispatcher,
        )

        val qrRes = connector.startQrPairing(newAccount(useTor = true), socksProxy = null)
        assertTrue(qrRes is BridgeResult.Err)
        assertTrue((qrRes as BridgeResult.Err).error is BridgeError.ProxyUnavailable)
        assertFalse("Engine must not open when Tor is required but unavailable", engineOpened)

        val codeRes = connector.requestPairingCode(newAccount(useTor = true), "+15551234567", socksProxy = null)
        assertTrue(codeRes is BridgeResult.Err)
        assertTrue((codeRes as BridgeResult.Err).error is BridgeError.ProxyUnavailable)
        assertFalse(engineOpened)
    }

    @Test
    fun sessionStaysEncryptedAtRestAndNewestRatchetSurvivesSimulatedKill() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storeDir = Files.createTempDirectory("kl-wa-kill-store").toFile()
        val store = EncryptedBridgeStore(storeDir, AesGcmBridgeCipher(ByteArray(32) { 0x33 }))
        val workDir = Files.createTempDirectory("kl-wa-kill-work").toFile()

        var eng1: FakeEncryptedWhatsAppEngine? = null
        val connector1 = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, key, listener ->
                FakeEncryptedWhatsAppEngine(path, key, listener).also { eng1 = it }
            },
            ioDispatcher = dispatcher,
        )

        // Pair and advance Signal-protocol ratchet state
        assertTrue(connector1.startQrPairing(newAccount(useTor = false), null) is BridgeResult.Ok)
        eng1!!.simulatePairSuccess()
        eng1!!.advanceRatchetDurable("ratchet-epoch-42-secret")
        advanceUntilIdle()

        // 1. While connected: ZERO plaintext bytes on disk in either workDir or storeDir
        assertNoPlaintextInDir(workDir, listOf("SQLite format 3", "LOGGED_IN:", "ratchet-epoch-42-secret"))
        assertNoPlaintextInDir(storeDir, listOf("SQLite format 3", "ratchet-epoch-42-secret"))

        // 2. Simulated process kill: drop connector1 WITHOUT calling disconnect()!
        // Still zero plaintext bytes on disk
        assertNoPlaintextInDir(workDir, listOf("SQLite format 3", "LOGGED_IN:", "ratchet-epoch-42-secret"))

        // 3. New connector instance starts fresh after simulated kill and recovers newest ratchet state!
        var eng2: FakeEncryptedWhatsAppEngine? = null
        val connector2 = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, key, listener ->
                FakeEncryptedWhatsAppEngine(path, key, listener).also { eng2 = it }
            },
            ioDispatcher = dispatcher,
        )
        val savedAcc = store.loadAccounts().first { it.kind == BridgeKind.WHATSAPP }
        assertTrue(connector2.connect(savedAcc, "", null) is BridgeResult.Ok)
        advanceUntilIdle()
        assertEquals("ratchet-epoch-42-secret", eng2!!.ratchetState)

        // 4. Unlink removes encrypted DB file and session key completely
        assertTrue(connector2.unlink() is BridgeResult.Ok)
        assertFalse(connector2.encryptedDbFile(savedAcc.id).exists())
        assertNull(store.loadSessionBlob(savedAcc.id))
        assertNoPlaintextInDir(workDir, listOf("SQLite format 3", "ratchet-epoch-42-secret"))
    }

    @Test
    fun qrPairingThroughTorAndFullMessagingLifecycle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work").toFile()
        var activeEngine: FakeEncryptedWhatsAppEngine? = null
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, key, listener ->
                FakeEncryptedWhatsAppEngine(path, key, listener).also { activeEngine = it }
            },
            ioDispatcher = dispatcher,
        )

        val events = mutableListOf<BridgeEvent>()
        val collectJob = launch { connector.events.collect { events.add(it) } }

        val startRes = connector.startQrPairing(newAccount(useTor = true), socksProxy = "127.0.0.1" to 9050)
        assertTrue(startRes is BridgeResult.Ok)
        advanceUntilIdle()
        assertEquals("socks5://127.0.0.1:9050", activeEngine!!.proxySet)
        assertTrue(events.any { it is BridgeEvent.PairingUpdated && it.pairing is BridgePairingEvent.QrCode })

        activeEngine!!.simulatePairSuccess()
        advanceUntilIdle()
        assertTrue(connector.state.value is BridgeConnectionState.Connected)
        assertEquals(32, store.loadSessionBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID)?.size)

        val chatsRes = connector.listChats()
        assertTrue(chatsRes is BridgeResult.Ok)
        assertTrue((chatsRes as BridgeResult.Ok).value.any { it.id == "1203630001@g.us" && it.isGroup })

        val dmJid = "15559998888@s.whatsapp.net"
        val txtRes = connector.sendMessage(dmJid, "Hello on WhatsApp")
        assertTrue(txtRes is BridgeResult.Ok)
        val sentTxt = (txtRes as BridgeResult.Ok).value

        val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0x03)
        val imgRes = connector.sendImage(dmJid, imgBytes, "image/jpeg", "Sunset")
        assertTrue(imgRes is BridgeResult.Ok)
        val sentImg = (imgRes as BridgeResult.Ok).value
        assertArrayEquals(imgBytes, store.loadMediaBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID, sentImg.mediaId!!))

        val voiceBytes = byteArrayOf(0x4F, 0x67, 0x67, 0x53, 0x00, 0x02)
        val voiceRes = connector.sendVoice(dmJid, voiceBytes, "audio/ogg; codecs=opus", durationSec = 9)
        assertTrue(voiceRes is BridgeResult.Ok)
        val sentVoice = (voiceRes as BridgeResult.Ok).value
        assertArrayEquals(voiceBytes, store.loadMediaBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID, sentVoice.mediaId!!))

        activeEngine!!.listener.onEventJson(
            """{"type":"receipt","chatJid":"$dmJid","status":"DELIVERED","messageIds":["${sentTxt.id}"]}""",
        )
        activeEngine!!.listener.onEventJson(
            """{"type":"receipt","chatJid":"$dmJid","status":"READ","messageIds":["${sentTxt.id}"]}""",
        )
        advanceUntilIdle()
        assertEquals(
            MessageDeliveryStatus.READ,
            store.loadMessages(WhatsAppConnector.DEFAULT_ACCOUNT_ID, dmJid).first { it.id == sentTxt.id }.status,
        )

        val inImgB64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        activeEngine!!.listener.onEventJson(
            """{"type":"message","id":"in-1","chatJid":"$dmJid","senderName":"Sam","isFromMe":false,"isGroup":false,"timestampMs":1700000005000,"body":"Look","mediaKind":"image","mediaMimeType":"image/jpeg","mediaB64":"$inImgB64"}""",
        )
        advanceUntilIdle()
        assertTrue(connector.markRead(dmJid, listOf("in-1")) is BridgeResult.Ok)

        connector.disconnect()
        assertTrue(connector.reconnect() is BridgeResult.Ok)
        advanceUntilIdle()
        assertTrue(connector.state.value is BridgeConnectionState.Connected)

        assertTrue(connector.unlink() is BridgeResult.Ok)
        assertNull(store.loadSessionBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID))
        assertTrue(store.loadAccounts().isEmpty())

        collectJob.cancel()
    }

    @Test
    fun phonePairingCodeNormalizesAndValidatesPhoneNumber() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work-code").toFile()
        var eng: FakeEncryptedWhatsAppEngine? = null
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, key, listener ->
                FakeEncryptedWhatsAppEngine(path, key, listener).also { eng = it }
            },
            ioDispatcher = dispatcher,
        )

        val badRes = connector.requestPairingCode(newAccount(useTor = false), "123", socksProxy = null)
        assertTrue(badRes is BridgeResult.Err)
        assertTrue((badRes as BridgeResult.Err).error is BridgeError.InvalidConfig)

        val okRes = connector.requestPairingCode(newAccount(useTor = false), "+1 (555) 123-4567", socksProxy = null)
        assertTrue(okRes is BridgeResult.Ok)
        assertEquals("ABCD-1234", (okRes as BridgeResult.Ok).value)
        assertEquals("15551234567", eng!!.lastPhoneForCode)
    }
}
