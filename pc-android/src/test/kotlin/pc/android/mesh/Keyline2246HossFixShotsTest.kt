package pc.android.mesh

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline2246HossFixShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private class NoOpTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 16)
        override val events: Flow<MeshTransportEvent> = flow
        override fun startScan() {}
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) {}
        override fun disconnect() {}
        override fun sendToRadio(bytes: ByteArray): Boolean = true
    }

    private fun shot(name: String) {
        val dir = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        if (v.width <= 0 || v.height <= 0) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun marked_plain_message_and_locked_store_screens() {
        val transport = NoOpTransport()
        val store = EncryptedMeshStore(tmp.newFolder("shot"), AesGcmMeshCipher(ByteArray(32) { 4 }))
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))
        val peer = 0x33333333L
        controller.importPeerKey(peer, KeylineMeshE2e.encodeKeyCard(KeylineMeshE2e.generateKeyPair().publicKey, peer))
        controller.openOrCreateDirectChat(peer)
        val incoming = MeshPacket(
            from = peer, to = 0x10000001L,
            decoded = MeshData(portnum = MeshtasticProtocol.PortNum.TEXT_MESSAGE_APP, payload = "plain radio text".toByteArray()),
            id = 9L,
        )
        transport.flow.tryEmit(MeshTransportEvent.FromRadioPacket(ProtoWriter().apply { writeBytes(2, incoming.encode()) }.toByteArray()))
        rule.setContent {
            KeylineTheme { Box(Modifier.fillMaxSize()) { MeshChatScreen(controller = controller, onBack = {}) } }
        }
        rule.onNodeWithText("Not KeyLine encrypted").assertIsDisplayed()
        shot("mesh-not-keyline-encrypted")
        rule.onNodeWithTag("kl-mesh-thread-back").performClick()
        rule.onNodeWithText("Not KeyLine encrypted: plain radio text").assertIsDisplayed()
        shot("mesh-not-keyline-encrypted-list")
    }

    @Test fun locked_store_shows_pause_and_reset_confirmation() {
        val dir = tmp.newFolder("locked-shot")
        File(dir, "mesh-state.enc").writeBytes(ByteArray(32) { 3 })
        val controller = MeshChatController(NoOpTransport(), EncryptedMeshStore(dir, AesGcmMeshCipher(ByteArray(32) { 4 })), scope = TestScope(UnconfinedTestDispatcher()))
        assertTrue(controller.state.value.storeUnreadable)
        rule.setContent {
            KeylineTheme { Box(Modifier.fillMaxSize()) { MeshChatScreen(controller = controller, onBack = {}) } }
        }
        rule.onNodeWithTag("kl-mesh-store-locked").assertIsDisplayed()
        rule.onNodeWithText("Mesh data can't be opened. Sending is paused.").assertIsDisplayed()
        shot("mesh-store-locked")
        rule.onNodeWithTag("kl-mesh-store-reset").performClick()
        rule.onNodeWithText("Reset mesh data? Saved mesh keys will be deleted.").assertIsDisplayed()
        shot("mesh-store-reset-confirm")
    }
}
