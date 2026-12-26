package pc.android.mesh

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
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
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.home.MeshNetworkScreen
import pc.android.ui.PcTheme
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class MeshChatUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private val screenshotDir = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun captureIfEnabled(name: String) {
        val out = screenshotDir ?: return
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        if (v.width <= 0 || v.height <= 0) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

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

        // Also prepare a KeyLine-encrypted DM to show the honest privacy label in UI.
        val peerNode = 0x33333333L
        val peerKey = KeylineMeshE2e.generateKeyPair()
        controller.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey.publicKey))
        controller.openOrCreateDirectChat(peerNode)
        controller.closeConversation()

        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        MeshNetworkScreen(
                            openUrl = {},
                            meshChatContent = { onBack -> MeshChatScreen(controller = controller, onBack = onBack) },
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-mesh-open-chat").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-section-setup").assertIsDisplayed()
        assertEquals(0, transport.scans)

        rule.onNodeWithTag("kl-mesh-open-chat").performClick()
        rule.onNodeWithTag("kl-mesh-privacy-banner").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.LESS_PRIVATE_WARNING).assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-total-unread").assertIsDisplayed()
        assertEquals(0, transport.scans)
        captureIfEnabled("mesh-chat-list")

        // Open KeyLine-encrypted DM -> shows KeyLine encrypted banner + radio observer metadata note.
        rule.onNodeWithTag("kl-mesh-row-${MeshConversationIds.forDirect(peerNode)}").performClick()
        rule.onNodeWithTag("kl-mesh-e2e-banner").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.EXTRA_ENCRYPTED_NOTE).assertIsDisplayed()
        captureIfEnabled("mesh-chat-e2e-dm")

        // Back to list, open public channel -> extra public warning shown & unread cleared.
        rule.onNodeWithTag("kl-mesh-thread-back").performClick()
        rule.onNodeWithTag("kl-mesh-row-mesh-ch-0").performClick()
        rule.onNodeWithTag("kl-mesh-public-warning").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.PUBLIC_CHANNEL_WARNING).assertIsDisplayed()
        rule.onNodeWithText("Anyone on channel?").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-byte-count").assertIsDisplayed()
    }
}
