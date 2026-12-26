package pc.android.mesh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.security.SecureRandom

/**
 * State machine for native Meshtastic text chat in KeyLine.
 *
 * - Never starts scanning or connecting until the user explicitly calls [startScan] or [connectRadio].
 * - Never modifies radio region or channel settings (read-only channel sync via want_config_id).
 * - Never sends or stores location (GPS) or MQTT proxy traffic.
 * - Tracks unread counts per conversation; viewing the chat list never clears badges — only
 *   opening an individual conversation clears that conversation's unread count.
 * - Persists radio metadata, nodes (without location), channels (without PSK), and messages
 *   encrypted at rest via [MeshStore].
 */
class MeshChatController(
    private val transport: MeshRadioTransport,
    private val store: MeshStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val rng: SecureRandom = SecureRandom(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _state = MutableStateFlow(initialStateFromStore())
    val state: StateFlow<MeshChatUiState> = _state.asStateFlow()

    private var pendingConfigId: Long = 0L
    private var connectingRadio: MeshSavedRadio? = null

    init {
        scope.launch {
            transport.events.collect { event -> handleTransportEvent(event) }
        }
    }

    private fun initialStateFromStore(): MeshChatUiState {
        val persisted = store.load()
        val convs = sortConversations(persisted.conversations)
        return MeshChatUiState(
            connection = MeshConnectionState.Disconnected,
            savedRadio = persisted.savedRadio,
            myNodeNum = persisted.myNodeNum,
            channels = persisted.channels,
            nodes = persisted.nodes,
            conversations = convs,
            totalUnreadCount = convs.sumOf { it.unreadCount },
        )
    }

    fun startScan() {
        _state.update {
            it.copy(
                connection = MeshConnectionState.Scanning,
                discoveredRadios = emptyList(),
                errorBanner = null,
            )
        }
        transport.startScan()
    }

    fun stopScan() {
        transport.stopScan()
        _state.update {
            if (it.connection is MeshConnectionState.Scanning) it.copy(connection = MeshConnectionState.Disconnected) else it
        }
    }

    fun connectRadio(name: String, address: String) {
        val cleanName = name.ifBlank { "Meshtastic radio" }
        val radio = MeshSavedRadio(cleanName, address)
        connectingRadio = radio
        _state.update {
            it.copy(
                connection = MeshConnectionState.Connecting(cleanName, address),
                savedRadio = radio,
                errorBanner = null,
            )
        }
        persistCurrentState()
        transport.connect(address, cleanName)
    }

    fun reconnectSaved() {
        val saved = _state.value.savedRadio ?: return
        connectRadio(saved.name, saved.address)
    }

    fun disconnect() {
        connectingRadio = null
        pendingConfigId = 0L
        if (_state.value.connection.isConnected) {
            transport.sendToRadio(ToRadio.Disconnect.encode())
        }
        transport.disconnect()
        markInFlightMessagesFailed("Radio disconnected")
        _state.update { it.copy(connection = MeshConnectionState.Disconnected, errorBanner = null) }
    }

    fun openConversation(conversationId: String) {
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.id == conversationId) c.copy(unreadCount = 0) else c
            }
            s.copy(
                activeConversationId = conversationId,
                conversations = updated,
                totalUnreadCount = updated.sumOf { it.unreadCount },
            )
        }
        persistCurrentState()
    }

    fun closeConversation() {
        _state.update { it.copy(activeConversationId = null) }
    }

    fun openOrCreateDirectChat(nodeNum: Long): String {
        val convId = MeshConversationIds.forDirect(nodeNum)
        _state.update { s ->
            val existing = s.conversations.firstOrNull { it.id == convId }
            val list = if (existing != null) {
                s.conversations.map { if (it.id == convId) it.copy(unreadCount = 0) else it }
            } else {
                val node = s.nodes.firstOrNull { it.nodeNum == nodeNum }
                val title = node?.displayName ?: MeshtasticProtocol.formatNodeId(nodeNum)
                sortConversations(s.conversations + MeshConversation(
                    id = convId,
                    isChannel = false,
                    channelIndex = node?.channelIndex ?: 0,
                    peerNodeNum = nodeNum,
                    title = title,
                    isDefaultPublic = false,
                ))
            }
            s.copy(
                conversations = list,
                activeConversationId = convId,
                totalUnreadCount = list.sumOf { it.unreadCount },
            )
        }
        persistCurrentState()
        return convId
    }

    fun dismissError() {
        _state.update { it.copy(errorBanner = null) }
    }

    /** Sends a UTF-8 text message to a channel or direct node over the connected Meshtastic radio. */
    fun sendMessage(conversationId: String, rawText: String): SendResult {
        val s = _state.value
        if (!s.connection.isConnected) {
            return SendResult.Rejected("Connect your radio first.")
        }
        val conv = s.conversations.firstOrNull { it.id == conversationId }
            ?: return SendResult.Rejected("Chat not found.")
        val validated = when (val v = MeshtasticProtocol.validateTextMessage(rawText)) {
            MeshtasticProtocol.TextValidation.Empty -> return SendResult.Rejected("Write a message first.")
            is MeshtasticProtocol.TextValidation.TooLong ->
                return SendResult.Rejected("Too long (${v.byteCount}/${v.maxBytes} bytes).")
            is MeshtasticProtocol.TextValidation.Valid -> v
        }

        val packetId = nextPacketId()
        val toNode = if (conv.isChannel) MeshtasticProtocol.NODENUM_BROADCAST else (conv.peerNodeNum ?: return SendResult.Rejected("Missing node."))
        val now = clockMs()
        val msgId = "out-$packetId-$now"
        val pendingMsg = MeshChatMessage(
            id = msgId,
            packetId = packetId,
            conversationId = conv.id,
            senderNodeNum = s.myNodeNum,
            senderName = "You",
            body = validated.text,
            timestampMs = now,
            isFromMe = true,
            status = MeshDeliveryStatus.SENDING,
            channelIndex = conv.channelIndex,
        )
        appendMessage(conv.id, pendingMsg, incrementUnread = false)

        val packet = MeshPacket(
            from = s.myNodeNum,
            to = toNode,
            channel = conv.channelIndex,
            decoded = MeshData(
                portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP,
                payload = validated.utf8Bytes,
            ),
            id = packetId,
            wantAck = true,
        )
        val sent = transport.sendToRadio(ToRadio.Packet(packet).encode())
        if (sent) {
            updateMessageStatus(packetId, MeshDeliveryStatus.SENT_TO_RADIO, null)
            return SendResult.Queued(packetId)
        } else {
            updateMessageStatus(packetId, MeshDeliveryStatus.FAILED, "Could not send to radio")
            return SendResult.Rejected("Could not send to radio.")
        }
    }

    fun retryMessage(conversationId: String, messageId: String): SendResult {
        val conv = _state.value.conversations.firstOrNull { it.id == conversationId }
            ?: return SendResult.Rejected("Chat not found.")
        val failed = conv.messages.firstOrNull { it.id == messageId && it.isFromMe && it.status == MeshDeliveryStatus.FAILED }
            ?: return SendResult.Rejected("Message not found.")
        // Remove the failed copy and resend with a fresh packet ID.
        _state.update { s ->
            val list = s.conversations.map { c ->
                if (c.id == conversationId) c.copy(messages = c.messages.filterNot { it.id == messageId }) else c
            }
            s.copy(conversations = list)
        }
        return sendMessage(conversationId, failed.body)
    }

    sealed class SendResult {
        data class Queued(val packetId: Long) : SendResult()
        data class Rejected(val reason: String) : SendResult()
    }

    internal fun handleTransportEvent(event: MeshTransportEvent) {
        when (event) {
            is MeshTransportEvent.RadioFound -> {
                _state.update { s ->
                    val existingIdx = s.discoveredRadios.indexOfFirst { it.address == event.radio.address }
                    val updated = if (existingIdx >= 0) {
                        s.discoveredRadios.toMutableList().also { it[existingIdx] = event.radio }
                    } else {
                        s.discoveredRadios + event.radio
                    }.sortedWith(compareByDescending<MeshDiscoveredRadio> { it.isBonded }.thenByDescending { it.rssi })
                    s.copy(discoveredRadios = updated)
                }
            }
            MeshTransportEvent.Connected -> {
                val radio = connectingRadio ?: _state.value.savedRadio ?: MeshSavedRadio("Meshtastic radio", "")
                val nonce = nextPacketId()
                pendingConfigId = nonce
                _state.update { it.copy(connection = MeshConnectionState.Syncing(radio.name, radio.address), errorBanner = null) }
                transport.sendToRadio(ToRadio.WantConfig(nonce).encode())
            }
            is MeshTransportEvent.Disconnected -> {
                pendingConfigId = 0L
                markInFlightMessagesFailed(event.reason ?: "Radio disconnected")
                _state.update { s ->
                    s.copy(
                        connection = MeshConnectionState.Disconnected,
                        errorBanner = event.reason,
                    )
                }
            }
            is MeshTransportEvent.Error -> {
                markInFlightMessagesFailed(event.message)
                _state.update { s ->
                    s.copy(
                        connection = MeshConnectionState.Error(event.message),
                        errorBanner = event.message,
                    )
                }
            }
            is MeshTransportEvent.FromRadioPacket -> handleFromRadio(FromRadio.decode(event.bytes))
        }
    }

    private fun handleFromRadio(msg: FromRadio) {
        msg.myInfo?.let { info ->
            _state.update { it.copy(myNodeNum = info.myNodeNum) }
        }
        msg.channel?.let { ch -> handleChannelUpdate(ch) }
        msg.nodeInfo?.let { ni -> handleNodeInfoUpdate(ni) }
        msg.packet?.let { pkt -> handleIncomingPacket(pkt) }
        msg.configCompleteId?.let { completeId ->
            if (pendingConfigId == 0L || completeId == pendingConfigId) {
                pendingConfigId = 0L
                val radio = connectingRadio ?: _state.value.savedRadio ?: MeshSavedRadio("Meshtastic radio", "")
                ensureDefaultChannelPresent()
                _state.update { s ->
                    s.copy(connection = MeshConnectionState.Connected(radio.name, radio.address, s.myNodeNum))
                }
                persistCurrentState()
            }
        }
    }

    private fun handleChannelUpdate(ch: MeshChannel) {
        if (ch.role == MeshtasticProtocol.ChannelRole.DISABLED) return
        val model = MeshRadioChannel(
            index = ch.index,
            name = ch.name,
            role = ch.role,
            security = ch.security,
            uplinkEnabled = ch.uplinkEnabled,
        )
        _state.update { s ->
            val channels = (s.channels.filterNot { it.index == model.index } + model).sortedBy { it.index }
            val convId = MeshConversationIds.forChannel(model.index)
            val existing = s.conversations.firstOrNull { it.id == convId }
            val updatedConvs = if (existing != null) {
                s.conversations.map {
                    if (it.id == convId) it.copy(title = model.displayName, isDefaultPublic = model.isDefaultPublic) else it
                }
            } else {
                sortConversations(s.conversations + MeshConversation(
                    id = convId,
                    isChannel = true,
                    channelIndex = model.index,
                    title = model.displayName,
                    isDefaultPublic = model.isDefaultPublic,
                ))
            }
            s.copy(channels = channels, conversations = updatedConvs)
        }
    }

    private fun ensureDefaultChannelPresent() {
        _state.update { s ->
            if (s.channels.isNotEmpty()) return@update s
            val fallback = MeshRadioChannel(
                index = 0,
                name = "",
                role = MeshtasticProtocol.ChannelRole.PRIMARY,
                security = MeshtasticProtocol.ChannelSecurity.DEFAULT_PUBLIC_KEY,
            )
            val convId = MeshConversationIds.forChannel(0)
            val convs = if (s.conversations.any { it.id == convId }) s.conversations else {
                sortConversations(s.conversations + MeshConversation(
                    id = convId,
                    isChannel = true,
                    channelIndex = 0,
                    title = fallback.displayName,
                    isDefaultPublic = true,
                ))
            }
            s.copy(channels = listOf(fallback), conversations = convs)
        }
    }

    private fun handleNodeInfoUpdate(ni: MeshNodeInfo) {
        if (ni.num == 0L || ni.isIgnored) return
        val node = MeshRadioNode(
            nodeNum = ni.num,
            longName = ni.user?.longName ?: "",
            shortName = ni.user?.shortName ?: "",
            lastHeardSec = ni.lastHeardSec,
            hopsAway = ni.hopsAway,
            hasPublicKey = ni.user?.hasPublicKey ?: false,
            channelIndex = ni.channel,
            isUnmessagable = ni.user?.isUnmessagable ?: false,
        )
        _state.update { s ->
            val nodes = (s.nodes.filterNot { it.nodeNum == node.nodeNum } + node)
                .sortedByDescending { it.lastHeardSec }
            val dmId = MeshConversationIds.forDirect(node.nodeNum)
            val convs = s.conversations.map {
                if (it.id == dmId) it.copy(title = node.displayName) else it
            }
            s.copy(nodes = nodes, conversations = convs)
        }
    }

    private fun handleIncomingPacket(packet: MeshPacket) {
        val data = packet.decoded ?: return
        when (data.portnum) {
            MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP -> handleIncomingText(packet, data)
            MeshtasticProtocol.PortNum.ROUTING_APP -> handleRoutingAck(data)
            MeshtasticProtocol.PortNum.NODEINFO_APP -> {
                if (packet.from != 0L && data.payload.isNotEmpty()) {
                    val user = MeshUser.decode(data.payload)
                    handleNodeInfoUpdate(MeshNodeInfo(num = packet.from, user = user, lastHeardSec = packet.rxTimeSec))
                }
            }
        }
    }

    private fun handleIncomingText(packet: MeshPacket, data: MeshData) {
        val text = data.payload.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return
        val s = _state.value
        val isFromMe = s.myNodeNum != 0L && packet.from == s.myNodeNum
        val isChannel = packet.to == MeshtasticProtocol.NODENUM_BROADCAST || packet.to == 0L
        val peerNode = if (isChannel) null else if (isFromMe) packet.to else packet.from
        val convId = if (isChannel) {
            MeshConversationIds.forChannel(packet.channel)
        } else {
            MeshConversationIds.forDirect(peerNode ?: packet.from)
        }

        // Ensure conversation exists before appending.
        if (s.conversations.none { it.id == convId }) {
            _state.update { cur ->
                val newConv = if (isChannel) {
                    val ch = cur.channels.firstOrNull { it.index == packet.channel }
                    MeshConversation(
                        id = convId,
                        isChannel = true,
                        channelIndex = packet.channel,
                        title = ch?.displayName ?: if (packet.channel == 0) "Default channel" else "Channel ${packet.channel}",
                        isDefaultPublic = ch?.isDefaultPublic ?: (packet.channel == 0),
                    )
                } else {
                    val pNum = peerNode ?: packet.from
                    val node = cur.nodes.firstOrNull { it.nodeNum == pNum }
                    MeshConversation(
                        id = convId,
                        isChannel = false,
                        channelIndex = packet.channel,
                        peerNodeNum = pNum,
                        title = node?.displayName ?: MeshtasticProtocol.formatNodeId(pNum),
                        isDefaultPublic = false,
                    )
                }
                cur.copy(conversations = sortConversations(cur.conversations + newConv))
            }
        }

        val senderNode = _state.value.nodes.firstOrNull { it.nodeNum == packet.from }
        val senderName = if (isFromMe) "You" else senderNode?.displayName ?: MeshtasticProtocol.formatNodeId(packet.from)
        val ts = if (packet.rxTimeSec > 0L) packet.rxTimeSec * 1000L else clockMs()
        val msg = MeshChatMessage(
            id = "in-${packet.id}-${packet.from}",
            packetId = packet.id,
            conversationId = convId,
            senderNodeNum = packet.from,
            senderName = senderName,
            body = text,
            timestampMs = ts,
            isFromMe = isFromMe,
            status = MeshDeliveryStatus.DELIVERED,
            channelIndex = packet.channel,
            isPkiEncrypted = packet.pkiEncrypted,
        )
        val shouldIncrementUnread = !isFromMe && _state.value.activeConversationId != convId
        appendMessage(convId, msg, incrementUnread = shouldIncrementUnread)
    }

    private fun handleRoutingAck(data: MeshData) {
        val reqId = data.requestId
        if (reqId == 0L) return
        val routing = MeshRouting.decode(data.payload)
        if (routing.error == MeshtasticProtocol.RoutingError.NONE) {
            updateMessageStatus(reqId, MeshDeliveryStatus.DELIVERED, null)
        } else {
            updateMessageStatus(reqId, MeshDeliveryStatus.FAILED, routing.error.shortReason)
        }
    }

    private fun appendMessage(conversationId: String, msg: MeshChatMessage, incrementUnread: Boolean) {
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.id != conversationId) return@map c
                // Deduplicate by packetId when non-zero.
                if (msg.packetId != 0L && c.messages.any { it.packetId == msg.packetId }) return@map c
                val msgs = (c.messages + msg).takeLast(MAX_MESSAGES_PER_CHAT)
                c.copy(
                    messages = msgs,
                    lastMessagePreview = msg.body,
                    lastMessageAtMs = msg.timestampMs,
                    unreadCount = if (incrementUnread) c.unreadCount + 1 else c.unreadCount,
                )
            }
            val sorted = sortConversations(updated)
            s.copy(conversations = sorted, totalUnreadCount = sorted.sumOf { it.unreadCount })
        }
        persistCurrentState()
    }

    private fun updateMessageStatus(packetId: Long, status: MeshDeliveryStatus, failureReason: String?) {
        var changed = false
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.messages.none { it.packetId == packetId }) return@map c
                changed = true
                c.copy(messages = c.messages.map {
                    if (it.packetId == packetId) it.copy(status = status, failureReason = failureReason) else it
                })
            }
            s.copy(conversations = updated)
        }
        if (changed) persistCurrentState()
    }

    private fun markInFlightMessagesFailed(reason: String) {
        var changed = false
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.messages.none { it.status == MeshDeliveryStatus.SENDING }) return@map c
                changed = true
                c.copy(messages = c.messages.map {
                    if (it.status == MeshDeliveryStatus.SENDING) {
                        it.copy(status = MeshDeliveryStatus.FAILED, failureReason = reason)
                    } else it
                })
            }
            s.copy(conversations = updated)
        }
        if (changed) persistCurrentState()
    }

    private fun persistCurrentState() {
        val s = _state.value
        store.save(
            PersistedMeshState(
                savedRadio = s.savedRadio,
                myNodeNum = s.myNodeNum,
                channels = s.channels,
                nodes = s.nodes,
                conversations = s.conversations,
            )
        )
    }

    private fun nextPacketId(): Long {
        var id = rng.nextInt().toLong() and 0x7FFFFFFFL
        if (id == 0L) id = 1L
        return id
    }

    private fun sortConversations(list: List<MeshConversation>): List<MeshConversation> =
        list.sortedWith(
            compareByDescending<MeshConversation> { it.lastMessageAtMs }
                .thenByDescending { it.isChannel }
                .thenBy { it.channelIndex }
                .thenBy { it.title.lowercase() }
        )

    fun close() {
        transport.stopScan()
        scope.cancel()
    }

    companion object {
        private const val MAX_MESSAGES_PER_CHAT = 500
    }
}
