package pc.android.bridges

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesRoute
import pc.android.home.AddContactPlatform
import pc.android.home.ChatFilter
import pc.android.home.ChatRowUi
import pc.android.home.bridgeRowId
import pc.android.home.filterCombined
import pc.android.home.filterFor
import pc.android.home.parseBridgeRowId
import pc.android.home.platformLabel
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.MessageDeliveryStatus
import java.io.File
import java.nio.file.Files

class MoreBridgesControllerAndHomeTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-more-bridges-ui").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class StubConnector(override val kind: BridgeKind) : BridgeConnector {
        val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        override val state: StateFlow<BridgeConnectionState> = _state
        val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 32)
        override val events: Flow<BridgeEvent> = _events

        var lastConnectSecret: String? = null
        var lastProxy: Pair<String, Int>? = null
        val chats = mutableListOf<BridgeChat>()
        val sent = mutableListOf<Pair<String, String>>()
        var unlinked = false

        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) =
            BridgeResult.Ok("ok")

        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            lastConnectSecret = secret
            lastProxy = socksProxy
            _state.value = BridgeConnectionState.Connected(kind.displayName)
            _events.tryEmit(BridgeEvent.ConnectionChanged(account.id, _state.value))
            return BridgeResult.Ok(Unit)
        }

        override suspend fun disconnect() {
            _state.value = BridgeConnectionState.Disconnected
        }

        override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = BridgeResult.Ok(chats.toList())
        override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = BridgeResult.Ok(emptyList())

        override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
            sent += chatId to text
            return BridgeResult.Ok(
                BridgeMessage(
                    id = "m-${sent.size}",
                    chatId = chatId,
                    accountId = "${kind.id}-primary",
                    kind = kind,
                    senderLabel = "You",
                    body = text,
                    timestampMs = 1700000000000L + sent.size,
                    isFromMe = true,
                    status = MessageDeliveryStatus.SENT,
                ),
            )
        }

        override suspend fun markRead(chatId: String, messageIds: List<String>) = BridgeResult.Ok(Unit)

        override suspend fun unlink(): BridgeResult<Unit> {
            unlinked = true
            _state.value = BridgeConnectionState.Disconnected
            return BridgeResult.Ok(Unit)
        }
    }

    @Test
    fun combinedChatsSupportsAllSixNewPlatformsLabelsAndFilters() {
        val six = listOf(
            AddContactPlatform.TELEGRAM to ChatFilter.TELEGRAM,
            AddContactPlatform.MESSENGER to ChatFilter.MESSENGER,
            AddContactPlatform.INSTAGRAM to ChatFilter.INSTAGRAM,
            AddContactPlatform.GOOGLE_MESSAGES to ChatFilter.GOOGLE_MESSAGES,
            AddContactPlatform.SLACK to ChatFilter.SLACK,
            AddContactPlatform.MESHCORE to ChatFilter.MESHCORE,
        )
        val rows = six.mapIndexed { idx, (platform, filter) ->
            assertEquals(filter, filterFor(platform))
            val label = platformLabel(platform)
            assertEquals(filter.label, label)
            val id = bridgeRowId(platform, "acc-$idx", "chat-$idx")
            val parsed = parseBridgeRowId(id)
            assertNotNull(parsed)
            assertEquals(platform, parsed!!.first)
            ChatRowUi(
                id = id,
                title = "Peer $idx",
                preview = "hi",
                time = "12:00",
                unread = 0,
                deletable = false,
                replyable = false,
                platformLabel = label,
                sortMs = 1000L + idx,
            )
        }
        assertEquals(6, filterCombined(rows, ChatFilter.ALL).size)
        for ((_, filter) in six) {
            val filtered = filterCombined(rows, filter)
            assertEquals(1, filtered.size)
            assertEquals(filter.label, filtered[0].platformLabel)
        }
    }

    @Test
    fun extraBridgeConnectSendDraftIsolationAndUnlink() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(22)))
        val bb = StubConnector(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val slack = StubConnector(BridgeKind.SLACK)
        slack.chats += BridgeChat("C1", "slack-primary", BridgeKind.SLACK, "#ops", "C1", "ping", 2000L, 0, true)
        slack.chats += BridgeChat("C2", "slack-primary", BridgeKind.SLACK, "#general", "C2", "hey", 1000L, 0, true)

        val ctrl = BridgesController(
            store = store,
            blueBubbles = bb,
            socksProxyProvider = { "127.0.0.1" to 9050 },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            slack = slack,
            slackAvailable = true,
            telegramAvailable = false,
        )

        // Disabled platform cannot be opened
        ctrl.openExtraBridgeCard(BridgeKind.TELEGRAM)
        assertEquals(BridgesRoute.Hub, ctrl.ui.value.route)

        // Open Slack setup, enter token + d cookie, connect through Tor SOCKS5
        ctrl.openExtraBridgeCard(BridgeKind.SLACK)
        assertEquals(BridgesRoute.ExtraSetup(BridgeKind.SLACK), ctrl.ui.value.route)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxc-test")
        ctrl.onExtraSecondaryChanged(BridgeKind.SLACK, "xoxd-cookie")
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)   // 2.2.55: Tor starts OFF; turn it on to test the Tor route
        ctrl.connectExtraBridge(BridgeKind.SLACK)

        assertEquals("xoxc-test|xoxd-cookie", slack.lastConnectSecret)
        assertEquals("127.0.0.1" to 9050, slack.lastProxy)
        assertEquals(BridgesRoute.ChatList, ctrl.ui.value.route)
        assertEquals(2, ctrl.ui.value.visibleChats.size)

        // Draft isolation between C1 and C2
        ctrl.openChat("C1")
        ctrl.onComposerChanged("draft for ops")
        ctrl.navigateBack()
        ctrl.openChat("C2")
        assertEquals("", ctrl.ui.value.composerText)
        ctrl.onComposerChanged("hello general")
        ctrl.sendCurrentMessage()
        assertEquals(listOf("C2" to "hello general"), slack.sent)

        // Return to C1 and confirm draft stayed isolated
        ctrl.navigateBack()
        ctrl.openChat("C1")
        assertEquals("draft for ops", ctrl.ui.value.composerText)

        // Unlink wipes account and drafts
        ctrl.unlinkExtraBridge(BridgeKind.SLACK)
        assertTrue(slack.unlinked)
        assertEquals(BridgesRoute.Hub, ctrl.ui.value.route)
        assertFalse(ctrl.ui.value.extraBridges[BridgeKind.SLACK]?.isConnected == true)
    }

    @Test
    fun extraBridgeFailsClosedWhenTorUnavailable() {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(23)))
        val bb = StubConnector(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val slack = StubConnector(BridgeKind.SLACK)
        val ctrl = BridgesController(
            store = store,
            blueBubbles = bb,
            socksProxyProvider = { null },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            slack = slack,
            slackAvailable = true,
        )
        ctrl.openExtraBridgeCard(BridgeKind.SLACK)
        ctrl.onExtraSecretChanged(BridgeKind.SLACK, "xoxp-test")
        ctrl.onExtraUseTorChanged(BridgeKind.SLACK, true)   // 2.2.55: Tor starts OFF; turn it on to test fail-closed
        ctrl.connectExtraBridge(BridgeKind.SLACK)

        assertEquals("Tor is not ready yet.", ctrl.ui.value.errorMessage)
        assertEquals(null, slack.lastConnectSecret)
    }
}
