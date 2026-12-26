package pc.android.mesh

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, standards-compliant Protobuf binary wire-format codec for the official Meshtastic
 * client-to-radio protocol (meshtastic/protobufs, GPLv3: mesh.proto, portnums.proto, channel.proto).
 *
 * Privacy boundaries enforced at the codec layer:
 * - Position (GPS/location) fields on NodeInfo are deliberately skipped and never decoded.
 * - MQTT client proxy messages and radio LogRecords are deliberately skipped.
 * - No Admin/Config/Channel write messages are encoded: KeyLine never changes radio region or
 *   channel settings behind the user's back.
 * - Channel PSK bytes are inspected only to classify whether a channel uses no key or the
 *   well-known public default key, and are never returned or stored.
 * - All over-the-air LoRa encryption is performed by the Meshtastic radio firmware; KeyLine
 *   implements zero custom cryptography.
 */
object MeshtasticProtocol {
    /** Official Meshtastic BLE GATT service and characteristic UUIDs. */
    const val BLE_SERVICE_UUID = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    const val BLE_TORADIO_UUID = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    const val BLE_FROMRADIO_UUID = "2c55e69e-4993-11ed-b878-0242ac120002"
    const val BLE_FROMNUM_UUID = "ed9da18c-a800-4f66-a670-aa7547e34453"
    const val BLE_CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    /** Broadcast node address (0xFFFFFFFF, all nodes on the channel). */
    const val NODENUM_BROADCAST: Long = 0xFFFFFFFFL

    /** Official Constants.DATA_PAYLOAD_LEN from meshtastic/mesh.proto (max UTF-8 bytes in Data.payload). */
    const val MAX_TEXT_PAYLOAD_BYTES: Int = 233

    /** Default Meshtastic channel key (AQ== / shorthand 0x01) from meshtastic/channel.proto. */
    internal val DEFAULT_PUBLIC_PSK: ByteArray = byteArrayOf(
        0xd4.toByte(), 0xf1.toByte(), 0xbb.toByte(), 0x3a.toByte(),
        0x20.toByte(), 0x29.toByte(), 0x07.toByte(), 0x59.toByte(),
        0xf0.toByte(), 0xbc.toByte(), 0xff.toByte(), 0xab.toByte(),
        0xcf.toByte(), 0x4e.toByte(), 0x69.toByte(), 0x01.toByte(),
    )

    /** Official PortNum values from meshtastic/portnums.proto. */
    object PortNum {
        const val UNKNOWN_APP = 0
        const val TEXT_MESSAGE_APP = 1
        const val NODEINFO_APP = 4
        const val ROUTING_APP = 5
        const val TEXT_MESSAGE_COMPRESSED_APP = 7
        const val PRIVATE_APP = 256
    }

    /** Official Channel.Role values from meshtastic/channel.proto. */
    enum class ChannelRole(val wireValue: Int) {
        DISABLED(0),
        PRIMARY(1),
        SECONDARY(2);

        companion object {
            fun fromWire(v: Int): ChannelRole = entries.firstOrNull { it.wireValue == v } ?: DISABLED
        }
    }

    /** Security classification of a channel's PSK without retaining the key material. */
    enum class ChannelSecurity {
        OPEN_NO_ENCRYPTION,
        DEFAULT_PUBLIC_KEY,
        CUSTOM_KEY,
    }

