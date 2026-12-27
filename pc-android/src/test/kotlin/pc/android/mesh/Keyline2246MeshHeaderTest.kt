package pc.android.mesh

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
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

/** Mesh direct-chat header: Back, title, encryption status and Key must not overlap. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Keyline2246MeshHeaderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private class NoOpTransport : MeshRadioTransport {
        val flow = MutableSharedFlow<MeshTransportEvent>(extraBufferCapacity = 8)
        override val events: Flow<MeshTransportEvent> = flow
        override fun startScan() {}
        override fun stopScan() {}
        override fun connect(address: String, deviceName: String) {}
        override fun disconnect() {}
        override fun sendToRadio(bytes: ByteArray): Boolean = true
    }

    private fun overlaps(a: DpRect, b: DpRect): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun show(titleNode: Long, name: String?) {
        val transport = NoOpTransport()
        val store = EncryptedMeshStore(tmp.newFolder(), AesGcmMeshCipher(ByteArray(32) { 3 }))
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))
        val peerKey = KeylineMeshE2e.generateKeyPair()
        controller.importPeerKey(titleNode, KeylineMeshE2e.encodeKeyCard(peerKey.publicKey))
        controller.openOrCreateDirectChat(titleNode)
        if (name != null) {
            // Node info gives the chat a long display name.
            val user = ProtoWriter().apply {
                writeString(1, "!" + titleNode.toString(16))
                writeString(2, name)
                writeString(3, "LN")
            }.toByteArray()
            val info = ProtoWriter().apply { writeVarint(1, titleNode); writeBytes(2, user) }.toByteArray()
            transport.flow.tryEmit(MeshTransportEvent.FromRadioPacket(ProtoWriter().apply { writeBytes(4, info) }.toByteArray()))
        }
        rule.setContent {
            KeylineTheme {
                Box(Modifier.fillMaxSize()) {
                    MeshChatScreen(controller = controller, onBack = {})
                }
            }
        }
        rule.waitForIdle()
    }

    private fun check(label: String) {
        val back = bounds("kl-mesh-thread-back")
        val title = bounds("kl-mesh-thread-title")
        val status = bounds("kl-mesh-thread-status")
        val key = bounds("kl-mesh-peer-key-btn")
        val line = "$label back=$back title=$title status=$status key=$key"
        println("MEASURE $line")
        val dir = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
        dir?.let { File(it, "mesh-header-measurements.txt").appendText(line + "\n") }
        assertTrue("$label: title overlaps Back", !overlaps(back, title))
        assertTrue("$label: status overlaps Back", !overlaps(back, status))
        assertTrue("$label: title overlaps Key", !overlaps(title, key))
        assertTrue("$label: status overlaps Key", !overlaps(status, key))
        assertTrue("$label: Back overlaps Key", !overlaps(back, key))
        assertTrue("$label: title should keep a gap after Back", title.left >= back.right + 8.dp)
        assertTrue("$label: status should keep a gap after Back", status.left >= back.right + 8.dp)
        assertTrue("$label: title should keep a gap before Key", title.right <= key.left - 8.dp)
        assertTrue("$label: status should keep a gap before Key", status.right <= key.left - 8.dp)
        capture(label)
    }

    private fun capture(label: String) {
        val dir = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        val v = rule.activity.window.decorView
        if (v.width <= 0 || v.height <= 0) return
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(dir, "mesh-header-$label.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun normal_width_short_title_does_not_overlap() {
        show(0x33333333L, null)
        check("normal-short")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun normal_width_long_name_does_not_overlap() {
        show(0x33333333L, "Alexandria Montgomery-Washington the Third")
        check("normal-long")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi")
    fun narrow_screen_short_title_does_not_overlap() {
        show(0x33333333L, null)
        check("narrow-short")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-night-xhdpi")
    fun narrow_screen_long_name_does_not_overlap() {
        show(0x33333333L, "Alexandria Montgomery-Washington the Third")
        check("narrow-long")
    }
}
