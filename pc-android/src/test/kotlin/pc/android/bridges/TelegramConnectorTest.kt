package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.telegram.TelegramAuthStep
import pc.android.bridges.telegram.TelegramConnector
import pc.android.bridges.telegram.TelegramCredentialsConfig
import pc.android.bridges.telegram.TelegramEngine
import pc.android.bridges.telegram.TelegramEventListener
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgePairingEvent
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class TelegramConnectorTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-tg-test").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class FakeTelegramEngine(val listener: TelegramEventListener) : TelegramEngine {
        var lastProxy: Pair<String, Int>? = null
        var proxyDisabled = false
        var lastApiId = 0
        var parametersCalls = 0
        var lastDbKeySize = 0
        var qrRequested = false
        var submittedPhone: String? = null
        var submittedCode: String? = null
        var submittedPassword: String? = null
        var loadChatsCalls = 0
        val sentTexts = mutableListOf<Pair<Long, String>>()
        val sentPhotos = mutableListOf<Triple<Long, String, String>>()
        val sentVoices = mutableListOf<Triple<Long, String, Int>>()
        val viewed = mutableListOf<Pair<Long, List<Long>>>()
        var loggedOut = false
        var closed = false
        var historyJson = "[]"
        val calls = mutableListOf<String>()

        override fun setTdlibParameters(
            databaseDirectory: String,
            filesDirectory: String,
            databaseEncryptionKey: ByteArray,
            apiId: Int,
            apiHash: String,
            deviceModel: String,
            applicationVersion: String,
        ) {
            calls += "parameters"
            lastApiId = apiId
            parametersCalls++
            lastDbKeySize = databaseEncryptionKey.size
        }

        var proxyConfirm = true
        var heldOffline = false
        var releasedNetwork = false
        var qrAfterProxyCheck = true
        override fun setSocks5Proxy(host: String, port: Int) { calls += "proxy"; lastProxy = host to port }
        override fun disableProxy() { calls += "disableProxy"; proxyDisabled = true; lastProxy = null }
        override fun holdNetworkOffline() { calls += "hold"; heldOffline = true }
        override fun awaitSocks5Proxy(): Boolean { calls += "awaitProxy"; return proxyConfirm }
        override fun releaseNetwork() { calls += "release"; releasedNetwork = true }
        override fun requestQrCodeAuthentication() { qrRequested = true }
        override fun setAuthenticationPhoneNumber(phoneNumber: String) { submittedPhone = phoneNumber }
        override fun checkAuthenticationCode(code: String) { submittedCode = code }
        override fun checkAuthenticationPassword(password: String) { submittedPassword = password }
        override fun loadChats(limit: Int) { loadChatsCalls++ }
        override fun getChatHistoryJson(chatId: Long, limit: Int): String = historyJson
        override fun sendText(chatId: Long, text: String): String {
            sentTexts += chatId to text
            return """{"id":"9001"}"""
        }
        override fun sendPhoto(chatId: Long, filePath: String, caption: String): String {
            sentPhotos += Triple(chatId, filePath, caption)
            return """{"id":"9002"}"""
        }
        override fun sendVoice(chatId: Long, filePath: String, durationSec: Int): String {
            sentVoices += Triple(chatId, filePath, durationSec)
            return """{"id":"9003"}"""
        }
        override fun viewMessages(chatId: Long, messageIds: LongArray) {
            viewed += chatId to messageIds.toList()
        }
        override fun logOut() { loggedOut = true }
        override fun close() { closed = true }
    }

    private fun testAccount(useTor: Boolean = true) = BridgeAccount(
        id = "tg-1",
        kind = BridgeKind.TELEGRAM,
        label = "Telegram",
        endpoint = "",
        useTorProxy = useTor,
    )

    @Test
    fun missingApiCredentialsFailsCleanlyAndRedactsHash() = runBlocking {
        val cfg = TelegramCredentialsConfig(apiId = 0, apiHash = "")
        assertFalse(cfg.isConfigured)
        val configured = TelegramCredentialsConfig(apiId = 12345, apiHash = "super-secret-hash")
        assertTrue(configured.isConfigured)
        assertFalse(configured.toString().contains("super-secret-hash"))

        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(1)))
        val conn = TelegramConnector(store, tempDir(), cfg, { FakeTelegramEngine(it) }, ioDispatcher = Dispatchers.Unconfined)
        val res = conn.startQrPairing(testAccount(useTor = false), socksProxy = null)
        assertTrue(res is BridgeResult.Err)
        assertTrue(res.errorOrNull() is BridgeError.InvalidConfig)
    }

    @Test
    fun torEnabledFailsClosedWhenProxyUnavailable() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(2)))
        var opened = false
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(12345, "hash-ok"),
            engineFactory = { opened = true; FakeTelegramEngine(it) },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val res = conn.connect(testAccount(useTor = true), secret = "", socksProxy = null)
        assertTrue(res is BridgeResult.Err)
        assertTrue(res.errorOrNull() is BridgeError.ProxyUnavailable)
        assertFalse("TDLib engine must not be started when Tor is required but unavailable", opened)
    }

    @Test
    fun qrLoginAndChatSendReceiveFlowWorksOverSocksProxy() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(3)))
        lateinit var fake: FakeTelegramEngine
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> fake = f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val acc = testAccount(useTor = true)
        val start = conn.startQrPairing(acc, socksProxy = "127.0.0.1" to 9050)
        assertTrue(start is BridgeResult.Ok)
        assertEquals("127.0.0.1" to 9050, fake.lastProxy)
        assertEquals(777, fake.lastApiId)
        assertEquals(32, fake.lastDbKeySize)
        assertTrue(fake.qrRequested)
        assertEquals(32, store.loadSessionBlob("tg-1")?.size)

        val qrDeferred = async(Dispatchers.Unconfined) {
            conn.events.first { it is BridgeEvent.PairingUpdated }
        }
        fake.listener.onEventJson("""{"type":"auth_state","state":"wait_other_device_confirmation","link":"tg://login?token=abc"}""")
        val qrEv = qrDeferred.await() as BridgeEvent.PairingUpdated
        assertEquals("tg://login?token=abc", (qrEv.pairing as BridgePairingEvent.QrCode).qrData)
        assertTrue(conn.authStep.value is TelegramAuthStep.WaitingQrScan)

        fake.listener.onEventJson("""{"type":"auth_state","state":"ready","user_id":"42","display_name":"Alice"}""")
        assertEquals(BridgeConnectionState.Connected("Alice"), conn.state.value)
        assertEquals(TelegramAuthStep.Ready, conn.authStep.value)
        assertTrue(fake.loadChatsCalls >= 1)

        // Incoming chat + message
        fake.listener.onEventJson("""{"type":"chat","chat_id":"100500","title":"Bob","username":"bob","last_message":"hi","last_message_ms":1700000000000}""")
        fake.listener.onEventJson("""{"type":"message","id":"55","chat_id":"100500","sender":"Bob","body":"hi there","timestamp_ms":1700000001000,"is_from_me":false}""")

        val chats = conn.listChats().getOrNull().orEmpty()
        assertEquals(1, chats.size)
        assertEquals("Bob", chats[0].title)
        assertEquals(BridgeKind.TELEGRAM, chats[0].kind)

        // Send text, photo, voice, markRead
        val sent = conn.sendMessage("100500", "hello bob").getOrNull()
        assertNotNull(sent)
        assertEquals("9001", sent!!.id)
        assertEquals(1, fake.sentTexts.size)

        val img = conn.sendImage("100500", byteArrayOf(1, 2, 3), "image/jpeg", "pic").getOrNull()
        assertNotNull(img)
        assertEquals(BridgeMediaKind.IMAGE, img!!.mediaKind)

        val voice = conn.sendVoice("100500", byteArrayOf(4, 5, 6), "audio/ogg", 4).getOrNull()
        assertNotNull(voice)
        assertEquals(BridgeMediaKind.VOICE, voice!!.mediaKind)

        conn.markRead("100500", listOf("55"))
        assertEquals(listOf(55L), fake.viewed.single().second)

        // Unlink wipes local account & logs out
        val unlinked = conn.unlink()
        assertTrue(unlinked is BridgeResult.Ok)
        assertTrue(fake.loggedOut)
        assertTrue(fake.closed)
        assertEquals(BridgeConnectionState.Disconnected, conn.state.value)
    }

    @Test
    fun phoneCodeAndTwoFactorPasswordFlowWorks() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(4)))
        lateinit var fake: FakeTelegramEngine
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> fake = f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val bad = conn.requestPairingCode(testAccount(useTor = false), "not-a-phone", null)
        assertTrue(bad is BridgeResult.Err)

        val ok = conn.requestPairingCode(testAccount(useTor = false), "+1 555 010 9999", null)
        assertTrue(ok is BridgeResult.Ok)
        assertEquals("+15550109999", fake.submittedPhone)

        fake.listener.onEventJson("""{"type":"auth_state","state":"wait_code","code_length":5}""")
        assertEquals(TelegramAuthStep.WaitingCode(5), conn.authStep.value)
        assertTrue(conn.submitAuthCode("12345") is BridgeResult.Ok)
        assertEquals("12345", fake.submittedCode)

        fake.listener.onEventJson("""{"type":"auth_state","state":"wait_password","hint":"pet"}""")
        assertEquals(TelegramAuthStep.WaitingPassword("pet"), conn.authStep.value)
        assertTrue(conn.submitPassword("my-2fa-pass") is BridgeResult.Ok)
        assertEquals("my-2fa-pass", fake.submittedPassword)
    }

    @Test
    fun invalidProxyFailsClosedBeforeTdlibParameters() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(4)))
        val engines = mutableListOf<FakeTelegramEngine>()
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> engines += f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val acc = testAccount(useTor = true)
        assertTrue(conn.connect(acc, secret = "", socksProxy = "127.0.0.1" to 9050) is BridgeResult.Ok)
        assertEquals(1, engines.size)
        assertEquals(1, engines[0].parametersCalls)

        val rejected = conn.connect(acc, secret = "", socksProxy = "127.0.0.1" to 0)
        assertTrue(rejected is BridgeResult.Err)
        assertTrue(rejected.errorOrNull() is BridgeError.ProxyUnavailable)
        assertTrue("previous Telegram client must be closed when the proxy cannot be applied", engines[0].closed)
        assertEquals("a rejected proxy must not start TDLib", 1, engines.size)
        val emptyHost = conn.connect(acc, secret = "", socksProxy = "" to 9050)
        assertTrue(emptyHost is BridgeResult.Err)
        assertEquals(1, engines.size)
    }

    @Test
    fun reconnectWithProxyClosesPreviousClientBeforeStartingAgain() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(5)))
        val engines = mutableListOf<FakeTelegramEngine>()
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> engines += f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val acc = testAccount(useTor = false)
        assertTrue(conn.connect(acc, secret = "", socksProxy = null) is BridgeResult.Ok)
        assertEquals(1, engines.size)
        assertTrue(engines[0].proxyDisabled)

        assertTrue(conn.connect(acc, secret = "", socksProxy = "127.0.0.1" to 9050) is BridgeResult.Ok)
        assertTrue("direct client must be closed before the proxy client starts", engines[0].closed)
        assertEquals(2, engines.size)
        assertEquals("127.0.0.1" to 9050, engines[1].lastProxy)
        assertEquals(1, engines[1].parametersCalls)

        assertTrue(conn.reconnect() is BridgeResult.Ok)
        assertTrue(engines[1].closed)
        assertEquals(3, engines.size)
        assertEquals("127.0.0.1" to 9050, engines[2].lastProxy)
    }

    @Test
    fun missingTorProxyClosesAnAlreadyOpenClient() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(6)))
        val engines = mutableListOf<FakeTelegramEngine>()
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> engines += f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertTrue(conn.connect(testAccount(useTor = false), secret = "", socksProxy = null) is BridgeResult.Ok)
        val res = conn.connect(testAccount(useTor = true), secret = "", socksProxy = null)
        assertTrue(res is BridgeResult.Err)
        assertTrue(res.errorOrNull() is BridgeError.ProxyUnavailable)
        assertTrue(engines.single().closed)
    }

    @Test
    fun asyncProxyErrorFailsClosedAndDoesNotReleaseNetwork() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(7)))
        val engines = mutableListOf<FakeTelegramEngine>()
        val conn = TelegramConnector(
            store = store,
            workDir = tempDir(),
            credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
            engineFactory = { FakeTelegramEngine(it).also { f -> f.proxyConfirm = false; engines += f } },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val res = conn.startQrPairing(testAccount(useTor = true), socksProxy = "127.0.0.1" to 9050)
        assertTrue(res is BridgeResult.Err)
        assertTrue(res.errorOrNull() is BridgeError.ProxyUnavailable)
        val fake = engines.single()
        assertTrue("TDLib must be held offline until the proxy result is known", fake.heldOffline)
        assertTrue("a rejected proxy must close the client", fake.closed)
        assertFalse("network must stay offline after an async proxy error", fake.releasedNetwork)
        assertFalse("QR login must not start after an async proxy error", fake.qrRequested)
        assertEquals(1, fake.parametersCalls)
    }

    @Test
    fun startupStaysOfflineUntilParametersAreSetWithOrWithoutProxy() = runBlocking {
        for (proxy in listOf<Pair<String, Int>?>("127.0.0.1" to 9050, null)) {
            val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(9)))
            lateinit var fake: FakeTelegramEngine
            val conn = TelegramConnector(
                store = store,
                workDir = tempDir(),
                credentialsConfig = TelegramCredentialsConfig(777, "valid-hash"),
                engineFactory = { FakeTelegramEngine(it).also { f -> fake = f } },
                ioDispatcher = Dispatchers.Unconfined,
            )
            val start = conn.startQrPairing(testAccount(useTor = proxy != null), socksProxy = proxy)
            assertTrue(start is BridgeResult.Ok)
            val hold = fake.calls.indexOf("hold")
            val params = fake.calls.indexOf("parameters")
            val release = fake.calls.indexOf("release")
            assertTrue("hold must come before parameters: ${fake.calls}", hold in 0 until params)
            assertTrue("release must come after parameters: ${fake.calls}", release > params)
            if (proxy != null) {
                val await = fake.calls.indexOf("awaitProxy")
                assertTrue("proxy must be confirmed before release: ${fake.calls}", await in (params + 1) until release)
            }
        }
    }
}