    /** Official Routing.Error values from meshtastic/mesh.proto. */
    enum class RoutingError(val wireValue: Int, val shortReason: String) {
        NONE(0, "Delivered"),
        NO_ROUTE(1, "No route to node"),
        GOT_NAK(2, "Rejected by node"),
        TIMEOUT(3, "Timed out"),
        NO_INTERFACE(4, "Radio not ready"),
        MAX_RETRANSMIT(5, "No reply from mesh"),
        NO_CHANNEL(6, "Channel not available"),
        TOO_LARGE(7, "Message too long"),
        NO_RESPONSE(8, "No reply"),
        DUTY_CYCLE_LIMIT(9, "Radio busy, try again"),
        BAD_REQUEST(32, "Radio rejected packet"),
        NOT_AUTHORIZED(33, "Not allowed on channel"),
        PKI_FAILED(34, "Direct key check failed"),
        PKI_UNKNOWN_PUBKEY(35, "Node key unknown"),
        RATE_LIMIT_EXCEEDED(38, "Sending too fast"),
        PKI_SEND_FAIL_PUBLIC_KEY(39, "Node key unavailable"),
        UNKNOWN(-1, "Delivery failed");

        companion object {
            fun fromWire(v: Int): RoutingError = entries.firstOrNull { it.wireValue == v } ?: UNKNOWN
        }
    }

    /** Classifies channel PSK bytes according to meshtastic/channel.proto rules without retaining them. */
    fun classifyPsk(psk: ByteArray): ChannelSecurity = when {
        psk.isEmpty() -> ChannelSecurity.OPEN_NO_ENCRYPTION
        psk.size == 1 && psk[0] == 0.toByte() -> ChannelSecurity.OPEN_NO_ENCRYPTION
        psk.size == 1 && psk[0] in 1..10 -> ChannelSecurity.DEFAULT_PUBLIC_KEY
        psk.contentEquals(DEFAULT_PUBLIC_PSK) -> ChannelSecurity.DEFAULT_PUBLIC_KEY
        else -> ChannelSecurity.CUSTOM_KEY
    }

    /** Validates UTF-8 byte length against Meshtastic DATA_PAYLOAD_LEN (233 bytes). */
    fun utf8ByteLength(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun validateTextMessage(text: String): TextValidation {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TextValidation.Empty
        val bytes = trimmed.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_TEXT_PAYLOAD_BYTES) {
            return TextValidation.TooLong(bytes.size, MAX_TEXT_PAYLOAD_BYTES)
        }
        return TextValidation.Valid(trimmed, bytes)
    }

    sealed class TextValidation {
        data object Empty : TextValidation()
        data class TooLong(val byteCount: Int, val maxBytes: Int) : TextValidation()
        data class Valid(val text: String, val utf8Bytes: ByteArray) : TextValidation()
    }

    /** Format a 32-bit unsigned node number in standard Meshtastic hex notation (e.g. "!a1b2c3d4"). */
    fun formatNodeId(nodeNum: Long): String = "!" + String.format("%08x", nodeNum and 0xFFFFFFFFL)
}

/** Outbound ToRadio protobuf message (mesh.proto). */
sealed class ToRadio {
    data class WantConfig(val configId: Long) : ToRadio()
    data class Packet(val packet: MeshPacket) : ToRadio()
    data object Disconnect : ToRadio()
    data class Heartbeat(val nonce: Long = 0L) : ToRadio()

    fun encode(): ByteArray {
        val w = ProtoWriter()
        when (this) {
            is Packet -> w.writeBytes(1, packet.encode())
            is WantConfig -> w.writeVarint(3, configId and 0xFFFFFFFFL)
            Disconnect -> w.writeBool(4, true)
            is Heartbeat -> {
                val hb = ProtoWriter().apply { if (nonce != 0L) writeVarint(1, nonce and 0xFFFFFFFFL) }.toByteArray()
                w.writeBytes(7, hb)
            }
        }
        return w.toByteArray()
    }
}

