package pc.android.bridges.bluebubbles

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

data class BlueBubblesHttpResponse(
    val code: Int,
    val body: String,
)

/** Injectable HTTP transport so BlueBubbles logic can be unit-tested offline. */
interface BlueBubblesHttpClient {
    suspend fun get(
        baseUrl: String,
        path: String,
        password: String,
        query: Map<String, String> = emptyMap(),
        socksProxy: Pair<String, Int>? = null,
    ): BlueBubblesHttpResponse

    suspend fun post(
        baseUrl: String,
        path: String,
        password: String,
        jsonBody: String,
        socksProxy: Pair<String, Int>? = null,
    ): BlueBubblesHttpResponse
}

/**
 * Production OkHttp transport for BlueBubbles Server v1.
 * Supports optional Tor SOCKS5 proxy without falling back to direct connections.
 */
class OkHttpBlueBubblesHttpClient(
    private val timeoutSec: Long = 20L,
) : BlueBubblesHttpClient {

    override suspend fun get(
        baseUrl: String,
        path: String,
        password: String,
        query: Map<String, String>,
        socksProxy: Pair<String, Int>?,
    ): BlueBubblesHttpResponse = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, path, password, query)
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "KeyLine")
            .get()
            .build()
        execute(req, socksProxy)
    }

    override suspend fun post(
        baseUrl: String,
        path: String,
        password: String,
        jsonBody: String,
        socksProxy: Pair<String, Int>?,
    ): BlueBubblesHttpResponse = withContext(Dispatchers.IO) {
        val url = buildUrl(baseUrl, path, password, emptyMap())
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "KeyLine")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        execute(req, socksProxy)
    }

    private fun buildUrl(
        baseUrl: String,
        path: String,
        password: String,
        query: Map<String, String>,
    ): okhttp3.HttpUrl {
        val normalized = baseUrl.trimEnd('/') + "/" + path.trimStart('/')
        val base = normalized.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid server URL")
        return base.newBuilder().apply {
            addQueryParameter("password", password)
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
    }

    private fun execute(req: Request, socksProxy: Pair<String, Int>?): BlueBubblesHttpResponse {
        val proxy = if (socksProxy != null) {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress(socksProxy.first, socksProxy.second))
        } else {
            Proxy.NO_PROXY
        }
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec + 5L, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        client.newCall(req).execute().use { res ->
            return BlueBubblesHttpResponse(res.code, res.body?.string().orEmpty())
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * BYO-Mac iMessage connector talking to a user-hosted BlueBubbles server over REST v1.
 * Supports optional Tor SOCKS5 routing when KeyLine Tor is active.
 */
class BlueBubblesConnector(
    private val http: BlueBubblesHttpClient = OkHttpBlueBubblesHttpClient(),
    pollIntervalMs: Long = 5_000L,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : BridgeConnector {

    override val kind: BridgeKind = BridgeKind.IMESSAGE_BLUEBUBBLES

    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
    override val state: StateFlow<BridgeConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    override val events: Flow<BridgeEvent> = _events.asSharedFlow()

    @Volatile private var activeAccount: BridgeAccount? = null
    @Volatile private var activeSecret: String? = null
    @Volatile private var activeProxy: Pair<String, Int>? = null
    private var pollJob: Job? = null
    private val seenMessageIds = LinkedHashSet<String>()
    @Volatile private var consecutivePollFailures: Int = 0
    @Volatile private var lastServerLabel: String = "Connected to Mac"

    override suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<String> {
        val url = normalizeServerUrl(endpoint)
            ?: return BridgeResult.Err(BridgeError.InvalidConfig("Enter a valid Mac server URL (https://)."))
        val cleanSecret = secret.trim()
        if (cleanSecret.isEmpty()) {
            return BridgeResult.Err(BridgeError.InvalidConfig("Enter your BlueBubbles password."))
        }
        val pingRes = safeCall { http.get(url, "/api/v1/ping", cleanSecret, socksProxy = socksProxy) }
        return when (pingRes) {
            is BridgeResult.Err -> pingRes
            is BridgeResult.Ok -> {
                val err = mapHttpError(pingRes.value)
                if (err != null) return BridgeResult.Err(err)
                val infoRes = runCatching {
                    http.get(url, "/api/v1/server/info", cleanSecret, socksProxy = socksProxy)
                }.getOrNull()
                val label = infoRes?.takeIf { it.code in 200..299 }?.let { parseServerInfo(it.body) }
                    ?: "Connected to Mac"
                BridgeResult.Ok(label)
            }
        }
    }

    override suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>?,
    ): BridgeResult<Unit> {
        if (account.useTorProxy && socksProxy == null) {
            val err = BridgeError.ProxyUnavailable("Tor is not ready yet. Wait a moment or turn off Tor routing.")
            updateState(account.id, BridgeConnectionState.Error(err))
            return BridgeResult.Err(err)
        }
        updateState(account.id, BridgeConnectionState.Connecting)
        val proxyToUse = if (account.useTorProxy) socksProxy else null
        return when (val check = testConnection(account.endpoint, secret, proxyToUse)) {
            is BridgeResult.Err -> {
                updateState(account.id, BridgeConnectionState.Error(check.error))
                check
            }
            is BridgeResult.Ok -> {
                val normalized = normalizeServerUrl(account.endpoint) ?: account.endpoint
                activeAccount = account.copy(endpoint = normalized)
                activeSecret = secret.trim()
                activeProxy = proxyToUse
                consecutivePollFailures = 0
                lastServerLabel = check.value
                updateState(account.id, BridgeConnectionState.Connected(check.value))
                startPolling()
                BridgeResult.Ok(Unit)
            }
        }
    }

    override suspend fun disconnect() {
        pollJob?.cancel()
        pollJob = null
        val prevId = activeAccount?.id
        activeAccount = null
        activeSecret = null
        activeProxy = null
        synchronized(seenMessageIds) { seenMessageIds.clear() }
        if (prevId != null) {
            updateState(prevId, BridgeConnectionState.Disconnected)
        } else {
            _state.value = BridgeConnectionState.Disconnected
        }
    }

    override suspend fun listChats(limit: Int): BridgeResult<List<BridgeChat>> {
        val (acc, secret) = requireActive() ?: return BridgeResult.Err(BridgeError.NetworkUnavailable("Not connected."))
        val body = buildJsonObject {
            put("limit", limit.coerceIn(1, 200))
            put("offset", 0)
            put("with", buildJsonArray {
                add(JsonPrimitive("lastMessage"))
                add(JsonPrimitive("participants"))
            })
        }.toString()
        val res = safeCall { http.post(acc.endpoint, "/api/v1/chat/query", secret, body, socksProxy = activeProxy) }
        return when (res) {
            is BridgeResult.Err -> res
            is BridgeResult.Ok -> {
                val err = mapHttpError(res.value)
                if (err != null) BridgeResult.Err(err)
                else runCatching { parseChats(acc.id, res.value.body) }
                    .fold(
                        onSuccess = { BridgeResult.Ok(it) },
                        onFailure = { BridgeResult.Err(BridgeError.ServerError(res.value.code, "Could not read chats from Mac.", it.message)) },
                    )
            }
        }
    }

    override suspend fun listMessages(chatId: String, limit: Int): BridgeResult<List<BridgeMessage>> {
        val (acc, secret) = requireActive() ?: return BridgeResult.Err(BridgeError.NetworkUnavailable("Not connected."))
        val encoded = URLEncoder.encode(chatId, "UTF-8").replace("+", "%20")
        val res = safeCall {
            http.get(
                acc.endpoint,
                "/api/v1/chat/$encoded/message",
                secret,
                query = mapOf("limit" to limit.coerceIn(1, 200).toString(), "sort" to "DESC"),
                socksProxy = activeProxy,
            )
        }
        return when (res) {
            is BridgeResult.Err -> res
            is BridgeResult.Ok -> {
                val err = mapHttpError(res.value)
                if (err != null) BridgeResult.Err(err)
                else runCatching { parseMessages(acc.id, chatId, res.value.body) }
                    .fold(
                        onSuccess = { msgs ->
                            synchronized(seenMessageIds) { msgs.forEach { seenMessageIds.add(it.id) } }
                            BridgeResult.Ok(msgs)
                        },
                        onFailure = { BridgeResult.Err(BridgeError.ServerError(res.value.code, "Could not read messages from Mac.", it.message)) },
                    )
            }
        }
    }

    override suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
        val (acc, secret) = requireActive() ?: return BridgeResult.Err(BridgeError.NetworkUnavailable("Not connected."))
        val clean = text.trim()
        if (clean.isEmpty()) return BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
        val tempGuid = "kl-${UUID.randomUUID()}"
        val body = buildJsonObject {
            put("chatGuid", chatId)
            put("tempGuid", tempGuid)
            put("message", clean)
        }.toString()
        val res = safeCall { http.post(acc.endpoint, "/api/v1/message/text", secret, body, socksProxy = activeProxy) }
        return when (res) {
            is BridgeResult.Err -> res
            is BridgeResult.Ok -> {
                val err = mapHttpError(res.value)
                if (err != null) BridgeResult.Err(err)
                else {
                    val sent = parseSentMessage(acc.id, chatId, clean, tempGuid, res.value.body)
                    synchronized(seenMessageIds) { seenMessageIds.add(sent.id) }
                    BridgeResult.Ok(sent)
                }
            }
        }
    }

    /**
     * 2.2.41 Add contact: first message to an address with no chat yet. BlueBubbles POST /api/v1/chat/new with
     * addresses = [address], the message, service iMessage and a tempGuid (method left out = AppleScript, no Private API).
     * On macOS 11+ the server needs a message to start a chat. Sent once: never retried here, because after a timeout the
     * Mac may already have sent it. The returned message carries the chat guid the server reports.
     */
    suspend fun startChatWithMessage(chatId: String, text: String): BridgeResult<BridgeMessage> {
        val (acc, secret) = requireActive() ?: return BridgeResult.Err(BridgeError.NetworkUnavailable("Not connected."))
        val clean = text.trim()
        if (clean.isEmpty()) return BridgeResult.Err(BridgeError.InvalidConfig("Message is empty."))
        val address = chatId.substringAfterLast(";").trim()
        if (!chatId.contains(";-;") || address.isEmpty()) return BridgeResult.Err(BridgeError.InvalidConfig("Check the phone number or email."))
        val tempGuid = "kl-${UUID.randomUUID()}"
        val body = buildJsonObject {
            put("addresses", buildJsonArray { add(JsonPrimitive(address)) })
            put("message", clean)
            put("service", "iMessage")
            put("tempGuid", tempGuid)
        }.toString()
        var noReply = false
        val res = safeCall {
            try {
                http.post(acc.endpoint, "/api/v1/chat/new", secret, body, socksProxy = activeProxy)
            } catch (e: InterruptedIOException) {
                noReply = true
                throw e
            }
        }
        // The Mac may already have sent it, so say so instead of inviting a second send.
        if (noReply) return BridgeResult.Err(BridgeError.NetworkUnavailable("No reply from your Mac. Check it before you send again."))
        return when (res) {
            is BridgeResult.Err -> res
            is BridgeResult.Ok -> {
                val err = mapCreateError(res.value)
                if (err != null) BridgeResult.Err(err)
                else runCatching { parseCreatedChat(acc.id, chatId, clean, tempGuid, res.value.body) }
                    .fold(
                        onSuccess = { sent ->
                            synchronized(seenMessageIds) { seenMessageIds.add(sent.id) }
                            BridgeResult.Ok(sent)
                        },
                        onFailure = { BridgeResult.Err(BridgeError.ServerError(res.value.code, "Couldn't start this chat.", it.message)) },
                    )
            }
        }
    }

    private fun mapCreateError(res: BlueBubblesHttpResponse): BridgeError? = when (res.code) {
        in 200..299 -> null
        400 -> BridgeError.InvalidConfig("Check the phone number or email.")
        401, 403 -> BridgeError.AuthFailed("Wrong password.")
        404 -> BridgeError.ServerError(404, "Update BlueBubbles on your Mac.")
        else -> BridgeError.ServerError(res.code, "Couldn't start this chat.")
    }

    /** chat/new answers with the chat: data.guid is the chat guid, data.messages holds the first message. */
    private fun parseCreatedChat(accountId: String, chatId: String, text: String, fallbackId: String, body: String): BridgeMessage {
        val data = json.parseToJsonElement(body).jsonObject["data"] as? JsonObject
        val guid = data?.str("guid")?.takeIf { it.isNotBlank() } ?: chatId
        val first = (data?.get("messages") as? JsonArray)?.firstOrNull() as? JsonObject
        return BridgeMessage(
            id = first?.str("guid") ?: fallbackId,
            chatId = guid,
            accountId = accountId,
            kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
            senderLabel = "You",
            body = text,
            timestampMs = first?.long("dateCreated") ?: System.currentTimeMillis(),
            isFromMe = true,
            status = MessageDeliveryStatus.SENT,
        )
    }

    /** Runs one poll cycle and emits ChatUpdated / MessageReceived events for new activity. */
    suspend fun pollOnce() {
        val accId = activeAccount?.id ?: return
        val chatsRes = listChats(limit = 30)
        if (chatsRes is BridgeResult.Err) {
            consecutivePollFailures += 1
            if (consecutivePollFailures >= 2 && _state.value !is BridgeConnectionState.Error) {
                updateState(accId, BridgeConnectionState.Error(chatsRes.error))
            }
            return
        }
        if (consecutivePollFailures > 0 || _state.value !is BridgeConnectionState.Connected) {
            consecutivePollFailures = 0
            updateState(accId, BridgeConnectionState.Connected(lastServerLabel))
        }
        val chats = (chatsRes as BridgeResult.Ok).value
        chats.forEach { chat ->
            _events.tryEmit(BridgeEvent.ChatUpdated(chat))
            val latest = listMessages(chat.id, limit = 5).getOrNull() ?: return@forEach
            latest.forEach { msg ->
                val isNew = synchronized(seenMessageIds) { seenMessageIds.add(msg.id) }
                if (isNew && !msg.isFromMe) {
                    _events.tryEmit(BridgeEvent.MessageReceived(msg))
                }
            }
        }
    }

    @Volatile private var currentPollIntervalMs: Long = pollIntervalMs

    /** Current delay between polls, in milliseconds. */
    val pollIntervalMs: Long get() = currentPollIntervalMs

    /**
     * Changes the delay between polls. Restarts the poll loop if connected, so the new
     * delay applies right away. 0 or less stops polling.
     */
    fun setPollIntervalMs(ms: Long) {
        if (ms == currentPollIntervalMs) return
        currentPollIntervalMs = ms
        if (activeAccount != null) startPolling()
    }

    private fun startPolling() {
        pollJob?.cancel()
        val interval = currentPollIntervalMs
        if (interval <= 0L) return
        pollJob = scope.launch {
            while (isActive && activeAccount != null) {
                delay(interval)
                if (activeAccount != null) {
                    runCatching { pollOnce() }
                }
            }
        }
    }

    private fun requireActive(): Pair<BridgeAccount, String>? {
        val a = activeAccount ?: return null
        val s = activeSecret ?: return null
        return a to s
    }

    private fun updateState(accountId: String, newState: BridgeConnectionState) {
        _state.value = newState
        _events.tryEmit(BridgeEvent.ConnectionChanged(accountId, newState))
    }

    private suspend inline fun <T> safeCall(block: () -> T): BridgeResult<T> = try {
        BridgeResult.Ok(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        BridgeResult.Err(
            BridgeError.NetworkUnavailable(
                "Could not reach your Mac. Check the URL and make sure BlueBubbles is running.",
                e.message,
            ),
        )
    } catch (e: IllegalArgumentException) {
        BridgeResult.Err(BridgeError.InvalidConfig("Invalid Mac server URL.", e.message))
    } catch (e: Throwable) {
        BridgeResult.Err(BridgeError.NetworkUnavailable("Connection failed.", e.message))
    }

    private fun mapHttpError(res: BlueBubblesHttpResponse): BridgeError? = when (res.code) {
        in 200..299 -> null
        401, 403 -> BridgeError.AuthFailed("Wrong password.")
        404 -> BridgeError.ServerError(404, "BlueBubbles server not found at this address.")
        else -> BridgeError.ServerError(res.code, "Your Mac returned an error (${res.code}).")
    }

    private fun parseServerInfo(body: String): String {
        val root = json.parseToJsonElement(body).jsonObject
        val data = root["data"] as? JsonObject ?: return "Connected to Mac"
        val osVersion = data.str("os_version")
        val serverVersion = data.str("server_version")
        return when {
            !osVersion.isNullOrBlank() -> "macOS $osVersion"
            !serverVersion.isNullOrBlank() -> "BlueBubbles $serverVersion"
            else -> "Connected to Mac"
        }
    }

    private fun parseChats(accountId: String, body: String): List<BridgeChat> {
        val root = json.parseToJsonElement(body).jsonObject
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val guid = obj.str("guid") ?: return@mapNotNull null
            val displayName = obj.str("displayName")?.takeIf { it.isNotBlank() }
            val participants = (obj["participants"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.str("address") }
                .orEmpty()
            val chatId = obj.str("chatIdentifier") ?: participants.firstOrNull() ?: guid
            val title = displayName
                ?: participants.joinToString(", ").takeIf { it.isNotBlank() }
                ?: chatId
            val lastMsg = obj["lastMessage"] as? JsonObject
            val preview = lastMsg?.str("text").orEmpty()
            val lastTs = lastMsg?.long("dateCreated") ?: obj.long("lastMessageDate") ?: 0L
            BridgeChat(
                id = guid,
                accountId = accountId,
                kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                title = title,
                address = chatId,
                lastMessagePreview = preview,
                lastMessageAtMs = lastTs,
                unreadCount = 0,
                isGroup = participants.size > 1,
            )
        }.sortedByDescending { it.lastMessageAtMs }
    }

    private fun parseMessages(accountId: String, chatId: String, body: String): List<BridgeMessage> {
        val root = json.parseToJsonElement(body).jsonObject
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val guid = obj.str("guid") ?: return@mapNotNull null
            val rawText = obj.str("text")?.takeIf { it.isNotEmpty() }
            val attachments = obj["attachments"] as? JsonArray
            val firstMime = (attachments?.firstOrNull() as? JsonObject)?.str("mimeType").orEmpty().lowercase()
            val text = rawText ?: when {
                attachments == null || attachments.isEmpty() -> return@mapNotNull null
                firstMime.startsWith("image/") -> "[Picture]"
                firstMime.startsWith("audio/") -> "[Voice message]"
                else -> "[Attachment]"
            }
            val isFromMe = obj.bool("isFromMe") ?: false
            val handle = obj["handle"] as? JsonObject
            val sender = if (isFromMe) "You" else handle?.str("address") ?: "Contact"
            val ts = obj.long("dateCreated") ?: 0L
            val dateRead = obj.long("dateRead") ?: 0L
            val dateDelivered = obj.long("dateDelivered") ?: 0L
            val status = when {
                dateRead > 0L -> MessageDeliveryStatus.READ
                dateDelivered > 0L -> MessageDeliveryStatus.DELIVERED
                else -> MessageDeliveryStatus.SENT
            }
            BridgeMessage(
                id = guid,
                chatId = chatId,
                accountId = accountId,
                kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                senderLabel = sender,
                body = text,
                timestampMs = ts,
                isFromMe = isFromMe,
                status = status,
            )
        }.sortedBy { it.timestampMs }
    }

    private fun parseSentMessage(
        accountId: String,
        chatId: String,
        text: String,
        fallbackId: String,
        body: String,
    ): BridgeMessage {
        val parsed = runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val data = root["data"] as? JsonObject
            val id = data?.str("guid") ?: fallbackId
            val ts = data?.long("dateCreated") ?: System.currentTimeMillis()
            id to ts
        }.getOrElse { fallbackId to System.currentTimeMillis() }

        return BridgeMessage(
            id = parsed.first,
            chatId = chatId,
            accountId = accountId,
            kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
            senderLabel = "You",
            body = text,
            timestampMs = parsed.second,
            isFromMe = true,
            status = MessageDeliveryStatus.SENT,
        )
    }

    private fun JsonObject.str(key: String): String? {
        val v = this[key] ?: return null
        if (v is JsonNull) return null
        return (v as? JsonPrimitive)?.content
    }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        /** Normalize and validate a user-entered BlueBubbles Mac server URL. */
        fun normalizeServerUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
            val parsed = withScheme.toHttpUrlOrNull() ?: return null
            if (parsed.scheme != "http" && parsed.scheme != "https") return null
            if (parsed.host.isBlank()) return null
            // 2.2.27: plain http only for a Tor onion address (Tor already encrypts it); everything else needs https.
            if (parsed.scheme == "http" && !parsed.host.lowercase().endsWith(".onion")) return null
            return parsed.toString().trimEnd('/')
        }
    }
}
