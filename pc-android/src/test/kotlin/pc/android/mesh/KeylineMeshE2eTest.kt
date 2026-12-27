package pc.android.mesh

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pc.android.IdentityRepository
import pc.identity.IdentityKeyPair
import pc.identity.SeedWrapper
import pc.identity.VerifyMethod
import java.io.File
import java.util.Base64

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

    private object TestSeedWrapper : SeedWrapper {
        override val hardwareBacked: Boolean = false
        override val strongBox: Boolean = false
        override fun wrap(seed: ByteArray): ByteArray = seed.copyOf()
        override fun unwrap(blob: ByteArray): ByteArray = blob.copyOf()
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
        assertNull(parsed.keylineIdentityPub)
        assertNull(KeylineMeshE2e.parseKeyCard("not-a-key"))
        assertNull(KeylineMeshE2e.parseKeyCard("klmesh1:AAAA"))

        val s1 = KeylineMeshE2e.safetyCodeForPair(alice.publicKey, bob.publicKey)
        val s2 = KeylineMeshE2e.safetyCodeForPair(bob.publicKey, alice.publicKey)
        assertEquals(60, s1.length)
        assertEquals(s1, s2)
    }

    @Test fun key_card_identity_binding_and_signature_verification() {
        val aliceMesh = KeylineMeshE2e.generateKeyPair()
        val aliceId = IdentityKeyPair.generate()
        val card = KeylineMeshE2e.encodeKeyCard(aliceMesh.publicKey, 0x11223344L, identity = aliceId)
        assertTrue(card.startsWith("klmesh1:"))

        val parsed = KeylineMeshE2e.parseKeyCard(card)!!
        assertArrayEquals(aliceMesh.publicKey, parsed.publicKey)
        assertEquals(0x11223344L, parsed.nodeNum)
        assertArrayEquals(aliceId.publicKey.bytes, parsed.keylineIdentityPub)

        // Tampering with 1 bit of the signature or HPKE public key must fail verification.
        val raw = Base64.getUrlDecoder().decode(card.removePrefix("klmesh1:"))
        val badSig = raw.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        assertNull(KeylineMeshE2e.parseKeyCard("klmesh1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(badSig)))

        val badPub = raw.copyOf().also { it[5] = (it[5].toInt() xor 0x80).toByte() }
        assertNull(KeylineMeshE2e.parseKeyCard("klmesh1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(badPub)))
    }

    @Test fun hpke_encrypt_decrypt_tamper_and_out_of_order_fragmentation() {
        val alice = KeylineMeshE2e.generateKeyPair()
        val bob = KeylineMeshE2e.generateKeyPair()
        val charlie = KeylineMeshE2e.generateKeyPair()
        // 500 bytes requires 3 fragments (167 + 167 + 166), each strictly <= 233 bytes.
        val longMsg = "KeyLine-Secret-".repeat(34).take(500)
        val frags = KeylineMeshE2e.encryptMessage(alice.privateKey, alice.publicKey, bob.publicKey, msgSeq = 1L, plaintextUtf8 = longMsg.toByteArray())
        assertEquals(3, frags.size)
        frags.forEach {
            assertTrue("Fragment ${it.size} exceeds 233 bytes", it.size <= MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES)
            assertTrue("Missing KLH1 magic", KeylineMeshE2e.isHpkePayload(it))
        }

        // Fresh HPKE encapsulation per encryption: two encryptions of the same message differ.
        val frags2 = KeylineMeshE2e.encryptMessage(alice.privateKey, alice.publicKey, bob.publicKey, msgSeq = 1L, plaintextUtf8 = longMsg.toByteArray())
        assertFalse(frags[0].contentEquals(frags2[0]))

        // Tampering with ciphertext or header fails HPKE Poly1305 auth.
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

        // Wrong receiver fails HPKE auth.
        assertEquals(
            KeylineMeshE2e.DecryptFragmentResult.AuthFailed,
            KeylineMeshE2e.decryptFragment(charlie.privateKey, charlie.publicKey, alice.publicKey, frags[0]),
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

    @Test fun end_to_end_controller_verified_contact_binding_replay_protection_and_persistence() {
        val aliceIdRepo = IdentityRepository(tmp.newFolder("alice-id"), TestSeedWrapper)
        val bobIdRepo = IdentityRepository(tmp.newFolder("bob-id"), TestSeedWrapper)
        val aliceIdState = aliceIdRepo.create()
        val bobIdState = bobIdRepo.create()
        // Alice has verified Bob in KeyLine; Bob has verified Alice.
        aliceIdRepo.markVerified("Bob", bobIdState.publicKey, VerifyMethod.QR_IN_PERSON)
        bobIdRepo.markVerified("Alice", aliceIdState.publicKey, VerifyMethod.QR_IN_PERSON)

        val aliceT = FakeTransport()
        val bobT = FakeTransport()
        val aliceDir = tmp.newFolder("alice")
        val bobDir = tmp.newFolder("bob")
        val alice = MeshChatController(
            aliceT, newStore(aliceDir),
            scope = TestScope(UnconfinedTestDispatcher()),
            contactBinding = IdentityRepositoryContactBindingProvider(aliceIdRepo),
        )
        val bob = MeshChatController(
            bobT, newStore(bobDir),
            scope = TestScope(UnconfinedTestDispatcher()),
            contactBinding = IdentityRepositoryContactBindingProvider(bobIdRepo),
        )

        val aliceNode = 0x10000001L
        val bobNode = 0x20000002L
        connectController(alice, aliceT, aliceNode, bobNode)
        connectController(bob, bobT, bobNode, aliceNode)

        // Exchange KeyLine-identity-bound mesh key cards.
        assertTrue(alice.importPeerKey(bobNode, bob.myKeyCard()) is MeshChatController.KeyImportResult.Added)
        assertTrue(bob.importPeerKey(aliceNode, alice.myKeyCard()) is MeshChatController.KeyImportResult.Added)

        val aliceDmId = alice.openOrCreateDirectChat(bobNode)
        val aliceConv = alice.state.value.conversations.first { it.id == aliceDmId }
        assertTrue(aliceConv.isActivelyKeylineEncrypted)
        assertEquals("Bob", aliceConv.boundContactName)
        assertTrue(aliceConv.boundContactVerified)

        // Send a 400-byte HPKE-encrypted message (3 fragments over PRIVATE_APP = 256).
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
            assertTrue(KeylineMeshE2e.isHpkePayload(it.decoded.payload))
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
        assertEquals("Alice", bobConv.boundContactName)
        assertTrue(bobConv.boundContactVerified)
        assertEquals(1, bobConv.unreadCount)

        // Unauthenticated spoofed radio packet with wrong key tag is dropped without locking out the peer.
        val eve = KeylineMeshE2e.generateKeyPair()
        val spoofed = KeylineMeshE2e.encryptMessage(eve.privateKey, eve.publicKey, alice.state.value.myKeyCard.let { KeylineMeshE2e.parseKeyCard(it)!!.publicKey }, 99L, "spoof".toByteArray()).first()
        val spoofPkt = MeshPacket(from = aliceNode, to = bobNode, decoded = MeshData(portnum = MeshtasticProtocol.PortNum.PRIVATE_APP, payload = spoofed), id = 7777L)
        bobT.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, spoofPkt.encode()) }))
        assertFalse(bob.state.value.conversations.first { it.id == bobDmId }.peerKeyChanged)

        // Replay of the exact same 3 fragments is rejected (even after Bob restarts).
        val bobReloaded = MeshChatController(
            FakeTransport(), newStore(bobDir),
            scope = TestScope(UnconfinedTestDispatcher()),
            contactBinding = IdentityRepositoryContactBindingProvider(bobIdRepo),
        )
        for (p in sentPackets) {
            bobReloaded.handleTransportEvent(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, p.encode()) }))
        }
        val reloadedConv = bobReloaded.state.value.conversations.first { it.id == bobDmId }
        assertEquals(1, reloadedConv.messages.size)
        assertTrue(reloadedConv.boundContactVerified)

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

    @Test fun upgrade_preserves_existing_v1_v2_data_and_handles_disconnect_reconnect() {
        val dir = tmp.newFolder("upgrade-reconn")
        val cipher = AesGcmMeshCipher(ByteArray(32) { (it * 13 + 1).toByte() })
        val store = EncryptedMeshStore(dir, cipher)

        // Simulate a legacy v1 encrypted store (no E2E keys or contact binding fields yet).
        val legacyJson = """
            {"version":1,"myNodeNum":268435457,"savedRadio":{"name":"Heltec V3","address":"AA:BB:CC:DD:EE:99"},
             "channels":[{"index":0,"name":"LongFast","role":"PRIMARY","security":"DEFAULT_PUBLIC_KEY","uplinkEnabled":false}],
             "nodes":[{"nodeNum":536870914,"longName":"Bob Radio","shortName":"BOB","lastHeardSec":100,"hasPublicKey":false,"channelIndex":0,"isUnmessagable":false}],
             "conversations":[{"id":"mesh-ch-0","isChannel":true,"channelIndex":0,"title":"LongFast","isDefaultPublic":true,"unreadCount":1,
               "lastMessagePreview":"Legacy hello","lastMessageAtMs":1000,
               "messages":[{"id":"m1","packetId":10,"conversationId":"mesh-ch-0","senderNodeNum":536870914,"senderName":"Bob Radio",
                 "body":"Legacy hello","timestampMs":1000,"isFromMe":false,"status":"DELIVERED","channelIndex":0,"isPkiEncrypted":false}]}]}
        """.trimIndent()
        File(dir, "mesh-state.enc").writeBytes(cipher.encrypt(legacyJson.toByteArray(Charsets.UTF_8)))

        val t = FakeTransport()
        val ctrl = MeshChatController(t, store, scope = TestScope(UnconfinedTestDispatcher()))
        // Legacy radio, channel, and message are preserved on upgrade, and new HPKE keypair is generated.
        assertEquals("Heltec V3", ctrl.state.value.savedRadio?.name)
        assertEquals("Legacy hello", ctrl.state.value.conversations.first { it.id == "mesh-ch-0" }.messages.first().body)
        assertTrue(ctrl.myKeyCard().startsWith("klmesh1:"))

        // Connect, enable E2E, disconnect, verify failed encrypted retry never downgrades or loses message, then reconnect.
        val peerNode = 0x20000002L
        connectController(ctrl, t, 0x10000001L, peerNode)
        val peerKey = KeylineMeshE2e.generateKeyPair()
        assertTrue(ctrl.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey.publicKey)) is MeshChatController.KeyImportResult.Added)
        val dmId = ctrl.openOrCreateDirectChat(peerNode)

        // Disconnect radio mid-session -> sending fails cleanly, reconnect restores connection & keeps E2E state.
        t.emit(MeshTransportEvent.Disconnected("Bluetooth link lost"))
        assertTrue(ctrl.state.value.connection is MeshConnectionState.Disconnected)
        assertTrue(ctrl.sendMessage(dmId, "Offline msg") is MeshChatController.SendResult.Rejected)

        // Reconnect saved radio -> E2E key & encrypted sending work immediately.
        ctrl.reconnectSaved()
        connectController(ctrl, t, 0x10000001L, peerNode)
        assertTrue(ctrl.sendMessage(dmId, "Back online") is MeshChatController.SendResult.Queued)
        assertEquals(1, t.sentToRadio.size)
    }

    @Test fun off_main_persistence_runs_on_supplied_dispatcher() {
        val saveThreads = java.util.Collections.synchronizedList(mutableListOf<String>())
        val latch = java.util.concurrent.CountDownLatch(1)
        val trackingStore = object : MeshStore {
            override fun load(): PersistedMeshState = PersistedMeshState()
            override fun save(state: PersistedMeshState) {
                saveThreads += Thread.currentThread().name
                latch.countDown()
            }
            override fun clear() {}
        }
        val bgExec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mesh-bg-io-test") }
        try {
            val bgDisp = bgExec.asCoroutineDispatcher()
            val ctrl = MeshChatController(
                FakeTransport(),
                trackingStore,
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + bgDisp),
                persistDispatcher = bgDisp,
            )
            assertTrue("Expected async save on background dispatcher", latch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("Expected save on mesh-bg-io-test, got $saveThreads", saveThreads.any { it.startsWith("mesh-bg-io-test") })
            ctrl.close()
        } finally {
            bgExec.shutdownNow()
        }
    }
}
