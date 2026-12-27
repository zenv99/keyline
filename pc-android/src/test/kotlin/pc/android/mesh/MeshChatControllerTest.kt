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
class MeshChatControllerTest {

    @get:Rule val tmp = TemporaryFolder()

    private class FakeMeshTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 64)
        override val events: Flow<MeshTransportEvent> = flow
        var scanStartedCount = 0
        var connectCount = 0
        var disconnectCount = 0
        var nextSendResult = true
        val sentToRadio = mutableListOf<ByteArray>()

        override fun startScan() { scanStartedCount++ }
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) { connectCount++ }
        override fun disconnect() { disconnectCount++ }
        override fun sendToRadio(bytes: ByteArray): Boolean {
            if (!nextSendResult) return false
            sentToRadio += bytes.copyOf()
            return true
        }

        fun emit(ev: MeshTransportEvent) { flow.tryEmit(ev) }
    }

    private fun newStore(dir: File): EncryptedMeshStore {
        val key = ByteArray(32) { (it * 3 + 1).toByte() }
        return EncryptedMeshStore(dir, AesGcmMeshCipher(key))
    }

    private fun encodeFromRadio(block: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().apply(block).toByteArray()

    private fun completeHandshake(transport: FakeMeshTransport, myNode: Long = 0x10000001L, peerNode: Long = 0x20000002L) {
        transport.emit(MeshTransportEvent.Connected)
        // Read the want_config_id that the controller sent.
        assertTrue(transport.sentToRadio.isNotEmpty())
        val r = ProtoReader(transport.sentToRadio.last())
        val tag = r.readTag()!!
        assertEquals(3, tag ushr 3)
        val nonce = r.readVarint()

        // Radio responds with MyNodeInfo, Primary default channel, one peer NodeInfo, and config_complete_id.
        val myInfo = ProtoWriter().apply { writeVarint(1, myNode) }.toByteArray()
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(3, myInfo) }))

        val ch0Settings = ProtoWriter().apply { writeBytes(2, byteArrayOf(1)); writeString(3, "") }.toByteArray()
        val ch0 = ProtoWriter().apply { writeVarint(1, 0); writeBytes(2, ch0Settings); writeVarint(3, 1) }.toByteArray()
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(10, ch0) }))

        val peerUser = ProtoWriter().apply { writeString(2, "Scout"); writeString(3, "SCT"); writeBytes(8, ByteArray(32) { 1 }) }.toByteArray()
        val peerNi = ProtoWriter().apply { writeVarint(1, peerNode); writeBytes(2, peerUser); writeFixed32(5, 1700000100L) }.toByteArray()
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(4, peerNi) }))

        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeVarint(7, nonce) }))
    }

    @Test fun does_not_scan_or_connect_on_init() {
        val transport = FakeMeshTransport()
        val store = newStore(tmp.newFolder("mesh-init"))
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))
        assertEquals(0, transport.scanStartedCount)
        assertEquals(0, transport.connectCount)
        assertEquals(MeshConnectionState.Disconnected, controller.state.value.connection)
    }

    @Test fun channel_and_direct_messaging_with_ack_nak_and_unread_badges() {
        val transport = FakeMeshTransport()
        val dir = tmp.newFolder("mesh-chat")
        val store = newStore(dir)
        var now = 1_700_000_000_000L
        val controller = MeshChatController(transport, store, clockMs = { now += 1000; now }, scope = TestScope(UnconfinedTestDispatcher()))

        controller.connectRadio("T-Echo", "AA:BB:CC:DD:EE:01")
        completeHandshake(transport)
        assertTrue(controller.state.value.connection is MeshConnectionState.Connected)

        // Channel 0 exists and is flagged as default public.
        val ch0Id = MeshConversationIds.forChannel(0)
        val ch0 = controller.state.value.conversations.first { it.id == ch0Id }
        assertTrue(ch0.isDefaultPublic)

        // Send a channel message and verify SENT_TO_RADIO -> DELIVERED on ROUTING_APP ACK.
        val sendRes = controller.sendMessage(ch0Id, "Radio check")
        assertTrue(sendRes is MeshChatController.SendResult.Queued)
        val packetId = (sendRes as MeshChatController.SendResult.Queued).packetId
        assertEquals(MeshDeliveryStatus.SENT_TO_RADIO, controller.state.value.conversations.first { it.id == ch0Id }.messages.last().status)

        val ackRouting = ProtoWriter().apply { writeVarint(3, 0L) }.toByteArray()
        val ackPacket = MeshPacket(
            from = 0x20000002L,
            to = 0x10000001L,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.ROUTING_APP, payload = ackRouting, requestId = packetId),
            id = 999L,
        )
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, ackPacket.encode()) }))
        assertEquals(MeshDeliveryStatus.DELIVERED, controller.state.value.conversations.first { it.id == ch0Id }.messages.last().status)

        // Incoming direct message from Scout while chat list is shown -> increments unread count.
        val incomingDm = MeshPacket(
            from = 0x20000002L,
            to = 0x10000001L,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, payload = "Copy, loud and clear".toByteArray()),
            id = 5555L,
        )
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, incomingDm.encode()) }))
        val dmId = MeshConversationIds.forDirect(0x20000002L)
        assertEquals(1, controller.state.value.conversations.first { it.id == dmId }.unreadCount)
        assertEquals(1, controller.state.value.totalUnreadCount)

        // Duplicate packetId is ignored.
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, incomingDm.encode()) }))
        assertEquals(1, controller.state.value.conversations.first { it.id == dmId }.messages.size)

        // Opening the DM clears only its unread count.
        controller.openConversation(dmId)
        assertEquals(0, controller.state.value.conversations.first { it.id == dmId }.unreadCount)
        assertEquals(0, controller.state.value.totalUnreadCount)

        // Send a DM and receive a ROUTING_APP NAK (NO_ROUTE) -> FAILED with plain reason.
        val dmSend = controller.sendMessage(dmId, "Meet at north ridge") as MeshChatController.SendResult.Queued
        val nakRouting = ProtoWriter().apply { writeVarint(3, 1L) }.toByteArray()
        val nakPacket = MeshPacket(
            from = 0x10000001L,
            to = 0x10000001L,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.ROUTING_APP, payload = nakRouting, requestId = dmSend.packetId),
            id = 5556L,
        )
        transport.emit(MeshTransportEvent.FromRadioPacket(encodeFromRadio { writeBytes(2, nakPacket.encode()) }))
        val failedMsg = controller.state.value.conversations.first { it.id == dmId }.messages.last()
        assertEquals(MeshDeliveryStatus.FAILED, failedMsg.status)
        assertEquals("No route to node", failedMsg.failureReason)

        // Encrypted at rest: file on disk must not contain plaintext message text.
        val rawDiskBytes = File(dir, "mesh-state.enc").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(rawDiskBytes.contains("Meet at north ridge"))
        assertFalse(rawDiskBytes.contains("Copy, loud and clear"))

        // Combined chat list summaries carry Mesh platform label and privacy warning.
        val summaries = controller.state.value.toCombinedSummaries()
        assertTrue(summaries.all { it.platformLabel == "Mesh" })
        assertTrue(summaries.first { it.id == ch0Id }.isDefaultPublic)
    }

    @Test fun disconnect_rejects_sends_and_preserves_encrypted_history() {
        val transport = FakeMeshTransport()
        val dir = tmp.newFolder("mesh-disconnect")
        val store = newStore(dir)
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))

        controller.connectRadio("Heltec V3", "AA:BB:CC:DD:EE:02")
        completeHandshake(transport)
        val ch0Id = MeshConversationIds.forChannel(0)
        assertTrue(controller.sendMessage(ch0Id, "Before drop") is MeshChatController.SendResult.Queued)

        // Unexpected BLE disconnect.
        transport.emit(MeshTransportEvent.Disconnected("Radio disconnected"))
        assertEquals(MeshConnectionState.Disconnected, controller.state.value.connection)
        assertEquals("Radio disconnected", controller.state.value.errorBanner)

        // Sending while disconnected is rejected cleanly.
        val rejected = controller.sendMessage(ch0Id, "While offline")
        assertTrue(rejected is MeshChatController.SendResult.Rejected)

        // Restarting controller reloads encrypted history and saved radio.
        val reloaded = MeshChatController(FakeMeshTransport(), newStore(dir), scope = TestScope(UnconfinedTestDispatcher()))
        assertEquals("Heltec V3", reloaded.state.value.savedRadio?.name)
        assertEquals("Before drop", reloaded.state.value.conversations.first { it.id == ch0Id }.messages.first().body)
    }

    @Test fun controller_enforces_233_byte_message_limit() {
        val transport = FakeMeshTransport()
        val controller = MeshChatController(transport, newStore(tmp.newFolder("mesh-limit")), scope = TestScope(UnconfinedTestDispatcher()))
        controller.connectRadio("T1000-E", "AA:BB:CC:DD:EE:03")
        completeHandshake(transport)
        val ch0Id = MeshConversationIds.forChannel(0)

        val tooLong = controller.sendMessage(ch0Id, "x".repeat(234))
        assertTrue(tooLong is MeshChatController.SendResult.Rejected)
        assertTrue((tooLong as MeshChatController.SendResult.Rejected).reason.contains("234/233"))

        val exact = controller.sendMessage(ch0Id, "x".repeat(233))
        assertTrue(exact is MeshChatController.SendResult.Queued)
    }

    @Test fun bluetooth_permissions_match_android_version() {
        val api26 = MeshBluetoothPermissions.requiredPermissions(26)
        assertArrayEquals(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION), api26)

        val api31 = MeshBluetoothPermissions.requiredPermissions(31)
        assertArrayEquals(
            arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT),
            api31,
        )
    }
}