/** Inbound FromRadio protobuf message (mesh.proto). */
data class FromRadio(
    val id: Long = 0L,
    val packet: MeshPacket? = null,
    val myInfo: MeshMyNodeInfo? = null,
    val nodeInfo: MeshNodeInfo? = null,
    val configCompleteId: Long? = null,
    val rebooted: Boolean = false,
    val channel: MeshChannel? = null,
) {
    companion object {
        fun decode(bytes: ByteArray): FromRadio {
            val r = ProtoReader(bytes)
            var id = 0L
            var packet: MeshPacket? = null
            var myInfo: MeshMyNodeInfo? = null
            var nodeInfo: MeshNodeInfo? = null
            var configCompleteId: Long? = null
            var rebooted = false
            var channel: MeshChannel? = null
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> id = r.readVarint() and 0xFFFFFFFFL
                    2 -> packet = MeshPacket.decode(r.readBytes())
                    3 -> myInfo = MeshMyNodeInfo.decode(r.readBytes())
                    4 -> nodeInfo = MeshNodeInfo.decode(r.readBytes())
                    7 -> configCompleteId = r.readVarint() and 0xFFFFFFFFL
                    8 -> rebooted = r.readVarint() != 0L
                    10 -> channel = MeshChannel.decode(r.readBytes())
                    else -> r.skipField(wire)
                }
            }
            return FromRadio(id, packet, myInfo, nodeInfo, configCompleteId, rebooted, channel)
        }
    }
}

/** MeshPacket protobuf message (mesh.proto). */
data class MeshPacket(
    val from: Long = 0L,
    val to: Long = MeshtasticProtocol.NODENUM_BROADCAST,
    val channel: Int = 0,
    val decoded: MeshData? = null,
    val id: Long = 0L,
    val rxTimeSec: Long = 0L,
    val rxSnr: Float = 0f,
    val hopLimit: Int = 0,
    val wantAck: Boolean = false,
    val priority: Int = 0,
    val rxRssi: Int = 0,
    val viaMqtt: Boolean = false,
    val hopStart: Int = 0,
    val pkiEncrypted: Boolean = false,
) {
    fun encode(): ByteArray {
        val w = ProtoWriter()
        if (from != 0L) w.writeFixed32(1, from)
        if (to != 0L) w.writeFixed32(2, to)
        if (channel != 0) w.writeVarint(3, channel.toLong() and 0xFFFFFFFFL)
        if (decoded != null) w.writeBytes(4, decoded.encode())
        if (id != 0L) w.writeFixed32(6, id)
        if (rxTimeSec != 0L) w.writeFixed32(7, rxTimeSec)
        if (rxSnr != 0f) w.writeFloat(8, rxSnr)
        if (hopLimit != 0) w.writeVarint(9, hopLimit.toLong() and 0xFFFFFFFFL)
        if (wantAck) w.writeBool(10, true)
        if (priority != 0) w.writeVarint(11, priority.toLong())
        if (rxRssi != 0) w.writeVarint(12, rxRssi.toLong())
        if (viaMqtt) w.writeBool(14, true)
        if (hopStart != 0) w.writeVarint(15, hopStart.toLong() and 0xFFFFFFFFL)
        if (pkiEncrypted) w.writeBool(17, true)
        return w.toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): MeshPacket {
            val r = ProtoReader(bytes)
            var from = 0L
            var to = 0L
            var channel = 0
            var decoded: MeshData? = null
            var id = 0L
            var rxTimeSec = 0L
            var rxSnr = 0f
            var hopLimit = 0
            var wantAck = false
            var priority = 0
            var rxRssi = 0
            var viaMqtt = false
            var hopStart = 0
            var pkiEncrypted = false
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> from = r.readFixed32()
                    2 -> to = r.readFixed32()
                    3 -> channel = r.readVarint().toInt()
                    4 -> decoded = MeshData.decode(r.readBytes())
                    6 -> id = r.readFixed32()
                    7 -> rxTimeSec = r.readFixed32()
                    8 -> rxSnr = r.readFloat()
                    9 -> hopLimit = r.readVarint().toInt()
                    10 -> wantAck = r.readVarint() != 0L
                    11 -> priority = r.readVarint().toInt()
                    12 -> rxRssi = r.readVarint().toInt()
                    14 -> viaMqtt = r.readVarint() != 0L
                    15 -> hopStart = r.readVarint().toInt()
                    17 -> pkiEncrypted = r.readVarint() != 0L
                    else -> r.skipField(wire)
                }
            }
            return MeshPacket(from, to, channel, decoded, id, rxTimeSec, rxSnr, hopLimit, wantAck, priority, rxRssi, viaMqtt, hopStart, pkiEncrypted)
        }
    }
}

