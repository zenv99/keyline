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
        privacyNote = "Uses a Mac that stays on. Not KeyLine private chats.",
    ),
    WHATSAPP(
        id = "whatsapp",
        displayName = "WhatsApp",
        badgeLabel = "WhatsApp",
        privacyNote = "Uses WhatsApp servers. Not KeyLine private chats.",
    ),
    SIGNAL(
        id = "signal",
        displayName = "Signal",
        badgeLabel = "Signal",
        privacyNote = "Uses Signal servers. Not KeyLine private chats.",
    ),
    TELEGRAM(
        id = "telegram",
        displayName = "Telegram",
        badgeLabel = "Telegram",
        privacyNote = "Uses Telegram servers. Not KeyLine private chats.",
    ),
    MESSENGER(
        id = "messenger",
        displayName = "Messenger",
        badgeLabel = "Messenger",
        privacyNote = "Uses Meta servers. Not KeyLine private chats.",
    ),
    INSTAGRAM(
        id = "instagram",
        displayName = "Instagram",
        badgeLabel = "Instagram",
        privacyNote = "Uses Meta servers. Not KeyLine private chats.",
    ),
    GOOGLE_MESSAGES(
        id = "google_messages",
        displayName = "Google Messages",
        badgeLabel = "Google Messages",
        privacyNote = "Uses Google and phone carriers. Not private.",
    ),
    SLACK(
        id = "slack",
        displayName = "Slack",
        badgeLabel = "Slack",
        privacyNote = "Uses Slack servers. Not KeyLine private chats.",
    ),
    MESHCORE(
        id = "meshcore",
        displayName = "MeshCore",
        badgeLabel = "MeshCore",
        privacyNote = "Local radio mesh. Not KeyLine private chats.",
    ),
    X(
        id = "x",
        displayName = "X",
        badgeLabel = "X",
        privacyNote = "Uses X servers. Not KeyLine private chats.",
    ),
    DISCORD(
        id = "discord",
        displayName = "Discord",
        badgeLabel = "Discord",
        privacyNote = "Uses Discord servers. Not KeyLine private chats.",
    ),
    LINKEDIN(
        id = "linkedin",
        displayName = "LinkedIn",
        badgeLabel = "LinkedIn",
        privacyNote = "Uses LinkedIn servers. Not KeyLine private chats.",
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
    READ,
    FAILED,
}

enum class BridgeMediaKind {
    NONE,
    IMAGE,
    VOICE,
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
    val mediaKind: BridgeMediaKind = BridgeMediaKind.NONE,
    val mediaId: String? = null,
    val mediaMimeType: String? = null,
    val mediaDurationSec: Int? = null,
)

/** Pairing progress for linked-device bridges (WhatsApp, Signal). */
sealed class BridgePairingEvent {
    data class QrCode(val qrData: String, val timeoutSec: Int = 60) : BridgePairingEvent()
    data class PairingCode(val code: String) : BridgePairingEvent()
    data class Linked(val deviceId: String, val displayLabel: String = "") : BridgePairingEvent()
    data class Failed(val error: BridgeError) : BridgePairingEvent()
}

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
    data class PairingUpdated(val accountId: String, val pairing: BridgePairingEvent) : BridgeEvent()
    data class LoggedOut(val accountId: String, val reason: String) : BridgeEvent()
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

    /** Send an image message (optional; connectors without media support return Unsupported). */
    suspend fun sendImage(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        caption: String = "",
    ): BridgeResult<BridgeMessage> = BridgeResult.Err(BridgeError.Unsupported("Pictures are not supported on this bridge."))

    /** Send a voice message (optional; connectors without media support return Unsupported). */
    suspend fun sendVoice(
        chatId: String,
        bytes: ByteArray,
        mimeType: String,
        durationSec: Int,
    ): BridgeResult<BridgeMessage> = BridgeResult.Err(BridgeError.Unsupported("Voice messages are not supported on this bridge."))

    /** Mark received messages as read on the remote network. */
    suspend fun markRead(chatId: String, messageIds: List<String>): BridgeResult<Unit> =
        BridgeResult.Ok(Unit)

    /** Log out / unlink the bridge device and clear remote session where supported. */
    suspend fun unlink(): BridgeResult<Unit> {
        disconnect()
        return BridgeResult.Ok(Unit)
    }
}

/**
 * Extension of [BridgeConnector] for on-device linked-device bridges (WhatsApp, Signal)
 * that link via QR code or phone pairing code instead of a server URL and password.
 */
interface LinkedDeviceConnector : BridgeConnector {
    /** Start a new linked-device QR pairing flow; QR updates arrive via [BridgeEvent.PairingUpdated]. */
    suspend fun startQrPairing(
        account: BridgeAccount,
        socksProxy: Pair<String, Int>? = null,
    ): BridgeResult<Unit>

    /** Request a phone-number pairing code (for linking when the app is on the same phone). */
    suspend fun requestPairingCode(
        account: BridgeAccount,
        phoneNumber: String,
        socksProxy: Pair<String, Int>? = null,
    ): BridgeResult<String>

    /** Reconnect an already-linked account using its saved session and proxy settings. */
    suspend fun reconnect(): BridgeResult<Unit>
}
