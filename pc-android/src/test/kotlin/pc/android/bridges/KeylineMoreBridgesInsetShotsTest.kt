package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.ShadowKeystoreSeedWrapper
import pc.android.home.ChatRowUi
import pc.android.home.CombinedHomeChats
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.home.MESHTASTIC_LABEL
import pc.android.home.OtherAppLine
import pc.android.home.OtherAppsScreen
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.ExtraBridgeSetupScreen
import pc.android.bridges.ui.ExtraBridgeState
import pc.bridge.api.BridgeKind
import java.io.File

/**
 * Other apps screen with the six additional bridges, and each new setup screen,
 * with a simulated status bar, a taller display cutout, and the navigation bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeylineMoreBridgesInsetShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it) }
        ?: File("/workspace/keyline-bridges-more/screenshots-more-bridges")).apply { mkdirs() }
    private val log = File(out, "measurements.txt")
    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()
    private val cutout get() = (64 * d).toInt()
    private val nav get() = (24 * d).toInt()

    private fun simulateInsets() {
        val b = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, cutout, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, nav))
        rule.runOnUiThread {
            val wi = b.build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                ViewCompat.dispatchApplyWindowInsets(v, wi)
                walk(v)
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        val views = android.view.inspector.WindowInspector.getGlobalWindowViews()
        val v = views.lastOrNull { it.width > 0 && it.height > 0 } ?: rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        c.drawCircle(bmp.width / 2f, cutout / 2f, cutout / 2f - 4f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK })
        c.drawLine(0f, cutout.toFloat(), bmp.width.toFloat(), cutout.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(160, 255, 200, 0); strokeWidth = 2f })
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun topOf(tag: String): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1] + rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    }

    /**
     * Top of the first visible content pixel under the simulated bars, ignoring the drawn
     * status bar, clock, cutout marker and guide lines. Semantics bounds include a clickable
     * node's minimum touch padding, so pixels are the reliable measure.
     */
    private fun firstContentY(name: String): Int {
        val bmp = android.graphics.BitmapFactory.decodeFile(File(out, "$name.png").path)
        for (y in cutout + 1 until bmp.height) {
            for (x in 0 until bmp.width step 2) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xff; val g = (p shr 8) and 0xff; val b = p and 0xff
                if (r + g + b > 150) return y
            }
        }
        return bmp.height
    }

    private fun checkBelowCutout(screen: String, tag: String, shot: String) {
        val top = topOf(tag)
        val px = firstContentY(shot)
        log.appendText("$screen: $tag boundsTop=$top firstContentPixel=$px cutout=$cutout status=$status\n")
        assertTrue("$screen: content overlaps the status bar / cutout (first content pixel $px <= cutout $cutout)", px > cutout)
    }

    private val six = listOf(
        "telegram" to "Telegram",
        "messenger" to "Messenger",
        "instagram" to "Instagram",
        "google_messages" to "Google Messages",
        "slack" to "Slack",
        "meshcore" to "MeshCore",
    )

    @Test fun mainChatsAndOtherAppsScreenStayBelowStatusBar() {
        rule.setContent {
            KeylineTheme {
                Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) {
                    CombinedHomeChats(
                        keylineRows = listOf(
                            ChatRowUi("k1", "Alex", "See you tonight", "6:10", 1),
                            ChatRowUi("k2", "Casey", "Sounds good", "5:42"),
                        ),
                        query = "",
                        onOpenKeyline = {},
                    )
                }
            }
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        simulateInsets()
        capture("more-main-chats")
        checkBelowCutout("main chats", "kl-other-apps-row", "more-main-chats")
        rule.onNodeWithTag("kl-other-apps-row").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-screen").fetchSemanticsNodes().isNotEmpty() }
        simulateInsets()
        capture("more-other-apps-default")
        checkBelowCutout("other apps", "kl-other-apps-back", "more-other-apps-default")
    }

    @Test fun otherAppsScreenWithAllBridgesStaysBelowStatusBar() {
        val lines = listOf("whatsapp" to "WhatsApp", "signal" to "Signal", "imessage" to "iMessage").plus(six).map {
            OtherAppLine(key = it.first, title = it.second, preview = "Latest message", unread = 2, linked = false)
        } + OtherAppLine(key = "meshtastic", title = MESHTASTIC_LABEL, preview = "", unread = 0, linked = true)
        rule.setContent {
            KeylineTheme { OtherAppsScreen(lines = lines, onBack = {}, onOpen = {}) }
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-screen").fetchSemanticsNodes().isNotEmpty() }
        simulateInsets()
        capture("more-other-apps-all-bridges")
        checkBelowCutout("other apps all bridges", "kl-other-apps-back", "more-other-apps-all-bridges")
        for ((key, _) in six) {
            assertTrue("missing $key", rule.onAllNodesWithTag("kl-other-app-$key").fetchSemanticsNodes().isNotEmpty())
        }
        assertTrue(rule.onAllNodesWithTag("kl-other-app-meshtastic").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun eachNewSetupScreenStaysBelowStatusBar() {
        val kinds = listOf(
            BridgeKind.TELEGRAM, BridgeKind.MESSENGER, BridgeKind.INSTAGRAM,
            BridgeKind.GOOGLE_MESSAGES, BridgeKind.SLACK, BridgeKind.MESHCORE,
        )
        val current = mutableStateOf(kinds.first())
        rule.setContent {
            val kind by current
            KeylineTheme {
                Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) {
                    // Same padding BridgesFlowScreen puts around every bridged screen.
                    Box(
                        Modifier.fillMaxSize()
                            .systemBarsPadding()
                            .imePadding(),
                    ) {
                        ExtraBridgeSetupScreen(
                            kind = kind,
                            extra = ExtraBridgeState(kind = kind, available = true),
                            state = BridgesUiState(),
                            onBack = {},
                            onEndpointChange = {},
                            onSecretChange = {},
                            onSecondaryChange = {},
                            onTorChange = {},
                            onConnect = {},
                            onUnlink = {},
                        )
                    }
                }
            }
        }
        for (kind in kinds) {
            current.value = kind
            rule.waitForIdle()
            simulateInsets()
            capture("more-setup-" + kind.id)
            checkBelowCutout("setup " + kind.id, "kl-bridge-setup-back", "more-setup-" + kind.id)
        }
    }
}
