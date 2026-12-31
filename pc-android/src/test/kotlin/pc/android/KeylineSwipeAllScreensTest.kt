package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*

/**
 * Firmer swipe on every screen: half the row width, no flings, no mostly-vertical drags,
 * one short tick each time the drag crosses the trigger point, and delete always asks first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineSwipeAllScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var deleted = 0
    private var replied = 0
    private var density = 1f
    private val ticks = mutableListOf<HapticFeedbackType>()
    private val recorder = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { ticks += hapticFeedbackType }
    }

    private enum class Screen(val tag: String) {
        CHAT_LIST("kl-chat-swipe"),
        CALLS_TAB("kl-call-swipe"),
        MY_NUMBER_TEXTS("kl-chat-swipe"),
        MY_NUMBER_CALLS("kl-phone-history-swipe"),
        MY_NUMBER_THREAD("kl-phone-history-swipe"),
        NUMBERS_LIST("kl-order-row-KN-7QH2M9XA"),
    }

    private val screenShown = mutableStateOf(Screen.CHAT_LIST)
    private var contentSet = false

    private fun show(screen: Screen) {
        deleted = 0; replied = 0; ticks.clear()
        screenShown.value = screen
        if (contentSet) { rule.waitForIdle(); return }
        contentSet = true
        showContent()
    }

    private fun showContent() {
        rule.setContent {
            density = LocalDensity.current.density
            CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                KeylineTheme {
                    Box(Modifier.fillMaxSize()) {
                        when (screenShown.value) {
                            Screen.CHAT_LIST -> ChatRowsList(
                                listOf(ChatRowUi("1", "Ava", "Hello", "09:12")), "", onOpen = {},
                                onDelete = { deleted++ }, onReply = { replied++ })
                            Screen.CALLS_TAB -> CallsTab(
                                listOf(CallRowUi("a", 1, "Ava", "09:05", CallDir.OUT, false, pc.security.BadgeState.SECURE)),
                                emptyList(), "",
                                onDelete = { deleted++ }, onReply = { replied++ }) { _, _ -> }
                            Screen.MY_NUMBER_TEXTS, Screen.MY_NUMBER_CALLS -> CompositionLocalProvider(LocalContactNames provides TabsFixture.names) {
                                PhoneLinkTabsScreen(
                                    if (screenShown.value == Screen.MY_NUMBER_TEXTS) PhoneTab.TEXTS else PhoneTab.CALLS,
                                    {}, {}, JmpClient.Status.ONLINE, TabsFixture.oneLine, {}, "(555) 010-0101", false, {},
                                    TabsFixture.texts, TabsFixture.marks, TabsFixture.calls, 1, 2,
                                    onOpenThread = { replied++ }, onCall = {},
                                    onDeleteThread = { deleted++ }, onDeleteCall = { deleted++ },
                                    onCallsViewed = {}, chooseContact = null, setup = {},
                                )
                            }
                            Screen.MY_NUMBER_THREAD -> JmpThreadScreen(
                                "+15555550101", TabsFixture.texts, JmpClient.Status.ONLINE, {}, {}, {},
                                onDeleteText = { deleted++ })
                            Screen.NUMBERS_LIST -> NumberOrdersCard(
                                listOf(pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0)),
                                onBurn = { deleted++ })
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun node(screen: Screen) = rule.onAllNodesWithTag(screen.tag, useUnmergedTree = true).onFirst()

    /** Slow drag by a fraction of the row width. Negative = to the left. */
    private fun drag(screen: Screen, fraction: Float, dyFractionOfDx: Float = 0f, fast: Boolean = false, release: Boolean = true, verticalFirst: Boolean = false) {
        node(screen).performTouchInput {
            val w = width.toFloat()
            val dx = fraction * w
            val start = Offset(if (fraction < 0) w * 0.9f else w * 0.1f, centerY)
            down(start)
            var base = start
            if (verticalFirst) {
                for (i in 1..5) { updatePointerTo(0, start + Offset(0f, -12f * density * i)); move(delayMillis = 30) }
                base = start + Offset(0f, -60f * density)
            }
            val steps = if (fast) 2 else 16
            for (i in 1..steps) {
                updatePointerTo(0, base + Offset(dx * i / steps, dx * dyFractionOfDx * i / steps))
                move(delayMillis = if (fast) 4 else 40)
            }
            if (release) up()
        }
        rule.waitForIdle()
    }

    private fun confirmShown(): Boolean =
        listOf("Delete this call?", "Delete this conversation?", "Delete this text?", "Delete chat?").any {
            rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
        } || rule.onAllNodesWithTag("kl-burn-dialog").fetchSemanticsNodes().isNotEmpty()

    private fun checkScreen(screen: Screen, deleteAsksFirst: Boolean) {
        show(screen)
        // Below half the width: nothing.
        drag(screen, -0.3f)
        drag(screen, 0.3f)
        drag(screen, -0.45f)
        drag(screen, 0.45f)
        // Fling: fast but short.
        drag(screen, -0.35f, fast = true)
        drag(screen, 0.35f, fast = true)
        // Mostly vertical.
        drag(screen, -0.8f, dyFractionOfDx = 0.8f)
        drag(screen, 0.8f, dyFractionOfDx = -0.8f)
        // Starts as a scroll, then goes sideways.
        drag(screen, -0.8f, verticalFirst = true)
        assertEquals("$screen delete before threshold", 0, deleted)
        assertEquals("$screen reply before threshold", 0, replied)
        assertFalse("$screen confirm before threshold", confirmShown())
        assertTrue("$screen no tick before threshold: $ticks", ticks.isEmpty())

        // Past half the width to the left: delete, but only after asking.
        drag(screen, -0.8f)
        assertEquals("$screen haptic on delete swipe", listOf(HapticFeedbackType.LongPress), ticks)
        if (deleteAsksFirst) {
            assertTrue("$screen delete must ask first", confirmShown())
            assertEquals("$screen nothing deleted before confirm", 0, deleted)
        } else {
            assertEquals(1, deleted)
        }
        assertEquals(0, replied)
    }

    @Test fun chatListUsesTheFirmerSharedSwipe() = checkScreen(Screen.CHAT_LIST, deleteAsksFirst = false)
    @Test fun callsTabUsesTheFirmerSharedSwipe() = checkScreen(Screen.CALLS_TAB, deleteAsksFirst = true)
    @Test fun myNumberTextsUseTheFirmerSharedSwipe() = checkScreen(Screen.MY_NUMBER_TEXTS, deleteAsksFirst = true)
    @Test fun myNumberCallsUseTheFirmerSharedSwipe() = checkScreen(Screen.MY_NUMBER_CALLS, deleteAsksFirst = true)
    @Test fun myNumberThreadUsesTheFirmerSharedSwipe() = checkScreen(Screen.MY_NUMBER_THREAD, deleteAsksFirst = true)
    @Test fun numbersListUsesTheFirmerSharedSwipe() = checkScreen(Screen.NUMBERS_LIST, deleteAsksFirst = true)

    @Test fun replySwipePastHalfWidthRepliesOnce() {
        for (screen in listOf(Screen.CHAT_LIST, Screen.CALLS_TAB, Screen.MY_NUMBER_TEXTS, Screen.MY_NUMBER_CALLS)) {
            show(screen)
            drag(screen, 0.45f)
            assertEquals("$screen", 0, replied)
            drag(screen, 0.8f)
            assertEquals("$screen reply", 1, replied)
            assertEquals("$screen one tick", listOf(HapticFeedbackType.LongPress), ticks)
        }
    }

    @Test fun releaseBeforeTheTriggerSnapsBackAndCrossingAgainTicksAgain() {
        val screen = Screen.CHAT_LIST
        show(screen)
        val n = node(screen)
        n.performTouchInput {
            val w = width.toFloat()
            down(Offset(w * 0.1f, centerY))
            for (i in 1..16) { updatePointerTo(0, Offset(w * 0.1f + w * 0.7f * i / 16, centerY)); move(40) }
        }
        rule.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.LongPress), ticks)
        n.performTouchInput {
            val w = width.toFloat()
            for (i in 1..10) { updatePointerTo(0, Offset(w * 0.8f - w * 0.5f * i / 10, centerY)); move(40) }
        }
        rule.waitForIdle()
        assertEquals(1, ticks.size)
        n.performTouchInput {
            val w = width.toFloat()
            for (i in 1..10) { updatePointerTo(0, Offset(w * 0.3f + w * 0.5f * i / 10, centerY)); move(40) }
        }
        rule.waitForIdle()
        assertEquals("crossing back and forth ticks again", 2, ticks.size)
        n.performTouchInput {
            val w = width.toFloat()
            for (i in 1..10) { updatePointerTo(0, Offset(w * 0.8f - w * 0.6f * i / 10, centerY)); move(40) }
            up()
        }
        rule.waitForIdle()
        assertEquals(0, replied)
        assertEquals(0, deleted)
    }

    @Test fun sharedDistancesAreHalfTheWidthWithAFloor() {
        assertEquals(200f, KeylineSwipePolicy.replyDistance(400f, 1f), 0.001f)
        assertEquals(200f, KeylineSwipePolicy.deleteDistance(400f, 1f), 0.001f)
        assertEquals(160f, KeylineSwipePolicy.replyDistance(240f, 1f), 0.001f)
        assertEquals(160f, KeylineSwipePolicy.deleteDistance(240f, 1f), 0.001f)
        assertEquals(120f, KeylineSwipePolicy.replyDistance(120f, 1f), 0.001f)
        assertTrue(KeylineSwipePolicy.HORIZONTAL_RATIO >= 2f)
    }

    @Test fun everySwipeSpotGoesThroughTheSharedSwipe() {
        val root = java.io.File(System.getProperty("user.dir")).let { d ->
            generateSequence(d) { it.parentFile }.first { java.io.File(it, "pc-android").isDirectory }
        }
        val sources = listOf("pc-android/src", "src/simplex-chat/apps/multiplatform/common/src").flatMap { dir ->
            java.io.File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.contains("/test/") && !it.path.contains("desktopMain") }.toList()
        }
        val dismissUsers = sources.filter { f -> f.readText().contains("SwipeToDismissBox(") }.map { it.relativeTo(root).path }.sorted()
        assertEquals(
            listOf(
                "pc-android/src/main/kotlin/pc/android/home/KeylineCallSwipe.kt",
                "pc-android/src/main/kotlin/pc/android/home/KeylineHome.kt",
                "pc-android/src/main/kotlin/pc/android/home/KeylineNumberOrders.kt",
                "pc-android/src/phonelink/kotlin/pc/android/phonelink/PhoneLinkTabs.kt",
            ),
            dismissUsers,
        )
        for (p in dismissUsers) assertTrue(p, java.io.File(root, p).readText().contains("rememberKeylineSwipe"))
        val message = java.io.File(root, "src/simplex-chat/apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt").readText()
        assertTrue(message.contains("rememberMessageSwipeGate()"))
    }
}
