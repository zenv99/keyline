package pc.android.bridges.signal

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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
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
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * On-device Signal linked-device connector backed by presage (Whisperfish, AGPL-3.0-only).
 *
 * Security & privacy invariants:
 * - Encrypted at rest from byte 0 via presage-store-sqlite's bundled SQLCipher using a 32-byte
 *   random key wrapped inside [EncryptedBridgeStore] (Android Keystore AES-256-GCM).
 * - Tor: refuses to connect whenever Tor is on, because the Signal library used here has no
 *   SOCKS proxy setting for its HTTP, websocket or attachment connections.
 * - Never logs keys, UUIDs, QR codes, or message contents.
 */
class SignalConnector(
    private val store: EncryptedBridgeStore,
    private val workDir: File,
    private val engineFactory: SignalEngineFactory,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val rng: SecureRandom = SecureRandom(),
) : LinkedDeviceConnector {

    override val kind: BridgeKind = BridgeKind.SIGNAL

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 128)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    @Volatile private var engine: SignalEngine? = null
    @Volatile private var activeAccount: BridgeAccount? = null
    @Volatile private var activeProxy: Pair<String, Int>? = null

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = BridgeResult.Ok("Signal linked device")

    override suspend fun startQrPairing(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        val proxyErr = validateProxy(account, socksProxy)
        if (proxyErr != null) {
            updateState(account.id, BridgeConnectionState.Error(proxyErr))
            return@withContext BridgeResult.Err(proxyErr)
        }
        updateState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = prepareEngine(account, socksProxy, resetSession = true)
            eng.startQrPairing("KeyLine")
            BridgeResult.Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val err = BridgeError.NetworkUnavailable("Could not start Signal QR link.")
            updateState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun requestPairingCode(
        account: BridgeAccount,
        phoneNumber: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> =
        BridgeResult.Err(BridgeError.Unsupported("Signal links with a QR code only."))

    override suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        val proxyErr = validateProxy(account, socksProxy)
        if (proxyErr != null) {
            updateState(account.id, BridgeConnectionState.Error(proxyErr))
            return@withContext BridgeResult.Err(proxyErr)
        }
        val dbKey = store.loadSessionBlob(account.id)
        val dbFile = encryptedDbFile(account.id)
        if (dbKey == null || dbKey.size != DB_KEY_LEN || !dbFile.exists()) {
            val err = BridgeError.AuthFailed("Signal is not linked on this phone.")
            updateState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        updateState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = prepareEngine(account, socksProxy, resetSession = false)
            eng.connect()
            BridgeResult.Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val err = BridgeError.NetworkUnavailable("Could not connect to Signal.")
            updateState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun reconnect(): BridgeResult<Unit> {
        val acc = activeAccount ?: return BridgeResult.Err(BridgeError.AuthFailed("Signal is not linked."))
        return connect(acc, secret = "", socksProxy = activeProxy)
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(lock) {
            runCatching { engine?.close() }
            engine = null
        }
        if (accId != null) {
            updateState(accId, BridgeConnectionState.Disconnected)
        } else {
            _state.value = BridgeConnectionState.Disconnected
        }
    }

    override suspend fun unlink(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(lock) {
            runCatching { engine?.close() }
            engine = null
            if (accId != null) deleteEncryptedDbFilesLocked(accId)
        }
        if (accId != null) {
            store.deleteAccount(accId)
            activeAccount = null
            activeProxy = null
            updateState(accId, BridgeConnectionState.Disconnected)
        } else {
            _state.value = BridgeConnectionState.Disconnected
        }
        BridgeResult.Ok(Unit)
    }

    override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        val sorted = store.loadChats(acc.id).sortedByDescending { it.lastMessageAtMs }.take(limit.coerceIn(1, 200))
        BridgeResult.Ok(sorted)
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> =
        withContext(ioDispatcher) {
            val acc = activeAccount
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
            BridgeResult.Ok(store.loadMessages(acc.id, chatId).takeLast(limit.coerceIn(1, 200)))
        }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> =
        withContext(ioDispatcher) {
            val acc = activeAccount
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
            val eng = engine
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
            val isGroup = chatId.startsWith("group:")
            val ack = parseSendAck(eng.sendText(chatId, isGroup, clean))
            if (ack.error != null) return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable(ack.error))
            val msg = BridgeMessage(
                id = ack.id,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.SIGNAL,
                senderLabel = "You",
                body = clean,
                timestampMs = ack.timestampMs,
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
            )
            store.appendMessage(msg)
            upsertChatPreview(acc.id, chatId, clean, ack.timestampMs, isGroup = isGroup)
            BridgeResult.Ok(msg)
        }

    override suspend fun sendImage(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        caption: String,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        val eng = engine
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        if (bytes.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Picture is empty."))
        val isGroup = chatId.startsWith("group:")
        val cleanMime = mimeType.ifBlank { "image/jpeg" }
        val ack = parseSendAck(eng.sendAttachment(chatId, isGroup, bytes, cleanMime, caption.trim(), isVoice = false, durationSec = 0))
        if (ack.error != null) return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable(ack.error))
        val mediaId = "sig-img-${ack.id}"
        store.saveMediaBlob(acc.id, mediaId, bytes)
        val preview = caption.trim().ifEmpty { "[Picture]" }
        val msg = BridgeMessage(
            id = ack.id,
            chatId = chatId,
            accountId = acc.id,
            kind = BridgeKind.SIGNAL,
            senderLabel = "You",
            body = preview,
            timestampMs = ack.timestampMs,
            isFromMe = true,
            status = MessageDeliveryStatus.SENT,
            mediaKind = BridgeMediaKind.IMAGE,
            mediaId = mediaId,
            mediaMimeType = cleanMime,
        )
        store.appendMessage(msg)
        upsertChatPreview(acc.id, chatId, preview, ack.timestampMs, isGroup = isGroup)
        BridgeResult.Ok(msg)
    }

    override suspend fun sendVoice(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        durationSec: Int,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        val eng = engine
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        if (bytes.isEmpty()) return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Voice message is empty."))
        val isGroup = chatId.startsWith("group:")
        val cleanMime = mimeType.ifBlank { "audio/aac" }
        val cleanSec = durationSec.coerceAtLeast(1)
        val ack = parseSendAck(eng.sendAttachment(chatId, isGroup, bytes, cleanMime, "", isVoice = true, durationSec = cleanSec))
        if (ack.error != null) return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable(ack.error))
        val mediaId = "sig-voice-${ack.id}"
        store.saveMediaBlob(acc.id, mediaId, bytes)
        val preview = formatVoicePreview(cleanSec)
        val msg = BridgeMessage(
            id = ack.id,
            chatId = chatId,
            accountId = acc.id,
            kind = BridgeKind.SIGNAL,
            senderLabel = "You",
            body = preview,
            timestampMs = ack.timestampMs,
            isFromMe = true,
            status = MessageDeliveryStatus.SENT,
            mediaKind = BridgeMediaKind.VOICE,
            mediaId = mediaId,
            mediaMimeType = cleanMime,
            mediaDurationSec = cleanSec,
        )
        store.appendMessage(msg)
        upsertChatPreview(acc.id, chatId, preview, ack.timestampMs, isGroup = isGroup)
        BridgeResult.Ok(msg)
    }

    override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> =
        withContext(ioDispatcher) {
            val eng = engine ?: return@withContext BridgeResult.Ok(Unit)
            val ids = messageIds.map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.isEmpty() || chatId.startsWith("group:")) return@withContext BridgeResult.Ok(Unit)
            runCatching { eng.markRead(chatId, ids.joinToString(",")) }
            BridgeResult.Ok(Unit)
        }


    /**
     * Add contact: resolve a phone number to a Signal chat id (ACI, or pni:<uuid> if ACI is hidden).
     * Uses Signal contact discovery (CDSI) in the native engine.
     * Not on Signal: [BridgeResult.Err] with "This number is not on Signal."
     * The number is not logged.
     */
    suspend fun lookupPhoneNumber(phoneNumber: String): BridgeResult<String> = withContext(ioDispatcher) {
        val eng = engine
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Signal is not connected."))
        val raw = runCatching { eng.lookupPhone(phoneNumber) }.getOrElse {
            return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Could not look up that number."))
        }
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Could not look up that number."))
        val id = obj.str("id")
        if (!id.isNullOrBlank()) return@withContext BridgeResult.Ok(id)
        if (obj.bool("notFound") == true) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("This number is not on Signal."))
        }
        val err = obj.str("error") ?: "Could not look up that number."
        BridgeResult.Err(BridgeError.InvalidConfig(err))
    }

    // ---- Internal lifecycle & event handling ----

    private fun prepareEngine(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
        resetSession: Boolean,
    ): SignalEngine = synchronized(lock) {
        runCatching { engine?.close() }
        engine = null

        workDir.mkdirs()
        val dbFile = encryptedDbFile(account.id)
        val dbKey: ByteArray = if (resetSession) {
            deleteEncryptedDbFilesLocked(account.id)
            ByteArray(DB_KEY_LEN).also { key ->
                rng.nextBytes(key)
                store.saveSessionBlob(account.id, key)
            }
        } else {
            val existingKey = store.loadSessionBlob(account.id)
            require(existingKey != null && existingKey.size == DB_KEY_LEN) {
                "Missing encrypted Signal session key"
            }
            existingKey
        }

        activeAccount = account
        activeProxy = if (account.useTorProxy) socksProxy else null

        // Signal never connects while Tor is on (validateProxy), so no proxy is passed.
        val proxyUrl = ""

        val keyCopy = dbKey.copyOf()
        try {
            val eng = engineFactory.open(dbFile.absolutePath, keyCopy, proxyUrl) { eventJson ->
                handleNativeEvent(account.id, eventJson)
            }
            restrictOwnerOnly(dbFile)
            engine = eng
            eng
        } finally {
            keyCopy.fill(0)
            dbKey.fill(0)
        }
    }

    internal fun handleNativeEvent(accountId: String, rawJson: String) {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return
        when (obj.str("type")) {
            "qr" -> {
                val code = obj.str("code").orEmpty()
                val timeout = obj.int("timeoutSec") ?: 180
                if (code.isNotEmpty()) {
                    _events.tryEmit(BridgeEvent.PairingUpdated(accountId, BridgePairingEvent.QrCode(code, timeout)))
                }
            }
            "pair_error" -> {
                val msg = obj.str("message").orEmpty().ifBlank { "Could not link Signal." }
                _events.tryEmit(
                    BridgeEvent.PairingUpdated(accountId, BridgePairingEvent.Failed(BridgeError.NetworkUnavailable(msg))),
                )
            }
            "pair_success" -> {
                val id = obj.str("id").orEmpty()
                val acc = activeAccount
                if (acc != null) {
                    val updated = acc.copy(endpoint = id.ifBlank { acc.endpoint })
                    activeAccount = updated
                    store.saveAccount(updated, secret = "")
                }
                _events.tryEmit(BridgeEvent.PairingUpdated(accountId, BridgePairingEvent.Linked(id, "Signal")))
            }
            "connected" -> updateState(accountId, BridgeConnectionState.Connected("Signal"))
            "disconnected" -> updateState(accountId, BridgeConnectionState.Disconnected)
            "logged_out" -> {
                val reason = obj.str("reason").orEmpty().ifBlank { "Signal was unlinked." }
                synchronized(lock) {
                    runCatching { engine?.close() }
                    engine = null
                    deleteEncryptedDbFilesLocked(accountId)
                }
                store.deleteSessionBlob(accountId)
                updateState(accountId, BridgeConnectionState.Error(BridgeError.AuthFailed("Signal was unlinked. Link again.")))
                _events.tryEmit(BridgeEvent.LoggedOut(accountId, reason))
            }
            "message" -> handleIncomingMessageEvent(accountId, obj)
            "receipt" -> handleReceiptEvent(accountId, obj)
            "error" -> {
                val msg = obj.str("message").orEmpty().ifBlank { "Signal connection error." }
                updateState(accountId, BridgeConnectionState.Error(BridgeError.NetworkUnavailable(msg)))
            }
        }
    }

    private fun handleIncomingMessageEvent(accountId: String, obj: JsonObject) {
        val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: "sig-${UUID.randomUUID()}"
        val chatId = obj.str("chatId")?.takeIf { it.isNotBlank() } ?: return
        val sender = obj.str("senderName")?.takeIf { it.isNotBlank() }
            ?: obj.str("senderId")?.take(8)
            ?: "Contact"
        val isFromMe = obj.bool("isFromMe") ?: false
        val isGroup = obj.bool("isGroup") ?: chatId.startsWith("group:")
        val ts = obj.long("timestampMs") ?: System.currentTimeMillis()
        val mediaKind = when (obj.str("mediaKind")?.lowercase()) {
            "image" -> BridgeMediaKind.IMAGE
            "voice" -> BridgeMediaKind.VOICE
            else -> BridgeMediaKind.NONE
        }
        val mediaMime = obj.str("mediaMimeType")
        var mediaId: String? = null
        val mediaB64 = obj.str("mediaB64")
        if (!mediaB64.isNullOrEmpty() && mediaKind != BridgeMediaKind.NONE) {
            val bytes = runCatching { Base64.getDecoder().decode(mediaB64) }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                mediaId = "sig-${mediaKind.name.lowercase()}-$id"
                store.saveMediaBlob(accountId, mediaId, bytes)
            }
        }
        val rawBody = obj.str("body").orEmpty()
        val body = rawBody.ifBlank {
            when (mediaKind) {
                BridgeMediaKind.IMAGE -> "[Picture]"
                BridgeMediaKind.VOICE -> "[Voice message]"
                BridgeMediaKind.NONE -> ""
            }
        }
        if (body.isEmpty() && mediaId == null) return

        val msg = BridgeMessage(
            id = id,
            chatId = chatId,
            accountId = accountId,
            kind = BridgeKind.SIGNAL,
            senderLabel = if (isFromMe) "You" else sender,
            body = body,
            timestampMs = ts,
            isFromMe = isFromMe,
            status = if (isFromMe) MessageDeliveryStatus.SENT else MessageDeliveryStatus.DELIVERED,
            mediaKind = mediaKind,
            mediaId = mediaId,
            mediaMimeType = mediaMime,
        )
        store.appendMessage(msg)
        val chat = upsertChatPreview(accountId, chatId, body, ts, isGroup = isGroup, fallbackTitle = sender)
        _events.tryEmit(BridgeEvent.ChatUpdated(chat))
        _events.tryEmit(BridgeEvent.MessageReceived(msg))
    }

    private fun handleReceiptEvent(accountId: String, obj: JsonObject) {
        val chatId = obj.str("chatId")?.takeIf { it.isNotBlank() } ?: return
        val status = when (obj.str("status")?.uppercase()) {
            "READ" -> MessageDeliveryStatus.READ
            "DELIVERED" -> MessageDeliveryStatus.DELIVERED
            else -> return
        }
        val ids = (obj["messageIds"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        ids.forEach { msgId ->
            store.updateMessageStatus(accountId, chatId, msgId, status)
            _events.tryEmit(BridgeEvent.MessageStatusChanged(chatId, msgId, status))
        }
    }

    private fun upsertChatPreview(
        accountId: String,
        chatId: String,
        preview: String,
        timestampMs: Long,
        isGroup: Boolean,
        fallbackTitle: String? = null,
    ): BridgeChat {
        val existing = store.loadChats(accountId)
        val prev = existing.firstOrNull { it.id == chatId }
        val updated = BridgeChat(
            id = chatId,
            accountId = accountId,
            kind = BridgeKind.SIGNAL,
            title = prev?.title?.takeIf { it.isNotBlank() }
                ?: fallbackTitle?.takeIf { it.isNotBlank() }
                ?: chatId.take(12),
            address = chatId,
            lastMessagePreview = preview,
            lastMessageAtMs = maxOf(timestampMs, prev?.lastMessageAtMs ?: 0L),
            unreadCount = prev?.unreadCount ?: 0,
            isGroup = prev?.isGroup ?: isGroup,
        )
        val next = (existing.filterNot { it.id == chatId } + updated).sortedByDescending { it.lastMessageAtMs }
        store.saveChats(accountId, next)
        return updated
    }

    internal fun encryptedDbFile(accountId: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(accountId.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return File(workDir, "sig-session-$hash.sqlcipher")
    }

    private fun deleteEncryptedDbFilesLocked(accountId: String) {
        val base = encryptedDbFile(accountId)
        listOf(base, File("${base.absolutePath}-wal"), File("${base.absolutePath}-shm"), File("${base.absolutePath}-journal"))
            .forEach { f -> if (f.exists()) f.delete() }
    }

    private fun restrictOwnerOnly(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    private fun validateProxy(account: BridgeAccount, socksProxy: Pair<String, Int>?): BridgeError? {
        if (account.useTorProxy || socksProxy != null) {
            // presage / libsignal-service offer no way to send HTTP, websocket or attachment
            // traffic through a SOCKS proxy, so refuse instead of connecting outside Tor.
            return BridgeError.ProxyUnavailable(TOR_UNSUPPORTED)
        }
        return null
    }

    private data class SendAck(val id: String, val timestampMs: Long, val error: String? = null)

    private fun parseSendAck(rawJson: String): SendAck {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
        val err = obj?.str("error")
        if (!err.isNullOrBlank()) return SendAck("", 0L, err)
        val id = obj?.str("id")?.takeIf { it.isNotBlank() } ?: "sig-${UUID.randomUUID()}"
        val ts = obj?.long("timestampMs") ?: System.currentTimeMillis()
        return SendAck(id, ts)
    }

    private fun updateState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }

    private fun JsonObject.str(key: String): String? {
        val v = this[key] ?: return null
        if (v is JsonNull) return null
        return (v as? JsonPrimitive)?.content
    }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val DEFAULT_ACCOUNT_ID = "signal-primary"
        const val TOR_UNSUPPORTED = "Signal can't use Tor yet. Turn off Tor to use it."
        const val DB_KEY_LEN = 32

        fun formatVoicePreview(durationSec: Int): String {
            if (durationSec <= 0) return "[Voice message]"
            val m = durationSec / 60
            val s = durationSec % 60
            return "[Voice message · %d:%02d]".format(m, s)
        }
    }
}
