package pc.android.mesh

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.home.MeshNetworkScreen

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MeshChatUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private class NoOpTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 32)
        override val events: Flow<MeshTransportEvent> = flow
        var scans = 0
        override fun startScan() { scans++ }
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) {}
        override fun disconnect() {}
        override fun sendToRadio(bytes: ByteArray): Boolean = true
    }

    @Test fun mesh_screen_opens_native_mesh_chat_with_privacy_warnings_and_no_auto_scan() {
        val transport = NoOpTransport()
        val store = EncryptedMeshStore(tmp.newFolder("mesh-ui"), AesGcmMeshCipher(ByteArray(32) { 5 }))
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))

        // Pre-populate a connected public channel with 1 unread message.
        val ch0Settings = ProtoWriter().apply { writeBytes(2, byteArrayOf(1)) }.toByteArray()
        val ch0 = ProtoWriter().apply { writeVarint(1, 0); writeBytes(2, ch0Settings); writeVarint(3, 1) }.toByteArray()
        transport.flow.tryEmit(MeshTransportEvent.FromRadioPacket(ProtoWriter().apply { writeBytes(10, ch0) }.toByteArray()))
        val incoming = MeshPacket(
            from = 0x22222222L,
            to = MeshtasticProtocol.NODENUM_BROADCAST,
            channel = 0,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, payload = "Anyone on channel?".toByteArray()),
            id = 77L,
        )
        transport.flow.tryEmit(MeshTransportEvent.FromRadioPacket(ProtoWriter().apply { writeBytes(2, incoming.encode()) }.toByteArray()))

        rule.setContent {
            KeylineTheme {
                MeshNetworkScreen(
                    openUrl = {},
                    meshChatContent = { onBack -> MeshChatScreen(controller = controller, onBack = onBack) },
                )
            }
        }
        // Existing Mesh setup and live map remain visible alongside Mesh chat entry.
        rule.onNodeWithTag("kl-mesh-open-chat").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-section-setup").assertIsDisplayed()
        assertEquals(0, transport.scans)

        // Open native Mesh chat.
        rule.onNodeWithTag("kl-mesh-open-chat").performClick()
        rule.onNodeWithTag("kl-mesh-privacy-banner").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.LESS_PRIVATE_WARNING).assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-total-unread").assertIsDisplayed()
        assertEquals(0, transport.scans)

        // Open default public channel -> extra public warning shown & unread cleared.
        rule.onNodeWithTag("kl-mesh-row-mesh-ch-0").performClick()
        rule.onNodeWithTag("kl-mesh-public-warning").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.PUBLIC_CHANNEL_WARNING).assertIsDisplayed()
        rule.onNodeWithText("Anyone on channel?").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-byte-count").assertIsDisplayed()
    }
}
