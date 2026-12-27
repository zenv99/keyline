package pc.android.bridges.meshcore

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.MessageDeliveryStatus
import java.util.UUID

/**
 * On-device MeshCore companion radio bridge connector (MIT Companion Radio Protocol).
 *
 * Security & privacy invariants:
 * - Communicates directly with the user's local MeshCore companion radio (no internet or KeyLine server).
 * - Does not touch KeyLine's Meshtastic code or AndroidManifest.xml.
 * - Stores synced radio chats/messages encrypted inside [EncryptedBridgeStore].
 * - Labels all MeshCore chats via [BridgeKind.MESHCORE.privacyNote].
 */
class MeshCoreConnector(
    private val store: EncryptedBridgeStore,
    private val transportFactory: MeshCoreTransportFactory = MeshCoreTransportFactory { TcpMeshCoreTransport() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BridgeConnector {

    override val kind: BridgeKind = BridgeKind.MESHCORE

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 128)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    private val lock = Any()
    @Volatile private var transport: MeshCoreTransport? = null
    @Volatile private var activeAccount: BridgeAccount? = null

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> {
        if (MeshCoreEndpoint.parse(endpoint) == null) {
            return BridgeResult.Err(BridgeError.InvalidConfig("Enter ble:AA:BB:CC:DD:EE:FF, usb:auto, or host:port."))
        }
        return BridgeResult.Ok("MeshCore address looks valid.")
    }

    override suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        if (account.endpoint.isBlank()) {
            val err = BridgeError.InvalidConfig("Enter your MeshCore radio address.")
            setState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        activeAccount = account
        setState(account.id, BridgeConnectionState.Connecting)
        try {
            val t = synchronized(lock) {
                runCatching { transport?.close() }
                transportFactory.create().also { transport = it }
            }
            t.open(account.endpoint) { frame -> onRadioFrame(frame) }
            t.sendFrame(MeshCoreProtocol.cmdDeviceQuery())
            t.sendFrame(MeshCoreProtocol.cmdAppStart("KeyLine"))
            t.sendFrame(MeshCoreProtocol.cmdGetContacts())
            t.sendFrame(MeshCoreProtocol.cmdSyncNextMessage())
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val err = BridgeError.NetworkUnavailable("Could not reach MeshCore radio.", e.message)
            setState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(lock) {
            runCatching { transport?.close() }
            transport = null
        }
        if (accId != null) setState(accId, BridgeConnectionState.Disconnected)
        else _state.value = BridgeConnectionState.Disconnected
    }

    override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("MeshCore radio is not connected."))
        BridgeResult.Ok(store.loadChats(acc.id).sortedByDescending { it.lastMessageAtMs }.take(limit))
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("MeshCore radio is not connected."))
        BridgeResult.Ok(store.loadMessages(acc.id, chatId).takeLast(limit))
    }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("MeshCore radio is not connected."))
        val t = synchronized(lock) { transport }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("MeshCore radio is not connected."))
        val body = text.trim()
        if (body.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))

        val nowSec = System.currentTimeMillis() / 1000L
        val frame = if (chatId.startsWith("ch:")) {
            val chIdx = chatId.removePrefix("ch:").toIntOrNull()
                ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Invalid MeshCore channel."))
            MeshCoreProtocol.cmdSendChannelText(chIdx, body, nowSec)
        } else {
            val prefix = MeshCoreProtocol.hexToBytes6(chatId)
                ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Invalid MeshCore contact key prefix."))
            MeshCoreProtocol.cmdSendDirectText(prefix, body, nowSec)
        }
        try {
            t.sendFrame(frame)
            val msg = BridgeMessage(
                id = "mc-${UUID.randomUUID()}",
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.MESHCORE,
                senderLabel = "You",
                body = body,
                timestampMs = nowSec * 1000L,
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
            )
            store.appendMessage(msg)
            BridgeResult.Ok(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send MeshCore message.", e.message))
        }
    }

    internal fun onRadioFrame(payload: ByteArray) {
        val acc = activeAccount ?: return
        when (val decoded = MeshCoreProtocol.parseFrame(payload)) {
            is MeshCoreProtocol.DecodedFrame.SelfInfo -> {
                setState(acc.id, BridgeConnectionState.Connected(decoded.nodeName))
            }
            is MeshCoreProtocol.DecodedFrame.Contact -> {
                upsertChat(
                    acc.id,
                    BridgeChat(
                        id = decoded.pubKeyPrefixHex,
                        accountId = acc.id,
                        kind = BridgeKind.MESHCORE,
                        title = decoded.name,
                        address = decoded.pubKeyPrefixHex,
                        isGroup = false,
                    ),
                )
            }
            is MeshCoreProtocol.DecodedFrame.DirectMessage -> {
                val msg = BridgeMessage(
                    id = "mc-${decoded.pubKeyPrefixHex}-${decoded.timestampSec}",
                    chatId = decoded.pubKeyPrefixHex,
                    accountId = acc.id,
                    kind = BridgeKind.MESHCORE,
                    senderLabel = decoded.pubKeyPrefixHex,
                    body = decoded.text,
                    timestampMs = decoded.timestampSec * 1000L,
                    isFromMe = false,
                    status = MessageDeliveryStatus.DELIVERED,
                )
                store.appendMessage(msg)
                _events.tryEmit(BridgeEvent.MessageReceived(msg))
                // Request next queued message from companion radio
                runCatching { synchronized(lock) { transport }?.sendFrame(MeshCoreProtocol.cmdSyncNextMessage()) }
            }
            is MeshCoreProtocol.DecodedFrame.ChannelMessage -> {
                val chatId = "ch:${decoded.channelIdx}"
                upsertChat(
                    acc.id,
                    BridgeChat(
                        id = chatId,
                        accountId = acc.id,
                        kind = BridgeKind.MESHCORE,
                        title = "Channel ${decoded.channelIdx}",
                        address = chatId,
                        lastMessagePreview = decoded.text,
                        lastMessageAtMs = decoded.timestampSec * 1000L,
                        isGroup = true,
                    ),
                )
                val msg = BridgeMessage(
                    id = "mc-ch${decoded.channelIdx}-${decoded.timestampSec}",
                    chatId = chatId,
                    accountId = acc.id,
                    kind = BridgeKind.MESHCORE,
                    senderLabel = "Channel ${decoded.channelIdx}",
                    body = decoded.text,
                    timestampMs = decoded.timestampSec * 1000L,
                    isFromMe = false,
                    status = MessageDeliveryStatus.DELIVERED,
                )
                store.appendMessage(msg)
                _events.tryEmit(BridgeEvent.MessageReceived(msg))
                runCatching { synchronized(lock) { transport }?.sendFrame(MeshCoreProtocol.cmdSyncNextMessage()) }
            }
            is MeshCoreProtocol.DecodedFrame.MsgWaitingPush -> {
                runCatching { synchronized(lock) { transport }?.sendFrame(MeshCoreProtocol.cmdSyncNextMessage()) }
            }
            else -> Unit
        }
    }

    private fun upsertChat(accountId: String, chat: BridgeChat) {
        val existing = store.loadChats(accountId)
        val merged = (existing.filterNot { it.id == chat.id } + chat).sortedByDescending { it.lastMessageAtMs }
        store.saveChats(accountId, merged)
        _events.tryEmit(BridgeEvent.ChatUpdated(chat))
    }

    private fun setState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }
}
