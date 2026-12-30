package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.*
import pc.bridge.api.*
import java.io.File
import java.nio.file.Files

/** Every bridge setup that needs more than a QR scan explains how to connect, above the input. */
abstract class KeylineBridgeConnectHelpBase {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()

    private class Noop(override val kind: BridgeKind) : BridgeConnector {
        override val state = kotlinx.coroutines.flow.MutableStateFlow<pc.bridge.api.BridgeConnectionState>(pc.bridge.api.BridgeConnectionState.Disconnected)
        override val events = kotlinx.coroutines.flow.MutableSharedFlow<pc.bridge.api.BridgeEvent>()
        override suspend fun testConnection(endpoint: String, secret: String, socksProxy: Pair<String, Int>?) = pc.bridge.api.BridgeResult.Ok("ok")
        override suspend fun connect(account: BridgeAccount, secret: String, socksProxy: Pair<String, Int>?) = pc.bridge.api.BridgeResult.Err(pc.bridge.api.BridgeError.Unsupported("offline test"))
        override suspend fun disconnect() {}
        override suspend fun listChats(limit: Int) = pc.bridge.api.BridgeResult.Err(pc.bridge.api.BridgeError.Unsupported("offline test"))
        override suspend fun listMessages(chatId: String, limit: Int) = pc.bridge.api.BridgeResult.Ok(emptyList<BridgeMessage>())
        override suspend fun sendMessage(chatId: String, text: String) = pc.bridge.api.BridgeResult.Err(pc.bridge.api.BridgeError.Unsupported("test"))
    }



    private val inputs = linkedMapOf(
        BridgeKind.WHATSAPP to "kl-wa-phone-input",
        BridgeKind.IMESSAGE_BLUEBUBBLES to "kl-bb-url-input",
        BridgeKind.MESSENGER to "kl-messenger-cookies-input",
        BridgeKind.INSTAGRAM to "kl-instagram-cookies-input",
        BridgeKind.SLACK to "kl-slack-token-input",
        BridgeKind.X to "kl-x-cookies-input",
        BridgeKind.DISCORD to "kl-discord-token-input",
        BridgeKind.LINKEDIN to "kl-linkedin-cookies-input",
        BridgeKind.MESHCORE to "kl-meshcore-endpoint-input",
    )
    private lateinit var flow: MutableStateFlow<BridgesUiState>

    @Suppress("UNCHECKED_CAST")
    private fun start() {
        val store = EncryptedBridgeStore(Files.createTempDirectory("kl-help").toFile(), AesGcmBridgeCipher(ByteArray(32) { 3 }))
        val c = BridgesController(store = store, blueBubbles = Noop(BridgeKind.IMESSAGE_BLUEBUBBLES))
        val f = BridgesController::class.java.getDeclaredField("_ui")
        f.isAccessible = true
        flow = f.get(c) as MutableStateFlow<BridgesUiState>
        rule.setContent { BridgesFlowScreen(controller = c, onClose = {}) }
        rule.waitForIdle()
        val wi = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun open(kind: BridgeKind, mode: WhatsAppPairingMode = WhatsAppPairingMode.PHONE_CODE) {
        val route = when (kind) {
            BridgeKind.WHATSAPP -> BridgesRoute.WhatsAppLink
            BridgeKind.SIGNAL -> BridgesRoute.SignalLink
            BridgeKind.IMESSAGE_BLUEBUBBLES -> BridgesRoute.BlueBubblesSetup
            else -> BridgesRoute.ExtraSetup(kind)
        }
        rule.runOnUiThread {
            flow.value = BridgesUiState(
                route = route,
                activeKind = kind,
                whatsappPairingMode = mode,
                extraBridges = BridgeKind.entries.associateWith { ExtraBridgeState(it, available = true) },
            )
        }
        rule.waitForIdle()
    }

    private fun tag(kind: BridgeKind) = "kl-bridge-help-" + kind.id
    private fun has(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun capture(name: String) {
        val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } } ?: return
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        val q = RuntimeEnvironment.getQualifiers()
        File(out, "bridges-setup-" + name + (if (q.contains("w320")) "-w320" else "-w411") + ".png").outputStream()
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun every_non_qr_setup_shows_short_steps_above_the_input() {
        start()
        val covered = BridgeKind.entries.filter { bridgeConnectSteps(it).isNotEmpty() }.toSet()
        assertEquals(inputs.keys.toSet(), covered)
        inputs.forEach { (kind, input) ->
            open(kind)
            // Cookie bridges keep manual paste (and its steps) under "Paste manually instead".
            if (bridgeSupportsPhoneSignIn(kind)) {
                rule.onNodeWithTag("kl-bridge-manual-toggle-" + kind.id).performScrollTo().performClick()
                rule.waitForIdle()
            }
            val steps = bridgeConnectSteps(kind)
            assertTrue(kind.name + " needs 2 to 4 steps", steps.size in 2..4)
            assertTrue(kind.name + " guide missing", has(tag(kind)))
            steps.forEachIndexed { i, step ->
                rule.onNodeWithTag(tag(kind) + "-" + (i + 1), useUnmergedTree = true)
                    .performScrollTo().assertIsDisplayed().assertTextEquals(step)
                val n = rule.onNodeWithTag(tag(kind) + "-" + (i + 1), useUnmergedTree = true).fetchSemanticsNode()
                assertTrue(kind.name + " step overlaps status bar", n.positionInRoot.y >= status - 1)
            }
            val help = rule.onNodeWithTag(tag(kind), useUnmergedTree = true).fetchSemanticsNode()
            val field = rule.onNodeWithTag(input).fetchSemanticsNode()
            assertTrue(kind.name + " guide must be above the input", help.positionInRoot.y + help.size.height <= field.positionInRoot.y + 1)
            rule.onNodeWithTag(tag(kind), useUnmergedTree = true).performScrollTo()
            if (kind == BridgeKind.X || kind == BridgeKind.IMESSAGE_BLUEBUBBLES || kind == BridgeKind.WHATSAPP || kind == BridgeKind.SLACK) {
                capture(kind.id)
            }
        }
    }

    @Test fun qr_only_setup_screens_have_no_extra_guide() {
        start()
        listOf(BridgeKind.SIGNAL, BridgeKind.GOOGLE_MESSAGES, BridgeKind.TELEGRAM).forEach { kind ->
            open(kind)
            assertTrue(bridgeConnectSteps(kind).isEmpty())
            assertTrue(!has(tag(kind)))
        }
        open(BridgeKind.WHATSAPP, WhatsAppPairingMode.QR)
        assertTrue(!has(tag(BridgeKind.WHATSAPP)))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBridgeConnectHelpW411Test : KeylineBridgeConnectHelpBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h700dp-night-xhdpi")
class KeylineBridgeConnectHelpW320Test : KeylineBridgeConnectHelpBase()
