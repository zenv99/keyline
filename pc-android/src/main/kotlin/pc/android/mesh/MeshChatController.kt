package pc.android.mesh

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pc.android.IdentityRepository
import pc.identity.IdentityKeyPair
import pc.identity.PublicIdentity
import java.security.SecureRandom
import java.util.Base64

data class BoundKeylineContact(
    val name: String,
    val fullNumber: String,
    val verified: Boolean,
    val keyChanged: Boolean,
)

/** Optional binding to KeyLine's on-device Ed25519 identity and verified contacts. */
interface KeylineContactBindingProvider {
    fun localIdentity(): IdentityKeyPair? = null
    fun findContact(identityPub: ByteArray): BoundKeylineContact? = null
}

class IdentityRepositoryContactBindingProvider(
    private val repo: IdentityRepository,
) : KeylineContactBindingProvider {
    override fun localIdentity(): IdentityKeyPair? =
        runCatching { repo.load()?.identity }.getOrNull()

    override fun findContact(identityPub: ByteArray): BoundKeylineContact? = runCatching {
        val pub = PublicIdentity(identityPub)
        val match = repo.contacts().firstOrNull { it.trust.key == pub } ?: return@runCatching null
        BoundKeylineContact(
            name = match.name,
            fullNumber = match.trust.key.fullNumber,
            verified = match.trust.verified && !match.trust.keyChanged,
            keyChanged = match.trust.keyChanged,
        )
    }.getOrNull()
}

/**
 * State machine for native Meshtastic text chat in KeyLine, including optional one-to-one
 * extra KeyLine encryption (RFC 9180 HPKE mode_auth / KLH1 over PortNum.PRIVATE_APP).
 *
 * Privacy & security guarantees:
 * - Never starts scanning or connecting until the user explicitly calls [startScan] or [connectRadio].
 * - Never modifies radio region or channel settings.
 * - Never sends or stores location (GPS) or MQTT proxy traffic.
 * - No silent fallback: if extra KeyLine encryption is enabled on a direct chat and encryption
 *   cannot succeed (missing key, changed key, crypto failure, or length limit), the message is
 *   held and NEVER sent as a regular mesh message.
 * - Replays, tampered fragments, and mismatched sender keys are rejected before modifying replay
 *   state or displaying messages.
 */