/** Data payload protobuf message (mesh.proto). */
data class MeshData(
    val portnum: Int = MeshtasticProtocol.PortNum.UNKNOWN_APP,
    val payload: ByteArray = ByteArray(0),
    val wantResponse: Boolean = false,
    val dest: Long = 0L,
    val source: Long = 0L,
    val requestId: Long = 0L,
    val replyId: Long = 0L,
) {
    fun encode(): ByteArray {
        val w = ProtoWriter()
        if (portnum != 0) w.writeVarint(1, portnum.toLong())
        if (payload.isNotEmpty()) w.writeBytes(2, payload)
        if (wantResponse) w.writeBool(3, true)
        if (dest != 0L) w.writeFixed32(4, dest)
        if (source != 0L) w.writeFixed32(5, source)
        if (requestId != 0L) w.writeFixed32(6, requestId)
        if (replyId != 0L) w.writeFixed32(7, replyId)
        return w.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshData) return false
        return portnum == other.portnum && payload.contentEquals(other.payload) &&
            wantResponse == other.wantResponse && dest == other.dest &&
            source == other.source && requestId == other.requestId && replyId == other.replyId
    }

    override fun hashCode(): Int {
        var result = portnum
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + requestId.hashCode()
        result = 31 * result + replyId.hashCode()
        return result
    }

    companion object {
        fun decode(bytes: ByteArray): MeshData {
            val r = ProtoReader(bytes)
            var portnum = 0
            var payload = ByteArray(0)
            var wantResponse = false
            var dest = 0L
            var source = 0L
            var requestId = 0L
            var replyId = 0L
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> portnum = r.readVarint().toInt()
                    2 -> payload = r.readBytes()
                    3 -> wantResponse = r.readVarint() != 0L
                    4 -> dest = r.readFixed32()
                    5 -> source = r.readFixed32()
                    6 -> requestId = r.readFixed32()
                    7 -> replyId = r.readFixed32()
                    else -> r.skipField(wire)
                }
            }
            return MeshData(portnum, payload, wantResponse, dest, source, requestId, replyId)
        }
    }
}

/** MyNodeInfo protobuf message (mesh.proto). */
data class MeshMyNodeInfo(
    val myNodeNum: Long = 0L,
    val rebootCount: Int = 0,
    val nodedbCount: Int = 0,
) {
    companion object {
        fun decode(bytes: ByteArray): MeshMyNodeInfo {
            val r = ProtoReader(bytes)
            var num = 0L
            var rebootCount = 0
            var nodedbCount = 0
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> num = r.readVarint() and 0xFFFFFFFFL
                    8 -> rebootCount = r.readVarint().toInt()
                    15 -> nodedbCount = r.readVarint().toInt()
                    else -> r.skipField(wire)
                }
            }
            return MeshMyNodeInfo(num, rebootCount, nodedbCount)
        }
    }
}

/** User protobuf message (mesh.proto). Only records whether a public key is present; never logs keys. */
data class MeshUser(
    val id: String = "",
    val longName: String = "",
    val shortName: String = "",
    val hasPublicKey: Boolean = false,
    val isUnmessagable: Boolean = false,
) {
    companion object {
        fun decode(bytes: ByteArray): MeshUser {
            val r = ProtoReader(bytes)
            var id = ""
            var longName = ""
            var shortName = ""
            var hasPublicKey = false
            var isUnmessagable = false
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> id = r.readString()
                    2 -> longName = r.readString()
                    3 -> shortName = r.readString()
                    8 -> hasPublicKey = r.readBytes().isNotEmpty()
                    9 -> isUnmessagable = r.readVarint() != 0L
                    else -> r.skipField(wire)
                }
            }
            return MeshUser(id, longName, shortName, hasPublicKey, isUnmessagable)
        }
    }
}

