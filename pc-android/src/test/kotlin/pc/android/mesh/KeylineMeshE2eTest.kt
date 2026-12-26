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
class KeylineMeshE2eTest {

    @get:Rule val tmp = TemporaryFolder()

    private class FakeTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 128)
        override val events: Flow<MeshTransportEvent> = flow
        val sentToRadio = mutableListOf<ByteArray>()
        override fun startScan() {}
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) {}
        override fun disconnect() {}
        override fun sendToRadio(bytes: ByteArray): Boolean { sentToRadio += bytes.copyOf(); return true }
        fun emit(ev: MeshTransportEvent) { flow.tryEmit(ev) }
    }

    private fun newStore(dir: File): EncryptedMeshStore =
        EncryptedMeshStore(dir, AesGcmMeshCipher(ByteArray(32) { (it * 7 + 3).toByte() }))

    private fun encodeFromRadio(block: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().apply(block).toByteArray()

    private fun connectController(controller: MeshChatController, transport: FakeTransport, myNode: Long, peerNode: Long) {
        controller.connectRadio("Radio", "AA:BB:CC:DD:EE:10")
        transport.emit(MeshTransportEvent.Connected)
        val r = ProtoReader(transport.sentToRadio.last())
        r.readTag()
        val nonce = r.readVarint()
        val myInfo = ProtoWriter().apply { writeVarint(1, myNode) }.toByteArray()
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(3, myInfo) }))
        val peerUser = ProtoWriter().apply { writeString(2, "Peer"); writeString(3, "PER") }.toByteArray()
        val peerNi = ProtoWriter().apply { writeVarint(1, peerNode); writeBytes(2, peerUser) }.toByteArray()
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(4, peerNi) }))
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeVarint(7, nonce) }))
        transport.sentToRadio.clear()
    }

    @Test fun key_card_roundtrip_and_symmetric_safety_code() {
        val alice = KeylineMeshE2e.generateKeyPair()
        val bob = KeylineMeshE2e.generateKeyPair()
        val card = KeylineMeshE2e.encodeKeyCard(alice.publicKey, 0x11223344L)
        assertTrue(card.startsWith("klmesh1:"))
        val parsed = KeylineMeshE2e.parseKeyCard(card)!!
        assertArrayEquals(alice.publicKey, parsed.publicKey)
        assertEquals(0x11223344L, parsed.nodeNum)
        assertNull(KeylineMeshE2e.parseKeyCard("not-a-key"))
        assertNull(KeylineMeshE2e.parseKeyCard("klmesh1:AAAA"))

        val s1 = KeylineMeshE2e.safetyCodeForPair(alice.publicKey, bob.publicKey)
        val s2 = KeylineMeshE2e.safetyCodeForPair(bob.publicKey, alice.publicKey)
        assertEquals(60, s1.length)
        assertEquals(s1, s2)
    }

    @Test fun encrypt_decrypt_tamper_and_out_of_order_fragmentation() {
        val alice = KeylineMeshE2e.generateKeyPair()
        val bob = KeylineMeshE2e.generateKeyPair()
        // 500 bytes requires 3 fragments (167 + 167 + 166), each strictly <= 233 bytes.
        val longMsg = "KeyLine-Secret-".repeat(34).take(500)
        val frags = KeylineMeshE2e.encryptMessage(alice.privateKey, alice.publicKey, bob.publicKey, msgSeq = 1L, plaintextUtf8 = longMsg.toByteArray())
        assertEquals(3, frags.size)
        frags.forEach { assertTrue("Fragment ${it.size} exceeds 233 bytes", it.size <= MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES) }

        // Tampering with ciphertext or header fails Poly1305 auth.
        val tamperedCt = frags[0].copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        assertEquals(
            KeylineMeshE2e.DecryptFragmentResult.AuthFailed,
            KeylineMeshE2e.decryptFragment(bob.privateKey, bob.publicKey, alice.publicKey, tamperedCt),
        )
        val tamperedHeader = frags[0].copyOf().also { it[16] = 2 } // forge fragIndex
        assertEquals(
            KeylineMeshE2e.DecryptFragmentResult.AuthFailed,
            KeylineMeshE2e.decryptFragment(bob.privateKey, bob.publicKey, alice.publicKey, tamperedHeader),
        )

        // Reflection back to sender fails.
        assertEquals(
            KeylineMeshE2e.DecryptFragmentResult.KeyMismatch,
            KeylineMeshE2e.decryptFragment(alice.privateKey, alice.publicKey, bob.publicKey, frags[0]),
        )

        // Reassemble out of order (2, 0, 1).
        val reassembler = MeshFragmentReassembler()
        var assembled: ByteArray? = null
        for (idx in listOf(2, 0, 1)) {
            val res = KeylineMeshE2e.decryptFragment(bob.privateKey, bob.publicKey, alice.publicKey, frags[idx])
            assertTrue(res is KeylineMeshE2e.DecryptFragmentResult.Ok)
            val ok = res as KeylineMeshE2e.DecryptFragmentResult.Ok
            assembled = reassembler.addFragment(0x1111L, ok.msgSeq, ok.fragIndex, ok.fragCount, ok.chunk)
        }
        assertEquals(longMsg, assembled!!.toString(Charsets.UTF_8))
    }

    @Test fun end_to_end_controller_replay_protection_fragment_acks_and_persistence() {
        val aliceT = FakeTransport()
        val bobT = FakeTransport()
        val aliceDir = tmp.newFolder("alice")
        val bobDir = tmp.newFolder("bob")
        val alice = MeshChatController(aliceT, newStore(aliceDir), scope = TestScope(UnconfinedTestDispatcher()))
        val bob = MeshChatController(bobT, newStore(bobDir), scope = TestScope(UnconfinedTestDispatcher()))

        val aliceNode = 0x10000001L
        val bobNode = 0x20000002L
        connectController(alice, aliceT, aliceNode, bobNode)
        connectController(bob, bobT, bobNode, aliceNode)

        // Exchange KeyLine mesh key cards beforehand.
        assertTrue(alice.importPeerKey(bobNode, bob.myKeyCard()) is MeshChatController.KeyImportResult.Added)
        assertTrue(bob.importPeerKey(aliceNode, alice.myKeyCard()) is MeshChatController.KeyImportResult.Added)

        val aliceDmId = alice.openOrCreateDirectChat(bobNode)
        assertTrue(alice.state.value.conversations.first { it.id == aliceDmId }.isActivelyKeylineEncrypted)

        // Send a 400-byte encrypted message (3 fragments over PRIVATE_APP = 256).
        val secretText = "Confidential flight plan ".repeat(16).trim()
        val res = alice.sendMessage(aliceDmId, secretText)
        assertTrue(res is MeshChatController.SendResult.Queued)
        assertEquals(3, aliceT.sentToRadio.size)

        // Decode ToRadio -> extract MeshPackets -> deliver to Bob out of order.
        val sentPackets = aliceT.sentToRadio.map { bytes ->
            val r = ProtoReader(bytes); r.readTag(); MeshPacket.decode(r.readBytes())
        }
        sentPackets.forEach {
            assertEquals(MeshtasticProtocol.PortNum.PRIVATE_APP, it.decoded?.portnum)
            assertTrue(it.decoded!!.payload.size <= MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES)
            assertFalse(it.decoded.payload.toString(Charsets.ISO_8859_1).contains("Confidential"))
        }

        for (p in listOf(sentPackets[2], sentPackets[0], sentPackets[1])) {
            bobT.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, p.encode()) }))
        }
        val bobDmId = MeshConversationIds.forDirect(aliceNode)
        val bobConv = bob.state.value.conversations.first { it.id == bobDmId }
        assertEquals(1, bobConv.messages.size)
        assertEquals(secretText, bobConv.messages.first().body)
        assertTrue(bobConv.messages.first().isKeylineEncrypted)
        assertEquals(1, bobConv.unreadCount)

        // Replay of the exact same 3 fragments is rejected (even after Bob restarts).
        val bobReloaded = MeshChatController(FakeTransport(), newStore(bobDir), scope = TestScope(UnconfinedTestDispatcher()))
        for (p in sentPackets) {
            bobReloaded.handleTransportEvent(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, p.encode()) }))
        }
        assertEquals(1, bobReloaded.state.value.conversations.first { it.id == bobDmId }.messages.size)

        // Multi-fragment ACK tracking: stays SENT_TO_RADIO until all 3 fragments are ACKed.
        for (i in sentPackets.indices) {
            val ack = MeshPacket(
                from = bobNode, to = aliceNode,
                decoded = MeshData(portnum = MeshtasticProtocol.PortNum.ROUTING_APP, payload = ProtoWriter().apply { writeVarint(3, 0) }.toByteArray(), requestId = sentPackets[i].id),
                id = 9000L + i,
            )
            aliceT.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, ack.encode()) }))
            val expected = if (i < sentPackets.lastIndex) MeshDeliveryStatus.SENT_TO_RADIO else MeshDeliveryStatus.DELIVERED
            assertEquals(expected, alice.state.value.conversations.first { it.id == aliceDmId }.messages.last().status)
        }
    }

    @Test fun no_silent_fallback_when_key_missing_or_key_changed() {
        val transport = FakeTransport()
        val controller = MeshChatController(transport, newStore(tmp.newFolder("nofb")), scope = TestScope(UnconfinedTestDispatcher()))
        val myNode = 0x10000001L
        val peerNode = 0x20000002L
        connectController(controller, transport, myNode, peerNode)
        val dmId = controller.openOrCreateDirectChat(peerNode)

        // Case 1: Extra encryption turned ON without a peer key -> BLOCKED, 0 packets sent.
        controller.setExtraEncryption(dmId, true)
        val blockedNoKey = controller.sendMessage(dmId, "Do not leak me")
        assertTrue(blockedNoKey is MeshChatController.SendResult.Blocked)
        assertEquals(0, transport.sentToRadio.size)

        // Case 2: Add peer key, then peer's key changes -> BLOCKED, 0 packets sent.
        val peerKey1 = KeylineMeshE2e.generateKeyPair()
        val peerKey2 = KeylineMeshE2e.generateKeyPair()
        assertTrue(controller.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey1.publicKey)) is MeshChatController.KeyImportResult.Added)
        assertTrue(controller.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey2.publicKey)) is MeshChatController.KeyImportResult.KeyChanged)

        val convAfterChange = controller.state.value.conversations.first { it.id == dmId }
        assertTrue(convAfterChange.peerKeyChanged)
        assertFalse(convAfterChange.isActivelyKeylineEncrypted)

        val blockedKeyChanged = controller.sendMessage(dmId, "Still do not leak")
        assertTrue(blockedKeyChanged is MeshChatController.SendResult.Blocked)
        assertEquals(0, transport.sentToRadio.size)

        // After user explicitly accepts the new key, encrypted sending works again.
        assertTrue(controller.acceptChangedPeerKey(peerNode))
        assertTrue(controller.sendMessage(dmId, "Verified now") is MeshChatController.SendResult.Queued)
        assertEquals(1, transport.sentToRadio.size)
    }
}
