package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.gmessages.GoogleMessagesConnector
import pc.android.bridges.gmessages.GoogleMessagesEngine
import pc.android.bridges.gmessages.GoogleMessagesEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgePairingEvent
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class GoogleMessagesConnectorTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-gm-test").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class FakeGmEngine(val listener: GoogleMessagesEventListener) : GoogleMessagesEngine {
        var lastProxy = ""
        var qrStarted = false
        var unpaired = false
        val sent = mutableListOf<Pair<String, String>>()

        override fun setProxy(proxyUrl: String) { lastProxy = proxyUrl }
        override fun startQrPairing() { qrStarted = true }
        override fun connect(sessionJson: String) {}
        override fun disconnect() {}
        override fun unpair() { unpaired = true }
        override fun exportSessionJson(): String = """{"auth":"gm-session-1"}"""
        override fun listConversationsJson(limit: Int): String =
            """[{"id":"c1","title":"+15551234567","address":"+15551234567","last_message":"On my way","last_message_ms":1700000000000}]"""
        override fun listMessagesJson(conversationId: String, limit: Int): String =
            """[{"id":"gm1","sender":"+15551234567","body":"On my way","timestamp_ms":1700000000000,"is_from_me":false}]"""
        override fun sendText(conversationId: String, text: String): String {
            sent += conversationId to text
            return """{"id":"gm2"}"""
        }
        override fun sendImage(conversationId: String, data: ByteArray, mimeType: String, caption: String): String = """{"id":"gm3"}"""
        override fun markRead(conversationId: String, messageId: String) {}
        override fun close() {}
    }

    @Test
    fun qrPairingSendAndUnpairFlowWorks() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(12)))
        lateinit var fake: FakeGmEngine
        val conn = GoogleMessagesConnector(store, { FakeGmEngine(it).also { f -> fake = f } }, Dispatchers.Unconfined)
        val acc = BridgeAccount("gm-1", BridgeKind.GOOGLE_MESSAGES, "Google Messages", "", useTorProxy = true)

        assertTrue(conn.startQrPairing(acc, socksProxy = null).errorOrNull() is BridgeError.ProxyUnavailable)
        assertTrue(conn.startQrPairing(acc, socksProxy = "127.0.0.1" to 9050) is BridgeResult.Ok)
        assertEquals("socks5://127.0.0.1:9050", fake.lastProxy)
        assertTrue(fake.qrStarted)

        val qrDef = async(Dispatchers.Unconfined) { conn.events.first { it is BridgeEvent.PairingUpdated } }
        fake.listener.onEventJson("""{"type":"qr","data":"https://messages.google.com/web#qr"}""")
        val qrEv = qrDef.await() as BridgeEvent.PairingUpdated
        assertEquals("https://messages.google.com/web#qr", (qrEv.pairing as BridgePairingEvent.QrCode).qrData)

        fake.listener.onEventJson("""{"type":"paired","display_name":"Pixel Phone"}""")
        assertEquals(BridgeConnectionState.Connected("Pixel Phone"), conn.state.value)
        assertNotNull(store.loadSessionBlob("gm-1"))

        val chats = conn.listChats().getOrNull().orEmpty()
        assertEquals(1, chats.size)
        val msg = conn.sendMessage("c1", "See you soon").getOrNull()
        assertEquals("gm2", msg?.id)

        assertTrue(conn.unlink() is BridgeResult.Ok)
        assertTrue(fake.unpaired)
    }
}
