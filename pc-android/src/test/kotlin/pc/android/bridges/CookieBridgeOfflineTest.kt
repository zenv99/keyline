package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.cookie.CookieBridgeConnector
import pc.android.bridges.cookie.CookieBridgeEngine
import pc.android.bridges.cookie.CookieBridgeEventListener
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class CookieBridgeOfflineTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-cookie-bridge").toFile()

    private class FakeCookieEngine(val listener: CookieBridgeEventListener) : CookieBridgeEngine {
        var proxyUrl: String? = null
        var connectedSecret: String? = null
        var proxyFails = false
        val sent = mutableListOf<Pair<String, String>>()
        var closed = false

        override fun setProxy(url: String) {
            if (proxyFails && url.isNotBlank()) throw IllegalStateException("proxy failed")
            this.proxyUrl = url
        }
        override fun connect(secret: String) { connectedSecret = secret }
        override fun disconnect() {}
        override fun listChannelsJson(limit: Int): String =
            """[{"id":"c1","title":"Pat","address":"c1","last_message_ms":10,"is_group":false}]"""
        override fun listHistoryJson(chatId: String, limit: Int): String =
            """[{"id":"m1","chat_id":"$chatId","sender":"Pat","body":"hello","timestamp":11,"from_me":false}]"""
        override fun sendText(chatId: String, text: String): String {
            sent += chatId to text
            return """{"id":"out-1"}"""
        }
        override fun close() { closed = true }
    }

    private fun account(kind: BridgeKind, tor: Boolean) = BridgeAccount(
        id = kind.id + "-1",
        kind = kind,
        label = kind.displayName,
        endpoint = "",
        useTorProxy = tor,
    )

    private fun secret(kind: BridgeKind) = when (kind) {
        BridgeKind.X -> "auth_token=abc; ct0=def"
        BridgeKind.DISCORD -> "discord-token"
        else -> "li_at=abc"
    }

    private fun credentialOk(kind: BridgeKind): (String) -> Boolean = when (kind) {
        BridgeKind.X -> { s -> s.contains("auth_token=") && s.contains("ct0=") }
        BridgeKind.LINKEDIN -> { s -> s.contains("li_at=") }
        else -> { s -> s.isNotBlank() }
    }

    private fun runBridge(kind: BridgeKind) = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 7 }))
        lateinit var fake: FakeCookieEngine
        val conn = CookieBridgeConnector(
            kind = kind,
            store = store,
            engineFactory = { listener -> FakeCookieEngine(listener).also { fake = it } },
            credentialOk = credentialOk(kind),
            missingCredential = "Sign in first.",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val acc = account(kind, tor = true)
        val connected = conn.connect(acc, secret(kind), "127.0.0.1" to 9050)
        assertTrue(connected is BridgeResult.Ok)
        assertEquals("socks5://127.0.0.1:9050", fake.proxyUrl)
        assertEquals(secret(kind), fake.connectedSecret)

        val chats = conn.listChats(10)
        assertTrue(chats is BridgeResult.Ok)
        assertEquals("c1", (chats as BridgeResult.Ok).value.single().id)

        val history = conn.listMessages("c1", 10)
        assertTrue(history is BridgeResult.Ok)
        assertEquals("hello", (history as BridgeResult.Ok).value.single().body)

        val sent = conn.sendMessage("c1", "hi there")
        assertTrue(sent is BridgeResult.Ok)
        assertEquals("out-1", (sent as BridgeResult.Ok).value.id)
        assertEquals("c1" to "hi there", fake.sent.single())

        fake.listener.onEventJson(
            """{"type":"message","id":"in-1","chat_id":"c1","sender":"Pat","body":"reply","timestamp":12,"from_me":false}""",
        )
        val stored = store.loadMessages(acc.id, "c1")
        assertTrue(stored.any { it.id == "in-1" && it.body == "reply" && it.kind == kind })
    }

    private fun proxyFailure(kind: BridgeKind) = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 8 }))
        var opened = false
        lateinit var fake: FakeCookieEngine
        val conn = CookieBridgeConnector(
            kind = kind,
            store = store,
            engineFactory = { listener ->
                opened = true
                FakeCookieEngine(listener).also { fake = it; it.proxyFails = true }
            },
            credentialOk = credentialOk(kind),
            missingCredential = "Sign in first.",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val missing = conn.connect(account(kind, tor = true), secret(kind), null)
        assertTrue(missing is BridgeResult.Err)
        assertTrue(missing.errorOrNull() is BridgeError.ProxyUnavailable)
        assertTrue("engine must not start when Tor is required and missing", !opened)

        val failed = conn.connect(account(kind, tor = true), secret(kind), "127.0.0.1" to 9050)
        assertTrue(failed is BridgeResult.Err)
        assertTrue(opened)
        assertEquals(null, fake.connectedSecret)
    }

    @Test fun xConnectSendReceive() = runBridge(BridgeKind.X)
    @Test fun discordConnectSendReceive() = runBridge(BridgeKind.DISCORD)
    @Test fun linkedinConnectSendReceive() = runBridge(BridgeKind.LINKEDIN)
    @Test fun xProxyFailureFailsClosed() = proxyFailure(BridgeKind.X)
    @Test fun discordProxyFailureFailsClosed() = proxyFailure(BridgeKind.DISCORD)
    @Test fun linkedinProxyFailureFailsClosed() = proxyFailure(BridgeKind.LINKEDIN)
}
