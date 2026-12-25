package pc.android.bridges.whatsapp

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
import java.io.RandomAccessFile
import java.util.Base64
import java.util.UUID

/**
 * On-device WhatsApp linked-device connector backed by whatsmeow (via [WhatsAppEngine]).
 *
 * Security & privacy invariants:
 * - No KeyLine server, no Matrix bridge, no phone/email registration.
 * - Session SQLite database and media attachments are encrypted at rest inside [EncryptedBridgeStore].
 * - Temporary working SQLite file is owner-only (0600), kept under private storage, and overwritten+deleted
 *   on disconnect, unlink, or logout.
 * - Honors KeyLine's Tor/SOCKS proxy setting strictly: if useTorProxy is true and Tor is unavailable,
 *   refuses to connect instead of silently bypassing Tor.
 * - Never logs message bodies, phone numbers, JIDs, pairing codes, or QR payloads.
 */
class WhatsAppConnector(
    private val store: EncryptedBridgeStore,
    private val workDir: File,
    private val engineFactory: WhatsAppEngineFactory,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LinkedDeviceConnector {

    override val kind: BridgeKind = BridgeKind.WHATSAPP

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 128)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    @Volatile private var engine: WhatsAppEngine? = null
    @Volatile private var activeAccount: BridgeAccount? = null
    @Volatile private var activeProxy: Pair<String, Int>? = null
    @Volatile private var sessionTempFile: File? = null

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = BridgeResult.Ok("WhatsApp linked device")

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
            val eng = prepareEngine(account, socksProxy, loadExistingSession = false)
            eng.startQrPairing()
            BridgeResult.Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val err = mapError(t, "Could not start WhatsApp QR pairing.")
            updateState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun requestPairingCode(
        account: BridgeAccount,
        phoneNumber: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> = withContext(ioDispatcher) {
        val digits = normalizePhoneDigits(phoneNumber)
            ?: return@withContext BridgeResult.Err(
                BridgeError.InvalidConfig("Enter your phone number with country code (example: +15551234567)."),
            )
        val proxyErr = validateProxy(account, socksProxy)
        if (proxyErr != null) {
            updateState(account.id, BridgeConnectionState.Error(proxyErr))
            return@withContext BridgeResult.Err(proxyErr)
        }
        updateState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = prepareEngine(account, socksProxy, loadExistingSession = false)
            val code = eng.requestPairingCode(digits).trim()
            if (code.isEmpty()) {
                val err = BridgeError.NetworkUnavailable("WhatsApp did not return a pairing code.")
                updateState(account.id, BridgeConnectionState.Error(err))
                return@withContext BridgeResult.Err(err)
            }
            _events.tryEmit(BridgeEvent.PairingUpdated(account.id, BridgePairingEvent.PairingCode(code)))
            BridgeResult.Ok(code)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val err = mapError(t, "Could not get a pairing code from WhatsApp.")
            updateState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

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
        val savedSession = store.loadSessionBlob(account.id)
        if (savedSession == null || savedSession.isEmpty()) {
            val err = BridgeError.AuthFailed("WhatsApp is not linked on this phone.")
            updateState(account.id, BridgeConnectionState.Error(err))
            return@withContext BridgeResult.Err(err)
        }
        updateState(account.id, BridgeConnectionState.Connecting)
        try {
            val eng = prepareEngine(account, socksProxy, loadExistingSession = true)
            if (!eng.isLoggedIn()) {
                val err = BridgeError.AuthFailed("WhatsApp session expired. Link again.")
                updateState(account.id, BridgeConnectionState.Error(err))
                return@withContext BridgeResult.Err(err)
            }
            eng.connect()
            BridgeResult.Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val err = mapError(t, "Could not connect to WhatsApp.")
            updateState(account.id, BridgeConnectionState.Error(err))
            BridgeResult.Err(err)
        }
    }

    override suspend fun reconnect(): BridgeResult<Unit> {
        val acc = activeAccount ?: return BridgeResult.Err(BridgeError.AuthFailed("WhatsApp is not linked."))
        val proxy = activeProxy
        return connect(acc, secret = "", socksProxy = proxy)
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val accId = activeAccount?.id
        synchronized(lock) {
            persistSessionLocked(accId)
            runCatching { engine?.cancelPairing() }
            runCatching { engine?.disconnect() }
            runCatching { engine?.close() }
            engine = null
            wipeTempSessionLocked()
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
            runCatching { engine?.cancelPairing() }
            runCatching { engine?.logout() }
            runCatching { engine?.close() }
            engine = null
            wipeTempSessionLocked()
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
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
        val existing = store.loadChats(acc.id).associateBy { it.id }.toMutableMap()
        val eng = engine
        if (eng != null && eng.isLoggedIn()) {
            runCatching { eng.listGroupsJson() }.getOrNull()?.let { raw ->
                parseGroups(acc.id, raw).forEach { group ->
                    val prev = existing[group.id]
                    existing[group.id] = if (prev != null) {
                        prev.copy(title = group.title.ifBlank { prev.title }, isGroup = true)
                    } else group
                }
            }
        }
        val sorted = existing.values.sortedByDescending { it.lastMessageAtMs }.take(limit.coerceIn(1, 200))
        store.saveChats(acc.id, sorted)
        BridgeResult.Ok(sorted)
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> =
        withContext(ioDispatcher) {
            val acc = activeAccount
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
            val msgs = store.loadMessages(acc.id, chatId).takeLast(limit.coerceIn(1, 200))
            BridgeResult.Ok(msgs)
        }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> =
        withContext(ioDispatcher) {
            val acc = activeAccount
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
            val eng = engine
                ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
            val clean = text.trim()
            if (clean.isEmpty()) {
                return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
            }
            try {
                val ackJson = eng.sendText(chatId, clean)
                val (msgId, ts) = parseSendAck(ackJson)
                val msg = BridgeMessage(
                    id = msgId,
                    chatId = chatId,
                    accountId = acc.id,
                    kind = BridgeKind.WHATSAPP,
                    senderLabel = "You",
                    body = clean,
                    timestampMs = ts,
                    isFromMe = true,
                    status = MessageDeliveryStatus.SENT,
                )
                store.appendMessage(msg)
                upsertChatPreview(acc.id, chatId, clean, ts, isGroup = chatId.endsWith("@g.us"))
                synchronized(lock) { persistSessionLocked(acc.id) }
                BridgeResult.Ok(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                BridgeResult.Err(mapError(t, "Could not send WhatsApp message."))
            }
        }

    override suspend fun sendImage(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        caption: String,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
        val eng = engine
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
        if (bytes.isEmpty()) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Picture is empty."))
        }
        val cleanMime = mimeType.ifBlank { "image/jpeg" }
        try {
            val ackJson = eng.sendImage(chatId, bytes, cleanMime, caption.trim())
            val (msgId, ts) = parseSendAck(ackJson)
            val mediaId = "img-$msgId"
            store.saveMediaBlob(acc.id, mediaId, bytes)
            val preview = caption.trim().ifEmpty { "[Picture]" }
            val msg = BridgeMessage(
                id = msgId,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.WHATSAPP,
                senderLabel = "You",
                body = preview,
                timestampMs = ts,
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
                mediaKind = BridgeMediaKind.IMAGE,
                mediaId = mediaId,
                mediaMimeType = cleanMime,
            )
            store.appendMessage(msg)
            upsertChatPreview(acc.id, chatId, preview, ts, isGroup = chatId.endsWith("@g.us"))
            synchronized(lock) { persistSessionLocked(acc.id) }
            BridgeResult.Ok(msg)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            BridgeResult.Err(mapError(t, "Could not send picture."))
        }
    }

    override suspend fun sendVoice(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        durationSec: Int,
    ): BridgeResult<BridgeMessage> = withContext(ioDispatcher) {
        val acc = activeAccount
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
        val eng = engine
            ?: return@withContext BridgeResult.Err(BridgeError.NetworkUnavailable("WhatsApp is not connected."))
        if (bytes.isEmpty()) {
            return@withContext BridgeResult.Err(BridgeError.InvalidConfig("Voice message is empty."))
        }
        val cleanMime = mimeType.ifBlank { "audio/ogg; codecs=opus" }
        val cleanSec = durationSec.coerceAtLeast(1)
        try {
            val ackJson = eng.sendVoice(chatId, bytes, cleanMime, cleanSec)
            val (msgId, ts) = parseSendAck(ackJson)
            val mediaId = "voice-$msgId"
            store.saveMediaBlob(acc.id, mediaId, bytes)
            val preview = formatVoicePreview(cleanSec)
            val msg = BridgeMessage(
                id = msgId,
                chatId = chatId,
                accountId = acc.id,
                kind = BridgeKind.WHATSAPP,
                senderLabel = "You",
                body = preview,
                timestampMs = ts,
                isFromMe = true,
                status = MessageDeliveryStatus.SENT,
                mediaKind = BridgeMediaKind.VOICE,
                mediaId = mediaId,
                mediaMimeType = cleanMime,
                mediaDurationSec = cleanSec,
            )
            store.appendMessage(msg)
            upsertChatPreview(acc.id, chatId, preview, ts, isGroup = chatId.endsWith("@g.us"))
            synchronized(lock) { persistSessionLocked(acc.id) }
            BridgeResult.Ok(msg)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            BridgeResult.Err(mapError(t, "Could not send voice message."))
        }
    }

    override suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> =
        withContext(ioDispatcher) {
            val eng = engine ?: return@withContext BridgeResult.Ok(Unit)
            val ids = messageIds.map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.isEmpty()) return@withContext BridgeResult.Ok(Unit)
            try {
                eng.markRead(chatId, "", ids.joinToString(","))
                BridgeResult.Ok(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                BridgeResult.Err(mapError(t, "Could not send read receipt."))
            }
        }

    // ---- Internal lifecycle & event handling ----

    private fun prepareEngine(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>?,
        loadExistingSession: Boolean,
    ): WhatsAppEngine = synchronized(lock) {
        runCatching { engine?.cancelPairing() }
        runCatching { engine?.disconnect() }
        runCatching { engine?.close() }
        engine = null
        wipeTempSessionLocked()

        workDir.mkdirs()
        val tempFile = File(workDir, "wa-session-${account.id.hashCode().toUInt()}.db")
        if (loadExistingSession) {
            val plain = store.loadSessionBlob(account.id)
            if (plain != null && plain.isNotEmpty()) {
                tempFile.writeBytes(plain)
            }
        } else {
            tempFile.delete()
        }
        restrictOwnerOnly(tempFile)
        sessionTempFile = tempFile
        activeAccount = account
        activeProxy = if (account.useTorProxy) socksProxy else null

        val eng = engineFactory.open(tempFile.absolutePath) { eventJson ->
            handleNativeEvent(account.id, eventJson)
        }
        val proxyUrl = if (account.useTorProxy && socksProxy != null) {
            "socks5://${socksProxy.first}:${socksProxy.second}"
        } else ""
        eng.setProxy(proxyUrl)
        engine = eng
        eng
    }

    internal fun handleNativeEvent(accountId: String, rawJson: String) {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return
        when (obj.str("type")) {
            "qr" -> {
                val code = obj.str("code").orEmpty()
                val timeout = obj.int("timeoutSec") ?: 60
                if (code.isNotEmpty()) {
                    _events.tryEmit(BridgeEvent.PairingUpdated(accountId, BridgePairingEvent.QrCode(code, timeout)))
                }
            }
            "qr_timeout" -> {
                _events.tryEmit(
                    BridgeEvent.PairingUpdated(
                        accountId,
                        BridgePairingEvent.Failed(BridgeError.NetworkUnavailable("QR code expired. Tap to try again.")),
                    ),
                )
            }
            "pair_success" -> {
                val jid = obj.str("jid").orEmpty()
                synchronized(lock) { persistSessionLocked(accountId) }
                val acc = activeAccount
                if (acc != null) {
                    val updated = acc.copy(endpoint = jid.ifBlank { acc.endpoint })
                    activeAccount = updated
                    store.saveAccount(updated, secret = "")
                }
                _events.tryEmit(BridgeEvent.PairingUpdated(accountId, BridgePairingEvent.Linked(jid, "WhatsApp")))
            }
            "connected" -> {
                synchronized(lock) { persistSessionLocked(accountId) }
                updateState(accountId, BridgeConnectionState.Connected("WhatsApp"))
            }
            "disconnected" -> {
                synchronized(lock) { persistSessionLocked(accountId) }
                updateState(accountId, BridgeConnectionState.Disconnected)
            }
            "logged_out" -> {
                val reason = obj.str("reason").orEmpty().ifBlank { "Unlinked from your phone." }
                synchronized(lock) {
                    runCatching { engine?.close() }
                    engine = null
                    wipeTempSessionLocked()
                }
                store.deleteSessionBlob(accountId)
                updateState(accountId, BridgeConnectionState.Error(BridgeError.AuthFailed("WhatsApp was unlinked. Link again.")))
                _events.tryEmit(BridgeEvent.LoggedOut(accountId, reason))
            }
            "message" -> handleIncomingMessageEvent(accountId, obj)
            "receipt" -> handleReceiptEvent(accountId, obj)
            "error" -> {
                val msg = obj.str("message").orEmpty().ifBlank { "WhatsApp connection error." }
                updateState(accountId, BridgeConnectionState.Error(BridgeError.NetworkUnavailable(msg)))
            }
            "history_sync" -> {
                synchronized(lock) { persistSessionLocked(accountId) }
            }
        }
    }

    private fun handleIncomingMessageEvent(accountId: String, obj: JsonObject) {
        val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: "wa-${UUID.randomUUID()}"
        val chatId = obj.str("chatJid")?.takeIf { it.isNotBlank() } ?: return
        val sender = obj.str("senderName")?.takeIf { it.isNotBlank() }
            ?: obj.str("senderJid")?.substringBefore("@")
            ?: "Contact"
        val isFromMe = obj.bool("isFromMe") ?: false
        val isGroup = obj.bool("isGroup") ?: chatId.endsWith("@g.us")
        val ts = obj.long("timestampMs") ?: System.currentTimeMillis()
        val mediaKind = when (obj.str("mediaKind")?.lowercase()) {
            "image" -> BridgeMediaKind.IMAGE
            "voice" -> BridgeMediaKind.VOICE
            else -> BridgeMediaKind.NONE
        }
        val mediaMime = obj.str("mediaMimeType")
        val durationSec = obj.int("durationSec")
        var mediaId: String? = null
        val mediaB64 = obj.str("mediaB64")
        if (!mediaB64.isNullOrEmpty() && mediaKind != BridgeMediaKind.NONE) {
            val bytes = runCatching { Base64.getDecoder().decode(mediaB64) }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                mediaId = "${mediaKind.name.lowercase()}-$id"
                store.saveMediaBlob(accountId, mediaId, bytes)
            }
        }
        val rawBody = obj.str("body").orEmpty()
        val body = rawBody.ifBlank {
            when (mediaKind) {
                BridgeMediaKind.IMAGE -> "[Picture]"
                BridgeMediaKind.VOICE -> formatVoicePreview(durationSec ?: 0)
                BridgeMediaKind.NONE -> ""
            }
        }
        if (body.isEmpty() && mediaId == null) return

        val msg = BridgeMessage(
            id = id,
            chatId = chatId,
            accountId = accountId,
            kind = BridgeKind.WHATSAPP,
            senderLabel = if (isFromMe) "You" else sender,
            body = body,
            timestampMs = ts,
            isFromMe = isFromMe,
            status = if (isFromMe) MessageDeliveryStatus.SENT else MessageDeliveryStatus.DELIVERED,
            mediaKind = mediaKind,
            mediaId = mediaId,
            mediaMimeType = mediaMime,
            mediaDurationSec = durationSec,
        )
        store.appendMessage(msg)
        val chat = upsertChatPreview(
            accountId = accountId,
            chatId = chatId,
            preview = body,
            timestampMs = ts,
            isGroup = isGroup,
            fallbackTitle = if (isFromMe) chatId.substringBefore("@") else sender,
        )
        _events.tryEmit(BridgeEvent.ChatUpdated(chat))
        _events.tryEmit(BridgeEvent.MessageReceived(msg))
        synchronized(lock) { persistSessionLocked(accountId) }
    }

    private fun handleReceiptEvent(accountId: String, obj: JsonObject) {
        val chatId = obj.str("chatJid")?.takeIf { it.isNotBlank() } ?: return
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
            kind = BridgeKind.WHATSAPP,
            title = prev?.title?.takeIf { it.isNotBlank() }
                ?: fallbackTitle?.takeIf { it.isNotBlank() }
                ?: chatId.substringBefore("@"),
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

    private fun persistSessionLocked(accountId: String?) {
        val id = accountId ?: return
        val file = sessionTempFile ?: return
        if (!file.exists()) return
        runCatching { engine?.checkpoint() }
        runCatching {
            val bytes = file.readBytes()
            if (bytes.isNotEmpty()) {
                store.saveSessionBlob(id, bytes)
            }
        }
    }

    private fun wipeTempSessionLocked() {
        val file = sessionTempFile ?: return
        sessionTempFile = null
        listOf(file, File("${file.absolutePath}-wal"), File("${file.absolutePath}-shm")).forEach { f ->
            if (f.exists()) {
                runCatching {
                    val len = f.length().coerceAtMost(8L * 1024L * 1024L).toInt()
                    if (len > 0) {
                        RandomAccessFile(f, "rw").use { raf ->
                            raf.seek(0)
                            raf.write(ByteArray(len))
                        }
                    }
                }
                f.delete()
            }
        }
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
        if (account.useTorProxy && socksProxy == null) {
            return BridgeError.ProxyUnavailable("Tor is not ready yet. Wait a moment or turn off Tor routing.")
        }
        return null
    }

    private fun parseSendAck(rawJson: String): Pair<String, Long> {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
        val id = obj?.str("id")?.takeIf { it.isNotBlank() } ?: "wa-${UUID.randomUUID()}"
        val ts = obj?.long("timestampMs") ?: System.currentTimeMillis()
        return id to ts
    }

    private fun parseGroups(accountId: String, rawJson: String): List<BridgeChat> {
        val arr = runCatching { json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val jid = obj.str("jid")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: jid.substringBefore("@")
            BridgeChat(
                id = jid,
                accountId = accountId,
                kind = BridgeKind.WHATSAPP,
                title = name,
                address = jid,
                isGroup = true,
            )
        }
    }

    private fun updateState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }

    private fun mapError(t: Throwable, fallback: String): BridgeError {
        val msg = t.message.orEmpty()
        return when {
            msg.contains("proxy", ignoreCase = true) || msg.contains("socks", ignoreCase = true) ->
                BridgeError.ProxyUnavailable("Could not reach WhatsApp through Tor.")
            msg.contains("phone number", ignoreCase = true) ->
                BridgeError.InvalidConfig("Enter your phone number with country code.")
            msg.contains("not linked", ignoreCase = true) || msg.contains("logged out", ignoreCase = true) ->
                BridgeError.AuthFailed("WhatsApp is not linked on this phone.")
            else -> BridgeError.NetworkUnavailable(fallback)
        }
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
        const val DEFAULT_ACCOUNT_ID = "whatsapp-primary"

        /** Strip formatting and validate an E.164 phone number (7..15 digits, no leading '+'). */
        fun normalizePhoneDigits(raw: String): String? {
            val digits = raw.filter { it.isDigit() }
            return if (digits.length in 7..15) digits else null
        }

        fun formatVoicePreview(durationSec: Int): String {
            if (durationSec <= 0) return "[Voice message]"
            val m = durationSec / 60
            val s = durationSec % 60
            return "[Voice message · %d:%02d]".format(m, s)
        }
    }
}
