package pc.android.mesh

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import pc.android.KeystoreSeedWrapper
import pc.identity.SeedWrapper
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted at-rest persistence for Meshtastic radio metadata, channels, nodes (no location),
 * KeyLine mesh E2E keys/counters, and chat messages.
 *
 * Uses Android Keystore (StrongBox when available, TEE otherwise) via [KeystoreSeedWrapper] to
 * wrap a random 32-byte AES-256-GCM DEK in noBackupFilesDir/pc-mesh/.
 */
interface MeshCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

class AesGcmMeshCipher(
    keyBytes: ByteArray,
    private val rng: SecureRandom = SecureRandom(),
) : MeshCipher {
    init { require(keyBytes.size == 32) { "AES-256 key must be 32 bytes" } }
    private val key = SecretKeySpec(keyBytes.copyOf(), "AES")

    override fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(plain)
        return byteArrayOf(VERSION) + iv + ct
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 1 + IV_LEN + 16 && blob[0] == VERSION) { "bad mesh store blob" }
        val iv = blob.copyOfRange(1, 1 + IV_LEN)
        val ct = blob.copyOfRange(1 + IV_LEN, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        return cipher.doFinal(ct)
    }

    companion object {
        private const val VERSION: Byte = 0x01
        private const val IV_LEN = 12
        private const val TAG_BITS = 128
        private val AAD = "pc-mesh-store-v1".toByteArray(Charsets.UTF_8)
    }
}

class KeystoreMeshCipher(
    private val dir: File,
    private val wrapper: SeedWrapper,
    private val rng: SecureRandom = SecureRandom(),
) : MeshCipher {
    private val dekFile = File(dir, "dek.wrap")
    private val delegate: AesGcmMeshCipher by lazy {
        dir.mkdirs()
        val dek = if (dekFile.exists()) {
            wrapper.unwrap(dekFile.readBytes())
        } else {
            ByteArray(32).also { raw ->
                rng.nextBytes(raw)
                atomicWrite(dekFile, wrapper.wrap(raw))
            }
        }
        AesGcmMeshCipher(dek, rng)
    }

    override fun encrypt(plain: ByteArray): ByteArray = delegate.encrypt(plain)
    override fun decrypt(blob: ByteArray): ByteArray = delegate.decrypt(blob)
}

data class PersistedMeshState(
    val version: Int = 2,
    val savedRadio: MeshSavedRadio? = null,
    val myNodeNum: Long = 0L,
    val myE2ePrivKeyB64: String? = null,
    val myE2ePubKeyB64: String? = null,
    val e2ePeers: List<MeshE2ePeerState> = emptyList(),
    val channels: List<MeshRadioChannel> = emptyList(),
    val nodes: List<MeshRadioNode> = emptyList(),
    val conversations: List<MeshConversation> = emptyList(),
)

interface MeshStore {
    fun load(): PersistedMeshState
    fun save(state: PersistedMeshState)
    fun clear()
    /** True when an existing store file could not be decrypted or decoded. The file is left unchanged. */
    fun loadFailed(): Boolean = false
}

