package pc.android.bridges.meshcore

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MeshCore Companion Radio Protocol binary framing and opcodes
 * (https://github.com/meshcore-dev/MeshCore — MIT License, AGPLv3-compatible).
 *
 * USB/TCP wire framing:
 * - App -> Radio (inbound): '<' (0x3C) + 2-byte little-endian payload length + payload bytes.
 * - Radio -> App (outbound): '>' (0x3E) + 2-byte little-endian payload length + payload bytes.
 * BLE wire framing: raw payload bytes per GATT characteristic write/notification.
 *
 * Zero custom crypto: encryption is handled by the MeshCore companion radio firmware itself.
 */
object MeshCoreProtocol {
    // Wire delimiters for USB/TCP serial framing
    const val FRAME_APP_TO_RADIO: Byte = 0x3C // '<'
    const val FRAME_RADIO_TO_APP: Byte = 0x3E // '>'

    // App -> Radio command codes
    const val CMD_APP_START: Byte = 1
    const val CMD_SEND_TXT_MSG: Byte = 2
    const val CMD_SEND_CHANNEL_TXT_MSG: Byte = 3
    const val CMD_GET_CONTACTS: Byte = 4
    const val CMD_SYNC_NEXT_MESSAGE: Byte = 10
    const val CMD_DEVICE_QUERY: Byte = 22

    // Radio -> App response codes
    const val RESP_CODE_OK: Byte = 0
    const val RESP_CODE_ERR: Byte = 1
    const val RESP_CODE_CONTACTS_START: Byte = 2
    const val RESP_CODE_CONTACT: Byte = 3
    const val RESP_CODE_END_OF_CONTACTS: Byte = 4
    const val RESP_CODE_SELF_INFO: Byte = 5
    const val RESP_CODE_SENT: Byte = 6
    const val RESP_CODE_CONTACT_MSG_RECV: Byte = 7
    const val RESP_CODE_CHANNEL_MSG_RECV: Byte = 8
    const val RESP_CODE_NO_MORE_MESSAGES: Byte = 10
    const val RESP_CODE_DEVICE_INFO: Byte = 13

    // Radio -> App async push codes
    const val PUSH_CODE_MSG_WAITING: Byte = 0x83.toByte()

    /** Encode an app->radio payload with USB/TCP '<' + LE16 length prefix. */
    fun encodeStreamFrame(payload: ByteArray): ByteArray {
        require(payload.size <= 0xFFFF) { "MeshCore frame too large: ${payload.size}" }
        val out = ByteArray(3 + payload.size)
        out[0] = FRAME_APP_TO_RADIO
        out[1] = (payload.size and 0xFF).toByte()
        out[2] = ((payload.size ushr 8) and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 3, payload.size)
        return out
    }

    /** Decode a single radio->app USB/TCP stream frame (expects '>' + LE16 length + payload). */
    fun decodeStreamFrame(bytes: ByteArray): ByteArray? {
        if (bytes.size < 3 || bytes[0] != FRAME_RADIO_TO_APP) return null
        val len = (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
        if (bytes.size < 3 + len) return null
        return bytes.copyOfRange(3, 3 + len)
    }

    fun cmdDeviceQuery(appProtocolVersion: Int = 3): ByteArray =
        byteArrayOf(CMD_DEVICE_QUERY, appProtocolVersion.toByte())

    fun cmdAppStart(appName: String = "KeyLine"): ByteArray {
        val nameBytes = appName.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(CMD_APP_START.toInt())
        out.write(3) // companion app version
        out.write(ByteArray(6)) // reserved
        out.write(nameBytes)
        return out.toByteArray()
    }

    fun cmdGetContacts(): ByteArray = byteArrayOf(CMD_GET_CONTACTS)

    fun cmdSyncNextMessage(): ByteArray = byteArrayOf(CMD_SYNC_NEXT_MESSAGE)

    /**
     * Build CMD_SEND_TXT_MSG:
     * [cmd(1)] [txtType=0(1)] [attempt=0(1)] [timestampSec LE32(4)] [pubKeyPrefix(6)] [utf8Text]
     */
    fun cmdSendDirectText(pubKeyPrefix6: ByteArray, text: String, timestampSec: Long): ByteArray {
        require(pubKeyPrefix6.size == 6) { "MeshCore pubKeyPrefix must be 6 bytes" }
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(1 + 1 + 1 + 4 + 6 + textBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(CMD_SEND_TXT_MSG)
        buf.put(0) // plain text
        buf.put(0) // attempt 0
        buf.putInt(timestampSec.toInt())
        buf.put(pubKeyPrefix6)
        buf.put(textBytes)
        return buf.array()
    }

    /**
     * Build CMD_SEND_CHANNEL_TXT_MSG:
     * [cmd(1)] [txtType=0(1)] [channelIdx(1)] [timestampSec LE32(4)] [utf8Text]
     */
    fun cmdSendChannelText(channelIdx: Int, text: String, timestampSec: Long): ByteArray {
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(1 + 1 + 1 + 4 + textBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(CMD_SEND_CHANNEL_TXT_MSG)
        buf.put(0)
        buf.put(channelIdx.toByte())
        buf.putInt(timestampSec.toInt())
        buf.put(textBytes)
        return buf.array()
    }

    sealed class DecodedFrame {
        data class SelfInfo(val nodeName: String) : DecodedFrame()
        data class Contact(val pubKeyPrefixHex: String, val name: String) : DecodedFrame()
        data class DirectMessage(val pubKeyPrefixHex: String, val timestampSec: Long, val text: String) : DecodedFrame()
        data class ChannelMessage(val channelIdx: Int, val timestampSec: Long, val text: String) : DecodedFrame()
        data object SentAck : DecodedFrame()
        data object NoMoreMessages : DecodedFrame()
        data object MsgWaitingPush : DecodedFrame()
        data class Error(val code: Int) : DecodedFrame()
        data class Other(val opcode: Int) : DecodedFrame()
    }

    /** Parse a raw MeshCore radio->app payload frame. */
    fun parseFrame(payload: ByteArray): DecodedFrame {
        if (payload.isEmpty()) return DecodedFrame.Other(-1)
        return when (val code = payload[0]) {
            RESP_CODE_SELF_INFO -> {
                val name = if (payload.size > 1) payload.copyOfRange(1, payload.size).toString(Charsets.UTF_8).trimEnd('\u0000') else "MeshCore"
                DecodedFrame.SelfInfo(name.ifBlank { "MeshCore" })
            }
            RESP_CODE_CONTACT -> {
                // First 6 bytes after opcode are pubKeyPrefix, remaining UTF-8 is contact name (compact companion test/parse format)
                if (payload.size < 7) return DecodedFrame.Other(code.toInt())
                val prefix = payload.copyOfRange(1, 7).toHex()
                val name = payload.copyOfRange(7, payload.size).toString(Charsets.UTF_8).trimEnd('\u0000').ifBlank { prefix }
                DecodedFrame.Contact(prefix, name)
            }
            RESP_CODE_CONTACT_MSG_RECV -> {
                // [opcode(1)] [pubKeyPrefix(6)] [pathLen(1)] [txtType(1)] [timestampSec LE32(4)] [utf8Text]
                if (payload.size < 13) return DecodedFrame.Other(code.toInt())
                val prefix = payload.copyOfRange(1, 7).toHex()
                val ts = ByteBuffer.wrap(payload, 9, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val text = payload.copyOfRange(13, payload.size).toString(Charsets.UTF_8)
                DecodedFrame.DirectMessage(prefix, ts, text)
            }
            RESP_CODE_CHANNEL_MSG_RECV -> {
                // [opcode(1)] [channelIdx(1)] [pathLen(1)] [txtType(1)] [timestampSec LE32(4)] [utf8Text]
                if (payload.size < 8) return DecodedFrame.Other(code.toInt())
                val ch = payload[1].toInt() and 0xFF
                val ts = ByteBuffer.wrap(payload, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val text = payload.copyOfRange(8, payload.size).toString(Charsets.UTF_8)
                DecodedFrame.ChannelMessage(ch, ts, text)
            }
            RESP_CODE_SENT -> DecodedFrame.SentAck
            RESP_CODE_NO_MORE_MESSAGES -> DecodedFrame.NoMoreMessages
            PUSH_CODE_MSG_WAITING -> DecodedFrame.MsgWaitingPush
            RESP_CODE_ERR -> DecodedFrame.Error(if (payload.size > 1) payload[1].toInt() and 0xFF else 0)
            else -> DecodedFrame.Other(code.toInt() and 0xFF)
        }
    }

    fun hexToBytes6(hex: String): ByteArray? {
        val clean = hex.trim().lowercase()
        if (clean.length != 12) return null
        return runCatching {
            ByteArray(6) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
