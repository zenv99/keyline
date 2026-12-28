package pc.android.bridges.cookie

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
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult
import pc.bridge.api.MessageDeliveryStatus
import java.io.Closeable
import java.util.UUID

/** On-device engine for one signed-in account. Implementations wrap an established library. */
interface CookieBridgeEngine : Closeable {
    fun setProxy(proxyUrl: String)
    fun connect(secret: String)
    fun disconnect()
    fun listChannelsJson(limit: Int): String
    fun listHistoryJson(chatId: String, limit: Int): String
    fun sendText(chatId: String, text: String): String
}

fun interface CookieBridgeEventListener {
    fun onEventJson(eventJson: String)
}

fun interface CookieBridgeEngineFactory {
    fun open(listener: CookieBridgeEventListener): CookieBridgeEngine
}

/**
 * Shared connector for X, Discord and LinkedIn direct messages.
 * The session stays in [EncryptedBridgeStore]. Nothing is logged.
 * If Tor is requested and no proxy is ready, the connection is refused.
 */
class CookieBridgeConnector(
    override val kind: BridgeKind,
    private val store: EncryptedBridgeStore,
    private val engineFactory: CookieBridgeEngineFactory,
    private val credentialOk: (String) -> Boolean,
    private val missingCredential: String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BridgeConnector {

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    private val engineLock = Any()
    @Volatile private var engine: CookieBridgeEngine? = null
    @Volatile private var activeAccount: BridgeAccount? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> {
        if (!credentialOk(secret.trim())) return BridgeResult.Err(BridgeError.AuthFailed(missingCredential))
        return BridgeResult.Ok("Saved sign-in looks usable.")
    }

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
        val raw = secret.ifBlank { store.loadSessionBlob(account.id)?.toString(Charsets.UTF_8).orEmpty() }
        if (!credentialOk(raw.trim())) {
            val err = BridgeError.AuthFailed(missingCredential)
            setState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        activeAccount = account
        setState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = synchronized(engineLock) {
                engine ?: engineFactory.open { ev -> onEngineEventJson(ev) }.also { engine = it }
            }
            eng.setProxy(if (socksProxy != null) "socks5://${socksProxy.first}:${socksProxy.second}" else "")
            eng.connect(raw.trim())
            store.saveSessionBlob(account.id, raw.trim().toByteArray(Charsets.UTF_8))
            setState(account.id, BridgeConnectionState.Connected(kind.displayName))
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            val err = BridgeError.NetworkUnavailable("Could not connect to ${kind.displayName}.")
            setState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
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
        val acc = activeAccount ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("${kind.displayName} is not connected."))
        val eng = synchronized(engineLock) { engine }
        if (eng != null) {
            runCatching {
                val parsed = parseChats(acc.id, eng.listChannelsJson(limit.coerceIn(1, 200)))
                if (parsed.isNotEmpty()) store.saveChats(acc.id, parsed)
            }
        }
        BridgeResult.Ok(store.loadChats(acc.id).sortedByDescending { it.lastMessageAtMs }.take(limit))
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = withContext(ioDispatcher) {
        val acc = activeAccount ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("${kind.displayName} is not connected."))
        val eng = synchronized(engineLock) { engine }
        if (eng != null) {
            runCatching {
                parseMessages(acc.id, chatId, eng.listHistoryJson(chatId, limit.coerceIn(1, 100))).forEach { store.appendMessage(it) }
            }
        }
        BridgeResult.Ok(store.loadMessages(acc.id, chatId).takeLast(limit))
    }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("${kind.displayName} is not connected."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("${kind.displayName} is not connected."))
        val body = text.trim()
        if (body.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
        try {
            val id = extractId(eng.sendText(chatId, body)) ?: "${kind.id}-${UUID.randomUUID()}"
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
        } catch (_: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send ${kind.displayName} message."))
        }
    }

    override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> = BridgeResult.Ok(Unit)

    override suspend fun unlink(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val acc = activeAccount
        disconnect()
        if (acc != null) {
            store.deleteSessionBlob(acc.id)
            store.deleteAccount(acc.id)
        }
        activeAccount = null
        BridgeResult.Ok(Unit)
    }

    internal fun onEngineEventJson(eventJson: String) {
        val acc = activeAccount ?: return
        val obj = runCatching { json.parseToJsonElement(eventJson).jsonObject }.getOrNull() ?: return
        if (obj.str("type") != "message") return
        val chatId = obj.str("chat_id").ifBlank { return }
        val fromMe = obj.bool("from_me") ?: obj.bool("is_from_me") ?: false
        val msg = BridgeMessage(
            id = obj.str("id").ifBlank { "${kind.id}-${UUID.randomUUID()}" },
            chatId = chatId,
            accountId = acc.id,
            kind = kind,
            senderLabel = if (fromMe) "You" else obj.str("sender").ifBlank { kind.displayName },
            body = obj.str("body"),
            timestampMs = obj.long("timestamp") ?: obj.long("timestamp_ms") ?: System.currentTimeMillis(),
            isFromMe = fromMe,
            status = MessageDeliveryStatus.DELIVERED,
        )
        store.appendMessage(msg)
        _events.tryEmit(BridgeEvent.MessageReceived(msg))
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
                title = o.str("title").ifBlank { kind.displayName },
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
            val fromMe = o.bool("from_me") ?: o.bool("is_from_me") ?: false
            BridgeMessage(
                id = id,
                chatId = chatId,
                accountId = accountId,
                kind = kind,
                senderLabel = if (fromMe) "You" else o.str("sender").ifBlank { kind.displayName },
                body = o.str("body"),
                timestampMs = o.long("timestamp") ?: o.long("timestamp_ms") ?: 0L,
                isFromMe = fromMe,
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