class EncryptedMeshStore(
    private val dir: File,
    private val cipher: MeshCipher,
) : MeshStore {
    private val stateFile = File(dir, "mesh-state.enc")
    @Volatile private var failed = false

    override fun loadFailed(): Boolean = failed

    @Synchronized
    override fun load(): PersistedMeshState {
        failed = false
        if (!stateFile.exists()) return PersistedMeshState()
        return try {
            val plain = cipher.decrypt(stateFile.readBytes()).toString(Charsets.UTF_8)
            decodeState(Json.parseToJsonElement(plain).jsonObject)
        } catch (_: Exception) {
            failed = true
            PersistedMeshState()
        }
    }

    @Synchronized
    override fun save(state: PersistedMeshState) {
        dir.mkdirs()
        val bytes = encodeState(state).toString().toByteArray(Charsets.UTF_8)
        atomicWrite(stateFile, cipher.encrypt(bytes))
    }

    @Synchronized
    override fun clear() {
        if (stateFile.exists()) stateFile.delete()
    }

    companion object {
        fun forContext(ctx: Context): EncryptedMeshStore {
            val dir = File(ctx.noBackupFilesDir, "pc-mesh")
            val wrapper = KeystoreSeedWrapper(ctx.applicationContext, alias = "pc-mesh-store-v1")
            return EncryptedMeshStore(dir, KeystoreMeshCipher(dir, wrapper))
        }

        internal fun encodeState(s: PersistedMeshState): JsonObject = buildJsonObject {
            put("version", s.version)
            put("myNodeNum", s.myNodeNum)
            s.myE2ePrivKeyB64?.let { put("myE2ePrivKeyB64", it) }
            s.myE2ePubKeyB64?.let { put("myE2ePubKeyB64", it) }
            s.savedRadio?.let { r ->
                put("savedRadio", buildJsonObject { put("name", r.name); put("address", r.address) })
            }
            put("e2ePeers", buildJsonArray {
                s.e2ePeers.forEach { p ->
                    add(buildJsonObject {
                        put("peerNodeNum", p.peerNodeNum)
                        put("peerPubKeyB64", p.peerPubKeyB64)
                        put("verified", p.verified)
                        put("keyChanged", p.keyChanged)
                        p.pendingNewPubKeyB64?.let { put("pendingNewPubKeyB64", it) }
                        put("nextSendSeq", p.nextSendSeq)
                        put("highestRecvSeq", p.highestRecvSeq)
                        put("recvWindowMask", p.recvWindowMask)
                        put("extraEncryptionEnabled", p.extraEncryptionEnabled)
                        p.keylineIdentityPubB64?.let { put("keylineIdentityPubB64", it) }
                        p.boundContactName?.let { put("boundContactName", it) }
                        p.boundKeylineNumber?.let { put("boundKeylineNumber", it) }
                        put("boundContactVerified", p.boundContactVerified)
                    })
                }
            })
            put("channels", buildJsonArray {
                s.channels.forEach { c ->
                    add(buildJsonObject {
                        put("index", c.index)
                        put("name", c.name)
                        put("role", c.role.name)
                        put("security", c.security.name)
                        put("uplinkEnabled", c.uplinkEnabled)
                    })
                }
            })
            put("nodes", buildJsonArray {
                s.nodes.forEach { n ->
                    add(buildJsonObject {
                        put("nodeNum", n.nodeNum)
                        put("longName", n.longName)
                        put("shortName", n.shortName)
                        put("lastHeardSec", n.lastHeardSec)
                        n.hopsAway?.let { put("hopsAway", it) }
                        put("hasPublicKey", n.hasPublicKey)
                        put("channelIndex", n.channelIndex)
                        put("isUnmessagable", n.isUnmessagable)
                    })
                }
            })
            put("conversations", buildJsonArray {
                s.conversations.forEach { conv ->
                    add(buildJsonObject {
                        put("id", conv.id)
                        put("isChannel", conv.isChannel)
                        put("channelIndex", conv.channelIndex)
                        conv.peerNodeNum?.let { put("peerNodeNum", it) }
                        put("title", conv.title)
                        put("isDefaultPublic", conv.isDefaultPublic)
                        put("unreadCount", conv.unreadCount)
                        put("lastMessagePreview", conv.lastMessagePreview)
                        put("lastMessageAtMs", conv.lastMessageAtMs)
                        put("extraEncryptionEnabled", conv.extraEncryptionEnabled)
                        put("peerHasE2eKey", conv.peerHasE2eKey)
                        put("peerKeyChanged", conv.peerKeyChanged)
                        conv.safetyCode?.let { put("safetyCode", it) }
                        put("messages", buildJsonArray {
                            conv.messages.forEach { m ->
                                add(buildJsonObject {
                                    put("id", m.id)
                                    put("packetId", m.packetId)
                                    put("conversationId", m.conversationId)
                                    put("senderNodeNum", m.senderNodeNum)
                                    put("senderName", m.senderName)
                                    put("body", m.body)
                                    put("timestampMs", m.timestampMs)
                                    put("isFromMe", m.isFromMe)
                                    put("status", m.status.name)
                                    m.failureReason?.let { put("failureReason", it) }
                                    put("channelIndex", m.channelIndex)
                                    put("isPkiEncrypted", m.isPkiEncrypted)
                                    put("isKeylineEncrypted", m.isKeylineEncrypted)
                                    put("notKeylineEncrypted", m.notKeylineEncrypted)
                                })
                            }
                        })
                    })
                }
            })
        }

        internal fun decodeState(o: JsonObject): PersistedMeshState {
            val version = o["version"]?.jsonPrimitive?.intOrNull ?: 1
            val myNodeNum = o["myNodeNum"]?.jsonPrimitive?.longOrNull ?: 0L
            val myE2ePrivKeyB64 = o["myE2ePrivKeyB64"]?.jsonPrimitive?.contentOrNull
            val myE2ePubKeyB64 = o["myE2ePubKeyB64"]?.jsonPrimitive?.contentOrNull
            val savedRadio = (o["savedRadio"] as? JsonObject)?.let { r ->
                val name = r["name"]?.jsonPrimitive?.contentOrNull ?: ""
                val addr = r["address"]?.jsonPrimitive?.contentOrNull ?: ""
                if (addr.isNotBlank()) MeshSavedRadio(name, addr) else null
            }
            val e2ePeers = (o["e2ePeers"] as? JsonArray)?.mapNotNull { el ->
                val p = el as? JsonObject ?: return@mapNotNull null
                val nodeNum = p["peerNodeNum"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val pub = p["peerPubKeyB64"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                MeshE2ePeerState(
                    peerNodeNum = nodeNum,
                    peerPubKeyB64 = pub,
                    verified = p["verified"]?.jsonPrimitive?.booleanOrNull ?: false,
                    keyChanged = p["keyChanged"]?.jsonPrimitive?.booleanOrNull ?: false,
                    pendingNewPubKeyB64 = p["pendingNewPubKeyB64"]?.jsonPrimitive?.contentOrNull,
                    nextSendSeq = p["nextSendSeq"]?.jsonPrimitive?.longOrNull ?: 1L,
                    highestRecvSeq = p["highestRecvSeq"]?.jsonPrimitive?.longOrNull ?: 0L,
                    recvWindowMask = p["recvWindowMask"]?.jsonPrimitive?.longOrNull ?: 0L,
                    extraEncryptionEnabled = p["extraEncryptionEnabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                    keylineIdentityPubB64 = p["keylineIdentityPubB64"]?.jsonPrimitive?.contentOrNull,
                    boundContactName = p["boundContactName"]?.jsonPrimitive?.contentOrNull,
                    boundKeylineNumber = p["boundKeylineNumber"]?.jsonPrimitive?.contentOrNull,
                    boundContactVerified = p["boundContactVerified"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            } ?: emptyList()
            val channels = (o["channels"] as? JsonArray)?.mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                MeshRadioChannel(
                    index = c["index"]?.jsonPrimitive?.intOrNull ?: 0,
                    name = c["name"]?.jsonPrimitive?.contentOrNull ?: "",
                    role = runCatching { MeshtasticProtocol.ChannelRole.valueOf(c["role"]?.jsonPrimitive?.contentOrNull ?: "") }
                        .getOrDefault(MeshtasticProtocol.ChannelRole.PRIMARY),
                    security = runCatching { MeshtasticProtocol.ChannelSecurity.valueOf(c["security"]?.jsonPrimitive?.contentOrNull ?: "") }
                        .getOrDefault(MeshtasticProtocol.ChannelSecurity.DEFAULT_PUBLIC_KEY),
                    uplinkEnabled = c["uplinkEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            } ?: emptyList()
            val nodes = (o["nodes"] as? JsonArray)?.mapNotNull { el ->
                val n = el as? JsonObject ?: return@mapNotNull null
                val num = n["nodeNum"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                MeshRadioNode(
                    nodeNum = num,
                    longName = n["longName"]?.jsonPrimitive?.contentOrNull ?: "",
                    shortName = n["shortName"]?.jsonPrimitive?.contentOrNull ?: "",
                    lastHeardSec = n["lastHeardSec"]?.jsonPrimitive?.longOrNull ?: 0L,
                    hopsAway = n["hopsAway"]?.jsonPrimitive?.intOrNull,
                    hasPublicKey = n["hasPublicKey"]?.jsonPrimitive?.booleanOrNull ?: false,
                    channelIndex = n["channelIndex"]?.jsonPrimitive?.intOrNull ?: 0,
                    isUnmessagable = n["isUnmessagable"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            } ?: emptyList()
            val conversations = (o["conversations"] as? JsonArray)?.mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                val cid = c["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val msgs = (c["messages"] as? JsonArray)?.mapNotNull { mel ->
                    val m = mel as? JsonObject ?: return@mapNotNull null
                    val mid = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    MeshChatMessage(
                        id = mid,
                        packetId = m["packetId"]?.jsonPrimitive?.longOrNull ?: 0L,
                        conversationId = m["conversationId"]?.jsonPrimitive?.contentOrNull ?: cid,
                        senderNodeNum = m["senderNodeNum"]?.jsonPrimitive?.longOrNull ?: 0L,
                        senderName = m["senderName"]?.jsonPrimitive?.contentOrNull ?: "",
                        body = m["body"]?.jsonPrimitive?.contentOrNull ?: "",
                        timestampMs = m["timestampMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        isFromMe = m["isFromMe"]?.jsonPrimitive?.booleanOrNull ?: false,
                        status = runCatching { MeshDeliveryStatus.valueOf(m["status"]?.jsonPrimitive?.contentOrNull ?: "") }
                            .getOrDefault(MeshDeliveryStatus.DELIVERED),
                        failureReason = m["failureReason"]?.jsonPrimitive?.contentOrNull,
                        channelIndex = m["channelIndex"]?.jsonPrimitive?.intOrNull ?: 0,
                        isPkiEncrypted = m["isPkiEncrypted"]?.jsonPrimitive?.booleanOrNull ?: false,
                        isKeylineEncrypted = m["isKeylineEncrypted"]?.jsonPrimitive?.booleanOrNull ?: false,
                        notKeylineEncrypted = m["notKeylineEncrypted"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                } ?: emptyList()
                MeshConversation(
                    id = cid,
                    isChannel = c["isChannel"]?.jsonPrimitive?.booleanOrNull ?: true,
                    channelIndex = c["channelIndex"]?.jsonPrimitive?.intOrNull ?: 0,
                    peerNodeNum = c["peerNodeNum"]?.jsonPrimitive?.longOrNull,
                    title = c["title"]?.jsonPrimitive?.contentOrNull ?: "",
                    isDefaultPublic = c["isDefaultPublic"]?.jsonPrimitive?.booleanOrNull ?: false,
                    unreadCount = c["unreadCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    lastMessagePreview = c["lastMessagePreview"]?.jsonPrimitive?.contentOrNull ?: "",
                    lastMessageAtMs = c["lastMessageAtMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                    messages = msgs,
                    extraEncryptionEnabled = c["extraEncryptionEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                    peerHasE2eKey = c["peerHasE2eKey"]?.jsonPrimitive?.booleanOrNull ?: false,
                    peerKeyChanged = c["peerKeyChanged"]?.jsonPrimitive?.booleanOrNull ?: false,
                    safetyCode = c["safetyCode"]?.jsonPrimitive?.contentOrNull,
                )
            } ?: emptyList()
            return PersistedMeshState(version, savedRadio, myNodeNum, myE2ePrivKeyB64, myE2ePubKeyB64, e2ePeers, channels, nodes, conversations)
        }
    }
}

private fun atomicWrite(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(target)) {
        target.writeBytes(bytes)
        tmp.delete()
    }
}
