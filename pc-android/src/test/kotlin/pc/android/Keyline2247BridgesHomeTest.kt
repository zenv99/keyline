package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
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

    private fun row(id: String, title: String, label: String, unread: Int, sort: Long) =
        ChatRowUi(id, title, "hi", "1:00", unread, platformLabel = label, sortMs = sort)

    @Test fun combinedListKeepsPlatformsSeparateAndFilters() {
        val keyline = listOf(row("k1", "Alex", "", 1, 30))
        val bridges = listOf(
            row(bridgeRowId(AddContactPlatform.WHATSAPP, "a", "1"), "Sam", "WhatsApp", 2, 40),
            row(bridgeRowId(AddContactPlatform.SIGNAL, "b", "1"), "Jordan", "Signal", 2, 20),
            row(meshRowId("mesh-ch-0"), "LongFast", "Meshtastic", 1, 10),
        )
        val combined = combineChatRows(keyline, bridges, labelKeyline = true)
        assertEquals(listOf("Sam", "Alex", "Jordan", "LongFast"), combined.map { it.title })
        assertEquals("KeyLine", combined.first { it.id == "k1" }.platformLabel)
        assertEquals(4, combined.size)
        assertEquals(listOf("Alex"), filterCombined(combined, ChatFilter.KEYLINE).map { it.title })
        assertEquals(listOf("Sam"), filterCombined(combined, ChatFilter.WHATSAPP).map { it.title })
        assertEquals(listOf("Jordan"), filterCombined(combined, ChatFilter.SIGNAL).map { it.title })
        assertEquals(6, unreadTotal(combined))
        assertEquals(listOf("LongFast"), filterCombined(combined, ChatFilter.MESHTASTIC).map { it.title })
        assertEquals("mesh-ch-0", parseMeshRowId(meshRowId("mesh-ch-0")))
        val parsed = parseBridgeRowId(bridges[0].id)!!
        assertEquals(AddContactPlatform.WHATSAPP, parsed.first)
        assertEquals("a", parsed.second)
        assertEquals("1", parsed.third)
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

    @Test fun chatsScreenShowsConnectOtherAppsBeforeAnyBridge() {
        rule.setContent {
            KeylineTheme {
                Surface(Modifier.fillMaxSize(), color = KeylineColors.Obsidian) {
                    CombinedHomeChats(
                        keylineRows = listOf(ChatRowUi("k1", "Alex", "See you tonight", "6:10", 1)),
                        query = "",
                        onOpenKeyline = {},
                    )
                }
            }
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("kl-connect-other-apps").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-connect-other-apps").assertIsDisplayed()
        rule.onNodeWithText("Connect other apps").assertIsDisplayed()
        rule.onNodeWithText("WhatsApp").assertIsDisplayed()
        rule.onNodeWithText("Signal").assertIsDisplayed()
        rule.onNodeWithText("iMessage").assertIsDisplayed()
        rule.onNodeWithTag("kl-connect-btn-whatsapp").assertIsDisplayed()
        rule.onNodeWithText("Meshtastic").assertIsDisplayed()
        rule.onNodeWithTag("kl-connect-btn-meshtastic").assertIsDisplayed()
        rule.onNodeWithText("Alex").assertIsDisplayed()
        rule.onNodeWithTag("kl-bridges-manage").assertDoesNotExist()
    }

    @Test fun connectCardScreenshotShowsMeshtastic() {
        chatsScreenShowsConnectOtherAppsBeforeAnyBridge()
        val out = File("/tmp/keyline-2247-shots").apply { mkdirs() }
        val view = rule.activity.window.decorView
        val shot = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(shot))
        File(out, "2247-chats-connect-meshtastic.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(out, "2247-chats-connect-meshtastic.png").length() > 0)
    }

    @Test fun settingsNoLongerListsBridges() {
        val src = java.io.File("src/main/kotlin/pc/android/home/KeylineTabs.kt").takeIf { it.exists() }
            ?: java.io.File("pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt")
        assertFalse(src.readText().contains("kl-set-bridges"))
    }
}
