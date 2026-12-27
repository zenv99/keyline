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
        shot("2247-main-chats-other-apps.png")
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
        rule.waitForIdle()
        val views = android.view.inspector.WindowInspector.getGlobalWindowViews()
        val view = views.lastOrNull { it.width > 0 && it.height > 0 } ?: rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        File(out, "2247-other-apps-screen.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(out, "2247-other-apps-screen.png").length() > 0)
        File(out, "2247-window-count.txt").writeText(views.size.toString() + " " + view.width + "x" + view.height)
        rule.onNodeWithTag("kl-other-apps-back").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-other-apps-row").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-other-apps-screen").assertDoesNotExist()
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
