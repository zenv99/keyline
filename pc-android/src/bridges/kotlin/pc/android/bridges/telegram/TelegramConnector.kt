package pc.android.bridges.telegram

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
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * On-device Telegram bridge connector backed by Telegram's official TDLib (Boost Software License 1.0).
 *
 * Security & privacy invariants:
 * - Runs completely on the phone; no KeyLine server relays or sees Telegram messages.
 * - TDLib local database is encrypted with a random 32-byte AES key stored in [EncryptedBridgeStore]
 *   (Android Keystore-backed AES-256-GCM) and kept under noBackupFilesDir.
 * - When Tor routing is enabled on the account, fails closed if no SOCKS5 proxy is available so
 *   the user's IP address is not exposed to Telegram servers.
 * - Never logs phone numbers, login codes, 2FA passwords, API hash, or message bodies.
 * - All Telegram chats are labeled as not private via [BridgeKind.TELEGRAM.privacyNote].
 */
class TelegramConnector(
    private val store: EncryptedBridgeStore,
    private val workDir: File,
    private val credentialsConfig: TelegramCredentialsConfig,
    private val engineFactory: TelegramEngineFactory,
    private val appVersion: String = "2.2.45",
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LinkedDeviceConnector {

    override val kind: BridgeKind = BridgeKind.TELEGRAM

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _authStep = MutableStateFlow<TelegramAuthStep>(TelegramAuthStep.Idle)
    val authStep: StateFlow<TelegramAuthStep> = _authStep.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 128)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    private val engineLock = Any()
    @Volatile private var engine: TelegramEngine? = null
    @Volatile private var activeAccount: BridgeAccount? = null
    @Volatile private var activeProxy: Pair<String, Int>? = null
    @Volatile private var pendingQrRequest: Boolean = false

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> {
        if (!credentialsConfig.isConfigured) {
            return BridgeResult.Err(
                BridgeError.InvalidConfig("Telegram needs API keys in this build."),
            )
        }
        return BridgeResult.Ok("Telegram TDLib ready.")
    }

    override suspend fun startQrPairing(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        startSession(account, socksProxy, requestQr = true)
    }

    override suspend fun requestPairingCode(
        account: BridgeAccount,
        phoneNumber: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = withContext(ioDispatcher) {
        val cleaned = normalizePhone(phoneNumber)
            ?: return@withContext BridgeResult.Err(
                BridgeError.InvalidConfig("Check the number. Start with + and the country code."),
            )
        val started = startSession(account, socksProxy, requestQr = false)
        if (started is BridgeResult.Err) return@withContext started
        try {
            val eng = synchronized(engineLock) { engine }
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not started."))
            eng.setAuthenticationPhoneNumber(cleaned)
            BridgeResult.Ok("Code sent in Telegram.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not request Telegram code.", e.message))
        }
    }

    /** Submit the login code sent to the user's Telegram app or SMS. */
    suspend fun submitAuthCode(code: String): BridgeResult<Unit> = withContext(ioDispatcher) {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Enter the login code."))
        }
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not started."))
        try {
            eng.checkAuthenticationCode(trimmed)
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.AuthFailed("Wrong Telegram code.", e.message))
        }
    }

    /** Submit the user's Telegram two-step verification (2FA) password. */
    suspend fun submitPassword(password: String): BridgeResult<Unit> = withContext(ioDispatcher) {
        if (password.isEmpty()) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Enter your Telegram password."))
        }
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not started."))
        try {
            eng.checkAuthenticationPassword(password)
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.AuthFailed("Wrong Telegram password.", e.message))
        }
    }

    override suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> = withContext(ioDispatcher) {
        startSession(account, socksProxy, requestQr = false)
    }

    override suspend fun reconnect(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("No Telegram account saved."))
        startSession(acc, activeProxy, requestQr = false)
    }

    private fun startSession(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
        requestQr: Boolean,
    ): BridgeResult<Unit> {
        if (!credentialsConfig.isConfigured) {
            val err = BridgeError.InvalidConfig("Telegram needs API keys in this build.")
            setState(account.id, BridgeConnectionState.Error(err))
            return BridgeResult.Err(err)
        }
        if (account.useTorProxy && socksProxy == null) {
            closeEngine()
            val err = BridgeError.ProxyUnavailable("Tor is not ready yet.")
            setState(account.id, BridgeConnectionState.Error(err))
            return BridgeResult.Err(err)
        }
        if (socksProxy != null && !proxyAcceptedByTdlib(socksProxy.first, socksProxy.second)) {
            // TDLib rejects these in addProxy. The Java call is asynchronous and its
            // result is not observed, so a rejected proxy would leave TDLib on a direct route.
            closeEngine()
            val err = BridgeError.ProxyUnavailable("Proxy is not usable.")
            setState(account.id, BridgeConnectionState.Error(err))
            return BridgeResult.Err(err)
        }

        activeAccount = account
        activeProxy = socksProxy
        pendingQrRequest = requestQr
        setState(account.id, BridgeConnectionState.Connecting)

        return try {
            // A live client may already hold direct sockets. Closing it before a
            // required proxy is applied means reconnect cannot keep that route.
            if (socksProxy != null) {
                closeEngine()
            }
            val eng = ensureEngine(account)
            // Keep TDLib offline through startup, with or without a proxy. The patched TDLib
            // (third-party/tdlib) also stays offline while its network type is still unknown.
            eng.holdNetworkOffline()
            if (socksProxy != null) {
                // Keep TDLib offline until the asynchronous addProxy result is known.
                eng.setSocks5Proxy(socksProxy.first, socksProxy.second)
            } else {
                eng.disableProxy()
            }
            val dbKey = getOrCreateDbKey(account.id)
            val accDir = accountDir(account.id)
            val dbDir = File(accDir, "db").apply { mkdirs() }
            val filesDir = File(accDir, "files").apply { mkdirs() }
            eng.setTdlibParameters(
                databaseDirectory = dbDir.absolutePath,
                filesDirectory = filesDir.absolutePath,
                databaseEncryptionKey = dbKey,
                apiId = credentialsConfig.apiId,
                apiHash = credentialsConfig.apiHash,
                deviceModel = "KeyLine Android",
                applicationVersion = appVersion,
            )
            if (socksProxy != null) {
                val proxyOk = eng.awaitSocks5Proxy()
                if (!proxyOk) {
                    closeEngine()
                    val err = BridgeError.ProxyUnavailable("Proxy is not usable.")
                    setState(account.id, BridgeConnectionState.Error(err))
                    return BridgeResult.Err(err)
                }
                eng.releaseNetwork()
            } else {
                // Startup is done and no proxy is required. Go online on the direct route.
                eng.releaseNetwork()
            }
            if (requestQr) {
                eng.requestQrCodeAuthentication()
            }
            BridgeResult.Ok(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (socksProxy != null) closeEngine()
            val err = BridgeError.NetworkUnavailable("Could not start Telegram.", e.message)
            setState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(engineLock) {
            runCatching { engine?.close() }
            engine = null
        }
        _authStep.value = TelegramAuthStep.Idle
        if (accId != null) {
            setState(accId, BridgeConnectionState.Disconnected)
        } else {
            _state.value = BridgeConnectionState.Disconnected
        }
    }

    override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Telegram is not linked."))
        val eng = synchronized(engineLock) { engine }
        if (eng != null) {
            runCatching { eng.loadChats(limit.coerceIn(1, 200)) }
        }
        BridgeResult.Ok(store.loadChats(acc.id).sortedByDescending { it.lastMessageAtMs }.take(limit))
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Telegram is not linked."))
        val numericId = chatId.toLongOrNull()
        val eng = synchronized(engineLock) { engine }
        if (eng != null && numericId != null) {
            runCatching {
                val raw = eng.getChatHistoryJson(numericId, limit.coerceIn(1, 100))
                val parsed = parseMessagesArray(acc.id, chatId, raw)
                if (parsed.isNotEmpty()) {
                    parsed.forEach { store.appendMessage(it) }
                }
            }
        }
        BridgeResult.Ok(store.loadMessages(acc.id, chatId).takeLast(limit))
    }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Telegram is not linked."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not connected."))
        val numericId = chatId.toLongOrNull()
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Invalid Telegram chat."))
        val body = text.trim()
        if (body.isEmpty()) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
        }
        try {
            val raw = eng.sendText(numericId, body)
            val msgId = extractMessageId(raw) ?: "tg-local-${UUID.randomUUID()}"
            val msg = BridgeMessage(
                id = msgId,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.TELEGRAM,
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
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send Telegram message.", e.message))
        }
    }

    override suspend fun sendImage(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        caption: String,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Telegram is not linked."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not connected."))
        val numericId = chatId.toLongOrNull()
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Invalid Telegram chat."))
        val tmpDir = File(accountDir(acc.id), "outbox").apply { mkdirs() }
        val ext = if (mimeType.contains("png", ignoreCase = true)) "png" else "jpg"
        val outFile = File(tmpDir, "img-${UUID.randomUUID()}.$ext")
        try {
            outFile.writeBytes(bytes)
            val raw = eng.sendPhoto(numericId, outFile.absolutePath, caption)
            val msgId = extractMessageId(raw) ?: "tg-img-${UUID.randomUUID()}"
            val msg = BridgeMessage(
                id = msgId,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.TELEGRAM,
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
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send Telegram photo.", e.message))
        } finally {
            runCatching { outFile.delete() }
        }
    }

    override suspend fun sendVoice(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        durationSec: Int,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Telegram is not linked."))
        val eng = synchronized(engineLock) { engine }
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("Telegram is not connected."))
        val numericId = chatId.toLongOrNull()
            ?: return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Invalid Telegram chat."))
        val tmpDir = File(accountDir(acc.id), "outbox").apply { mkdirs() }
        val outFile = File(tmpDir, "voice-${UUID.randomUUID()}.ogg")
        try {
            outFile.writeBytes(bytes)
            val raw = eng.sendVoice(numericId, outFile.absolutePath, durationSec.coerceAtLeast(1))
            val msgId = extractMessageId(raw) ?: "tg-voice-${UUID.randomUUID()}"
            val msg = BridgeMessage(
                id = msgId,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.TELEGRAM,
                senderLabel = "You",
                body = "[Voice message]",
                timestampMs = System.currentTimeMillis(),
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
                mediaKind = BridgeMediaKind.VOICE,
                mediaMimeType = mimeType,
                mediaDurationSec = durationSec.coerceAtLeast(1),
            )
            store.appendMessage(msg)
            BridgeResult.Ok(msg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            BridgeResult.Err(BridgeError.NetworkUnavailable("Could not send Telegram voice note.", e.message))
        } finally {
            runCatching { outFile.delete() }
        }
    }

    override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> = withContext(ioDispatcher) {
        val eng = synchronized(engineLock) { engine } ?: return@withContext BridgeResult.Ok(Unit)
        val numericChat = chatId.toLongOrNull() ?: return@withContext BridgeResult.Ok(Unit)
        val ids = messageIds.mapNotNull { it.toLongOrNull() }.toLongArray()
        if (ids.isNotEmpty()) {
            runCatching { eng.viewMessages(numericChat, ids) }
        }
        BridgeResult.Ok(Unit)
    }

    override suspend fun unlink(): BridgeResult<Unit> = withContext(ioDispatcher) {
        val acc = activeAccount
        synchronized(engineLock) {
            runCatching { engine?.logOut() }
            runCatching { engine?.close() }
            engine = null
        }
        _authStep.value = TelegramAuthStep.Closed
        if (acc != null) {
            runCatching { accountDir(acc.id).deleteRecursively() }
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
            "auth_state" -> handleAuthState(acc, obj)
            "chat" -> handleChatUpdate(acc, obj)
            "message" -> handleIncomingMessage(acc, obj)
            "error" -> {
                val msg = obj.str("message").ifBlank { "Telegram error." }
                val err = BridgeError.NetworkUnavailable(msg)
                setState(acc.id, BridgeConnectionState.Error(err))
                _events.tryEmit(BridgeEvent.PairingUpdated(acc.id, BridgePairingEvent.Failed(err)))
            }
        }
    }

    private fun handleAuthState(acc: BridgeAccount, obj: JsonObject) {
        when (obj.str("state")) {
            "wait_tdlib_parameters" -> {
                _authStep.value = TelegramAuthStep.WaitingParameters
            }
            "wait_phone_number" -> {
                _authStep.value = TelegramAuthStep.WaitingPhoneNumber
                if (pendingQrRequest) {
                    runCatching { synchronized(engineLock) { engine }?.requestQrCodeAuthentication() }
                }
            }
            "wait_code" -> {
                val len = obj.int("code_length") ?: 5
                _authStep.value = TelegramAuthStep.WaitingCode(len)
            }
            "wait_password" -> {
                _authStep.value = TelegramAuthStep.WaitingPassword(obj.str("hint"))
            }
            "wait_other_device_confirmation" -> {
                val link = obj.str("link")
                if (link.isNotBlank()) {
                    _authStep.value = TelegramAuthStep.WaitingQrScan(link)
                    _events.tryEmit(
                        BridgeEvent.PairingUpdated(acc.id, BridgePairingEvent.QrCode(qrData = link, timeoutSec = 30)),
                    )
                }
            }
            "ready" -> {
                pendingQrRequest = false
                _authStep.value = TelegramAuthStep.Ready
                val label = obj.str("display_name").ifBlank { acc.label.ifBlank { "Telegram" } }
                val deviceId = obj.str("user_id").ifBlank { acc.id }
                setState(acc.id, BridgeConnectionState.Connected(label))
                _events.tryEmit(BridgeEvent.PairingUpdated(acc.id, BridgePairingEvent.Linked(deviceId, label)))
                runCatching { synchronized(engineLock) { engine }?.loadChats(50) }
            }
            "logging_out" -> {
                _authStep.value = TelegramAuthStep.LoggingOut
                setState(acc.id, BridgeConnectionState.Disconnected)
                _events.tryEmit(BridgeEvent.LoggedOut(acc.id, "Telegram logged out."))
            }
            "closed" -> {
                _authStep.value = TelegramAuthStep.Closed
                setState(acc.id, BridgeConnectionState.Disconnected)
            }
        }
    }

    private fun handleChatUpdate(acc: BridgeAccount, obj: JsonObject) {
        val chatId = obj.str("chat_id").ifBlank { return }
        val existing = store.loadChats(acc.id)
        val prior = existing.firstOrNull { it.id == chatId }
        val updated = BridgeChat(
            id = chatId,
            accountId = acc.id,
            kind = BridgeKind.TELEGRAM,
            title = obj.str("title").ifBlank { prior?.title ?: "Telegram chat" },
            address = obj.str("username").ifBlank { prior?.address ?: chatId },
            lastMessagePreview = obj.str("last_message").ifBlank { prior?.lastMessagePreview ?: "" },
            lastMessageAtMs = obj.long("last_message_ms") ?: prior?.lastMessageAtMs ?: System.currentTimeMillis(),
            unreadCount = obj.int("unread_count") ?: prior?.unreadCount ?: 0,
            isGroup = obj.bool("is_group") ?: prior?.isGroup ?: false,
        )
        val merged = (existing.filterNot { it.id == chatId } + updated).sortedByDescending { it.lastMessageAtMs }
        store.saveChats(acc.id, merged)
        _events.tryEmit(BridgeEvent.ChatUpdated(updated))
    }

    private fun handleIncomingMessage(acc: BridgeAccount, obj: JsonObject) {
        val chatId = obj.str("chat_id").ifBlank { return }
        val msgId = obj.str("id").ifBlank { "tg-${UUID.randomUUID()}" }
        val body = obj.str("body")
        val sender = obj.str("sender").ifBlank { "Telegram" }
        val ts = obj.long("timestamp_ms") ?: System.currentTimeMillis()
        val isFromMe = obj.bool("is_from_me") ?: false
        val mediaKind = when (obj.str("media_kind")) {
            "image" -> BridgeMediaKind.IMAGE
            "voice" -> BridgeMediaKind.VOICE
            else -> BridgeMediaKind.NONE
        }
        val msg = BridgeMessage(
            id = msgId,
            chatId = chatId,
            accountId = acc.id,
            kind = BridgeKind.TELEGRAM,
            senderLabel = if (isFromMe) "You" else sender,
            body = body,
            timestampMs = ts,
            isFromMe = isFromMe,
            status = MessageDeliveryStatus.DELIVERED,
            mediaKind = mediaKind,
        )
        store.appendMessage(msg)
        _events.tryEmit(BridgeEvent.MessageReceived(msg))
    }

    private fun parseMessagesArray(accountId: String, chatId: String, rawJson: String): List<BridgeMessage> {
        if (rawJson.isBlank()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id").ifBlank { return@mapNotNull null }
            BridgeMessage(
                id = id,
                chatId = chatId,
                accountId = accountId,
                kind = BridgeKind.TELEGRAM,
                senderLabel = obj.str("sender").ifBlank { "Telegram" },
                body = obj.str("body"),
                timestampMs = obj.long("timestamp_ms") ?: 0L,
                isFromMe = obj.bool("is_from_me") ?: false,
                status = MessageDeliveryStatus.DELIVERED,
            )
        }
    }

    private fun extractMessageId(rawJson: String): String? {
        if (rawJson.isBlank()) return null
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        return obj.str("id").takeIf { it.isNotBlank() }
    }

    private fun closeEngine() = synchronized(engineLock) {
        runCatching { engine?.close() }
        engine = null
    }

    private fun ensureEngine(account: BridgeAccount): TelegramEngine = synchronized(engineLock) {
        engine ?: engineFactory.open { eventJson -> onEngineEventJson(eventJson) }.also { engine = it }
    }

    private fun getOrCreateDbKey(accountId: String): ByteArray {
        val existing = store.loadSessionBlob(accountId)
        if (existing != null && existing.size == 32) return existing
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        store.saveSessionBlob(accountId, key)
        return key
    }

    private fun accountDir(accountId: String): File {
        val safe = accountId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(workDir, safe)
    }

    private fun setState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }

    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.content.orEmpty()
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        /** Same checks TDLib 1.8.73 uses in Proxy::create_proxy before it enables a proxy. */
        fun proxyAcceptedByTdlib(host: String, port: Int): Boolean {
            if (host.isEmpty() || port <= 0 || port > 65535) return false
            val bytes = host.toByteArray(Charsets.UTF_8)
            if (bytes.size > 255) return false
            // toByteArray replaces unpaired surrogates with '?', so reject them explicitly.
            var i = 0
            while (i < host.length) {
                val c = host[i]
                if (c.isHighSurrogate()) {
                    if (i + 1 >= host.length || !host[i + 1].isLowSurrogate()) return false
                    i += 2
                    continue
                }
                if (c.isLowSurrogate()) return false
                i++
            }
            return true
        }

        fun normalizePhone(input: String): String? {
            val trimmed = input.trim()
            if (!trimmed.startsWith("+")) return null
            val digits = trimmed.filter { it.isDigit() }
            if (digits.length !in 7..15) return null
            return "+$digits"
        }
    }
}
