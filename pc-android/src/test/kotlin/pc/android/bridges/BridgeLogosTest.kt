package pc.android.bridges

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.R
import pc.android.ShadowKeystoreSeedWrapper
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.ui.*
import pc.android.ui.PcTheme
import pc.bridge.api.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-notnight-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
class BridgeLogosTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir = Files.createTempDirectory("kl-bridge-logos").toFile()
    private val d get() = rule.activity.resources.displayMetrics.density
    private val dark get() =
        (rule.activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    @After fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun cardTag(kind: BridgeKind) =
        if (kind == BridgeKind.IMESSAGE_BLUEBUBBLES) "kl-bridge-card-imessage" else "kl-bridge-card-" + kind.id

    @Test fun iMessageAndGoogleMessagesUseNeutralBubbleAndBrandFilesAreGone() {
        assertEquals(R.drawable.kl_bridge_neutral_chat, bridgeLogoResource(BridgeKind.IMESSAGE_BLUEBUBBLES))
        assertEquals(R.drawable.kl_bridge_neutral_chat, bridgeLogoResource(BridgeKind.GOOGLE_MESSAGES))
        val names = rule.activity.resources.let { res ->
            listOf("kl_bridge_imessage", "kl_bridge_googlemessages").filter { res.getIdentifier(it, "drawable", rule.activity.packageName) != 0 }
        }
        assertTrue("brand logo files still packaged: " + names, names.isEmpty())
    }

    @Test fun everyBridgeHasDistinctDrawableOrNeutralMonogram() {
        val used = mutableSetOf<Int>()
        BridgeKind.entries.forEach { kind ->
            val resources = listOfNotNull(bridgeLogoResource(kind)).toMutableList()
            if (kind == BridgeKind.X) resources += R.drawable.kl_bridge_x_white
            if (resources.isEmpty()) {
                assertTrue(kind.name + " has no icon", !bridgeMonogram(kind).isNullOrBlank())
                assertTrue(kind.name + " unexpected fallback", kind in setOf(BridgeKind.SLACK, BridgeKind.LINKEDIN))
            }
            resources.forEach { id ->
                // iMessage and Google Messages share KeyLine's neutral chat bubble.
                val neutral = kind in setOf(BridgeKind.IMESSAGE_BLUEBUBBLES, BridgeKind.GOOGLE_MESSAGES)
                if (neutral) assertEquals(kind.name + " must use the neutral chat bubble", R.drawable.kl_bridge_neutral_chat, id)
                assertTrue("Two bridges share a logo", used.add(id) || neutral)
                val drawable = ContextCompat.getDrawable(rule.activity, id)
                assertTrue(kind.name + " must be a vector drawable", drawable is android.graphics.drawable.VectorDrawable)
                val bmp = Bitmap.createBitmap(84, 84, Bitmap.Config.ARGB_8888)
                drawable!!.setBounds(0, 0, 84, 84)
                drawable.draw(Canvas(bmp))
                var visible = 0
                for (y in 0 until 84) for (x in 0 until 84) {
                    if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 0) visible++
                }
                assertTrue(kind.name + " logo is blank", visible > 100)
            }
        }
    }

    private fun showActualFlow(linked: Boolean = false) {
        val fake = Proxy.newProxyInstance(
            BridgeConnector::class.java.classLoader,
            arrayOf(BridgeConnector::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getKind" -> BridgeKind.IMESSAGE_BLUEBUBBLES
                "getState" -> MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Disconnected)
                "getEvents" -> MutableSharedFlow<BridgeEvent>()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "FakeBridgeConnector"
                else -> null
            }
        } as BridgeConnector
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 9 }))
        val ctrl = BridgesController(store = store, blueBubbles = fake, scope = scope)
        fun account(k: BridgeKind) = BridgeAccount("demo-" + k.id, k, k.displayName, "")
        val state = BridgesUiState(
            route = BridgesRoute.Hub,
            whatsappAvailable = true,
            signalAvailable = true,
            account = if (linked) account(BridgeKind.IMESSAGE_BLUEBUBBLES) else null,
            extraBridges = BridgeKind.entries
                .filter { it !in setOf(BridgeKind.IMESSAGE_BLUEBUBBLES, BridgeKind.WHATSAPP, BridgeKind.SIGNAL) }
                .associateWith { ExtraBridgeState(it, available = true, account = if (linked) account(it) else null) },
        )
        val field = BridgesController::class.java.getDeclaredField("_ui")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(ctrl) as MutableStateFlow<BridgesUiState>).value = state

        rule.setContent {
            PcTheme(dark = dark, dynamic = false) {
                BridgesFlowScreen(controller = ctrl, onClose = {})
            }
        }
        rule.waitForIdle()
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (48 * d).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
                .build()
            fun walk(v: View) {
                ViewCompat.dispatchApplyWindowInsets(v, insets)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun verifyEveryCard() {
        val back = rule.onNodeWithTag("kl-bridges-back").fetchSemanticsNode().boundsInWindow
        assertTrue("Header is below the status bar: " + back, back.top >= 48 * d - 1)

        // Find every rendered card as well, so a newly added card cannot escape this test.
        val cards = rule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("bridge card") { node ->
                node.config.contains(SemanticsProperties.TestTag) &&
                    node.config[SemanticsProperties.TestTag].startsWith("kl-bridge-card-")
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertEquals(BridgeKind.entries.map { cardTag(it) }.toSet(),
            cards.map { it.config[SemanticsProperties.TestTag] }.toSet())

        BridgeKind.entries.forEach { kind ->
            val tag = cardTag(kind)
            val logoNode = rule.onNode(
                hasTestTag("kl-bridge-logo-" + kind.id).and(hasAnyAncestor(hasTestTag(tag))),
                useUnmergedTree = true,
            )
            logoNode.performScrollTo().assertIsDisplayed()
            val logo = logoNode.fetchSemanticsNode()
            val title = rule.onNode(
                hasText(kind.displayName).and(hasAnyAncestor(hasTestTag(tag))),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val card = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            assertEquals(kind.name + " width", 28f, logo.size.width / d, 0.5f)
            assertEquals(kind.name + " height", 28f, logo.size.height / d, 0.5f)
            assertTrue(kind.name + " logo must precede its name",
                logo.positionInWindow.x + logo.size.width <= title.positionInWindow.x)
            assertTrue(kind.name + " logo is outside its card",
                logo.positionInWindow.x >= card.left && logo.positionInWindow.x + logo.size.width <= card.right)
            assertTrue(kind.name + " logo overlaps the status bar", logo.positionInWindow.y >= 48 * d - 1)
        }
        rule.onNodeWithTag("kl-bridges-hub").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) {
            it(0f, -10000f)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-back").assertIsDisplayed()
    }

    private fun capture(part: String) {
        val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let(::File) ?: return
        out.mkdirs()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(bmp)) }
        val c = Canvas(bmp)
        val bar = Paint().apply { color = if (dark) android.graphics.Color.rgb(18, 20, 26) else android.graphics.Color.WHITE }
        c.drawRect(0f, 0f, bmp.width.toFloat(), 48 * d, bar)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            textSize = 14 * d
        }
        c.drawText("9:41", 16 * d, 30 * d, text)
        c.drawText("100%", bmp.width - 50 * d, 30 * d, text)
        val mode = if (dark) "dark" else "light"
        File(out, "bridges-" + mode + "-" + part + ".png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun renderAndCapture() {
        showActualFlow()
        verifyEveryCard()
        capture("top")
        rule.onNodeWithTag(cardTag(BridgeKind.LINKEDIN)).performScrollTo()
        rule.waitForIdle()
        capture("bottom")
    }

    @Test fun lightModeShowsEveryBridgeIcon() = renderAndCapture()

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun darkModeShowsEveryBridgeIcon() = renderAndCapture()

    @Test
    @Config(qualifiers = "w411dp-h1600dp-night-xxhdpi")
    fun fullDarkScreenshot() {
        showActualFlow()
        verifyEveryCard()
        capture("full")
    }

    @Test
    @Config(qualifiers = "w411dp-h1600dp-notnight-xxhdpi")
    fun fullLightScreenshot() {
        showActualFlow()
        verifyEveryCard()
        capture("full")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun narrowScreenWithLinkedAccountsKeepsIcons() {
        showActualFlow(linked = true)
        verifyEveryCard()
    }

    private fun checkPrivacyNote(part: String) {
        showActualFlow()
        val note = rule.onNodeWithTag("kl-bridges-hub-privacy-note")
        note.assertIsDisplayed().assertTextEquals("Bridges don't touch your KeyLine chats. A bridged chat is only as private as that app. Keep private talks on KeyLine.")
        val n = note.fetchSemanticsNode().boundsInWindow
        val back = rule.onNodeWithTag("kl-bridges-back").fetchSemanticsNode().boundsInWindow
        assertTrue("Note is below the status bar: " + n, n.top >= 48 * d - 1)
        assertTrue("Note is at the top, under the title: " + n + " / " + back, n.top >= back.bottom - 1)
        val screen = rule.onRoot().fetchSemanticsNode().boundsInWindow
        assertTrue("Note inside screen width: " + n, n.left >= screen.left - 1 && n.right <= screen.right + 1)
        capture(part)
    }

    @Test fun privacyNoteShowsAtTopOnWideScreen() = checkPrivacyNote("privacy-note-w411")

    @Test
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun privacyNoteShowsAtTopOnNarrowScreen() = checkPrivacyNote("privacy-note-w320")
}
