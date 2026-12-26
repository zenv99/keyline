package pc.android.mesh

import org.junit.Assert.*
import org.junit.Test

class MeshtasticProtoTest {

    @Test fun encode_and_decode_channel_text_packet_roundtrip() {
        val payload = "Hello from KeyLine over LoRa".toByteArray(Charsets.UTF_8)
        val pkt = MeshPacket(
            from = 0x11223344L,
            to = MeshtasticProtocol.NODENUM_BROADCAST,
            channel = 0,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, payload = payload),
            id = 0x00ABCDEFL,
            wantAck = true,
        )
        val toRadioBytes = ToRadio.Packet(pkt).encode()
        assertTrue(toRadioBytes.isNotEmpty())

        // Wrap the encoded packet inside a FromRadio (field 2 = packet) to verify full decode.
        val fromRadioBytes = ProtoWriter().apply {
            writeVarint(1, 42L)
            writeBytes(2, pkt.encode())
        }.toByteArray()
        val decoded = FromRadio.decode(fromRadioBytes)
        assertEquals(42L, decoded.id)
        val rx = decoded.packet!!
        assertEquals(0x11223344L, rx.from)
        assertEquals(MeshtasticProtocol.NODENUM_BROADCAST, rx.to)
        assertEquals(0, rx.channel)
        assertEquals(0x00ABCDEFL, rx.id)
        assertTrue(rx.wantAck)
        assertEquals(MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, rx.decoded?.portnum)
        assertEquals("Hello from KeyLine over LoRa", rx.decoded?.payload?.toString(Charsets.UTF_8))
    }

    @Test fun encode_want_config_and_disconnect() {
        val wc = ToRadio.WantConfig(123456L).encode()
        val r = ProtoReader(wc)
        val tag = r.readTag()!!
        assertEquals(3, tag ushr 3)
        assertEquals(0, tag and 0x07)
        assertEquals(123456L, r.readVarint())

        val dc = ToRadio.Disconnect.encode()
        val dr = ProtoReader(dc)
        val dTag = dr.readTag()!!
        assertEquals(4, dTag ushr 3)
        assertEquals(1L, dr.readVarint())
    }

    @Test fun decode_channel_classifies_default_open_and_custom_psk() {
        fun encodeChannel(index: Int, name: String, psk: ByteArray, role: Int): ByteArray {
            val settings = ProtoWriter().apply {
                if (psk.isNotEmpty()) writeBytes(2, psk)
                if (name.isNotEmpty()) writeString(3, name)
            }.toByteArray()
            return ProtoWriter().apply {
                writeVarint(1, index.toLong())
                writeBytes(2, settings)
                writeVarint(3, role.toLong())
            }.toByteArray()
        }

        val defaultShorthand = MeshChannel.decode(encodeChannel(0, "", byteArrayOf(1), 1))
        assertEquals(MeshtasticProtocol.ChannelSecurity.DEFAULT_PUBLIC_KEY, defaultShorthand.security)
        assertTrue(defaultShorthand.isDefaultPublic)
        assertEquals(MeshtasticProtocol.ChannelRole.PRIMARY, defaultShorthand.role)

        val defaultFull = MeshChannel.decode(encodeChannel(0, "LongFast", MeshtasticProtocol.DEFAULT_PUBLIC_PSK.copyOf(), 1))
        assertEquals(MeshtasticProtocol.ChannelSecurity.DEFAULT_PUBLIC_KEY, defaultFull.security)
        assertTrue(defaultFull.isDefaultPublic)

        val openCh = MeshChannel.decode(encodeChannel(1, "Open", byteArrayOf(0), 2))
        assertEquals(MeshtasticProtocol.ChannelSecurity.OPEN_NO_ENCRYPTION, openCh.security)
        assertTrue(openCh.isDefaultPublic)

        val customKey = ByteArray(32) { (it + 7).toByte() }
        val privateCh = MeshChannel.decode(encodeChannel(2, "Team", customKey, 2))
        assertEquals(MeshtasticProtocol.ChannelSecurity.CUSTOM_KEY, privateCh.security)
        assertFalse(privateCh.isDefaultPublic)
        assertEquals("Team", privateCh.name)
    }

    @Test fun decode_node_info_skips_position_and_reads_user() {
        val userBytes = ProtoWriter().apply {
            writeString(1, "!aabbccdd")
            writeString(2, "Base Camp")
            writeString(3, "BASE")
            writeBytes(8, ByteArray(32) { 0x5A })
        }.toByteArray()
        // Field 3 is Position (GPS) — include dummy lat/lon bytes to prove it is safely skipped.
        val fakePosition = ProtoWriter().apply {
            writeFixed32(1, 123456789L)
            writeFixed32(2, 987654321L)
        }.toByteArray()
        val nodeBytes = ProtoWriter().apply {
            writeVarint(1, 0xAABBCCDDL)
            writeBytes(2, userBytes)
            writeBytes(3, fakePosition)
            writeFixed32(5, 1700000000L)
            writeVarint(9, 2L)
        }.toByteArray()

        val node = MeshNodeInfo.decode(nodeBytes)
        assertEquals(0xAABBCCDDL, node.num)
        assertEquals("Base Camp", node.user?.longName)
        assertEquals("BASE", node.user?.shortName)
        assertTrue(node.user?.hasPublicKey == true)
        assertEquals(1700000000L, node.lastHeardSec)
        assertEquals(2, node.hopsAway)
    }

    @Test fun decode_routing_ack_and_errors() {
        val ack = MeshRouting.decode(ProtoWriter().apply { writeVarint(3, 0L) }.toByteArray())
        assertEquals(MeshtasticProtocol.RoutingError.NONE, ack.error)

        val noRoute = MeshRouting.decode(ProtoWriter().apply { writeVarint(3, 1L) }.toByteArray())
        assertEquals(MeshtasticProtocol.RoutingError.NO_ROUTE, noRoute.error)
        assertEquals("No route to node", noRoute.error.shortReason)

        val maxRetx = MeshRouting.decode(ProtoWriter().apply { writeVarint(3, 5L) }.toByteArray())
        assertEquals(MeshtasticProtocol.RoutingError.MAX_RETRANSMIT, maxRetx.error)
    }

    @Test fun malformed_or_truncated_bytes_do_not_crash() {
        val garbage = byteArrayOf(0xFF.toByte(), 0x7F, 0x12, 0x7F, 0x01)
        val decoded = FromRadio.decode(garbage)
        assertNull(decoded.packet)
        assertNull(decoded.myInfo)
    }

    @Test fun text_message_utf8_byte_length_limits() {
        assertTrue(MeshtasticProtocol.validateTextMessage("   ") is MeshtasticProtocol.TextValidation.Empty)

        val exact233 = "a".repeat(233)
        val ok = MeshtasticProtocol.validateTextMessage(exact233)
        assertTrue(ok is MeshtasticProtocol.TextValidation.Valid)
        assertEquals(233, (ok as MeshtasticProtocol.TextValidation.Valid).utf8Bytes.size)

        val over234 = "a".repeat(234)
        val tooLong = MeshtasticProtocol.validateTextMessage(over234)
        assertTrue(tooLong is MeshtasticProtocol.TextValidation.TooLong)
        assertEquals(234, (tooLong as MeshtasticProtocol.TextValidation.TooLong).byteCount)

        // Multi-byte UTF-8: each 4-byte emoji counts as 4 bytes, not 1 character.
        val okEmoji = "\uD83D\uDE80".repeat(58) // 58 * 4 = 232 bytes
        assertTrue(MeshtasticProtocol.validateTextMessage(okEmoji) is MeshtasticProtocol.TextValidation.Valid)

        val overEmoji = "\uD83D\uDE80".repeat(59) // 59 * 4 = 236 bytes > 233
        val tooLongEmoji = MeshtasticProtocol.validateTextMessage(overEmoji)
        assertTrue(tooLongEmoji is MeshtasticProtocol.TextValidation.TooLong)
        assertEquals(236, (tooLongEmoji as MeshtasticProtocol.TextValidation.TooLong).byteCount)
    }
}