/** NodeInfo protobuf message (mesh.proto). Field 3 (Position / GPS) is intentionally skipped. */
data class MeshNodeInfo(
    val num: Long = 0L,
    val user: MeshUser? = null,
    val snr: Float = 0f,
    val lastHeardSec: Long = 0L,
    val channel: Int = 0,
    val viaMqtt: Boolean = false,
    val hopsAway: Int? = null,
    val isIgnored: Boolean = false,
) {
    companion object {
        fun decode(bytes: ByteArray): MeshNodeInfo {
            val r = ProtoReader(bytes)
            var num = 0L
            var user: MeshUser? = null
            var snr = 0f
            var lastHeard = 0L
            var channel = 0
            var viaMqtt = false
            var hopsAway: Int? = null
            var isIgnored = false
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> num = r.readVarint() and 0xFFFFFFFFL
                    2 -> user = MeshUser.decode(r.readBytes())
                    4 -> snr = r.readFloat()
                    5 -> lastHeard = r.readFixed32()
                    7 -> channel = r.readVarint().toInt()
                    8 -> viaMqtt = r.readVarint() != 0L
                    9 -> hopsAway = r.readVarint().toInt()
                    11 -> isIgnored = r.readVarint() != 0L
                    else -> r.skipField(wire)
                }
            }
            return MeshNodeInfo(num, user, snr, lastHeard, channel, viaMqtt, hopsAway, isIgnored)
        }
    }
}

/** Channel protobuf message (channel.proto). PSK bytes are classified and discarded immediately. */
data class MeshChannel(
    val index: Int = 0,
    val name: String = "",
    val role: MeshtasticProtocol.ChannelRole = MeshtasticProtocol.ChannelRole.DISABLED,
    val security: MeshtasticProtocol.ChannelSecurity = MeshtasticProtocol.ChannelSecurity.DEFAULT_PUBLIC_KEY,
    val uplinkEnabled: Boolean = false,
    val downlinkEnabled: Boolean = false,
) {
    val isDefaultPublic: Boolean
        get() = security != MeshtasticProtocol.ChannelSecurity.CUSTOM_KEY

    companion object {
        fun decode(bytes: ByteArray): MeshChannel {
            val r = ProtoReader(bytes)
            var index = 0
            var name = ""
            var role = MeshtasticProtocol.ChannelRole.DISABLED
            var security = MeshtasticProtocol.ChannelSecurity.OPEN_NO_ENCRYPTION
            var uplinkEnabled = false
            var downlinkEnabled = false
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    1 -> index = r.readVarint().toInt()
                    2 -> {
                        val sr = ProtoReader(r.readBytes())
                        while (sr.hasRemaining()) {
                            val st = sr.readTag() ?: break
                            val sf = st ushr 3
                            val sw = st and 0x07
                            when (sf) {
                                2 -> {
                                    val psk = sr.readBytes()
                                    security = MeshtasticProtocol.classifyPsk(psk)
                                    psk.fill(0)
                                }
                                3 -> name = sr.readString()
                                5 -> uplinkEnabled = sr.readVarint() != 0L
                                6 -> downlinkEnabled = sr.readVarint() != 0L
                                else -> sr.skipField(sw)
                            }
                        }
                    }
                    3 -> role = MeshtasticProtocol.ChannelRole.fromWire(r.readVarint().toInt())
                    else -> r.skipField(wire)
                }
            }
            return MeshChannel(index, name, role, security, uplinkEnabled, downlinkEnabled)
        }
    }
}

