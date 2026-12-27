package pc.android.mesh

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class Keyline2246HossFixTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeMeshTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 64)
        override val events: Flow<MeshTransportEvent> = flow
        val sentToRadio = mutableListOf<ByteArray>()
        override fun startScan() {}
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) {}
        override fun disconnect() {}
        override fun sendToRadio(bytes: ByteArray): Boolean { sentToRadio += bytes.copyOf(); return true }
        fun emit(ev: MeshTransportEvent) { flow.tryEmit(ev) }
    }

    private fun newStore(dir: File) = EncryptedMeshStore(dir, AesGcmMeshCipher(ByteArray(32) { (it * 3 + 1).toByte() }))

    private fun controller(dir: File, transport: FakeMeshTransport = FakeMeshTransport()) =
        MeshChatController(transport, newStore(dir), scope = TestScope(UnconfinedTestDispatcher()))

    @Test fun regular_mesh_text_in_encrypted_direct_chat_is_marked() {
        val dir = tmp.newFolder("mark")
        val transport = FakeMeshTransport()
        val c = controller(dir, transport)
        val peer = 0x33333333L
        val key = KeylineMeshE2e.generateKeyPair()
        assertTrue(c.importPeerKey(peer, KeylineMeshE2e.encodeKeyCard(key.publicKey, peer)) is MeshChatController.KeyImportResult.Added)
        val convId = c.openOrCreateDirectChat(peer)
        assertTrue(c.state.value.conversations.first { it.id == convId }.extraEncryptionEnabled)

        val incoming = MeshPacket(
            from = peer,
            to = 0x10000001L,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, payload = "plain radio text".toByteArray()),
            id = 42L,
        )
        transport.emit(MeshTransportEvent.FromRadioPacket(ProtoWriter().apply { writeBytes(2, incoming.encode()) }.toByteArray()))
        val conv = c.state.value.conversations.first { it.id == convId }
        val msg = conv.messages.last()
        assertEquals("plain radio text", msg.body)
        assertFalse(msg.isKeylineEncrypted)
        assertTrue(msg.notKeylineEncrypted)
        assertTrue(conv.lastMessagePreview.startsWith("Not KeyLine encrypted:"))
        assertTrue(conv.lastMessagePreview.contains("plain radio text"))
    }

    @Test fun own_key_message_says_your_key() {
        val c = controller(tmp.newFolder("own"))
        val mine = c.myKeyCard()
        val res = c.importPeerKey(0x22222222L, mine)
        assertTrue(res is MeshChatController.KeyImportResult.Invalid)
        assertEquals("That is your key.", (res as MeshChatController.KeyImportResult.Invalid).reason)
    }

    @Test fun key_card_for_another_radio_is_rejected() {
        val c = controller(tmp.newFolder("node"))
        val peerKey = KeylineMeshE2e.generateKeyPair()
        val card = KeylineMeshE2e.encodeKeyCard(peerKey.publicKey, 0x11111111L)
        val res = c.importPeerKey(0x22222222L, card)
        assertTrue(res is MeshChatController.KeyImportResult.Invalid)
        assertEquals("This key is for a different radio.", (res as MeshChatController.KeyImportResult.Invalid).reason)
        val ok = c.importPeerKey(0x11111111L, card)
        assertTrue(ok is MeshChatController.KeyImportResult.Added)
    }

    @Test fun unreadable_store_is_preserved_and_sending_stays_blocked_until_confirmed_reset() {
        val dir = tmp.newFolder("locked")
        val file = File(dir, "mesh-state.enc")
        val garbage = ByteArray(48) { 7 }
        file.writeBytes(garbage)
        val transport = FakeMeshTransport()
        val c = MeshChatController(transport, newStore(dir), scope = TestScope(UnconfinedTestDispatcher()))
        assertTrue(c.state.value.storeUnreadable)
        assertArrayEquals(garbage, file.readBytes())

        val convId = c.openOrCreateDirectChat(0x33333333L)
        val sent = c.sendMessage(convId, "hello")
        assertTrue(sent is MeshChatController.SendResult.Blocked)
        assertTrue(transport.sentToRadio.isEmpty())
        assertArrayEquals("store file must stay unchanged", garbage, file.readBytes())

        assertFalse(c.resetUnreadableStore(false))
        assertTrue(c.state.value.storeUnreadable)
        assertArrayEquals(garbage, file.readBytes())

        assertFalse(c.retryOpenStore())
        assertTrue(c.state.value.storeUnreadable)
        assertArrayEquals(garbage, file.readBytes())

        assertTrue(c.resetUnreadableStore(true))
        assertFalse(c.state.value.storeUnreadable)
        assertTrue(file.exists())
        assertFalse(garbage.contentEquals(file.readBytes()))
    }
}
