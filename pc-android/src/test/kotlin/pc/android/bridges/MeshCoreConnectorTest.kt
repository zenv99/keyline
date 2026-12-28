package pc.android.bridges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.meshcore.MeshCoreConnector
import pc.android.bridges.meshcore.MeshCoreEndpoint
import pc.android.bridges.meshcore.MeshCoreStreamFrameDecoder
import pc.android.bridges.meshcore.MeshCoreFrameListener
import pc.android.bridges.meshcore.MeshCoreProtocol
import pc.android.bridges.meshcore.MeshCoreTransport
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class MeshCoreConnectorTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-mc-test").toFile()
    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    private class FakeMeshCoreTransport : MeshCoreTransport {
        lateinit var listener: MeshCoreFrameListener
        val sentFrames = mutableListOf<ByteArray>()
        var closed = false

        override fun open(endpoint: String, listener: MeshCoreFrameListener) {
            this.listener = listener
        }
        override fun sendFrame(payload: ByteArray) {
            sentFrames += payload
        }
        override fun close() { closed = true }
    }

    @Test
    fun streamFramingRoundTripMatchesSpec() {
        val payload = byteArrayOf(MeshCoreProtocol.CMD_DEVICE_QUERY, 3)
        val encoded = MeshCoreProtocol.encodeStreamFrame(payload)
        assertEquals(MeshCoreProtocol.FRAME_APP_TO_RADIO, encoded[0])
        assertEquals(2.toByte(), encoded[1])
        assertEquals(0.toByte(), encoded[2])

        val radioFrame = byteArrayOf(MeshCoreProtocol.FRAME_RADIO_TO_APP, 2, 0, MeshCoreProtocol.RESP_CODE_OK, 0)
        val decoded = MeshCoreProtocol.decodeStreamFrame(radioFrame)
        assertNotNull(decoded)
        assertArrayEquals(byteArrayOf(MeshCoreProtocol.RESP_CODE_OK, 0), decoded)
    }

    @Test
    fun connectorSyncsContactsReceivesAndSendsDirectAndChannelMessages() = runBlocking {
        val store = EncryptedBridgeStore(tempDir(), AesGcmBridgeCipher(fixedKey(14)))
        val fake = FakeMeshCoreTransport()
        val conn = MeshCoreConnector(store, { fake }, Dispatchers.Unconfined)
        val acc = BridgeAccount("mc-1", BridgeKind.MESHCORE, "MeshCore", "127.0.0.1:4403", useTorProxy = false)

        assertTrue(conn.connect(acc, "", null) is BridgeResult.Ok)
        // Sends DEVICE_QUERY, APP_START, GET_CONTACTS, SYNC_NEXT_MESSAGE
        assertEquals(4, fake.sentFrames.size)
        assertEquals(MeshCoreProtocol.CMD_DEVICE_QUERY, fake.sentFrames[0][0])
        assertEquals(MeshCoreProtocol.CMD_APP_START, fake.sentFrames[1][0])

        // Radio replies with SELF_INFO + CONTACT + DIRECT_MSG
        fake.listener.onFrame(byteArrayOf(MeshCoreProtocol.RESP_CODE_SELF_INFO) + "ZenNode".toByteArray())
        assertEquals(BridgeConnectionState.Connected("ZenNode"), conn.state.value)

        val peerPrefix = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        fake.listener.onFrame(byteArrayOf(MeshCoreProtocol.RESP_CODE_CONTACT) + peerPrefix + "FieldRadio".toByteArray())
        val chats = conn.listChats().getOrNull().orEmpty()
        assertEquals(1, chats.size)
        assertEquals("010203040506", chats[0].id)
        assertEquals("FieldRadio", chats[0].title)

        val dmBuf = ByteBuffer.allocate(13 + 5).order(ByteOrder.LITTLE_ENDIAN)
            .put(MeshCoreProtocol.RESP_CODE_CONTACT_MSG_RECV)
            .put(peerPrefix)
            .put(1) // pathLen
            .put(0) // txtType
            .putInt(1700000000)
            .put("hello".toByteArray())
            .array()
        fake.listener.onFrame(dmBuf)
        val msgs = conn.listMessages("010203040506").getOrNull().orEmpty()
        assertEquals(1, msgs.size)
        assertEquals("hello", msgs[0].body)

        // Send direct message & channel message
        val sentDm = conn.sendMessage("010203040506", "roger").getOrNull()
        assertNotNull(sentDm)
        val sentCh = conn.sendMessage("ch:0", "all stations").getOrNull()
        assertNotNull(sentCh)
        assertEquals(MeshCoreProtocol.CMD_SEND_CHANNEL_TXT_MSG, fake.sentFrames.last()[0])

        conn.disconnect()
        assertTrue(fake.closed)
    }

    @Test
    fun parsesBleUsbAndTcpEndpoints() {
        assertEquals(MeshCoreEndpoint.Ble("AA:BB:CC:DD:EE:FF"), MeshCoreEndpoint.parse("ble:aa:bb:cc:dd:ee:ff"))
        assertEquals(MeshCoreEndpoint.Usb("auto"), MeshCoreEndpoint.parse("usb"))
        assertEquals(MeshCoreEndpoint.Usb("auto"), MeshCoreEndpoint.parse("usb:auto"))
        assertEquals(MeshCoreEndpoint.Tcp("127.0.0.1", 4403), MeshCoreEndpoint.parse("127.0.0.1:4403"))
        assertEquals(MeshCoreEndpoint.Tcp("192.168.1.20", 5000), MeshCoreEndpoint.parse("tcp:192.168.1.20:5000"))
        assertEquals(null, MeshCoreEndpoint.parse("ble:not-a-mac"))
        assertEquals(null, MeshCoreEndpoint.parse("bad-endpoint"))
    }

    @Test
    fun streamDecoderHandlesChunkedAndMultiFrameInput() {
        val decoder = MeshCoreStreamFrameDecoder()
        val f1 = byteArrayOf(MeshCoreProtocol.FRAME_RADIO_TO_APP, 2, 0, MeshCoreProtocol.RESP_CODE_OK, 7)
        val f2 = byteArrayOf(MeshCoreProtocol.FRAME_RADIO_TO_APP, 1, 0, MeshCoreProtocol.RESP_CODE_NO_MORE_MESSAGES)
        val combined = byteArrayOf(0x00, 0x7F) + f1 + f2 // leading noise + 2 frames

        val out1 = decoder.feed(combined, 0, 5) // partial first frame
        assertEquals(0, out1.size)
        val out2 = decoder.feed(combined, 5, combined.size - 5)
        assertEquals(2, out2.size)
        assertArrayEquals(byteArrayOf(MeshCoreProtocol.RESP_CODE_OK, 7), out2[0])
        assertArrayEquals(byteArrayOf(MeshCoreProtocol.RESP_CODE_NO_MORE_MESSAGES), out2[1])
    }
}