/** Routing protobuf message (mesh.proto), used for delivery ACK/NAK on ROUTING_APP. */
data class MeshRouting(
    val error: MeshtasticProtocol.RoutingError = MeshtasticProtocol.RoutingError.NONE,
) {
    companion object {
        fun decode(bytes: ByteArray): MeshRouting {
            val r = ProtoReader(bytes)
            var error = MeshtasticProtocol.RoutingError.NONE
            while (r.hasRemaining()) {
                val tag = r.readTag() ?: break
                val field = tag ushr 3
                val wire = tag and 0x07
                when (field) {
                    3 -> error = MeshtasticProtocol.RoutingError.fromWire(r.readVarint().toInt())
                    else -> r.skipField(wire)
                }
            }
            return MeshRouting(error)
        }
    }
}

/** Low-level Protobuf binary writer (wire types: 0=varint, 1=64-bit, 2=length-delimited, 5=32-bit). */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun writeVarint(fieldNumber: Int, value: Long) {
        writeRawVarint(((fieldNumber shl 3) or 0).toLong())
        writeRawVarint(value)
    }

    fun writeBool(fieldNumber: Int, value: Boolean) {
        writeVarint(fieldNumber, if (value) 1L else 0L)
    }

    fun writeFixed32(fieldNumber: Int, value: Long) {
        writeRawVarint(((fieldNumber shl 3) or 5).toLong())
        val v = (value and 0xFFFFFFFFL).toInt()
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    fun writeFloat(fieldNumber: Int, value: Float) {
        writeFixed32(fieldNumber, java.lang.Float.floatToRawIntBits(value).toLong() and 0xFFFFFFFFL)
    }

    fun writeBytes(fieldNumber: Int, bytes: ByteArray) {
        writeRawVarint(((fieldNumber shl 3) or 2).toLong())
        writeRawVarint(bytes.size.toLong())
        out.write(bytes)
    }

    fun writeString(fieldNumber: Int, value: String) {
        writeBytes(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeRawVarint(v: Long) {
        var x = v
        while (true) {
            if ((x and 0x7FL.inv()) == 0L) {
                out.write(x.toInt())
                return
            }
            out.write(((x and 0x7FL) or 0x80L).toInt())
            x = x ushr 7
        }
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Bounds-checked Protobuf binary reader that gracefully stops on truncated/malformed input. */
internal class ProtoReader(private val buf: ByteArray) {
    private var pos = 0

    fun hasRemaining(): Boolean = pos < buf.size

    fun readTag(): Int? {
        if (pos >= buf.size) return null
        val v = readVarint()
        if (v == 0L) return null
        return v.toInt()
    }

    fun readVarint(): Long {
        var shift = 0
        var result = 0L
        while (pos < buf.size && shift < 64) {
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        return result
    }

    fun readFixed32(): Long {
        if (pos + 4 > buf.size) {
            pos = buf.size
            return 0L
        }
        val b0 = buf[pos++].toLong() and 0xFFL
        val b1 = buf[pos++].toLong() and 0xFFL
        val b2 = buf[pos++].toLong() and 0xFFL
        val b3 = buf[pos++].toLong() and 0xFFL
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun readFloat(): Float {
        if (pos + 4 > buf.size) {
            pos = buf.size
            return 0f
        }
        val f = ByteBuffer.wrap(buf, pos, 4).order(ByteOrder.LITTLE_ENDIAN).float
        pos += 4
        return f
    }

    fun readBytes(): ByteArray {
        val len = readVarint().toInt()
        if (len <= 0 || pos >= buf.size) return ByteArray(0)
        val clamped = len.coerceAtMost(buf.size - pos)
        val slice = buf.copyOfRange(pos, pos + clamped)
        pos += clamped
        return slice
    }

    fun readString(): String = readBytes().toString(Charsets.UTF_8)

    fun skipField(wireType: Int) {
        when (wireType) {
            0 -> readVarint()
            1 -> pos = (pos + 8).coerceAtMost(buf.size)
            2 -> {
                val len = readVarint().toInt().coerceAtLeast(0)
                pos = (pos + len).coerceAtMost(buf.size)
            }
            5 -> pos = (pos + 4).coerceAtMost(buf.size)
            else -> pos = buf.size
        }
    }
}
