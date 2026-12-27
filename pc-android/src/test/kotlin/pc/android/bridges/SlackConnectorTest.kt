package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.slack.SlackConnector
import pc.android.bridges.slack.SlackEngine
import pc.android.bridges.slack.SlackEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class SlackConnectorTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-slack-test").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class FakeSlackEngine(val listener: SlackEventListener) : SlackEngine {
        var lastProxy = ""
        var connectedToken = ""
        var connectedCookie = ""
        val sent = mutableListOf<Pair<String, String>>()

        override fun setProxy(proxyUrl: String) { lastProxy = proxyUrl }
        override fun connect(token: String, cookieD: String) { connectedToken = token; connectedCookie = cookieD }
        override fun disconnect() {}
        override fun listChannelsJson(limit: Int): String =
            """[{"id":"C01","title":"#general","address":"C01","last_message":"hello","last_message_ms":1700000000000,"is_group":true}]"""
        override fun listHistoryJson(channelId: String, limit: Int): String =
            """[{"id":"1700000000.0001","sender":"Zen","body":"hello","timestamp_ms":1700000000000,"is_from_me":false}]"""
        override fun sendText(channelId: String, text: String): String {
            sent += channelId to text
            return """{"id":"1700000001.0002"}"""
        }
        override fun markRead(channelId: String, ts: String) {}
        override fun close() {}
    }

    @Test
    fun slackTokenValidationTorProxyAndMessagingWork() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(13)))
        lateinit var fake: FakeSlackEngine
        val conn = SlackConnector(store, { FakeSlackEngine(it).also { f -> fake = f } }, Dispatchers.Unconfined)
        val acc = BridgeAccount("sl-1", BridgeKind.SLACK, "Slack", "", useTorProxy = true)

        assertTrue(conn.connect(acc, "bad-token", "127.0.0.1" to 9050).errorOrNull() is BridgeError.AuthFailed)
        assertTrue(conn.connect(acc, "xoxc-test-token|xoxd-cookie", null).errorOrNull() is BridgeError.ProxyUnavailable)

        assertTrue(conn.connect(acc, "xoxc-test-token|xoxd-cookie", "127.0.0.1" to 9050) is BridgeResult.Ok)
        assertEquals("xoxc-test-token", fake.connectedToken)
        assertEquals("xoxd-cookie", fake.connectedCookie)
        assertEquals("socks5://127.0.0.1:9050", fake.lastProxy)

        fake.listener.onEventJson("""{"type":"connected","workspace":"Archon"}""")
        assertEquals(BridgeConnectionState.Connected("Archon"), conn.state.value)

        val chats = conn.listChats().getOrNull().orEmpty()
        assertEquals(1, chats.size)
        assertEquals("#general", chats[0].title)
        val sent = conn.sendMessage("C01", "status update").getOrNull()
        assertEquals("1700000001.0002", sent?.id)
    }
}
