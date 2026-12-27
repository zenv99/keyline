package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.meta.MetaConnector
import pc.android.bridges.meta.MetaEngine
import pc.android.bridges.meta.MetaEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class MetaConnectorTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-meta-test").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class FakeMetaEngine(val listener: MetaEventListener) : MetaEngine {
        var lastProxy = ""
        var connectedPlatform = ""
        val sentTexts = mutableListOf<Pair<String, String>>()
        var closed = false

        override fun setProxy(proxyUrl: String) { lastProxy = proxyUrl }
        override fun connect(platform: String, cookiesJson: String) { connectedPlatform = platform }
        override fun disconnect() {}
        override fun exportCookiesJson(): String = """{"c_user":"100"}"""
        override fun listThreadsJson(limit: Int): String =
            """[{"id":"t1","title":"Jane","address":"jane","last_message":"hey","last_message_ms":1700000000000}]"""
        override fun listMessagesJson(threadId: String, limit: Int): String =
            """[{"id":"m1","sender":"Jane","body":"hey","timestamp_ms":1700000000000,"is_from_me":false}]"""
        override fun sendText(threadId: String, text: String): String {
            sentTexts += threadId to text
            return """{"id":"m2"}"""
        }
        override fun sendImage(threadId: String, data: ByteArray, mimeType: String, caption: String): String = """{"id":"m3"}"""
        override fun markRead(threadId: String, messageId: String) {}
        override fun close() { closed = true }
    }

    @Test
    fun messengerAndInstagramConnectListSendAndFailClosedOnTor() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(11)))
        lateinit var fake: FakeMetaEngine
        val msgr = MetaConnector(BridgeKind.MESSENGER, store, { FakeMetaEngine(it).also { f -> fake = f } }, Dispatchers.Unconfined)
        val acc = BridgeAccount("m-1", BridgeKind.MESSENGER, "Messenger", "", useTorProxy = true)

        // Tor enabled with no proxy must fail closed
        val noProxy = msgr.connect(acc, """{"c_user":"1"}""", socksProxy = null)
        assertTrue(noProxy.errorOrNull() is BridgeError.ProxyUnavailable)

        // With Tor SOCKS5 proxy
        assertTrue(msgr.connect(acc, """{"c_user":"1"}""", socksProxy = "127.0.0.1" to 9050) is BridgeResult.Ok)
        assertEquals("socks5://127.0.0.1:9050", fake.lastProxy)
        assertEquals("messenger", fake.connectedPlatform)
        fake.listener.onEventJson("""{"type":"connected","display_name":"Messenger"}""")
        assertEquals(BridgeConnectionState.Connected("Messenger"), msgr.state.value)

        val chats = msgr.listChats().getOrNull().orEmpty()
        assertEquals(1, chats.size)
        assertEquals("Jane", chats[0].title)
        val sent = msgr.sendMessage("t1", "hi jane").getOrNull()
        assertNotNull(sent)
        assertEquals("m2", sent!!.id)

        // Instagram uses same engine with platform="instagram"
        val ig = MetaConnector(BridgeKind.INSTAGRAM, store, { FakeMetaEngine(it).also { f -> fake = f } }, Dispatchers.Unconfined)
        val igAcc = BridgeAccount("ig-1", BridgeKind.INSTAGRAM, "Instagram", "", useTorProxy = false)
        assertTrue(ig.connect(igAcc, """{"sessionid":"xyz"}""", null) is BridgeResult.Ok)
        assertEquals("instagram", fake.connectedPlatform)
        assertTrue(ig.unlink() is BridgeResult.Ok)
        assertFalse(store.loadAccounts().any { it.id == "ig-1" })
    }
}