class MeshChatController(
    private val transport: MeshRadioTransport,
    private val store: MeshStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val rng: SecureRandom = SecureRandom(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val contactBinding: KeylineContactBindingProvider = object : KeylineContactBindingProvider {},
    private val persistDispatcher: CoroutineDispatcher? = null,
) {
    private var myKeyPair: KeylineMeshE2e.KeyPair
    private val peersByNode = LinkedHashMap<Long, MeshE2ePeerState>()
    private val reassembler = MeshFragmentReassembler()
    private val persistMutex = Mutex()
    private val cachedLocalIdentity: IdentityKeyPair? by lazy { contactBinding.localIdentity() }

    private val _state: MutableStateFlow<MeshChatUiState>
    val state: StateFlow<MeshChatUiState>

    private var pendingConfigId: Long = 0L
    private var connectingRadio: MeshSavedRadio? = null
    @Volatile private var storeLocked = false

    init {
        val persisted = store.load()
        storeLocked = store.loadFailed()
        val loadedKeyPair = if (!persisted.myE2ePrivKeyB64.isNullOrBlank() && !persisted.myE2ePubKeyB64.isNullOrBlank()) {
            runCatching {
                KeylineMeshE2e.KeyPair(decodeB64(persisted.myE2ePrivKeyB64), decodeB64(persisted.myE2ePubKeyB64))
            }.getOrNull()
        } else null
        val needSaveNewKey = loadedKeyPair == null
        myKeyPair = loadedKeyPair ?: KeylineMeshE2e.generateKeyPair()
        persisted.e2ePeers.forEach { peersByNode[it.peerNodeNum] = it }

        val hydratedConvs = sortConversations(persisted.conversations.map { hydrateConversationE2e(it) })
        _state = MutableStateFlow(
            MeshChatUiState(
                connection = MeshConnectionState.Disconnected,
                savedRadio = persisted.savedRadio,
                myNodeNum = persisted.myNodeNum,
                myKeyCard = KeylineMeshE2e.encodeKeyCard(
                    pubKey = myKeyPair.publicKey,
                    nodeNum = persisted.myNodeNum.takeIf { it != 0L },
                    identity = cachedLocalIdentity,
                ),
                channels = persisted.channels,
                nodes = persisted.nodes,
                conversations = hydratedConvs,
                totalUnreadCount = hydratedConvs.sumOf { it.unreadCount },
                storeUnreadable = storeLocked,
            )
        )
        state = _state.asStateFlow()
        if (needSaveNewKey && !storeLocked) persistCurrentState()

        scope.launch {
            transport.events.collect { event -> handleTransportEvent(event) }
        }
    }


    /** Try to open the saved mesh data again. Does not replace the file. */
    fun retryOpenStore(): Boolean {
        if (!storeLocked) return true
        val persisted = store.load()
        if (store.loadFailed()) return false
        applyPersisted(persisted)
        storeLocked = false
        _state.update { it.copy(storeUnreadable = false) }
        return true
    }

    /** Replace unreadable mesh data with a new empty store. Requires explicit confirmation. */
    fun resetUnreadableStore(confirmed: Boolean): Boolean {
        if (!confirmed || !storeLocked) return false
        store.clear()
        storeLocked = false
        peersByNode.clear()
        val fresh = KeylineMeshE2e.generateKeyPair()
        myKeyPair = fresh
        _state.value = MeshChatUiState(
            connection = MeshConnectionState.Disconnected,
            myKeyCard = KeylineMeshE2e.encodeKeyCard(pubKey = fresh.publicKey, identity = cachedLocalIdentity),
            storeUnreadable = false,
        )
        persistCurrentState()
        return true
    }

    private fun applyPersisted(persisted: PersistedMeshState) {
        val loadedKeyPair = if (!persisted.myE2ePrivKeyB64.isNullOrBlank() && !persisted.myE2ePubKeyB64.isNullOrBlank()) {
            runCatching {
                KeylineMeshE2e.KeyPair(decodeB64(persisted.myE2ePrivKeyB64), decodeB64(persisted.myE2ePubKeyB64))
            }.getOrNull()
        } else null
        if (loadedKeyPair != null) myKeyPair = loadedKeyPair
        peersByNode.clear()
        persisted.e2ePeers.forEach { peersByNode[it.peerNodeNum] = it }
        val hydratedConvs = sortConversations(persisted.conversations.map { hydrateConversationE2e(it) })
        _state.update {
            it.copy(
                savedRadio = persisted.savedRadio,
                myNodeNum = persisted.myNodeNum,
                myKeyCard = KeylineMeshE2e.encodeKeyCard(
                    pubKey = myKeyPair.publicKey,
                    nodeNum = persisted.myNodeNum.takeIf { n -> n != 0L },
                    identity = cachedLocalIdentity,
                ),
                channels = persisted.channels,
                nodes = persisted.nodes,
                conversations = hydratedConvs,
                totalUnreadCount = hydratedConvs.sumOf { c -> c.unreadCount },
            )
        }
    }

    fun myKeyCard(): String = _state.value.myKeyCard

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
                sortConversations(s.conversations + hydrateConversationE2e(MeshConversation(
                    id = convId,
                    isChannel = false,
                    channelIndex = node?.channelIndex ?: 0,
                    peerNodeNum = nodeNum,
                    title = title,
                    isDefaultPublic = false,
                )))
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

    sealed class KeyImportResult {
        data class Added(val safetyCode: String) : KeyImportResult()
        data class Unchanged(val safetyCode: String) : KeyImportResult()
        data class KeyChanged(val newSafetyCode: String) : KeyImportResult()
        data class Invalid(val reason: String) : KeyImportResult()
    }

    /**
     * Imports a contact's KeyLine mesh key card (`klmesh1:...`) for a one-to-one direct chat.
     * Detects key changes against an already-pinned key and blocks sending until explicitly accepted.
     */
    fun importPeerKey(nodeNum: Long, keyCardText: String): KeyImportResult {
        val parsed = KeylineMeshE2e.parseKeyCard(keyCardText)
            ?: return KeyImportResult.Invalid("Invalid KeyLine mesh key.")
        if (parsed.publicKey.contentEquals(myKeyPair.publicKey)) {
            return KeyImportResult.Invalid("That is your key.")
        }
        if (parsed.nodeNum != null && parsed.nodeNum != nodeNum) {
            return KeyImportResult.Invalid("This key is for a different radio.")
        }
        val idPub = parsed.keylineIdentityPub
        val boundContact = idPub?.let { contactBinding.findContact(it) }
        if (boundContact?.keyChanged == true) {
            return KeyImportResult.Invalid("KeyLine contact key changed. Verify them in KeyLine first.")
        }
        val idPubB64 = idPub?.let { encodeB64(it) }
        val newPubB64 = encodeB64(parsed.publicKey)
        val newSafety = KeylineMeshE2e.formatSafetyCode(KeylineMeshE2e.safetyCodeForPair(myKeyPair.publicKey, parsed.publicKey))
        val existing = peersByNode[nodeNum]
        if (existing == null) {
            peersByNode[nodeNum] = MeshE2ePeerState(
                peerNodeNum = nodeNum,
                peerPubKeyB64 = newPubB64,
                verified = true,
                keyChanged = false,
                extraEncryptionEnabled = true,
                keylineIdentityPubB64 = idPubB64,
                boundContactName = boundContact?.name,
                boundKeylineNumber = boundContact?.fullNumber,
                boundContactVerified = boundContact?.verified == true,
            )
            refreshConversationsE2e()
            persistCurrentState()
            return KeyImportResult.Added(newSafety)
        }
        if (existing.peerPubKeyB64 == newPubB64) {
            peersByNode[nodeNum] = existing.copy(
                verified = true,
                keyChanged = false,
                pendingNewPubKeyB64 = null,
                keylineIdentityPubB64 = idPubB64 ?: existing.keylineIdentityPubB64,
                boundContactName = boundContact?.name ?: existing.boundContactName,
                boundKeylineNumber = boundContact?.fullNumber ?: existing.boundKeylineNumber,
                boundContactVerified = boundContact?.verified ?: existing.boundContactVerified,
            )
            refreshConversationsE2e()
            persistCurrentState()
            return KeyImportResult.Unchanged(newSafety)
        }
        // Different key for an already-pinned peer: flag keyChanged and block sending until user accepts.
        peersByNode[nodeNum] = existing.copy(keyChanged = true, pendingNewPubKeyB64 = newPubB64)
        refreshConversationsE2e()
        persistCurrentState()
        return KeyImportResult.KeyChanged(newSafety)
    }

    /** Accepts a changed contact key after the user verifies it, resetting replay counters for the new key. */
    fun acceptChangedPeerKey(nodeNum: Long): Boolean {
        val existing = peersByNode[nodeNum] ?: return false
        val replacement = existing.pendingNewPubKeyB64 ?: return false
        peersByNode[nodeNum] = MeshE2ePeerState(
            peerNodeNum = nodeNum,
            peerPubKeyB64 = replacement,
            verified = true,
            keyChanged = false,
            pendingNewPubKeyB64 = null,
            nextSendSeq = 1L,
            highestRecvSeq = 0L,
            recvWindowMask = 0L,
            extraEncryptionEnabled = existing.extraEncryptionEnabled,
        )
        reassembler.clearForPeer(nodeNum)
        refreshConversationsE2e()
        persistCurrentState()
        return true
    }

    /** Turns extra KeyLine encryption ON or OFF for a direct chat. Channels stay regular mesh chats. */
    fun setExtraEncryption(conversationId: String, enabled: Boolean): Boolean {
        val conv = _state.value.conversations.firstOrNull { it.id == conversationId } ?: return false
        if (conv.isChannel) return false
        val peerNode = conv.peerNodeNum ?: return false
        val peer = peersByNode[peerNode]
        if (peer != null) {
            peersByNode[peerNode] = peer.copy(extraEncryptionEnabled = enabled)
        }
        _state.update { s ->
            s.copy(conversations = s.conversations.map {
                if (it.id == conversationId) hydrateConversationE2e(it.copy(extraEncryptionEnabled = enabled)) else it
            })
        }
        persistCurrentState()
        return true
    }

    fun dismissError() {
        _state.update { it.copy(errorBanner = null) }
    }

    /** Sends a text message. When extra KeyLine encryption is enabled on a DM, NEVER silently falls back to plaintext. */
    fun sendMessage(conversationId: String, rawText: String): SendResult {
        if (storeLocked) return SendResult.Blocked("Mesh data can't be opened. Sending is paused.")
        val s = _state.value
        if (!s.connection.isConnected) {
            return SendResult.Rejected("Connect your radio first.")
        }
        val conv = s.conversations.firstOrNull { it.id == conversationId }
            ?: return SendResult.Rejected("Chat not found.")

        if (!conv.isChannel && conv.extraEncryptionEnabled) {
            return sendKeylineEncryptedDirect(s, conv, rawText)
        }
        return sendRegularMeshMessage(s, conv, rawText)
    }

    private fun sendKeylineEncryptedDirect(s: MeshChatUiState, conv: MeshConversation, rawText: String): SendResult {
        val peerNode = conv.peerNodeNum
            ?: return SendResult.Blocked("Missing contact radio ID. ${MeshChatCopy.NO_FALLBACK_NOTE}")
        val peer = peersByNode[peerNode]
            ?: return SendResult.Blocked("Add contact's KeyLine mesh key first. ${MeshChatCopy.NO_FALLBACK_NOTE}")
        if (peer.keyChanged) {
            return SendResult.Blocked("${MeshChatCopy.KEY_CHANGED_WARNING} ${MeshChatCopy.NO_FALLBACK_NOTE}")
        }
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return SendResult.Rejected("Write a message first.")
        val utf8 = trimmed.toByteArray(Charsets.UTF_8)
        if (utf8.size > KeylineMeshE2e.MAX_E2E_PLAINTEXT_BYTES) {
            return SendResult.Blocked("Too long (${utf8.size}/${KeylineMeshE2e.MAX_E2E_PLAINTEXT_BYTES} bytes). ${MeshChatCopy.NO_FALLBACK_NOTE}")
        }

        val peerPub = try {
            decodeB64(peer.peerPubKeyB64)
        } catch (_: Exception) {
            return SendResult.Blocked("Contact key is corrupt. ${MeshChatCopy.NO_FALLBACK_NOTE}")
        }

        val msgSeq = peer.nextSendSeq
        val fragments = try {
            KeylineMeshE2e.encryptMessage(
                myPrivKey = myKeyPair.privateKey,
                myPubKey = myKeyPair.publicKey,
                peerPubKey = peerPub,
                msgSeq = msgSeq,
                plaintextUtf8 = utf8,
            )
        } catch (_: Exception) {
            return SendResult.Blocked("Encryption failed. ${MeshChatCopy.NO_FALLBACK_NOTE}")
        }

        // Advance and persist monotonic counter before transmitting so sequence numbers are never reused.
        peersByNode[peerNode] = peer.copy(nextSendSeq = msgSeq + 1L)
        val fragPacketIds = List(fragments.size) { nextPacketId() }
        val primaryPacketId = fragPacketIds.first()
        val now = clockMs()
        val msgId = "e2e-$primaryPacketId-$now"
        val pendingMsg = MeshChatMessage(
            id = msgId,
            packetId = primaryPacketId,
            conversationId = conv.id,
            senderNodeNum = s.myNodeNum,
            senderName = "You",
            body = trimmed,
            timestampMs = now,
            isFromMe = true,
            status = MeshDeliveryStatus.SENDING,
            channelIndex = conv.channelIndex,
            isKeylineEncrypted = true,
            fragmentPacketIds = fragPacketIds,
        )
        appendMessage(conv.id, pendingMsg, incrementUnread = false)

        var allSent = true
        for (i in fragments.indices) {
            val pkt = MeshPacket(
                from = s.myNodeNum,
                to = peerNode,
                channel = conv.channelIndex,
                decoded = MeshData(
                    portnum = MeshtasticProtocol.PortNum.PRIVATE_APP,
                    payload = fragments[i],
                ),
                id = fragPacketIds[i],
                wantAck = true,
            )
            if (!transport.sendToRadio(ToRadio.Packet(pkt).encode())) {
                allSent = false
                break
            }
        }
        return if (allSent) {
            updateMessageStatusById(msgId, MeshDeliveryStatus.SENT_TO_RADIO, null)
            SendResult.Queued(primaryPacketId)
        } else {
            updateMessageStatusById(msgId, MeshDeliveryStatus.FAILED, "Could not send to radio")
            SendResult.Rejected("Could not send to radio.")
        }
    }

    private fun sendRegularMeshMessage(s: MeshChatUiState, conv: MeshConversation, rawText: String): SendResult {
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
            isKeylineEncrypted = false,
            fragmentPacketIds = listOf(packetId),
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
        return if (sent) {
            updateMessageStatusById(msgId, MeshDeliveryStatus.SENT_TO_RADIO, null)
            SendResult.Queued(packetId)
        } else {
            updateMessageStatusById(msgId, MeshDeliveryStatus.FAILED, "Could not send to radio")
            SendResult.Rejected("Could not send to radio.")
        }
    }

    fun retryMessage(conversationId: String, messageId: String): SendResult {
        val s = _state.value
        val conv = s.conversations.firstOrNull { it.id == conversationId }
            ?: return SendResult.Rejected("Chat not found.")
        val failed = conv.messages.firstOrNull { it.id == messageId && it.isFromMe && it.status == MeshDeliveryStatus.FAILED }
            ?: return SendResult.Rejected("Message not found.")
        if (!s.connection.isConnected) {
            return SendResult.Rejected("Connect your radio first.")
        }
        // Never downgrade a previously KeyLine-encrypted message to a regular mesh message on retry.
        if (failed.isKeylineEncrypted && !conv.isActivelyKeylineEncrypted) {
            return SendResult.Blocked("Extra encryption is not active. ${MeshChatCopy.NO_FALLBACK_NOTE}")
        }
        val res = sendMessage(conversationId, failed.body)
        if (res is SendResult.Queued) {
            _state.update { cur ->
                val list = cur.conversations.map { c ->
                    if (c.id == conversationId) c.copy(messages = c.messages.filterNot { it.id == messageId }) else c
                }
                cur.copy(conversations = list)
            }
            persistCurrentState()
        }
        return res
    }

    sealed class SendResult {
        data class Queued(val packetId: Long) : SendResult()
        data class Rejected(val reason: String) : SendResult()
        /** Extra encryption failed or key changed: message was held and NOT sent as plaintext. */
        data class Blocked(val reason: String) : SendResult()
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
                    s.copy(connection = MeshConnectionState.Disconnected, errorBanner = event.reason)
                }
            }
            is MeshTransportEvent.Error -> {
                markInFlightMessagesFailed(event.message)
                _state.update { s ->
                    s.copy(connection = MeshConnectionState.Error(event.message), errorBanner = event.message)
                }
            }
            is MeshTransportEvent.FromRadioPacket -> handleFromRadio(FromRadio.decode(event.bytes))
        }
    }

    private fun handleFromRadio(msg: FromRadio) {
        msg.myInfo?.let { info ->
            _state.update {
                it.copy(
                    myNodeNum = info.myNodeNum,
                    myKeyCard = KeylineMeshE2e.encodeKeyCard(myKeyPair.publicKey, info.myNodeNum.takeIf { n -> n != 0L }, cachedLocalIdentity),
                )
            }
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
            MeshtasticProtocol.PortNum.PRIVATE_APP -> handleIncomingHpke(packet, data)
            MeshtasticProtocol.PortNum.ROUTING_APP -> handleRoutingAck(data)
            MeshtasticProtocol.PortNum.NODEINFO_APP -> {
                if (packet.from != 0L && data.payload.isNotEmpty()) {
                    val user = MeshUser.decode(data.payload)
                    handleNodeInfoUpdate(MeshNodeInfo(num = packet.from, user = user, lastHeardSec = packet.rxTimeSec))
                }
            }
        }
    }

    private fun handleIncomingHpke(packet: MeshPacket, data: MeshData) {
        if (!KeylineMeshE2e.isHpkePayload(data.payload)) return
        // Extra KeyLine encryption is strictly one-to-one direct messages.
        if (packet.to == MeshtasticProtocol.NODENUM_BROADCAST) return
        val senderNode = packet.from
        if (senderNode == 0L || (_state.value.myNodeNum != 0L && senderNode == _state.value.myNodeNum)) return

        val peer = peersByNode[senderNode] ?: return
        if (peer.keyChanged) return
        val peerPub = runCatching { decodeB64(peer.peerPubKeyB64) }.getOrNull() ?: return

        when (val res = KeylineMeshE2e.decryptFragment(myKeyPair.privateKey, myKeyPair.publicKey, peerPub, data.payload)) {
            KeylineMeshE2e.DecryptFragmentResult.NotHpke -> return
            KeylineMeshE2e.DecryptFragmentResult.AuthFailed -> return // Tampered or invalid: drop without advancing replay window.
            KeylineMeshE2e.DecryptFragmentResult.KeyMismatch -> return // Drop mismatched unauthenticated packets (prevents radio DoS lockout).
            is KeylineMeshE2e.DecryptFragmentResult.Ok -> {
                if (MeshReplayWindow.isReplay(res.msgSeq, peer.highestRecvSeq, peer.recvWindowMask)) return
                val complete = reassembler.addFragment(senderNode, res.msgSeq, res.fragIndex, res.fragCount, res.chunk) ?: return
                val (newHigh, newMask) = MeshReplayWindow.recordAccepted(res.msgSeq, peer.highestRecvSeq, peer.recvWindowMask)
                peersByNode[senderNode] = peer.copy(highestRecvSeq = newHigh, recvWindowMask = newMask)

                val text = complete.toString(Charsets.UTF_8).trim()
                if (text.isEmpty()) {
                    persistCurrentState()
                    return
                }
                val convId = ensureDirectConversation(senderNode, packet.channel)
                val senderName = _state.value.nodes.firstOrNull { it.nodeNum == senderNode }?.displayName
                    ?: MeshtasticProtocol.formatNodeId(senderNode)
                val ts = if (packet.rxTimeSec > 0L) packet.rxTimeSec * 1000L else clockMs()
                val msg = MeshChatMessage(
                    id = "e2e-in-$senderNode-${res.msgSeq}",
                    packetId = packet.id,
                    conversationId = convId,
                    senderNodeNum = senderNode,
                    senderName = senderName,
                    body = text,
                    timestampMs = ts,
                    isFromMe = false,
                    status = MeshDeliveryStatus.DELIVERED,
                    channelIndex = packet.channel,
                    isKeylineEncrypted = true,
                )
                val shouldIncrementUnread = _state.value.activeConversationId != convId
                appendMessage(convId, msg, incrementUnread = shouldIncrementUnread)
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
            ensureChannelConversation(packet.channel)
        } else {
            ensureDirectConversation(peerNode ?: packet.from, packet.channel)
        }

        val senderNode = _state.value.nodes.firstOrNull { it.nodeNum == packet.from }
        val senderName = if (isFromMe) "You" else senderNode?.displayName ?: MeshtasticProtocol.formatNodeId(packet.from)
        val ts = if (packet.rxTimeSec > 0L) packet.rxTimeSec * 1000L else clockMs()
        val conv = _state.value.conversations.firstOrNull { it.id == convId }
        val unmarked = !isChannel && conv?.extraEncryptionEnabled == true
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
            isKeylineEncrypted = false,
            notKeylineEncrypted = unmarked,
        )
        val shouldIncrementUnread = !isFromMe && _state.value.activeConversationId != convId
        appendMessage(convId, msg, incrementUnread = shouldIncrementUnread)
    }

    private fun ensureChannelConversation(channelIndex: Int): String {
        val convId = MeshConversationIds.forChannel(channelIndex)
        if (_state.value.conversations.none { it.id == convId }) {
            _state.update { cur ->
                val ch = cur.channels.firstOrNull { it.index == channelIndex }
                val newConv = MeshConversation(
                    id = convId,
                    isChannel = true,
                    channelIndex = channelIndex,
                    title = ch?.displayName ?: if (channelIndex == 0) "Default channel" else "Channel $channelIndex",
                    isDefaultPublic = ch?.isDefaultPublic ?: (channelIndex == 0),
                )
                cur.copy(conversations = sortConversations(cur.conversations + newConv))
            }
        }
        return convId
    }

    private fun ensureDirectConversation(peerNode: Long, channelIndex: Int): String {
        val convId = MeshConversationIds.forDirect(peerNode)
        if (_state.value.conversations.none { it.id == convId }) {
            _state.update { cur ->
                val node = cur.nodes.firstOrNull { it.nodeNum == peerNode }
                val newConv = hydrateConversationE2e(
                    MeshConversation(
                        id = convId,
                        isChannel = false,
                        channelIndex = channelIndex,
                        peerNodeNum = peerNode,
                        title = node?.displayName ?: MeshtasticProtocol.formatNodeId(peerNode),
                        isDefaultPublic = false,
                    )
                )
                cur.copy(conversations = sortConversations(cur.conversations + newConv))
            }
        }
        return convId
    }

    private fun handleRoutingAck(data: MeshData) {
        val reqId = data.requestId
        if (reqId == 0L) return
        val routing = MeshRouting.decode(data.payload)
        var changed = false
        _state.update { s ->
            val updated = s.conversations.map { c ->
                val hasMatch = c.messages.any { it.packetId == reqId || reqId in it.fragmentPacketIds }
                if (!hasMatch) return@map c
                changed = true
                c.copy(messages = c.messages.map { m ->
                    if (m.packetId != reqId && reqId !in m.fragmentPacketIds) return@map m
                    if (routing.error == MeshtasticProtocol.RoutingError.NONE) {
                        val expected = if (m.fragmentPacketIds.isNotEmpty()) m.fragmentPacketIds else listOf(m.packetId)
                        val acked = (m.ackedFragmentIds + reqId).distinct()
                        val allDone = expected.all { it in acked }
                        m.copy(
                            ackedFragmentIds = acked,
                            status = if (allDone) MeshDeliveryStatus.DELIVERED else m.status,
                            failureReason = if (allDone) null else m.failureReason,
                        )
                    } else {
                        m.copy(status = MeshDeliveryStatus.FAILED, failureReason = routing.error.shortReason)
                    }
                })
            }
            s.copy(conversations = updated)
        }
        if (changed) persistCurrentState()
    }

    private fun hydrateConversationE2e(conv: MeshConversation): MeshConversation {
        if (conv.isChannel) {
            return conv.copy(
                extraEncryptionEnabled = false,
                peerHasE2eKey = false,
                peerKeyChanged = false,
                safetyCode = null,
                boundContactName = null,
                boundContactVerified = false,
            )
        }
        val peerNode = conv.peerNodeNum ?: return conv
        val peer = peersByNode[peerNode] ?: return conv.copy(
            peerHasE2eKey = false,
            peerKeyChanged = false,
            safetyCode = null,
            boundContactName = null,
            boundContactVerified = false,
        )
        val safety = runCatching {
            val pub = decodeB64(peer.peerPubKeyB64)
            KeylineMeshE2e.formatSafetyCode(KeylineMeshE2e.safetyCodeForPair(myKeyPair.publicKey, pub))
        }.getOrNull()
        val liveBound = peer.keylineIdentityPubB64?.let { b64 ->
            runCatching { contactBinding.findContact(decodeB64(b64)) }.getOrNull()
        }
        val effectiveKeyChanged = peer.keyChanged || (liveBound?.keyChanged == true)
        return conv.copy(
            extraEncryptionEnabled = peer.extraEncryptionEnabled,
            peerHasE2eKey = true,
            peerKeyChanged = effectiveKeyChanged,
            safetyCode = safety,
            boundContactName = liveBound?.name ?: peer.boundContactName,
            boundContactVerified = liveBound?.verified ?: peer.boundContactVerified,
        )
    }

    private fun refreshConversationsE2e() {
        _state.update { s ->
            s.copy(conversations = s.conversations.map { hydrateConversationE2e(it) })
        }
    }

    private fun appendMessage(conversationId: String, msg: MeshChatMessage, incrementUnread: Boolean) {
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.id != conversationId) return@map c
                if (msg.id.startsWith("e2e-in-") && c.messages.any { it.id == msg.id }) return@map c
                if (!msg.isKeylineEncrypted && msg.packetId != 0L && c.messages.any { it.packetId == msg.packetId }) return@map c
                val msgs = (c.messages + msg).takeLast(MAX_MESSAGES_PER_CHAT)
                c.copy(
                    messages = msgs,
                    lastMessagePreview = if (msg.notKeylineEncrypted) "Not KeyLine encrypted: ${msg.body}" else msg.body,
                    lastMessageAtMs = msg.timestampMs,
                    unreadCount = if (incrementUnread) c.unreadCount + 1 else c.unreadCount,
                )
            }
            val sorted = sortConversations(updated)
            s.copy(conversations = sorted, totalUnreadCount = sorted.sumOf { it.unreadCount })
        }
        persistCurrentState()
    }

    private fun updateMessageStatusById(msgId: String, status: MeshDeliveryStatus, failureReason: String?) {
        var changed = false
        _state.update { s ->
            val updated = s.conversations.map { c ->
                if (c.messages.none { it.id == msgId }) return@map c
                changed = true
                c.copy(messages = c.messages.map {
                    if (it.id == msgId) it.copy(status = status, failureReason = failureReason) else it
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
        if (storeLocked) return
        val s = _state.value
        val snapshot = PersistedMeshState(
            version = 2,
            savedRadio = s.savedRadio,
            myNodeNum = s.myNodeNum,
            myE2ePrivKeyB64 = encodeB64(myKeyPair.privateKey),
            myE2ePubKeyB64 = encodeB64(myKeyPair.publicKey),
            e2ePeers = peersByNode.values.toList(),
            channels = s.channels,
            nodes = s.nodes,
            conversations = s.conversations,
        )
        val disp = persistDispatcher
        if (disp == null) {
            store.save(snapshot)
        } else {
            scope.launch(disp) {
                persistMutex.withLock { store.save(snapshot) }
            }
        }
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
        private fun encodeB64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        private fun decodeB64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
    }
}
