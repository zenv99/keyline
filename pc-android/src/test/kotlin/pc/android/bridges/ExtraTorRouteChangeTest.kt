package pc.android.bridges

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BridgesController
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.file.Files

class ExtraTorRouteChangeTest {
    private fun tempDir(): File = Files.createTempDirectory("kl-extra-tor").toFile()

    private class RecordingConnector(override val kind: BridgeKind) : BridgeConnector {
        private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        override val state: StateFlow<BridgeConnectionState> = _state
        private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 32)
        override val events: Flow<BridgeEvent> = _events
        val proxies = mutableListOf<Pair<String, Int>?>()
        var disconnects = 0
        var blockConnect = false
        var stayConnecting = false
        var failDisconnect = false
        private val gate = kotlinx.coroutines.CompletableDeferred<Unit>()

        fun releaseConnect() { gate.complete(Unit) }

        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) =
            BridgeResult.Ok("ok")

        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            proxies += socksProxy
            _state.value = BridgeConnectionState.Connecting
            _events.tryEmit(BridgeEvent.ConnectionChanged(account.id, _state.value))
            if (blockConnect) gate.await()
            if (stayConnecting) return BridgeResult.Ok(Unit)
            _state.value = BridgeConnectionState.Connected(kind.displayName)
            _events.tryEmit(BridgeEvent.ConnectionChanged(account.id, _state.value))
            return BridgeResult.Ok(Unit)
        }

        override suspend fun disconnect() {
            disconnects++
            if (failDisconnect) error("disconnect failed")
            _state.value = BridgeConnectionState.Disconnected
            _events.tryEmit(BridgeEvent.ConnectionChanged(kind.id, _state.value))
        }

        override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = BridgeResult.Ok(emptyList())
        override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = BridgeResult.Ok(emptyList())
        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> =
            BridgeResult.Err(pc.bridge.api.BridgeError.Unsupported("no"))
        override suspend fun markRead(chatId: String, messageIds: List<String>) = BridgeResult.Ok(Unit)
        override suspend fun unlink(): BridgeResult<Unit> = BridgeResult.Ok(Unit)
    }

    private fun controller(store: EncryptedBridgeStore, slack: RecordingConnector, proxy: Pair<String, Int>?) =
        BridgesController(
            store = store,
            blueBubbles = RecordingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            socksProxyProvider = { proxy },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            slack = slack,
            slackAvailable = true,
        )

    @Test
    fun turningTorOnClosesDirectConnectionAndReconnectsThroughTor() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 3 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(null, slack.proxies.single())

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        delay(50)
        assertTrue(slack.disconnects >= 1)
        assertEquals("127.0.0.1" to 9050, slack.proxies.last())
        val saved = store.loadAccounts().single { it.kind == BridgeKind.SLACK }
        assertTrue(saved.useTorProxy)
        assertEquals("xoxp-test", store.loadSecret(saved.id))
    }

    @Test
    fun turningTorOnLeavesBridgeDisconnectedWhenTorIsNotReady() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 4 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, null)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(1, slack.proxies.size)

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        delay(50)
        assertTrue(slack.disconnects >= 1)
        assertEquals(1, slack.proxies.size)
        assertEquals("Tor is not ready yet.", ctrl.ui.value.errorMessage)
        assertTrue(store.loadAccounts().single { it.kind == BridgeKind.SLACK }.useTorProxy)
    }

    @Test
    fun inFlightDirectConnectDoesNotRestoreDirectRouteAfterTorIsTurnedOn() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 5 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        slack.blockConnect = true
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        delay(20)
        assertEquals(null, slack.proxies.single())

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        slack.releaseConnect()
        delay(80)
        assertTrue(slack.disconnects >= 1)
        assertTrue(slack.proxies.any { it == ("127.0.0.1" to 9050) })
        val saved = store.loadAccounts().firstOrNull { it.kind == BridgeKind.SLACK }
        if (saved != null) assertTrue(saved.useTorProxy)
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }
        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
        // Run only work already queued, so a later screen-state update stays pending.
        fun runQueuedOnly() {
            val n = tasks.size
            repeat(n) {
                if (tasks.isNotEmpty()) tasks.removeFirst().run()
            }
        }
    }

    @Test
    fun turningTorOnBeforeUserConnectStartsClosesDirectRoute() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 6 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val queued = QueuedDispatcher()
        val ctrl = BridgesController(
            store = store,
            blueBubbles = RecordingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + queued),
            slack = slack,
            slackAvailable = true,
        )
        queued.runAll()
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        // The connect coroutine has not started, so Connecting is not published yet.
        assertTrue(slack.proxies.isEmpty())
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connecting)

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        queued.runAll()
        assertTrue(slack.disconnects >= 1)
        assertTrue(slack.proxies.none { it == null } || slack.proxies.isEmpty())
        assertEquals("127.0.0.1" to 9050, slack.proxies.last())
        assertTrue(slack.proxies.none { it == null })
    }

    @Test
    fun turningTorOnBeforeSavedReconnectStartsClosesDirectRoute() = runBlocking {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 7 }))
        val acc = BridgeAccount(
            id = "slack-saved",
            kind = BridgeKind.SLACK,
            label = "Slack",
            endpoint = "",
            useTorProxy = false,
            createdAtMs = 1L,
        )
        store.saveAccount(acc, "xoxp-test")
        val slack = RecordingConnector(BridgeKind.SLACK)
        val queued = QueuedDispatcher()
        val ctrl = BridgesController(
            store = store,
            blueBubbles = RecordingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + queued),
            slack = slack,
            slackAvailable = true,
        )
        queued.runAll()
        ctrl.loadSaved()
        assertTrue(slack.proxies.isEmpty())
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connecting)

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        queued.runAll()
        assertTrue(slack.disconnects >= 1)
        assertEquals("127.0.0.1" to 9050, slack.proxies.last())
        assertTrue(slack.proxies.drop(1).none { it == null })
        assertTrue(store.loadAccounts().single { it.kind == BridgeKind.SLACK }.useTorProxy)
    }

    @Test
    fun turningTorOnStillClosesDirectConnectionWhenSavingTheAccountFails() = runBlocking {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 8 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(null, slack.proxies.single())
        assertTrue(dir.setWritable(false, false))
        try {
            ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
            delay(50)
            assertTrue(slack.disconnects >= 1)
            assertEquals("127.0.0.1" to 9050, slack.proxies.last())
            assertEquals("Couldn't save the Tor setting.", ctrl.ui.value.errorMessage)
        } finally {
            dir.setWritable(true, false)
        }
    }

    @Test
    fun turningTorOnAfterConnectReturnsWhileScreenIsStaleClosesDirectRoute() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 9 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        slack.stayConnecting = true
        val queued = QueuedDispatcher()
        val ctrl = BridgesController(
            store = store,
            blueBubbles = RecordingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + queued),
            slack = slack,
            slackAvailable = true,
        )
        queued.runAll()
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        queued.runQueuedOnly()
        // connect() has returned while the connector is still Connecting.
        assertEquals(null, slack.proxies.single())
        assertTrue(slack.state.value is BridgeConnectionState.Connecting)
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connecting)
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connected)

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        queued.runAll()
        assertTrue(slack.disconnects >= 1)
        assertEquals("127.0.0.1" to 9050, slack.proxies.last())
        assertTrue(slack.proxies.drop(1).none { it == null })
    }

    @Test
    fun turningTorOnAfterSavedReconnectReturnsWhileScreenIsStaleClosesDirectRoute() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 10 }))
        store.saveAccount(
            BridgeAccount(
                id = "slack-saved",
                kind = BridgeKind.SLACK,
                label = "Slack",
                endpoint = "",
                useTorProxy = false,
                createdAtMs = 1L,
            ),
            "xoxp-test",
        )
        val slack = RecordingConnector(BridgeKind.SLACK)
        slack.stayConnecting = true
        val queued = QueuedDispatcher()
        val ctrl = BridgesController(
            store = store,
            blueBubbles = RecordingConnector(BridgeKind.IMESSAGE_BLUEBUBBLES),
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + queued),
            slack = slack,
            slackAvailable = true,
        )
        queued.runAll()
        ctrl.loadSaved()
        queued.runQueuedOnly()
        assertEquals(null, slack.proxies.single())
        assertTrue(slack.state.value is BridgeConnectionState.Connecting)
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connecting)
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.connectionState !is BridgeConnectionState.Connected)

        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        queued.runAll()
        assertTrue(slack.disconnects >= 1)
        assertEquals("127.0.0.1" to 9050, slack.proxies.last())
        assertTrue(slack.proxies.drop(1).none { it == null })
    }

    @Test
    fun turningTorOnStillClosesDirectConnectionWhenReadingTheSecretFails() = runBlocking {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 11 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(null, slack.proxies.single())
        val saved = store.loadAccounts().single { it.kind == BridgeKind.SLACK }
        val creds = dir.resolve("creds.enc")
        assertTrue(creds.exists())
        creds.writeBytes(byteArrayOf(1, 2, 3, 4))
        val readFailed = runCatching { store.loadSecret(saved.id) }.isFailure
        assertTrue(readFailed)

        val credsBefore = creds.readBytes()
        runCatching { ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true) }
        delay(50)
        assertTrue(slack.disconnects >= 1)
        assertTrue(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.useTorProxy == true)
        assertTrue(store.loadAccounts().single { it.kind == BridgeKind.SLACK }.useTorProxy)
        assertTrue(creds.readBytes().contentEquals(credsBefore))
    }

    @Test
    fun turningTorOnShowsAnErrorWhenTheRouteChangeFails() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(ByteArray(32) { 12 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(null, slack.proxies.single())
        slack.failDisconnect = true
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
        delay(50)
        assertTrue(slack.disconnects >= 1)
        assertEquals("Couldn't change the connection.", ctrl.ui.value.errorMessage)
        assertTrue(store.loadAccounts().single { it.kind == BridgeKind.SLACK }.useTorProxy)
    }

    @Test
    fun turningTorOnShowsTheRouteChangeErrorEvenWhenSavingAlsoFails() = runBlocking {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 13 }))
        val slack = RecordingConnector(BridgeKind.SLACK)
        val ctrl = controller(store, slack, "127.0.0.1" to 9050)
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, false)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.connectExtraBridge(BridgeKind.SLACK)
        assertEquals(null, slack.proxies.single())
        slack.failDisconnect = true
        assertTrue(dir.setWritable(false, false))
        try {
            ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)
            delay(100)
            assertTrue(slack.disconnects >= 1)
            assertEquals("Couldn't change the connection.", ctrl.ui.value.errorMessage)
        } finally {
            dir.setWritable(true, false)
        }
    }
}
