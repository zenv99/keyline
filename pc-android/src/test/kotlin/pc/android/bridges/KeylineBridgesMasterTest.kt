package pc.android.bridges

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import pc.android.bridges.ui.BridgesAllMessagesCopy
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesFlowScreen
import pc.android.bridges.ui.BridgesRoute
import pc.android.bridges.ui.BridgesUiState
import pc.android.bridges.ui.ExtraBridgeState
import pc.android.bridges.ui.bridgeChatTimeLabel
import pc.android.bridges.ui.mergedBridgeChats
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import java.util.Locale

/**
 * 2.2.55 All messages: chats from every connected bridge in one list, newest first, with the bridge logo and name,
 * filter chips, opening a chat and coming back to the same list, the empty state, and status-bar clearance.
 * Screenshots go to KEYLINE_SCREENSHOT_DIR as bridges-master-*.png when that is set.
 */
abstract class KeylineBridgesMasterBase {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun simulateStatusBar() {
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

    private fun originY(): Float {
        val loc = IntArray(2)
        rule.runOnUiThread { rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationInWindow(loc) }
        return loc[1].toFloat()
    }

    private fun capture(name: String) {
        if (out == null) return
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14 * d }
        c.drawRect(0f, 0f, bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.rgb(18, 20, 26) })
        c.drawText("9:41", 16 * d, status * 0.68f, paint)
        c.drawText("100%", bmp.width - 50 * d, status * 0.68f, paint)
        val edge = android.graphics.Paint().apply { color = android.graphics.Color.argb(140, 255, 80, 80); strokeWidth = 2f }
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), edge)
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertBelowStatusBar(tag: String) {
        val top = originY() + rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
        assertTrue("$tag overlaps the status bar (top $top < $status)", top >= status - 1)
    }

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

    private val now = System.currentTimeMillis()
    private val hour = 60L * 60 * 1000

    private lateinit var ctrl: BridgesController

    private fun chat(kind: BridgeKind, acc: String, id: String, title: String, preview: String, agoH: Long, unread: Int = 0) =
        BridgeChat(id, acc, kind, title, title, preview, now - agoH * hour, unread, false)

    /** Linked iMessage + WhatsApp + Signal with chats at mixed times. Slack is linked too when [slack]. */
    private fun rig(linked: Boolean = true, slack: Boolean = false): BridgesController {
        val dir = Files.createTempDirectory("kl-master").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 3 }))
        if (linked) {
            store.saveAccount(BridgeAccount("im-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "iMessage", "mac", false), "s")
            store.saveChats("im-1", listOf(
                chat(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-1", "im-sam", "Sam", "See you at 6", 2, 1),
                chat(BridgeKind.IMESSAGE_BLUEBUBBLES, "im-1", "im-mom", "Mom", "Call me when you land", 30),
            ))
            store.saveMessages("im-1", "im-sam", listOf(BridgeMessage("m1", "im-sam", "im-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Sam", "See you at 6", now - 2 * hour, isFromMe = false)))
            store.saveAccount(BridgeAccount("wa-1", BridgeKind.WHATSAPP, "WhatsApp", "linked", true), "")
            store.saveChats("wa-1", listOf(
                chat(BridgeKind.WHATSAPP, "wa-1", "wa-ana", "Ana", "Photo from the trip", 1, 3),
                chat(BridgeKind.WHATSAPP, "wa-1", "wa-work", "Work group", "Meeting moved to 3", 50),
            ))
            store.saveMessages("wa-1", "wa-ana", listOf(BridgeMessage("w1", "wa-ana", "wa-1", BridgeKind.WHATSAPP, "Ana", "Photo from the trip", now - hour, isFromMe = false)))
            store.saveAccount(BridgeAccount("sig-1", BridgeKind.SIGNAL, "Signal", "linked", false), "")
            store.saveChats("sig-1", listOf(
                chat(BridgeKind.SIGNAL, "sig-1", "sig-lee", "Lee", "Thanks!", 5),
            ))
            if (slack) {
                store.saveAccount(BridgeAccount("slack-1", BridgeKind.SLACK, "Slack", "team", false), "")
                store.saveChats("slack-1", listOf(chat(BridgeKind.SLACK, "slack-1", "sl-gen", "general", "Stand-up notes", 3, 2)))
            }
        }
        val c = BridgesController(
            store = store,
            blueBubbles = Noop(BridgeKind.IMESSAGE_BLUEBUBBLES),
            slack = if (slack) Noop(BridgeKind.SLACK) else null,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
        )
        c.loadSaved()
        return c
    }

    private fun show(c: BridgesController) {
        ctrl = c
        rule.setContent { BridgesFlowScreen(controller = c, onClose = {}) }
        rule.waitForIdle()
        simulateStatusBar()
    }

    private val suffix: String get() = RuntimeEnvironment.getQualifiers().let { q ->
        (if (q.contains("notnight")) "light" else "dark") + "-" + (if (q.contains("w320")) "w320" else "w411")
    }

    @Test fun merge_sorts_all_connected_bridges_newest_first() {
        val s = rig(slack = true).ui.value
        val merged = mergedBridgeChats(s)
        assertEquals(listOf("Ana", "Sam", "general", "Lee", "Mom", "Work group"), merged.map { it.title })
        assertEquals(listOf("Ana", "Work group"), mergedBridgeChats(s, BridgeKind.WHATSAPP).map { it.title })
        // A bridge that is not linked never adds chats.
        val none = BridgesUiState(whatsappChats = listOf(chat(BridgeKind.WHATSAPP, "x", "a", "A", "", 1)))
        assertTrue(mergedBridgeChats(none).isEmpty())
    }

    @Test fun time_labels_are_short() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 31, 15, 4, 0) }
        val n = cal.timeInMillis
        assertTrue(bridgeChatTimeLabel(n - 60_000, n, Locale.US).contains(":"))
        assertEquals("Tue", bridgeChatTimeLabel(n - 2 * 24 * hour, n, Locale.US))
        assertEquals("", bridgeChatTimeLabel(0, n, Locale.US))
    }

    @Test fun hub_entry_opens_all_messages_and_rows_show_platform() {
        show(rig(slack = true))
        rule.onNodeWithTag("kl-bridges-hub-privacy-note").assertTextContains(BridgesCopy.HUB_PRIVACY_NOTE)
        rule.onNodeWithTag("kl-bridges-all-messages-entry").assertIsDisplayed()
        assertBelowStatusBar("kl-bridges-back")
        capture("bridges-master-hub-$suffix")
        rule.onNodeWithTag("kl-bridges-all-messages-entry").performClick()
        rule.waitForIdle()
        assertEquals(BridgesRoute.AllMessages, ctrl.ui.value.route)
        rule.onNodeWithTag("kl-bridges-all-privacy-note").assertTextContains(BridgesCopy.HUB_PRIVACY_NOTE)
        // Newest first on screen: Ana (WhatsApp) above Sam (iMessage).
        val ana = rule.onNodeWithTag("kl-bridges-all-chat-whatsapp-wa-ana").fetchSemanticsNode().boundsInRoot.top
        val sam = rule.onNodeWithTag("kl-bridges-all-chat-imessage_bluebubbles-im-sam").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Ana should be above Sam", ana < sam)
        listOf(
            "whatsapp-wa-ana" to "whatsapp",
            "imessage_bluebubbles-im-sam" to "imessage_bluebubbles",
            "signal-sig-lee" to "signal",
            "slack-sl-gen" to "slack",
        ).forEach { (row, kind) ->
            rule.onNodeWithTag("kl-bridges-all-platform-$row", useUnmergedTree = true).assertExists()
            assertTrue("logo missing for $kind", rule.onAllNodesWithTag("kl-bridge-logo-$kind", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        rule.onNodeWithTag("kl-bridges-all-platform-whatsapp-wa-ana", useUnmergedTree = true).assertExists()
        rule.onAllNodes(androidx.compose.ui.test.hasText("WhatsApp") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("kl-bridges-all-platform-whatsapp-wa-ana")), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("WhatsApp label missing", it.isNotEmpty()) }
        rule.onNodeWithTag("kl-bridges-all-platform-slack-sl-gen", useUnmergedTree = true).assertExists()
        rule.onAllNodes(androidx.compose.ui.test.hasText("Slack") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("kl-bridges-all-platform-slack-sl-gen")), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("Slack label missing", it.isNotEmpty()) }
        rule.onAllNodes(androidx.compose.ui.test.hasText("3") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("kl-bridges-all-unread-whatsapp-wa-ana")), useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("unread 3 missing", it.isNotEmpty()) }
        rule.onNodeWithTag("kl-bridges-all-time-whatsapp-wa-ana", useUnmergedTree = true).assertExists()
        assertBelowStatusBar("kl-bridges-all-back")
        capture("bridges-master-all-$suffix")
    }

    @Test fun filter_chips_all_and_single_bridge() {
        show(rig())
        rule.onNodeWithTag("kl-bridges-all-messages-entry").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-all-filter-all").assertExists()
        rule.onNodeWithTag("kl-bridges-all-filter-signal").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(BridgeKind.SIGNAL, ctrl.ui.value.allMessagesFilter)
        rule.onNodeWithTag("kl-bridges-all-chat-signal-sig-lee").assertExists()
        assertTrue(!has("kl-bridges-all-chat-whatsapp-wa-ana"))
        assertTrue(!has("kl-bridges-all-chat-imessage_bluebubbles-im-sam"))
        capture("bridges-master-filter-signal-$suffix")
        rule.onNodeWithTag("kl-bridges-all-filters").performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(10f, centerY), end = androidx.compose.ui.geometry.Offset(width - 10f, centerY)) }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-all-filter-all").performClick()
        rule.waitForIdle()
        assertEquals(null, ctrl.ui.value.allMessagesFilter)
        repeat(3) { rule.onNodeWithTag("kl-bridges-all-messages").performTouchInput { swipe(start = androidx.compose.ui.geometry.Offset(centerX, height * 0.6f), end = androidx.compose.ui.geometry.Offset(centerX, height * 0.95f)) } }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-all-chat-whatsapp-wa-ana").assertExists()
        rule.onNodeWithTag("kl-bridges-all-chat-imessage_bluebubbles-im-sam").performScrollTo().assertExists()
    }

    @Test fun tap_row_opens_that_bridge_chat_and_back_returns_to_all_messages() {
        show(rig())
        rule.onNodeWithTag("kl-bridges-all-messages-entry").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-all-chat-whatsapp-wa-ana").performClick()
        rule.waitForIdle()
        assertEquals(BridgesRoute.Conversation("wa-ana"), ctrl.ui.value.route)
        assertEquals(BridgeKind.WHATSAPP, ctrl.ui.value.activeKind)
        rule.onNodeWithTag("kl-bridges-conversation").assertExists()
        rule.onNodeWithTag("kl-bridges-conv-badge").assertExists()
        capture("bridges-master-chat-$suffix")
        // System back and the arrow both go through navigateBack.
        rule.runOnUiThread { ctrl.navigateBack() }
        rule.waitForIdle()
        assertEquals(BridgesRoute.AllMessages, ctrl.ui.value.route)
        rule.onNodeWithTag("kl-bridges-all-messages").assertExists()

        rule.onNodeWithTag("kl-bridges-all-chat-signal-sig-lee").performClick()
        rule.waitForIdle()
        assertEquals(BridgeKind.SIGNAL, ctrl.ui.value.activeKind)
        rule.onNodeWithTag("kl-bridges-conv-back").performClick()
        rule.waitForIdle()
        assertEquals(BridgesRoute.AllMessages, ctrl.ui.value.route)
        rule.onNodeWithTag("kl-bridges-all-back").performClick()
        rule.waitForIdle()
        assertEquals(BridgesRoute.Hub, ctrl.ui.value.route)

        // A chat opened from a bridge's own list still goes back to that list.
        ctrl.openWhatsAppCard()
        ctrl.openChat("wa-ana")
        assertTrue(ctrl.navigateBack())
        assertEquals(BridgesRoute.ChatList, ctrl.ui.value.route)
    }

    @Test fun empty_state_when_no_bridge_is_connected() {
        show(rig(linked = false))
        rule.onNodeWithTag("kl-bridges-all-messages-entry").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("kl-bridges-all-empty").assertTextContains(BridgesAllMessagesCopy.EMPTY_NONE)
        assertTrue(!has("kl-bridges-all-filters"))
        assertBelowStatusBar("kl-bridges-all-back")
        capture("bridges-master-empty-$suffix")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBridgesMasterDarkW411Test : KeylineBridgesMasterBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-notnight-xxhdpi")
class KeylineBridgesMasterLightW411Test : KeylineBridgesMasterBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h700dp-night-xhdpi")
class KeylineBridgesMasterDarkW320Test : KeylineBridgesMasterBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h700dp-notnight-xhdpi")
class KeylineBridgesMasterLightW320Test : KeylineBridgesMasterBase()
