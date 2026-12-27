package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", shadows = [ShadowKeystoreSeedWrapper::class])
class Keyline2247MyNumberSwipeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = File("/tmp/keyline-2247-shots").apply { mkdirs() }

    private val wrapper = SoftWrapper()
    private fun client(dir: File, stream: FakeJmpStream = FakeJmpStream()): JmpClient {
        stream.own = "me@example.com/keyline"
        return JmpClient(stream, JmpVault(dir, wrapper), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, { true })
            .also { it.externalKeepAlive = true }
    }

    @Test fun deletedHistoryStaysGoneAfterRestartAndSyncAndKeepsTheNumber() {
        val dir = Files.createTempDirectory("kl2247del").toFile()
        val vault = JmpVault(dir, wrapper)
        vault.saveAccount(JmpAccount("me@example.com", "pw"))
        val a = "+15555550101"
        val b = "+15555550102"
        vault.saveTexts(listOf(
            JmpText("keep", b, false, "still here", 1_000, JmpText.State.RECEIVED),
            JmpText("gone-thread", a, false, "old", 2_000, JmpText.State.RECEIVED),
            JmpText("one", b, false, "remove me", 3_000, JmpText.State.RECEIVED),
        ))
        vault.saveCalls(listOf(
            JmpCallEntry("call-gone", a, JmpCallEntry.Dir.MISSED, 4_000),
            JmpCallEntry("call-keep", b, JmpCallEntry.Dir.IN, 5_000, 12),
        ))
        val stream = FakeJmpStream()
        val c = client(dir, stream)
        c.start()
        assertEquals(3, c.texts.value.size)
        c.deleteThread(c.snapshotThread(a))
        c.deleteText("one", b, false)
        c.deleteCall("call-gone")
        assertEquals(listOf("keep"), c.texts.value.map { it.id })
        assertEquals(listOf("call-keep"), c.callLog.value.map { it.id })
        assertEquals("me@example.com", vault.account()?.jid)
        vault.flush()

        val againStream = FakeJmpStream()
        val again = client(dir, againStream)
        again.start()
        assertEquals(listOf("keep"), again.texts.value.map { it.id })
        assertEquals(listOf("call-keep"), again.callLog.value.map { it.id })
        assertEquals("me@example.com", JmpVault(dir, wrapper).account()?.jid)

        // A sync copy of a deleted text must not bring it back.
        againStream.incoming(a + "@cheogram.com", "old", id = "gone-thread")
        againStream.incoming(b + "@cheogram.com", "remove me", id = "one")
        assertFalse(again.texts.value.any { it.id == "gone-thread" || it.id == "one" })
        // A later text in the deleted conversation still arrives.
        againStream.incoming(a + "@cheogram.com", "new message", id = "later")
        assertTrue(again.texts.value.any { it.id == "later" && it.thread == a })
        assertTrue(again.texts.value.any { it.id == "keep" })
    }

    @Test fun upgradeKeepsExistingHistoryWhenNothingWasDeleted() {
        val dir = Files.createTempDirectory("kl2247up").toFile()
        val vault = JmpVault(dir, wrapper)
        vault.saveAccount(JmpAccount("me@example.com", "pw"))
        vault.saveTexts(listOf(JmpText("t1", "+15555550101", false, "hello", 10, JmpText.State.RECEIVED)))
        vault.saveCalls(listOf(JmpCallEntry("c1", "+15555550101", JmpCallEntry.Dir.OUT, 20, 5)))
        vault.flush()
        val c = client(dir)
        assertEquals(listOf("t1"), c.texts.value.map { it.id })
        assertEquals(listOf("c1"), c.callLog.value.map { it.id })
        assertTrue(vault.hidden().isEmpty())
    }

    private fun tabs(tab: PhoneTab, preview: SwipeToDismissBoxValue? = null, deletedThreads: MutableList<String> = mutableListOf(), deletedCalls: MutableList<String> = mutableListOf(), opened: MutableList<String> = mutableListOf()) {
        rule.setContent {
            KeylineTheme {
                CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                    Box(Modifier.fillMaxSize()) {
                        PhoneLinkTabsScreen(
                            tab, {}, {}, JmpClient.Status.ONLINE, TabsFixture.oneLine, {}, "(555) 010-0101", false, {},
                            TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 1, 2,
                            onOpenThread = { opened += it }, onCall = {},
                            onDeleteThread = { deletedThreads += it.thread }, onDeleteCall = { deletedCalls += it },
                            onCallsViewed = {}, chooseContact = null,
                            setup = {},
                            swipePreview = preview,
                        )
                    }
                }
            }
        }
    }

    private fun action(tag: String, label: String) {
        val node = rule.onAllNodesWithTag(tag).onFirst()
        val actions = node.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val hit = actions.first { it.label == label }
        rule.runOnUiThread { hit.action() }
        rule.waitForIdle()
    }

    @Test fun swipeLeftAsksBeforeDeletingAConversationAndSwipeRightOpensReply() {
        val deleted = mutableListOf<String>()
        val opened = mutableListOf<String>()
        tabs(PhoneTab.TEXTS, deletedThreads = deleted, opened = opened)
        action("kl-chat-swipe", "Delete")
        rule.onNodeWithText("Delete this conversation?").assertIsDisplayed()
        assertTrue(deleted.isEmpty())
        rule.onNodeWithTag("kl-phone-delete-cancel").performClick()
        assertTrue(deleted.isEmpty())
        action("kl-chat-swipe", "Delete")
        rule.onNodeWithTag("kl-phone-delete-confirm").performClick()
        assertEquals(1, deleted.size)
        action("kl-chat-swipe", "Reply")
        assertEquals(1, opened.size)
    }

    @Test fun swipeLeftAsksBeforeDeletingACallAndSwipeRightOpensAText() {
        val deleted = mutableListOf<String>()
        val opened = mutableListOf<String>()
        tabs(PhoneTab.CALLS, deletedCalls = deleted, opened = opened)
        action("kl-phone-history-swipe", "Delete")
        rule.onNodeWithText("Delete this call?").assertIsDisplayed()
        assertTrue(deleted.isEmpty())
        rule.onNodeWithTag("kl-phone-delete-confirm").performClick()
        assertEquals(1, deleted.size)
        action("kl-phone-history-swipe", "Reply")
        assertEquals(1, opened.size)
    }

    @Test fun swipeOnOneTextAsksBeforeDeletingIt() {
        val deleted = mutableListOf<String>()
        rule.setContent {
            KeylineTheme {
                JmpThreadScreen("+15555550101", TabsFixture.texts, JmpClient.Status.ONLINE, {}, {}, {}, onDeleteText = { deleted += it.id })
            }
        }
        action("kl-phone-history-swipe", "Delete")
        rule.onNodeWithText("Delete this text?").assertIsDisplayed()
        assertTrue(deleted.isEmpty())
        rule.onNodeWithTag("kl-phone-delete-confirm").performClick()
        assertEquals(1, deleted.size)
        action("kl-phone-history-swipe", "Reply")
        assertEquals(1, deleted.size)
    }

    private val d get() = rule.activity.resources.displayMetrics.density
    private val status get() = (48 * d).toInt()
    private val cutout get() = (64 * d).toInt()

    private fun simulateInsets() {
        val wi = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, status, 0, 0))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout(), androidx.core.graphics.Insets.of(0, cutout, 0, 0))
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (24 * d).toInt()))
            .build()
        rule.runOnUiThread {
            fun walk(v: android.view.View) {
                if (v.javaClass.name.contains("AndroidComposeView")) androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, wi)
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            androidx.core.view.ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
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
        c.drawLine(0f, status.toFloat(), bmp.width.toFloat(), status.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.argb(120, 255, 80, 80); strokeWidth = 2f })
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(out, name).length() > 0)
    }

    @Test fun swipeScreenshotsStayBelowTheStatusBar() {
        tabs(PhoneTab.TEXTS, preview = SwipeToDismissBoxValue.StartToEnd)
        simulateInsets()
        val top = rule.onNodeWithTag("kl-pt-screen").fetchSemanticsNode().boundsInRoot.top
        assertTrue("My Number overlaps status bar: $top", top >= status - 1)
        insetShot("2247-my-number-swipe-right-reply.png")
    }

    @Test fun swipeLeftScreenshot() {
        tabs(PhoneTab.TEXTS, preview = SwipeToDismissBoxValue.EndToStart)
        simulateInsets()
        insetShot("2247-my-number-swipe-left-delete.png")
    }

    @Test fun callSwipeScreenshots() {
        tabs(PhoneTab.CALLS, preview = SwipeToDismissBoxValue.EndToStart)
        simulateInsets()
        insetShot("2247-my-number-call-swipe-left-delete.png")
    }

    @Test fun callSwipeRightScreenshot() {
        tabs(PhoneTab.CALLS, preview = SwipeToDismissBoxValue.StartToEnd)
        simulateInsets()
        insetShot("2247-my-number-call-swipe-right-reply.png")
    }

    @Test fun deletingOneTextDoesNotDeleteSameIdInAnotherConversationOrDirection() {
        val dir = Files.createTempDirectory("kl2247collide").toFile()
        val vault = JmpVault(dir, wrapper)
        vault.saveAccount(JmpAccount("me@example.com", "pw"))
        val a = "+15555550101"
        val b = "+15555550102"
        vault.saveTexts(listOf(
            JmpText("same", a, false, "in a", 1_000, JmpText.State.RECEIVED),
            JmpText("same", a, true, "out a", 1_100, JmpText.State.SENT),
            JmpText("same", b, false, "in b", 1_200, JmpText.State.RECEIVED),
        ))
        vault.flush()
        val c = client(dir)
        assertEquals(3, c.texts.value.size)
        c.deleteText("same", a, false)
        assertEquals(listOf("in b", "out a"), c.texts.value.map { it.body }.sorted())
        vault.flush()

        val stream = FakeJmpStream()
        val again = client(dir, stream)
        again.start()
        assertEquals(listOf("in b", "out a"), again.texts.value.map { it.body }.sorted())
        stream.incoming(a + "@cheogram.com", "in a", id = "same")
        assertFalse(again.texts.value.any { it.thread == a && !it.out && it.id == "same" })
        assertTrue(again.texts.value.any { it.thread == a && it.out && it.id == "same" })
        assertTrue(again.texts.value.any { it.thread == b && !it.out && it.id == "same" })
        assertEquals("me@example.com", JmpVault(dir, wrapper).account()?.jid)
    }

    @Test fun conversationDeleteKeepsTextsThatArrivedAfterConfirmationOpened() {
        val dir = Files.createTempDirectory("kl2247snap").toFile()
        val vault = JmpVault(dir, wrapper)
        vault.saveAccount(JmpAccount("me@example.com", "pw"))
        val a = "+15555550101"
        val b = "+15555550102"
        vault.saveTexts(listOf(
            JmpText("old", a, false, "before", 2_000, JmpText.State.RECEIVED),
            JmpText("keep-b", b, false, "other chat", 2_100, JmpText.State.RECEIVED),
        ))
        vault.flush()
        val stream = FakeJmpStream()
        val c = client(dir, stream)
        c.start()
        val snapshot = c.snapshotThread(a)
        stream.incoming(a + "@cheogram.com", "arrived while confirming", id = "later")
        assertTrue(c.texts.value.any { it.id == "later" })
        c.deleteThread(snapshot)
        assertFalse(c.texts.value.any { it.id == "old" })
        assertTrue(c.texts.value.any { it.id == "later" && it.body == "arrived while confirming" })
        assertTrue(c.texts.value.any { it.id == "keep-b" })
        vault.flush()

        val stream2 = FakeJmpStream()
        val again = client(dir, stream2)
        again.start()
        assertFalse(again.texts.value.any { it.id == "old" })
        assertTrue(again.texts.value.any { it.id == "later" })
        stream2.incoming(a + "@cheogram.com", "before", id = "old")
        assertFalse(again.texts.value.any { it.id == "old" })
        assertTrue(again.texts.value.any { it.id == "later" })
    }

    @Test fun conversationDeleteDoesNotHideSameIdInAnotherConversation() {
        val dir = Files.createTempDirectory("kl2247threadcollide").toFile()
        val vault = JmpVault(dir, wrapper)
        vault.saveAccount(JmpAccount("me@example.com", "pw"))
        val a = "+15555550101"
        val b = "+15555550102"
        vault.saveTexts(listOf(
            JmpText("same", a, false, "delete me", 3_000, JmpText.State.RECEIVED),
            JmpText("same", b, false, "keep me", 3_100, JmpText.State.RECEIVED),
            JmpText("same", a, true, "outgoing same id", 3_200, JmpText.State.SENT),
        ))
        vault.flush()
        val c = client(dir)
        c.deleteThread(c.snapshotThread(a))
        assertEquals(listOf("keep me"), c.texts.value.map { it.body })
        vault.flush()
        val stream = FakeJmpStream()
        val again = client(dir, stream)
        again.start()
        assertEquals(listOf("keep me"), again.texts.value.map { it.body })
        stream.incoming(b + "@cheogram.com", "keep me", id = "same")
        assertTrue(again.texts.value.any { it.thread == b && it.id == "same" })
        stream.incoming(a + "@cheogram.com", "delete me", id = "same")
        assertFalse(again.texts.value.any { it.thread == a && !it.out && it.id == "same" })
    }

}

