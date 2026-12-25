package pc.android.bridges

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.signal.SignalConnector
import pc.android.bridges.signal.SignalEngine
import pc.android.bridges.signal.SignalEngineFactory
import pc.android.bridges.signal.SignalEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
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
class SignalConnectorTest {

    private class FakeEncryptedSignalEngine(
        val dbPath: String,
        dbKey: ByteArray,
        val proxyUrl: String,
        val listener: SignalEventListener,
    ) : SignalEngine {
        private val cipher = AesGcmBridgeCipher(dbKey.copyOf().also { require(it.size == 32) })
        var ratchetState: String = "init"
        var sentTexts = mutableListOf<Triple<String, Boolean, String>>()
        var sentAttachments = mutableListOf<Triple<String, Boolean, Boolean>>()
        var markedReads = mutableListOf<Pair<String, String>>()
        var lookupResult: String = "{\"notFound\":true}"

        init {
            val f = File(dbPath)
            if (f.exists() && f.length() > 0L) {
                val plain = String(cipher.decrypt(f.readBytes()), Charsets.UTF_8)
                if (plain.startsWith("LINKED:")) ratchetState = plain.removePrefix("LINKED:")
            }
        }

        private fun persist(tag: String) {
            File(dbPath).writeBytes(cipher.encrypt(tag.toByteArray(Charsets.UTF_8)))
        }

        fun advanceRatchet(state: String) {
            ratchetState = state
            persist("LINKED:$state")
        }

        override fun startQrPairing(deviceName: String) {
            persist("PAIRING")
            listener.onEventJson("""{"type":"qr","code":"sgnl://linkdevice?uuid=fake&pub_key=fake","timeoutSec":180}""")
        }

        override fun connect() {
            listener.onEventJson("""{"type":"connected"}""")
        }

        override fun sendText(recipientId: String, isGroup: Boolean, text: String): String {
            sentTexts.add(Triple(recipientId, isGroup, text))
            advanceRatchet("sig-ratchet-${sentTexts.size}")
            return """{"id":"sig-out-${sentTexts.size}","timestampMs":1700000010000}"""
        }

        override fun sendAttachment(
            recipientId: String,
            isGroup: Boolean,
            data: ByteArray,
            mimeType: String,
            caption: String,
            isVoice: Boolean,
            durationSec: Int,
        ): String {
            sentAttachments.add(Triple(recipientId, isGroup, isVoice))
            return """{"id":"sig-att-${sentAttachments.size}","timestampMs":1700000011000}"""
        }

        override fun lookupPhone(phoneNumber: String): String = lookupResult

        override fun markRead(recipientId: String, idsCsv: String) {
            markedReads.add(recipientId to idsCsv)
        }

        override fun close() {}

        fun simulatePairSuccess() {
            advanceRatchet("sig-paired-v1")
            listener.onEventJson("""{"type":"pair_success","id":"11111111-2222-3333-4444-555555555555"}""")
            listener.onEventJson("""{"type":"connected"}""")
        }
    }

    private fun newAccount(useTor: Boolean = true) = BridgeAccount(
        id = SignalConnector.DEFAULT_ACCOUNT_ID,
        kind = BridgeKind.SIGNAL,
        label = "Signal",
        endpoint = "",
        useTorProxy = useTor,
        createdAtMs = 1700000000000L,
    )

    @Test
    fun torProxyIsStrictlyEnforcedAndPhoneCodeIsUnsupported() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = EncryptedBridgeStore(Files.createTempDirectory("kl-sig-tor").toFile(), AesGcmBridgeCipher(ByteArray(32) { 1 }))
        var opened = false
        val connector = SignalConnector(
            store = store,
            workDir = Files.createTempDirectory("kl-sig-work").toFile(),
            engineFactory = SignalEngineFactory { p, k, pr, l -> opened = true; FakeEncryptedSignalEngine(p, k, pr, l) },
            ioDispatcher = dispatcher,
        )

        val res = connector.startQrPairing(newAccount(useTor = true), socksProxy = null)
        assertTrue(res is BridgeResult.Err)
        assertTrue((res as BridgeResult.Err).error is BridgeError.ProxyUnavailable)
        assertFalse(opened)

