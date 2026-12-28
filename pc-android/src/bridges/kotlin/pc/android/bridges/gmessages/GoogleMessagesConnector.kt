package pc.android.bridges.gmessages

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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgePairingEvent
import pc.bridge.api.BridgeResult
import pc.bridge.api.LinkedDeviceConnector
import pc.bridge.api.MessageDeliveryStatus
import java.util.UUID

/**
 * On-device Google Messages linked-device connector backed by mautrix/gmessages libgm (AGPLv3).
 *
 * Security & privacy invariants:
 * - Runs completely on-device; no KeyLine server relays SMS/RCS messages.
 * - Pairing keys & auth session are stored encrypted inside [EncryptedBridgeStore].
 * - Fails closed when Tor is enabled and SOCKS5 proxy is unavailable.
 * - Labels all chats as not private via [BridgeKind.GOOGLE_MESSAGES.privacyNote].
 */
class GoogleMessagesConnector(
    private val store: EncryptedBridgeStore,
    private val engineFactory: GoogleMessagesEngineFactory,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LinkedDeviceConnector {

    override val kind: BridgeKind = BridgeKind.GOOGLE_MESSAGES

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 128)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    private val engineLock = Any()
    @Volatile private var engine: GoogleMessagesEngine? = null
    @Volatile private var activeAccount: BridgeAccount? = null
    @Volatile private var activeProxy: Pair<String, Int>? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = BridgeResult.Ok("Google Messages ready to pair.")

    override suspend fun startQrPairing(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        if (account.useTorProxy && socksProxy == null) {
            val err = BridgeError.ProxyUnavailable("Tor is not ready yet.")
            setState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        activeAccount = account
        activeProxy = socksProxy
        setState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = ensureEngine()
            eng.setProxy(if (socksProxy != null) "socks5://${socksProxy.first}:${socksProxy.second}" else "")
            eng.startQrPairing()
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val err = BridgeError.NetworkUnavailable("Could not start Google Messages pairing.", e.message)
            setState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun requestPairingCode(
        account: BridgeAccount,
        phoneNumber: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = BridgeResult.Err(
        BridgeError.Unsupported("Use QR code pairing for Google Messages."),
    )

    override suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        if (account.useTorProxy && socksProxy == null) {
            val err = BridgeError.ProxyUnavailable("Tor is not ready yet.")
            setState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        val sessionJson = secret.ifBlank {
            store.loadSessionBlob(account.id)?.toString(Charsets.UTF_8).orEmpty()
        }
        if (sessionJson.isBlank()) {
            val err = BridgeError.AuthFailed("Pair Google Messages with a QR code first.")
            setState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        activeAccount = account
        activeProxy = socksProxy
        setState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = ensureEngine()
            eng.setProxy(if (socksProxy != null) "socks5://${socksProxy.first}:${socksProxy.second}" else "")
            eng.connect(sessionJson)
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val err = BridgeError.NetworkUnavailable("Could not connect to Google Messages.", e.message)
            setState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun reconnect(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("No Google Messages account saved."))
        connect(acc, secret = "", socksProxy = activeProxy)
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(engineLock) {
            runCatching { engine?.disconnect() }
            runCatching { engine?.close() }
            engine = null
        }
        if (accId != null) setState(accId, BridgeConnectionState.Disconnected)
        else _state.value = BridgeConnectionState.Disconnected
    }

    override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Google Messages is not paired."))
        val eng = synchronized(engineLock) { engine }
        if (eng != null) {
            runCatching {
                val parsed = parseChats(acc.id, eng.listConversationsJson(limit.coerceIn(1, 200)))
                if (parsed.isNotEmpty()) store.saveChats(acc.id, parsed)
            }
        }
        BridgeResult.Ok(store.loadChats(acc.id).sortedByDescending { it.lastMessageAtMs }.take(limit))
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Google Messages is not paired."))
        val eng = synchronized(engineLock) { engine }
        if (eng != null) {
            runCatching {
                parseMessages(acc.id, chatId, eng.listMessagesJson(chatId, limit.coerceIn(1, 100)))
                    .forEach { store.appendMessage(it) }
            }
        }
        BridgeResult.Ok(store.loadMessages(acc.id, chatId).takeLast(limit))
    }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Google Messages is not paired."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Google Messages is not connected."))
        val body = text.trim()
        if (body.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
        try {
            val id = extractId(eng.sendText(chatId, body)) ?: "gm-${UUID.randomUUID()}"
            val msg = BridgeMessage(
                id = id,
                chatId = chatId,
                accountId = acc.id,
                kind = kind,
                senderLabel = "You",
                body = body,
                timestampMs = System.currentTimeMillis(),
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
            )
            store.appendMessage(msg)
            BridgeResult.Ok(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send Google Messages text.", e.message))
        }
    }

    override suspend fun sendImage(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        caption: String,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Google Messages is not paired."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Google Messages is not connected."))
        try {
            val id = extractId(eng.sendImage(chatId, bytes, mimeType, caption)) ?: "gm-img-${UUID.randomUUID()}"
            val msg = BridgeMessage(
                id = id,
                chatId = chatId,
                accountId = acc.id,
                kind = kind,
                senderLabel = "You",
                body = caption.ifBlank { "[Photo]" },
                timestampMs = System.currentTimeMillis(),
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
                mediaKind = BridgeMediaKind.IMAGE,
                mediaMimeType = mimeType,
            )
            store.appendMessage(msg)
            BridgeResult.Ok(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send Google Messages photo.", e.message))
        }
    }

    override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> = withContext(ioDispatcher) {
        val eng = synchronized(engineLock) { engine } ?: return@withContext BridgeResult.Ok(Unit)
        val last = messageIds.lastOrNull() ?: return@withContext BridgeResult.Ok(Unit)
        runCatching { eng.markRead(chatId, last) }
        BridgeResult.Ok(Unit)
    }

    override suspend fun unlink(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val acc = activeAccount
        synchronized(engineLock) {
            runCatching { engine?.unpair() }
            runCatching { engine?.close() }
            engine = null
        }
        if (acc != null) {
            store.deleteSessionBlob(acc.id)
            store.deleteAccount(acc.id)
            setState(acc.id, BridgeConnectionState.Disconnected)
        } else {
            _state.value = BridgeConnectionState.Disconnected
        }
        activeAccount = null
        BridgeResult.Ok(Unit)
    }

    internal fun onEngineEventJson(eventJson: String) {
        val acc = activeAccount ?: return
        val obj = runCatching { json.parseToJsonElement(eventJson).jsonObject }.getOrNull() ?: return
        when (obj.str("type")) {
            "qr" -> {
                val qr = obj.str("data")
                if (qr.isNotBlank()) {
                    _events.tryEmit(BridgeEvent.PairingUpdated(acc.id, BridgePairingEvent.QrCode(qr, timeoutSec = 60)))
                }
            }
            "paired" -> {
                val session = synchronized(engineLock) { engine }?.exportSessionJson().orEmpty()
                if (session.isNotBlank()) store.saveSessionBlob(acc.id, session.toByteArray(Charsets.UTF_8))
                val label = obj.str("display_name").ifBlank { "Google Messages" }
                setState(acc.id, BridgeConnectionState.Connected(label))
                _events.tryEmit(BridgeEvent.PairingUpdated(acc.id, BridgePairingEvent.Linked(acc.id, label)))
            }
            "connected" -> {
                setState(acc.id, BridgeConnectionState.Connected(obj.str("display_name").ifBlank { "Google Messages" }))
            }
            "message" -> {
                val chatId = obj.str("chat_id").ifBlank { return }
                val msg = BridgeMessage(
                    id = obj.str("id").ifBlank { "gm-${UUID.randomUUID()}" },
                    chatId = chatId,
                    accountId = acc.id,
                    kind = kind,
                    senderLabel = if (obj.bool("is_from_me") == true) "You" else obj.str("sender").ifBlank { "SMS" },
                    body = obj.str("body"),
                    timestampMs = obj.long("timestamp_ms") ?: System.currentTimeMillis(),
                    isFromMe = obj.bool("is_from_me") ?: false,
                    status = MessageDeliveryStatus.DELIVERED,
                )
                store.appendMessage(msg)
                _events.tryEmit(BridgeEvent.MessageReceived(msg))
            }
            "unpaired" -> {
                setState(acc.id, BridgeConnectionState.Disconnected)
                _events.tryEmit(BridgeEvent.LoggedOut(acc.id, "Google Messages unpaired."))
            }
            "error" -> {
                val err = BridgeError.NetworkUnavailable(obj.str("message").ifBlank { "Google Messages error." })
                setState(acc.id, BridgeConnectionState.Error(err))
            }
        }
    }

    private fun ensureEngine(): GoogleMessagesEngine = synchronized(engineLock) {
        engine ?: engineFactory.open { ev -> onEngineEventJson(ev) }.also { engine = it }
    }

    private fun parseChats(accountId: String, raw: String): List<BridgeChat> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id").ifBlank { return@mapNotNull null }
            BridgeChat(
                id = id,
                accountId = accountId,
                kind = kind,
                title = o.str("title").ifBlank { "Google Messages" },
                address = o.str("address").ifBlank { id },
                lastMessagePreview = o.str("last_message"),
                lastMessageAtMs = o.long("last_message_ms") ?: 0L,
                unreadCount = o.int("unread_count") ?: 0,
                isGroup = o.bool("is_group") ?: false,
            )
        }
    }

    private fun parseMessages(accountId: String, chatId: String, raw: String): List<BridgeMessage> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id").ifBlank { return@mapNotNull null }
            BridgeMessage(
                id = id,
                chatId = chatId,
                accountId = accountId,
                kind = kind,
                senderLabel = o.str("sender").ifBlank { "SMS" },
                body = o.str("body"),
                timestampMs = o.long("timestamp_ms") ?: 0L,
                isFromMe = o.bool("is_from_me") ?: false,
                status = MessageDeliveryStatus.DELIVERED,
            )
        }
    }

    private fun extractId(raw: String): String? =
        runCatching { json.parseToJsonElement(raw).jsonObject.str("id").takeIf { it.isNotBlank() } }.getOrNull()

    private fun setState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }

    private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.content.orEmpty()
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
}
