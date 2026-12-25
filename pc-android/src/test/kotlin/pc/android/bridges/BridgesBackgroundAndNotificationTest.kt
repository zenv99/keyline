package pc.android.bridges

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridgesentry.BridgeMessageNote
import pc.android.bridgesentry.BridgeNoteFormat
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.LinkedDeviceConnector
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class BridgesBackgroundAndNotificationTest {

    private class StubLinkedConnector(override val kind: BridgeKind) : LinkedDeviceConnector {
        override val state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
        val eventsFlow = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 16)
        override val events: Flow<BridgeEvent> = eventsFlow
        var connectCalls = 0
        var disconnectCalls = 0

        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?): BridgeResult<Unit> {
            connectCalls += 1
            state.value = BridgeConnectionState.Connected("ok")
            return BridgeResult.Ok(Unit)
        }
        override suspend fun disconnect() {
            disconnectCalls += 1
            state.value = BridgeConnectionState.Disconnected
        }
        override suspend fun listChats(limit: Int) = BridgeResult.Ok(emptyList<BridgeChat>())
        override suspend fun listMessages(chatId: String, limit: Int) = BridgeResult.Ok(emptyList<BridgeMessage>())
        override suspend fun sendMessage(chatId: String, text: String) =
            BridgeResult.Ok(BridgeMessage("m", chatId, "acc", kind, "You", text, 1L, true))
        override suspend fun startQrPairing(account: BridgeAccount, socksProxy: Pair<String, Int>?) = BridgeResult.Ok(Unit)
        override suspend fun requestPairingCode(account: BridgeAccount, phoneNumber: String, socksProxy: Pair<String, Int>?) = BridgeResult.Ok("ABCD-1234")
        override suspend fun reconnect() = BridgeResult.Ok(Unit)
    }

    @Test
    fun notificationFormatRespectsPreviewPrivacyModes() {
        val note = BridgeMessageNote("whatsapp", "WhatsApp", "c1", "Sam", "Secret text")

        assertEquals("Sam · WhatsApp", BridgeNoteFormat.title(note, BridgeNoteFormat.MODE_MESSAGE))
        assertEquals("Secret text", BridgeNoteFormat.body(note, BridgeNoteFormat.MODE_MESSAGE))

        assertEquals("Sam · WhatsApp", BridgeNoteFormat.title(note, BridgeNoteFormat.MODE_CONTACT))
        assertEquals("New message", BridgeNoteFormat.body(note, BridgeNoteFormat.MODE_CONTACT))

        assertEquals("New message", BridgeNoteFormat.title(note, BridgeNoteFormat.MODE_HIDDEN))
        assertEquals("New message", BridgeNoteFormat.body(note, BridgeNoteFormat.MODE_HIDDEN))
        assertFalse(BridgeNoteFormat.title(note, BridgeNoteFormat.MODE_HIDDEN).contains("Sam"))
        assertFalse(BridgeNoteFormat.title(note, BridgeNoteFormat.MODE_HIDDEN).contains("WhatsApp"))
        assertEquals("New message", BridgeNoteFormat.publicText())
    }

    @Test
    fun backgroundRuntimeConnectsNotifiesRespectsOpenChatAndStopsOnUnlink() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val store = EncryptedBridgeStore(
            Files.createTempDirectory("kl-bg-test").toFile(),
            AesGcmBridgeCipher(ByteArray(32) { 0x11 }),
        )
        val waAcc = BridgeAccount("whatsapp-primary", BridgeKind.WHATSAPP, "WhatsApp", "1555@s.whatsapp.net", useTorProxy = false)
        val bbAcc = BridgeAccount("bluebubbles-primary", BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "https://mac.local", useTorProxy = false)
        store.saveAccount(waAcc, "")
        store.saveAccount(bbAcc, "pw")

        val bb = StubLinkedConnector(BridgeKind.IMESSAGE_BLUEBUBBLES)
        val wa = StubLinkedConnector(BridgeKind.WHATSAPP)
        val runtime = BridgesRuntime(store, bb, wa, socksProxyProvider = { null }, scope = scope)

        val notified = mutableListOf<BridgeMessageNote>()
        val cancelled = mutableListOf<Pair<String, String>>()
        runtime.startBackground(
            notify = { notified += it },
            cancel = { k, c -> cancelled += k to c },
        )
        scope.advanceUntilIdle()

        assertEquals(1, wa.connectCalls)
        assertEquals(1, bb.connectCalls)

        // Incoming WhatsApp & iMessage messages notify when Bridges screen is closed
        wa.eventsFlow.tryEmit(
            BridgeEvent.MessageReceived(
                BridgeMessage("m1", "chat-wa", waAcc.id, BridgeKind.WHATSAPP, "Sam", "Hello from WA", 100L, isFromMe = false),
            ),
        )
        bb.eventsFlow.tryEmit(
            BridgeEvent.MessageReceived(
                BridgeMessage("m2", "chat-bb", bbAcc.id, BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "Hello from Mac", 101L, isFromMe = false),
            ),
        )
        // Outgoing messages must not notify
        wa.eventsFlow.tryEmit(
            BridgeEvent.MessageReceived(
                BridgeMessage("m3", "chat-wa", waAcc.id, BridgeKind.WHATSAPP, "You", "My own msg", 102L, isFromMe = true),
            ),
        )
        scope.advanceUntilIdle()
        assertEquals(2, notified.size)
        assertEquals("WhatsApp", notified[0].kindLabel)
        assertEquals("iMessage", notified[1].kindLabel)

        // Opening a chat cancels its notification and suppresses further alerts for that chat
        runtime.setOpenChat(BridgeKind.WHATSAPP, "chat-wa")
        assertEquals(listOf("whatsapp" to "chat-wa"), cancelled)
        wa.eventsFlow.tryEmit(
            BridgeEvent.MessageReceived(
                BridgeMessage("m4", "chat-wa", waAcc.id, BridgeKind.WHATSAPP, "Sam", "While reading", 103L, isFromMe = false),
            ),
        )
        scope.advanceUntilIdle()
        assertEquals(2, notified.size)

        // After unlink/disconnect (account removed from store), radio wake does not reconnect
        store.deleteAccount(waAcc.id)
        store.deleteAccount(bbAcc.id)
        runtime.stopBackground()
        scope.advanceUntilIdle()
        assertEquals(1, wa.disconnectCalls)
        assertEquals(1, bb.disconnectCalls)

        runtime.onRadioWake()
        scope.advanceUntilIdle()
        assertEquals(1, wa.connectCalls)
        assertEquals(1, bb.connectCalls)
        assertTrue(notified.size == 2)
    }
}
