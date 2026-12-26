package pc.android.mesh

/**
 * Domain models for native Meshtastic text chat in KeyLine.
 *
 * Designed so mesh conversations can plug directly into KeyLine's planned combined chat list
 * (KeyLine, WhatsApp, Signal, iMessage, Mesh) via [MeshConversationSummary] without redesigning
 * the main chat list now.
 */
object MeshChatCopy {
    const val PLATFORM_LABEL = "Mesh"
    const val LESS_PRIVATE_WARNING = "Mesh chats are less private than KeyLine."
    const val PUBLIC_CHANNEL_WARNING = "Public channel. Anyone nearby can read this."
    const val DIRECT_CHAT_NOTE = "Mesh direct chat. Less private than KeyLine."
    const val NO_RADIO_SETTINGS_NOTE = "KeyLine does not change your radio region or channel settings."
}

sealed class MeshConnectionState {
    data object Disconnected : MeshConnectionState()
    data object Scanning : MeshConnectionState()
    data class Connecting(val deviceName: String, val address: String) : MeshConnectionState()
    data class Syncing(val deviceName: String, val address: String) : MeshConnectionState()
    data class Connected(val deviceName: String, val address: String, val myNodeNum: Long) : MeshConnectionState()
    data class Error(val message: String) : MeshConnectionState()

    val isConnected: Boolean get() = this is Connected
    val isBusy: Boolean get() = this is Scanning || this is Connecting || this is Syncing

    val shortLabel: String
        get() = when (this) {
            Disconnected -> "Not connected"
            Scanning -> "Searching..."
            is Connecting -> "Connecting..."
            is Syncing -> "Syncing radio..."
            is Connected -> "Connected · $deviceName"
            is Error -> message
        }
}

data class MeshSavedRadio(
    val name: String,
    val address: String,
)

data class MeshDiscoveredRadio(
    val name: String,
    val address: String,
    val rssi: Int = 0,
    val isBonded: Boolean = false,
)

enum class MeshDeliveryStatus {
    SENDING,
    SENT_TO_RADIO,
    DELIVERED,
    FAILED,
}

data class MeshRadioChannel(
    val index: Int,
    val name: String,
    val role: MeshtasticProtocol.ChannelRole,
    val security: MeshtasticProtocol.ChannelSecurity,
    val uplinkEnabled: Boolean = false,
) {
    val displayName: String
        get() = when {
            name.isNotBlank() -> name
            index == 0 -> "Default channel"
            else -> "Channel $index"
        }

    val isDefaultPublic: Boolean
        get() = security != MeshtasticProtocol.ChannelSecurity.CUSTOM_KEY
}

data class MeshRadioNode(
    val nodeNum: Long,
    val longName: String = "",
    val shortName: String = "",
    val lastHeardSec: Long = 0L,
    val hopsAway: Int? = null,
    val hasPublicKey: Boolean = false,
    val channelIndex: Int = 0,
    val isUnmessagable: Boolean = false,
) {
    val displayName: String
        get() = longName.ifBlank { shortName.ifBlank { MeshtasticProtocol.formatNodeId(nodeNum) } }

    val badgeText: String
        get() = shortName.ifBlank { MeshtasticProtocol.formatNodeId(nodeNum).takeLast(4).uppercase() }
}

data class MeshChatMessage(
    val id: String,
    val packetId: Long,
    val conversationId: String,
    val senderNodeNum: Long,
    val senderName: String,
    val body: String,
    val timestampMs: Long,
    val isFromMe: Boolean,
    val status: MeshDeliveryStatus = MeshDeliveryStatus.DELIVERED,
    val failureReason: String? = null,
    val channelIndex: Int = 0,
    val isPkiEncrypted: Boolean = false,
)

data class MeshConversation(
    val id: String,
    val isChannel: Boolean,
    val channelIndex: Int = 0,
    val peerNodeNum: Long? = null,
    val title: String,
    val isDefaultPublic: Boolean = false,
    val unreadCount: Int = 0,
    val lastMessagePreview: String = "",
    val lastMessageAtMs: Long = 0L,
    val messages: List<MeshChatMessage> = emptyList(),
)

/**
 * Lightweight summary for KeyLine's future combined chat list (KeyLine, WhatsApp, Signal,
 * iMessage, Mesh) with platform labels, unread badges, and privacy tags.
 */
data class MeshConversationSummary(
    val id: String,
    val platformLabel: String = MeshChatCopy.PLATFORM_LABEL,
    val title: String,
    val subtitle: String,
    val lastMessagePreview: String,
    val lastMessageAtMs: Long,
    val unreadCount: Int,
    val isChannel: Boolean,
    val isDefaultPublic: Boolean,
    val lessPrivateWarning: String = if (isDefaultPublic) MeshChatCopy.PUBLIC_CHANNEL_WARNING else MeshChatCopy.LESS_PRIVATE_WARNING,
)

data class MeshChatUiState(
    val connection: MeshConnectionState = MeshConnectionState.Disconnected,
    val savedRadio: MeshSavedRadio? = null,
    val discoveredRadios: List<MeshDiscoveredRadio> = emptyList(),
    val myNodeNum: Long = 0L,
    val channels: List<MeshRadioChannel> = emptyList(),
    val nodes: List<MeshRadioNode> = emptyList(),
    val conversations: List<MeshConversation> = emptyList(),
    val activeConversationId: String? = null,
    val totalUnreadCount: Int = 0,
    val errorBanner: String? = null,
) {
    val activeConversation: MeshConversation?
        get() = activeConversationId?.let { id -> conversations.firstOrNull { it.id == id } }

    fun toCombinedSummaries(): List<MeshConversationSummary> = conversations.map { c ->
        MeshConversationSummary(
            id = c.id,
            title = c.title,
            subtitle = when {
                c.isChannel && c.isDefaultPublic -> "Public channel"
                c.isChannel -> "Mesh channel"
                else -> "Mesh direct"
            },
            lastMessagePreview = c.lastMessagePreview,
            lastMessageAtMs = c.lastMessageAtMs,
            unreadCount = c.unreadCount,
            isChannel = c.isChannel,
            isDefaultPublic = c.isDefaultPublic,
        )
    }
}

object MeshConversationIds {
    fun forChannel(channelIndex: Int): String = "mesh-ch-$channelIndex"
    fun forDirect(nodeNum: Long): String = "mesh-dm-${nodeNum and 0xFFFFFFFFL}"
}
