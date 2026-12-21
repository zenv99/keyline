package pc.bridge.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Supported external messaging bridge types. */
enum class BridgeKind(
    val id: String,
    val displayName: String,
    val badgeLabel: String,
    val privacyNote: String,
) {
    IMESSAGE_BLUEBUBBLES(
        id = "imessage_bluebubbles",
        displayName = "iMessage",
        badgeLabel = "iMessage",
        privacyNote = "Relayed through your Mac",
    ),
    WHATSAPP(
        id = "whatsapp",
        displayName = "WhatsApp",
        badgeLabel = "WhatsApp",
        privacyNote = "Relayed through WhatsApp",
    ),
    SIGNAL(
        id = "signal",
        displayName = "Signal",
        badgeLabel = "Signal",
        privacyNote = "Relayed through Signal",
    );

    companion object {
        fun fromId(id: String): BridgeKind? = entries.firstOrNull { it.id == id }
    }
}

/** Non-secret metadata for a configured bridge account. */
data class BridgeAccount(
    val id: String,
    val kind: BridgeKind,
    val label: String,
    val endpoint: String,
    val useTorProxy: Boolean = false,
    val createdAtMs: Long = 0L,
)

/** Secret material for a bridge account; redacts its secret in [toString]. */
data class BridgeCredentials(
    val accountId: String,
    val secret: String,
) {
    override fun toString(): String = "BridgeCredentials(accountId=$accountId, secret=***)"
}

/** A conversation bridged from an external messaging network. */
data class BridgeChat(
    val id: String,
    val accountId: String,
    val kind: BridgeKind,
    val title: String,
    val address: String,
    val lastMessagePreview: String = "",
    val lastMessageAtMs: Long = 0L,
    val unreadCount: Int = 0,
    val isGroup: Boolean = false,
)

enum class MessageDeliveryStatus {
    SENDING,
    SENT,
    DELIVERED,
    FAILED,
}

/** A single message in a bridged conversation. */
data class BridgeMessage(
    val id: String,
    val chatId: String,
    val accountId: String,
    val kind: BridgeKind,
    val senderLabel: String,
    val body: String,
    val timestampMs: Long,
    val isFromMe: Boolean,
    val status: MessageDeliveryStatus = MessageDeliveryStatus.SENT,
)

/** Plain-English bridge errors suitable for direct display in the UI. */
sealed class BridgeError(
    val userMessage: String,
    val technicalDetail: String? = null,
) {
    class InvalidConfig(
        userMessage: String,
        technicalDetail: String? = null,
    ) : BridgeError(userMessage, technicalDetail)

    class AuthFailed(
        userMessage: String = "Wrong password.",
        technicalDetail: String? = null,
    ) : BridgeError(userMessage, technicalDetail)

    class NetworkUnavailable(
        userMessage: String = "Could not reach server.",
        technicalDetail: String? = null,
    ) : BridgeError(userMessage, technicalDetail)

    class ProxyUnavailable(
        userMessage: String = "Tor is not ready yet.",
        technicalDetail: String? = null,
    ) : BridgeError(userMessage, technicalDetail)

    class ServerError(
        val httpCode: Int,
        userMessage: String = "Server error ($httpCode).",
        technicalDetail: String? = null,
    ) : BridgeError(userMessage, technicalDetail)

    class Unsupported(
        userMessage: String = "Not available yet.",
    ) : BridgeError(userMessage)
}

/** Current lifecycle state of a bridge connector. */
sealed class BridgeConnectionState {
    data object Disconnected : BridgeConnectionState()
    data object Connecting : BridgeConnectionState()
    data class Connected(val serverInfo: String = "") : BridgeConnectionState()
    data class Error(val error: BridgeError) : BridgeConnectionState()
}

/** Asynchronous events emitted by a running bridge connector. */
sealed class BridgeEvent {
    data class ConnectionChanged(val accountId: String, val state: BridgeConnectionState) : BridgeEvent()
    data class ChatUpdated(val chat: BridgeChat) : BridgeEvent()
    data class MessageReceived(val message: BridgeMessage) : BridgeEvent()
    data class MessageStatusChanged(
        val chatId: String,
        val messageId: String,
        val status: MessageDeliveryStatus,
    ) : BridgeEvent()
}

/** Typed result wrapper for bridge operations. */
sealed class BridgeResult<out T> {
    data class Ok<T>(val value: T) : BridgeResult<T>()
    data class Err(val error: BridgeError) : BridgeResult<Nothing>()

    inline fun <R> map(transform: (T) -> R): BridgeResult<R> = when (this) {
        is Ok -> Ok(transform(value))
        is Err -> this
    }

    fun getOrNull(): T? = (this as? Ok)?.value
    fun errorOrNull(): BridgeError? = (this as? Err)?.error
}

/**
 * Contract implemented by each external messaging bridge connector
 * (BlueBubbles iMessage, WhatsApp, Signal).
 */
interface BridgeConnector {
    val kind: BridgeKind
    val state: StateFlow<BridgeConnectionState>
    val events: Flow<BridgeEvent>

    /** Verify endpoint and credentials without persisting state. */
    suspend fun testConnection(
        endpoint: String,
        secret: String,
        socksProxy: Pair<String, Int>? = null,
    ): BridgeResult<String>

    /** Connect an existing account and start receiving updates. */
    suspend fun connect(
        account: BridgeAccount,
        secret: String,
        socksProxy: Pair<String, Int>? = null,
    ): BridgeResult<Unit>

    /** Stop polling/sockets and mark the connector disconnected. */
    suspend fun disconnect()

    /** Fetch recent bridged conversations. */
    suspend fun listChats(limit: Int = 50): BridgeResult<List<BridgeChat>>

    /** Fetch recent messages for a single bridged conversation. */
    suspend fun listMessages(chatId: String, limit: Int = 50): BridgeResult<List<BridgeMessage>>

    /** Send a plain-text message to a bridged conversation. */
    suspend fun sendMessage(chatId: String, text: String): BridgeResult<BridgeMessage>
}
