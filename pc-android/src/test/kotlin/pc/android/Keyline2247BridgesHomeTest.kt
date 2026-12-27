package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
class Keyline2247BridgesHomeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("/tmp/keyline-2247-shots").apply { mkdirs() }

    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(out, name).length() > 0)
    }

    private val sampleApps = listOf(
        OtherAppLine("whatsapp", "WhatsApp", "Sam: Are we still on?", 2, true),
        OtherAppLine("signal", "Signal", "Jordan: Sent you the photo", 2, true),
        OtherAppLine("imessage", "iMessage", "Taylor: Call me later", 0, true),
        OtherAppLine("meshtastic", "Meshtastic", "Radio chats", 0, true),
    )

    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()
    private val cutout get() = (64 * d).toInt()
    private val nav get() = (24 * d).toInt()

    private fun simulateInsets() {
        val wi = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, status, 0, 0))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(0, cutout, 0, 0))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, nav))
            .build()
        rule.runOnUiThread {
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(rule.activity.window.decorView)
        }
        rule.waitForIdle()
    }

    private fun insetShot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        c.drawCircle(bmp.width / 2f, cutout / 2f, cutout / 2f - 4f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK })
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(120, 255, 80, 80); strokeWidth = 2f })
        c.drawLine(0f, cutout.toFloat(), bmp.width.toFloat(), cutout.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(160, 255, 200, 0); strokeWidth = 2f })
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(out, name).length() > 0)
    }

    private fun headerTop(tag: String): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1] + rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    }

    private fun home() = rule.setContent {
        KeylineTheme {
            Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) {
                var tab by remember { mutableStateOf(HomeTab.CHATS) }
                var q by remember { mutableStateOf("") }
                KeylineHomeScreen(
                    KeylineSamples.me, tab, { tab = it }, q, { q = it }, onProfile = {}, onNewAction = {},
                    chats = { query ->
                        CombinedHomeChats(
                            keylineRows = listOf(
                                ChatRowUi("k1", "Alex", "See you tonight", "6:10", 1),
                                ChatRowUi("k2", "Casey", "Sounds good", "5:42"),
                            ),
                            query = query,
                            onOpenKeyline = {},
                            sampleOtherApps = sampleApps,
                        )
                    },
                    calls = { CallsTab(KeylineSamples.calls, KeylineSamples.contacts, it) { _, _ -> } },
                    numbers = { NumbersTab() },
                    contacts = { ContactsTab(KeylineSamples.contacts, it) },
                    settings = {},
                )
            }
        }
    }

    @Test fun mainChatsShowsOtherAppsRowAndKeylineChatsOnly() {
        home()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-row").assertIsDisplayed()
        rule.onNodeWithText("Other apps").assertIsDisplayed()
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithText("Casey").assertIsDisplayed()
        rule.onNodeWithTag("kl-connect-other-apps").assertDoesNotExist()
        rule.onNodeWithTag("kl-bridges-manage").assertDoesNotExist()
        rule.onNodeWithTag("kl-meshtastic-home").assertDoesNotExist()
        rule.onNodeWithTag("kl-chat-filters").assertDoesNotExist()
        simulateInsets()
        insetShot("2247-main-chats-other-apps.png")
        val top = headerTop("kl-topbar")
        assertTrue("main chats header overlaps status bar or cutout: $top < $cutout", top >= cutout - 1)
        rule.onNodeWithTag("kl-other-apps-unread", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
        insetShot("2247-main-chats-other-apps.png")
    }

    @Test fun otherAppsScreenListsPlatformsAndMeshtastic() {
        home()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-row").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-screen").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-back").assertIsDisplayed()
        rule.onNodeWithText("WhatsApp").assertIsDisplayed()
        rule.onNodeWithText("Signal").assertIsDisplayed()
        rule.onNodeWithText("iMessage").assertIsDisplayed()
        rule.onNodeWithText("Meshtastic").assertIsDisplayed()
        rule.onNodeWithText("Other apps are not as secure as KeyLine.").assertIsDisplayed()
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
        rule.onNodeWithText("Sam: Are we still on?").assertIsDisplayed()
        rule.onNodeWithTag("kl-other-app-unread-whatsapp", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("kl-other-app-unread-signal", useUnmergedTree = true).assertIsDisplayed()
        simulateInsets()
        val backTop = headerTop("kl-other-apps-back")
        assertTrue("Other apps back overlaps status bar or cutout: $backTop < $cutout", backTop >= cutout - 1)
        // Double padding would push the header down by about another status bar plus cutout.
        assertTrue("Other apps header has extra top padding: $backTop", backTop < cutout + 80 * d)
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
        insetShot("2247-other-apps-screen.png")
        rule.onNodeWithTag("kl-other-apps-back").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-screen").assertDoesNotExist()
    }

    @Test fun systemBackReturnsFromOtherAppsToMainChats() {
        home()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-row").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-screen").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-screen").assertDoesNotExist()
        rule.onNodeWithTag("kl-bottom-nav").assertIsDisplayed()
    }

    @Test fun unreadClearsOnlyWhenThatChatIsOpened() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals(0, BridgeReadMarks.unread(ctx, "acc", "chat-a", listOf(10L, 20L)))
        assertEquals(1, BridgeReadMarks.unread(ctx, "acc", "chat-a", listOf(10L, 20L, 30L)))
        assertEquals(0, BridgeReadMarks.unread(ctx, "acc", "chat-b", listOf(5L)))
        BridgeReadMarks.markRead(ctx, "acc", "chat-a", 30L)
        assertEquals(0, BridgeReadMarks.unread(ctx, "acc", "chat-a", listOf(10L, 20L, 30L)))
        assertEquals(1, BridgeReadMarks.unread(ctx, "acc", "chat-b", listOf(5L, 9_000_000_000_000L)))
    }

    @Test fun settingsNoLongerListsBridges() {
        val src = File("src/main/kotlin/pc/android/home/KeylineTabs.kt").takeIf { it.exists() }
            ?: File("pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt")
        assertFalse(src.readText().contains("kl-set-bridges"))
    }
}