        val codeRes = connector.requestPairingCode(newAccount(useTor = false), "+15551234567", null)
        assertTrue(codeRes is BridgeResult.Err)
        assertTrue((codeRes as BridgeResult.Err).error is BridgeError.Unsupported)
    }

    @Test
    fun torOnRefusesSignalEvenWhenSocksProxyIsReady() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = EncryptedBridgeStore(Files.createTempDirectory("kl-sig-tor2").toFile(), AesGcmBridgeCipher(ByteArray(32) { 2 }))
        var opened = 0
        val connector = SignalConnector(
            store = store,
            workDir = Files.createTempDirectory("kl-sig-work2").toFile(),
            engineFactory = SignalEngineFactory { p, k, pr, l -> opened++; FakeEncryptedSignalEngine(p, k, pr, l) },
            ioDispatcher = dispatcher,
        )
        val pair = connector.startQrPairing(newAccount(useTor = true), "127.0.0.1" to 9050)
        assertTrue(pair is BridgeResult.Err)
        assertEquals(SignalConnector.TOR_UNSUPPORTED, ((pair as BridgeResult.Err).error as BridgeError.ProxyUnavailable).userMessage)
        store.saveAccount(newAccount(useTor = true), secret = "")
        val conn = connector.connect(newAccount(useTor = true), secret = "", socksProxy = "127.0.0.1" to 9050)
        assertTrue(conn is BridgeResult.Err)
        assertEquals(0, opened)
        assertTrue(connector.state.value is BridgeConnectionState.Error)
    }

    @Test
    fun qrLinkingEncryptedAtRestCrashRecoveryAndMessagingLifecycle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storeDir = Files.createTempDirectory("kl-sig-store").toFile()
        val store = EncryptedBridgeStore(storeDir, AesGcmBridgeCipher(ByteArray(32) { 0x66 }))
        val workDir = Files.createTempDirectory("kl-sig-work").toFile()
        var eng1: FakeEncryptedSignalEngine? = null
        val connector = SignalConnector(
            store = store,
            workDir = workDir,
            engineFactory = SignalEngineFactory { p, k, pr, l -> FakeEncryptedSignalEngine(p, k, pr, l).also { eng1 = it } },
            ioDispatcher = dispatcher,
        )

        val events = mutableListOf<BridgeEvent>()
        val job = launch { connector.events.collect { events.add(it) } }

        assertTrue(connector.startQrPairing(newAccount(useTor = false), null) is BridgeResult.Ok)
        advanceUntilIdle()
        assertEquals("", eng1!!.proxyUrl)
        assertTrue(events.any { it is BridgeEvent.PairingUpdated && it.pairing is BridgePairingEvent.QrCode })

        eng1!!.simulatePairSuccess()
        eng1!!.advanceRatchet("sig-ratchet-epoch-77-secret")
        advanceUntilIdle()
        assertTrue(connector.state.value is BridgeConnectionState.Connected)

        // Fake engine stores AES-GCM blobs; check the test marker and plain SQLite header are absent
        workDir.walkTopDown().filter { it.isFile }.forEach { f ->
            val raw = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse(raw.contains("sig-ratchet-epoch-77-secret"))
            assertFalse(raw.contains("SQLite format 3"))
        }

        // Send 1:1 text, group text, picture, and voice message
        val peer = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val sentTxt = (connector.sendMessage(peer, "Hi on Signal") as BridgeResult.Ok).value
        assertTrue(connector.sendMessage("group:001122334455", "Hi group") is BridgeResult.Ok)
        val img = (connector.sendImage(peer, byteArrayOf(1, 2, 3), "image/jpeg", "Photo") as BridgeResult.Ok).value
        assertEquals(BridgeMediaKind.IMAGE, img.mediaKind)
        assertArrayEquals(byteArrayOf(1, 2, 3), store.loadMediaBlob(SignalConnector.DEFAULT_ACCOUNT_ID, img.mediaId!!))
        val voice = (connector.sendVoice(peer, byteArrayOf(4, 5, 6), "audio/aac", 6) as BridgeResult.Ok).value
        assertEquals(BridgeMediaKind.VOICE, voice.mediaKind)

        // Delivery & read receipts
        eng1!!.listener.onEventJson("""{"type":"receipt","chatId":"$peer","status":"READ","messageIds":["${sentTxt.id}"]}""")
        advanceUntilIdle()
        assertEquals(MessageDeliveryStatus.READ, store.loadMessages(SignalConnector.DEFAULT_ACCOUNT_ID, peer).first { it.id == sentTxt.id }.status)

        // Incoming picture
        val b64 = Base64.getEncoder().encodeToString(byteArrayOf(7, 8, 9))
        eng1!!.listener.onEventJson("""{"type":"message","id":"sig-in-1","chatId":"$peer","senderId":"$peer","isFromMe":false,"isGroup":false,"timestampMs":1700000012000,"body":"Pic","mediaKind":"image","mediaMimeType":"image/jpeg","mediaB64":"$b64"}""")
        advanceUntilIdle()
        assertTrue(connector.markRead(peer, listOf("sig-in-1")) is BridgeResult.Ok)

        // Simulate abrupt kill (drop connector without disconnect) and verify newest state survives
        var eng2: FakeEncryptedSignalEngine? = null
        val connector2 = SignalConnector(
            store = store,
            workDir = workDir,
            engineFactory = SignalEngineFactory { p, k, pr, l -> FakeEncryptedSignalEngine(p, k, pr, l).also { eng2 = it } },
            ioDispatcher = dispatcher,
        )
        val savedAcc = store.loadAccounts().first { it.kind == BridgeKind.SIGNAL }
        // Signal refuses any SOCKS proxy (Tor block), so recovery reconnects with Tor off, as the app does.
        assertFalse(savedAcc.useTorProxy)
        assertTrue(connector2.connect(savedAcc, "", null) is BridgeResult.Ok)
        advanceUntilIdle()
        assertEquals("sig-ratchet-2", eng2!!.ratchetState)

        // Unlink wipes encrypted DB and key
        assertTrue(connector2.unlink() is BridgeResult.Ok)
        assertFalse(connector2.encryptedDbFile(savedAcc.id).exists())
        assertNull(store.loadSessionBlob(savedAcc.id))

        job.cancel()
    }
}
