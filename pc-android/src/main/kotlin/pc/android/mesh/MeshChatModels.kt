package pc.android.mesh

/**
 * Domain models for native Meshtastic text chat in KeyLine.
 *
 * Supports both regular Meshtastic chats (labeled less private) and optional one-to-one
 * extra KeyLine encryption (RFC 9180 HPKE mode_auth / KLH1 over PRIVATE_APP) with explicit key exchange, replay protection,
 * key-change blocking, and no silent fallback.
 */
object MeshChatCopy {
    const val PLATFORM_LABEL = "Mesh"
    const val LESS_PRIVATE_WARNING = "Mesh chats are less private than KeyLine."
    const val PUBLIC_CHANNEL_WARNING = "Public channel. Anyone nearby can read this."
    const val DIRECT_CHAT_NOTE = "Mesh direct chat. Less private than KeyLine."
    const val EXTRA_ENCRYPTED_BADGE = "KeyLine encrypted"
    const val EXTRA_ENCRYPTED_NOTE = "Extra KeyLine encryption on. Radio observers can still see which radios transmit."
    const val KEY_CHANGED_WARNING = "Contact key changed. Verify before sending."
    const val NO_FALLBACK_NOTE = "Message held. Not sent as a regular mesh message."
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

/** Persisted per-peer KeyLine extra-encryption state (stored encrypted in EncryptedMeshStore). */
data class MeshE2ePeerState(
    val peerNodeNum: Long,
    val peerPubKeyB64: String,
    val verified: Boolean = false,
    val keyChanged: Boolean = false,
    val pendingNewPubKeyB64: String? = null,
    val nextSendSeq: Long = 1L,
    val highestRecvSeq: Long = 0L,
    val recvWindowMask: Long = 0L,
    val extraEncryptionEnabled: Boolean = true,
    val keylineIdentityPubB64: String? = null,
    val boundContactName: String? = null,
    val boundKeylineNumber: String? = null,
    val boundContactVerified: Boolean = false,
)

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
    val isKeylineEncrypted: Boolean = false,
    /** Regular mesh text that arrived in a direct chat while extra encryption was on. */
    val notKeylineEncrypted: Boolean = false,
    val fragmentPacketIds: List<Long> = emptyList(),
    val ackedFragmentIds: List<Long> = emptyList(),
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
    val extraEncryptionEnabled: Boolean = false,
    val peerHasE2eKey: Boolean = false,
    val peerKeyChanged: Boolean = false,
    val safetyCode: String? = null,
    val boundContactName: String? = null,
    val boundContactVerified: Boolean = false,
) {
    /** True only when extra KeyLine encryption is actually active and the pinned key has not changed. */
    val isActivelyKeylineEncrypted: Boolean
        get() = !isChannel && extraEncryptionEnabled && peerHasE2eKey && !peerKeyChanged
}

/**
 * Lightweight summary for KeyLine's future combined chat list (KeyLine, WhatsApp, Signal,
 * iMessage, Mesh) with platform labels, unread badges, and honest privacy tags.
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
    val isKeylineEncrypted: Boolean = false,
    val lessPrivateWarning: String = when {
        isKeylineEncrypted -> MeshChatCopy.EXTRA_ENCRYPTED_NOTE
        isDefaultPublic -> MeshChatCopy.PUBLIC_CHANNEL_WARNING
        else -> MeshChatCopy.LESS_PRIVATE_WARNING
    },
)

data class MeshChatUiState(
    val connection: MeshConnectionState = MeshConnectionState.Disconnected,
    val savedRadio: MeshSavedRadio? = null,
    val discoveredRadios: List<MeshDiscoveredRadio> = emptyList(),
    val myNodeNum: Long = 0L,
    val myKeyCard: String = "",
    val channels: List<MeshRadioChannel> = emptyList(),
    val nodes: List<MeshRadioNode> = emptyList(),
    val conversations: List<MeshConversation> = emptyList(),
    val activeConversationId: String? = null,
    val totalUnreadCount: Int = 0,
    val errorBanner: String? = null,
    val storeUnreadable: Boolean = false,
) {
    val activeConversation: MeshConversation?
        get() = activeConversationId?.let { id -> conversations.firstOrNull { it.id == id } }

    fun toCombinedSummaries(): List<MeshConversationSummary> = conversations.map { c ->
        MeshConversationSummary(
            id = c.id,
            title = c.title,
            subtitle = when {
                c.isActivelyKeylineEncrypted -> MeshChatCopy.EXTRA_ENCRYPTED_BADGE
                c.isChannel && c.isDefaultPublic -> "Public channel"
                c.isChannel -> "Mesh channel"
                else -> "Mesh direct"
            },
            lastMessagePreview = c.lastMessagePreview,
            lastMessageAtMs = c.lastMessageAtMs,
            unreadCount = c.unreadCount,
            isChannel = c.isChannel,
            isDefaultPublic = c.isDefaultPublic,
            isKeylineEncrypted = c.isActivelyKeylineEncrypted,
        )
    }
}

object MeshConversationIds {
    fun forChannel(channelIndex: Int): String = "mesh-ch-$channelIndex"
    fun forDirect(nodeNum: Long): String = "mesh-dm-${nodeNum and 0xFFFFFFFFL}"
}
