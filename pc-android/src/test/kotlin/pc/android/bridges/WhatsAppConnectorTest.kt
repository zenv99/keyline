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

    private class FakeWhatsAppEngine(
        val dbPath: String,
        val listener: WhatsAppEventListener,
    ) : WhatsAppEngine {
        var proxySet: String = ""
        var loggedIn: Boolean = false
        var connected: Boolean = false
        var unlinked: Boolean = false
        var closed: Boolean = false
        var pairingStarted: Boolean = false
        var lastPhoneForCode: String? = null
        var sentTexts = mutableListOf<Pair<String, String>>()
        var sentImages = mutableListOf<Triple<String, ByteArray, String>>()
        var sentVoices = mutableListOf<Triple<String, ByteArray, Int>>()
        var markedReads = mutableListOf<Pair<String, String>>()
        var groupsJson: String = """[{"jid":"1203630001@g.us","name":"Family Chat"}]"""

        init {
            val f = File(dbPath)
            if (f.exists() && f.readBytes().isNotEmpty()) {
                loggedIn = true
            }
        }

        override fun setProxy(proxyUrl: String) { proxySet = proxyUrl }
        override fun isLoggedIn(): Boolean = loggedIn
        override fun ownJid(): String = if (loggedIn) "15550001111@s.whatsapp.net" else ""

        override fun startQrPairing() {
            pairingStarted = true
            File(dbPath).writeText("fake-wa-session-sqlite-v1")
            listener.onEventJson("""{"type":"qr","code":"2@fake-qr-token-001","timeoutSec":60}""")
        }

        override fun requestPairingCode(phoneNumber: String): String {
            lastPhoneForCode = phoneNumber
            File(dbPath).writeText("fake-wa-session-sqlite-v1")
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
        override fun checkpoint() {
            if (loggedIn) File(dbPath).writeText("fake-wa-session-sqlite-checkpointed")
        }
        override fun close() { closed = true }

        override fun sendText(chatJid: String, text: String): String {
            sentTexts.add(chatJid to text)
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
            File(dbPath).writeText("fake-wa-session-sqlite-paired")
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

    @Test
    fun torProxyIsStrictlyEnforcedAndNeverSilentlyBypassed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work").toFile()
        var engineOpened = false
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, listener ->
                engineOpened = true
                FakeWhatsAppEngine(path, listener)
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
    fun qrPairingThroughTorAndFullMessagingLifecycle() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work").toFile()
        var activeEngine: FakeWhatsAppEngine? = null
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, listener ->
                FakeWhatsAppEngine(path, listener).also { activeEngine = it }
            },
            ioDispatcher = dispatcher,
        )

        val events = mutableListOf<BridgeEvent>()
        val collectJob = launch { connector.events.collect { events.add(it) } }

        // 1. Start QR pairing with Tor SOCKS5 proxy
        val startRes = connector.startQrPairing(newAccount(useTor = true), socksProxy = "127.0.0.1" to 9050)
        assertTrue(startRes is BridgeResult.Ok)
        advanceUntilIdle()
        assertEquals("socks5://127.0.0.1:9050", activeEngine!!.proxySet)
        assertTrue(events.any { it is BridgeEvent.PairingUpdated && it.pairing is BridgePairingEvent.QrCode })

        // 2. Pair succeeds -> encrypted session blob persisted & state Connected
        activeEngine!!.simulatePairSuccess()
        advanceUntilIdle()
        assertTrue(connector.state.value is BridgeConnectionState.Connected)
        assertNotNull("Session SQLite blob must be saved encrypted", store.loadSessionBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID))

        // 3. List groups merges WhatsApp groups
        val chatsRes = connector.listChats()
        assertTrue(chatsRes is BridgeResult.Ok)
        val groups = (chatsRes as BridgeResult.Ok).value
        assertTrue(groups.any { it.id == "1203630001@g.us" && it.isGroup && it.title == "Family Chat" })

        // 4. Send 1:1 text, group text, picture, and voice message
        val dmJid = "15559998888@s.whatsapp.net"
        val txtRes = connector.sendMessage(dmJid, "Hello on WhatsApp")
        assertTrue(txtRes is BridgeResult.Ok)
        val sentTxt = (txtRes as BridgeResult.Ok).value
        assertEquals(MessageDeliveryStatus.SENT, sentTxt.status)

        val grpRes = connector.sendMessage("1203630001@g.us", "Hello group")
        assertTrue(grpRes is BridgeResult.Ok)

        val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0x03)
        val imgRes = connector.sendImage(dmJid, imgBytes, "image/jpeg", "Sunset")
        assertTrue(imgRes is BridgeResult.Ok)
        val sentImg = (imgRes as BridgeResult.Ok).value
        assertEquals(BridgeMediaKind.IMAGE, sentImg.mediaKind)
        assertNotNull(sentImg.mediaId)
        assertArrayEquals(imgBytes, store.loadMediaBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID, sentImg.mediaId!!))

        val voiceBytes = byteArrayOf(0x4F, 0x67, 0x67, 0x53, 0x00, 0x02)
        val voiceRes = connector.sendVoice(dmJid, voiceBytes, "audio/ogg; codecs=opus", durationSec = 9)
        assertTrue(voiceRes is BridgeResult.Ok)
        val sentVoice = (voiceRes as BridgeResult.Ok).value
        assertEquals(BridgeMediaKind.VOICE, sentVoice.mediaKind)
        assertEquals(9, sentVoice.mediaDurationSec)
        assertArrayEquals(voiceBytes, store.loadMediaBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID, sentVoice.mediaId!!))

        // 5. Delivery & read receipts update stored status
        activeEngine!!.listener.onEventJson(
            """{"type":"receipt","chatJid":"$dmJid","status":"DELIVERED","messageIds":["${sentTxt.id}"]}""",
        )
        activeEngine!!.listener.onEventJson(
            """{"type":"receipt","chatJid":"$dmJid","status":"READ","messageIds":["${sentTxt.id}"]}""",
        )
        advanceUntilIdle()
        val storedMsgs = store.loadMessages(WhatsAppConnector.DEFAULT_ACCOUNT_ID, dmJid)
        assertEquals(MessageDeliveryStatus.READ, storedMsgs.first { it.id == sentTxt.id }.status)

        // 6. Incoming image + voice message stored encrypted in store
        val inImgB64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        activeEngine!!.listener.onEventJson(
            """{"type":"message","id":"in-1","chatJid":"$dmJid","senderName":"Sam","isFromMe":false,"isGroup":false,"timestampMs":1700000005000,"body":"Look","mediaKind":"image","mediaMimeType":"image/jpeg","mediaB64":"$inImgB64"}""",
        )
        val inVoiceB64 = Base64.getEncoder().encodeToString(byteArrayOf(5, 6, 7, 8))
        activeEngine!!.listener.onEventJson(
            """{"type":"message","id":"in-2","chatJid":"1203630001@g.us","senderName":"Alex","isFromMe":false,"isGroup":true,"timestampMs":1700000006000,"body":"[Voice message · 0:04]","mediaKind":"voice","mediaMimeType":"audio/ogg","durationSec":4,"mediaB64":"$inVoiceB64"}""",
        )
        advanceUntilIdle()
        val afterIn = store.loadMessages(WhatsAppConnector.DEFAULT_ACCOUNT_ID, dmJid)
        val inImg = afterIn.first { it.id == "in-1" }
        assertEquals(BridgeMediaKind.IMAGE, inImg.mediaKind)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), store.loadMediaBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID, inImg.mediaId!!))

        // 7. Mark read forwards IDs to engine
        assertTrue(connector.markRead(dmJid, listOf("in-1")) is BridgeResult.Ok)
        assertEquals(dmJid to "in-1", activeEngine!!.markedReads.last())

        // 8. Disconnect wipes temp SQLite file while preserving encrypted blob; reconnect restores it
        val tempDbPath = activeEngine!!.dbPath
        connector.disconnect()
        assertFalse("Temp SQLite file must be deleted on disconnect", File(tempDbPath).exists())
        assertNotNull(store.loadSessionBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID))

        val reconnRes = connector.reconnect()
        assertTrue(reconnRes is BridgeResult.Ok)
        advanceUntilIdle()
        assertTrue(connector.state.value is BridgeConnectionState.Connected)

        // 9. Unlink logs out and deletes session + account + chats from encrypted store
        val unlinkRes = connector.unlink()
        assertTrue(unlinkRes is BridgeResult.Ok)
        assertNull(store.loadSessionBlob(WhatsAppConnector.DEFAULT_ACCOUNT_ID))
        assertTrue(store.loadAccounts().isEmpty())

        collectJob.cancel()
    }

    @Test
    fun phonePairingCodeNormalizesAndValidatesPhoneNumber() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = newStore()
        val workDir = Files.createTempDirectory("kl-wa-work-code").toFile()
        var eng: FakeWhatsAppEngine? = null
        val connector = WhatsAppConnector(
            store = store,
            workDir = workDir,
            engineFactory = WhatsAppEngineFactory { path, listener ->
                FakeWhatsAppEngine(path, listener).also { eng = it }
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
