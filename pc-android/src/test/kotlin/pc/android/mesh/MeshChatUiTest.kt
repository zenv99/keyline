package pc.android.mesh

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.home.MeshNetworkScreen
import pc.android.home.MoreSection
import pc.android.home.MoreTab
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

    /**
     * Simulates an edge-to-edge phone frame with real Android WindowInsets (32dp status bar +
     * 24dp navigation bar) AND draws a visible simulated status bar ("9:41", "5G 100%") at the top
     * so screenshots and layout assertions prove content starts strictly below the time/status bar.
     */
    @Composable
    private fun SimulatedPhoneFrame(content: @Composable () -> Unit) {
        // Attach Compose's WindowInsetsHolder listener on frame 1 before dispatching simulated insets.
        val keepHolderAttached = WindowInsets.safeDrawing
        val view = LocalView.current
        val density = LocalDensity.current
        val statusPx = with(density) { 32.dp.roundToPx() }
        val navPx = with(density) { 24.dp.roundToPx() }
        LaunchedEffect(view, statusPx, navPx, keepHolderAttached) {
            val insetsCompat = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
                .build()
            ViewCompat.dispatchApplyWindowInsets(view.rootView, insetsCompat)
            (view.parent as? android.view.View)?.let { ViewCompat.dispatchApplyWindowInsets(it, insetsCompat) }
            ViewCompat.dispatchApplyWindowInsets(view, insetsCompat)
        }
        Box(Modifier.fillMaxSize()) {
            content()
            // Simulated Android status bar overlay in the top 32dp.
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("9:41", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("5G  100%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            // Simulated gesture navigation bar pill in the bottom 24dp.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .align(Alignment.BottomCenter),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(108.dp).height(4.dp).background(Color.White.copy(alpha = 0.45f)))
            }
        }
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

    @Test fun full_mesh_flow_insets_draft_isolation_qr_scanner_and_screenshots() {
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

        // Prepare a KeyLine-encrypted DM to show the honest privacy label in UI.
        val peerNode = 0x33333333L
        val peerKey = KeylineMeshE2e.generateKeyPair()
        controller.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey.publicKey))
        controller.openOrCreateDirectChat(peerNode)
        controller.closeConversation()

        rule.setContent {
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        SimulatedPhoneFrame {
                            MeshNetworkScreen(
                                openUrl = {},
                                meshChatContent = { onBack -> MeshChatScreen(controller = controller, onBack = onBack) },
                            )
                        }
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

        // Assert list header sits strictly below 32dp status bar and is not double-padded.
        val listHeaderTop = rule.onNodeWithText("Mesh chat").getUnclippedBoundsInRoot().top
        assertTrue("Expected Mesh chat list header below 32dp status bar, was $listHeaderTop", listHeaderTop >= 32.dp)
        assertTrue("Expected no double padding (< 64dp), was $listHeaderTop", listHeaderTop < 64.dp)
        captureIfEnabled("mesh-chat-list")

        // Open KeyLine-encrypted DM -> shows KeyLine encrypted banner + radio observer metadata note.
        rule.onNodeWithTag("kl-mesh-row-${MeshConversationIds.forDirect(peerNode)}").performClick()
        rule.onNodeWithTag("kl-mesh-e2e-banner").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.EXTRA_ENCRYPTED_NOTE).assertIsDisplayed()

        // Assert DM header (!33333333) starts strictly below 32dp status bar (never overlaps phone time).
        val dmTitleTop = rule.onNodeWithText("!33333333").getUnclippedBoundsInRoot().top
        assertTrue("Expected DM header !33333333 below 32dp status bar, was $dmTitleTop", dmTitleTop >= 32.dp)
        assertTrue("Expected no double padding (< 64dp), was $dmTitleTop", dmTitleTop < 64.dp)
        captureIfEnabled("mesh-chat-e2e-dm")

        // Type draft in DM, switch to Channel 0 -> draft must NOT leak into Channel 0; switch back -> preserved in DM.
        rule.onNodeWithTag("kl-mesh-input").performTextInput("DM secret draft")
        rule.onNodeWithTag("kl-mesh-thread-back").performClick()
        rule.onNodeWithTag("kl-mesh-row-mesh-ch-0").performClick()
        rule.onNodeWithTag("kl-mesh-public-warning").assertIsDisplayed()
        rule.onNodeWithText(MeshChatCopy.PUBLIC_CHANNEL_WARNING).assertIsDisplayed()
        rule.onNodeWithText("Anyone on channel?").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-byte-count").assertTextEquals("0/233 bytes")

        // Return to DM -> draft is still there.
        rule.onNodeWithTag("kl-mesh-thread-back").performClick()
        rule.onNodeWithTag("kl-mesh-row-${MeshConversationIds.forDirect(peerNode)}").performClick()
        rule.onNodeWithText("DM secret draft").assertIsDisplayed()

        // Open Peer Key sheet -> verify Scan QR button opens camera QR scanner view.
        rule.onNodeWithTag("kl-mesh-peer-key-btn").performClick()
        rule.onNodeWithTag("kl-mesh-peer-key-sheet").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-scan-peer-key").assertIsDisplayed()
        captureIfEnabled("mesh-chat-peer-key")
        rule.onNodeWithTag("kl-mesh-scan-peer-key").performClick()
        rule.onNodeWithTag("kl-mesh-qr-scanner-box").assertIsDisplayed()
        rule.onNodeWithTag("kl-mesh-scan-cancel").performClick()
        rule.onNodeWithText("Close").performClick()

        // Navigate back all the way from DM -> Mesh chat list -> MeshNetworkScreen.
        rule.onNodeWithTag("kl-mesh-thread-back").performClick()
        rule.onNodeWithText("Back").performClick()
        rule.onNodeWithTag("kl-mesh-open-chat").assertIsDisplayed()
    }

    @Test fun full_more_tab_navigation_and_no_double_padding_when_parent_consumes_insets() {
        val transport = NoOpTransport()
        val store = EncryptedMeshStore(tmp.newFolder("mesh-nodbl"), AesGcmMeshCipher(ByteArray(32) { 9 }))
        val controller = MeshChatController(transport, store, scope = TestScope(UnconfinedTestDispatcher()))
        val peerNode = 0x33333333L
        val peerKey = KeylineMeshE2e.generateKeyPair()
        controller.importPeerKey(peerNode, KeylineMeshE2e.encodeKeyCard(peerKey.publicKey))

        rule.setContent {
            var section by remember { mutableStateOf(MoreSection.CONTACTS) }
            PcTheme(dark = true, dynamic = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    KeylineTheme {
                        SimulatedPhoneFrame {
                            // Parent already consumes statusBarsPadding(); MeshChatScreen must NOT double-pad!
                            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                                MoreTab(
                                    section = section,
                                    onSection = { section = it },
                                    contacts = { Text("Contacts list") },
                                    mesh = {
                                        MeshNetworkScreen(
                                            openUrl = {},
                                            meshChatContent = { onBack -> MeshChatScreen(controller = controller, onBack = onBack) },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        // Full path: More (Contacts) -> Mesh -> Mesh chat -> Back -> MeshNetworkScreen.
        rule.onNodeWithText("Contacts list").assertIsDisplayed()
        rule.onNodeWithTag("kl-more-mesh").performClick()
        rule.onNodeWithTag("kl-mesh-open-chat").performClick()
        val listHeaderTop = rule.onNodeWithText("Mesh chat").getUnclippedBoundsInRoot().top
        // MoreTab header is ~46dp below the 32dp status bar (total ~78-100dp), NOT double-padded (+32dp extra).
        assertTrue("Expected Mesh chat list header below status bar, was $listHeaderTop", listHeaderTop >= 32.dp)
        assertTrue("Expected NO double status bar padding (< 115dp), was $listHeaderTop", listHeaderTop < 115.dp)
        rule.onNodeWithText("Back").performClick()
        rule.onNodeWithTag("kl-mesh-open-chat").assertIsDisplayed()
    }
}
