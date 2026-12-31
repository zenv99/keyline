package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline2253SwipeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var deleted = 0
    private var replied = 0
    private var density = 1f

    /** Distances are in dp. Uses a 400 dp wide row. */
    private fun drag(tag: String, dx: Float, dy: Float = 0f, fast: Boolean = false, scrollFirst: Boolean = false) {
        val node = rule.onAllNodesWithTag(tag).onFirst()
        node.performTouchInput {
            val start = Offset(width / 2f, centerY)
            down(start)
            if (scrollFirst) {
                // Start vertically, then continue sideways: this must remain a rejected scroll.
                for (i in 1..5) {
                    updatePointerTo(0, start + Offset(0f, -12f * density * i))
                    move(delayMillis = 30)
                }
                val base = start + Offset(0f, -60f * density)
                for (i in 1..10) {
                    updatePointerTo(0, base + Offset(dx * density * i / 10f, 60f * density * i / 10f))
                    move(delayMillis = 30)
                }
            } else {
                val steps = if (fast) 3 else 12
                for (i in 1..steps) {
                    updatePointerTo(0, start + Offset(dx * density * i / steps, dy * density * i / steps))
                    move(delayMillis = if (fast) 8 else 40)
                }
            }
            up()
        }
        rule.waitForIdle()
    }

    private fun content(kind: Int, rtl: Boolean = false) {
        rule.setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                KeylineTheme {
                    Box(Modifier.width(400.dp)) {
                        when (kind) {
                            0 -> ChatRowSwipe(ChatRowUi("1", "Ava", "Hello", "09:12"), onOpen = {},
                                onDelete = { deleted++ }, onReply = { replied++ })
                            1 -> pc.android.phonelink.PhoneHistorySwipe(enabled = true,
                                onDelete = { deleted++ }, onReply = { replied++ }) {
                                Text("Text", Modifier.fillMaxWidth().height(64.dp))
                            }
                            else -> {
                                // Both directions remove an entry from the numbers list.
                                val swipe = rememberKeylineSwipe(deleteBothDirections = true) { value ->
                                    if (value == SwipeToDismissBoxValue.Settled) true
                                    else { deleted++; false }
                                }
                                SwipeToDismissBox(state = swipe.state,
                                    modifier = Modifier.fillMaxWidth().then(swipe.modifier).testTag("numbers"),
                                    backgroundContent = {}) {
                                    Text("Number", Modifier.fillMaxWidth().height(64.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun none() {
        assertEquals(0, deleted)
        assertEquals(0, replied)
    }

    @Test fun thresholdsAreFixed() {
        assertEquals(200f, KeylineSwipePolicy.deleteDistance(400f), 0.001f)
        assertEquals(600f, KeylineSwipePolicy.replyDistance(1200f, 3f), 0.001f)
        assertEquals(0.5f, KeylineSwipePolicy.DELETE_FRACTION, 0f)
        assertEquals(0.5f, KeylineSwipePolicy.REPLY_FRACTION, 0f)
        assertEquals(160f, KeylineSwipePolicy.MIN_TRIGGER_DP, 0f)
        val d = KeylineSwipePolicy.Action.DELETE
        val r = KeylineSwipePolicy.Action.REPLY
        assertFalse(KeylineSwipePolicy.reached(d, 199f, 400f, 1f))
        assertTrue(KeylineSwipePolicy.reached(d, 200f, 400f, 1f))
        assertFalse(KeylineSwipePolicy.reached(r, 199f, 400f, 1f))
        assertTrue(KeylineSwipePolicy.reached(r, 200f, 400f, 1f))
        assertFalse(KeylineSwipePolicy.reached(d, Float.NaN, 400f, 1f))
        assertFalse(KeylineSwipePolicy.reached(r, 100f, 0f, 1f))
        assertTrue(KeylineSwipePolicy.VELOCITY_THRESHOLD_DP >= 100000f)
    }

    @Test fun directionMustBeClearlyHorizontal() {
        val t = KeylineSwipeTracker()
        t.width = 400f
        t.down(8f)
        t.move(5f, 0f)
        assertFalse(t.horizontal)
        t.move(100f, 10f)
        assertTrue(t.horizontal)

        t.down(8f)
        t.move(2f, -20f)
        t.move(250f, 20f)
        assertFalse("A gesture that starts by scrolling must not delete", t.allows(KeylineSwipePolicy.Action.DELETE, 250f))

        t.down(8f)
        t.move(100f, 90f)
        assertFalse(t.allows(KeylineSwipePolicy.Action.REPLY, 100f))

        t.down(8f)
        t.move(120f, 0f)
        assertFalse(t.allows(KeylineSwipePolicy.Action.REPLY, 120f))
        t.move(120f, 0f)
        assertTrue(t.allows(KeylineSwipePolicy.Action.REPLY, 240f))
        t.reject()
        assertFalse(t.allows(KeylineSwipePolicy.Action.REPLY, 240f))
    }

    private fun full(tag: String, toRight: Boolean) {
        rule.onAllNodesWithTag(tag).onFirst().performTouchInput {
            if (toRight) swipe(Offset(width * 0.05f, centerY), Offset(width * 0.95f, centerY), durationMillis = 600)
            else swipe(Offset(width * 0.95f, centerY), Offset(width * 0.05f, centerY), durationMillis = 600)
        }
        rule.waitForIdle()
    }

    private fun check(kind: Int, tag: String, rtl: Boolean = false) {
        content(kind, rtl)
        val dir = if (rtl) -1f else 1f
        drag(tag, -dir * 30f)
        drag(tag, dir * 30f)
        drag(tag, -dir * 80f)
        drag(tag, -dir * 180f)
        drag(tag, dir * 80f)
        drag(tag, -dir * 120f, fast = true)
        drag(tag, dir * 60f, fast = true)
        drag(tag, -dir * 180f, -250f)
        drag(tag, dir * 130f, -180f)
        drag(tag, -dir * 180f, scrollFirst = true)
        none()

        full(tag, toRight = !rtl)
        assertEquals(1, replied)
        assertEquals(0, deleted)

        full(tag, toRight = rtl)
        assertEquals(1, deleted)
        assertEquals(1, replied)
    }

    @Test fun chatRowsNeedDeliberateHorizontalSwipes() = check(0, "kl-chat-swipe")
    @Test fun rtlChatRowsKeepTheirDirections() = check(0, "kl-chat-swipe", rtl = true)
    @Test fun phoneLinkMessagesAndCallsNeedDeliberateSwipes() = check(1, "kl-phone-history-swipe")

    @Test fun numberRowsNeedHalfTheWidthInBothDirections() {
        content(2)
        drag("numbers", 130f)
        drag("numbers", 130f, fast = true)
        drag("numbers", -180f)
        none()
        full("numbers", true)
        assertEquals(1, deleted)
        full("numbers", false)
        assertEquals(2, deleted)
    }

    @Test fun callsTabConfirmsDeleteAndOpensTheMatchingChat() {
        val a = CallRowUi("a", 1, "Ava", "09:05", CallDir.OUT, false, pc.security.BadgeState.SECURE)
        val b = CallRowUi("b", 2, "Sam", "10:00", CallDir.IN, false, pc.security.BadgeState.SECURE)
        val opened = mutableListOf<String>()
        val called = mutableListOf<Long>()
        var current: List<CallRowUi> = listOf(a, b)
        rule.setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            var calls by remember { mutableStateOf(listOf(a, b)) }
            KeylineTheme {
                Box(Modifier.width(400.dp)) {
                    CallsTab(calls, emptyList(), "",
                        onDelete = { c -> deleted++; calls = calls.filterNot { it.id == c.id }; current = calls },
                        onReply = { opened += it.id }) { id, _ -> called += id }
                }
            }
        }
        drag("kl-call-swipe", -80f)
        drag("kl-call-swipe", -120f, fast = true)
        drag("kl-call-swipe", 80f)
        drag("kl-call-swipe", -150f, -200f)
        none()
        assertTrue(opened.isEmpty())
        rule.onNodeWithText("Delete this call?").assertDoesNotExist()

        rule.onAllNodesWithTag("kl-call-swipe").onFirst().performTouchInput {
            swipe(Offset(width * .95f, centerY), Offset(width * .05f, centerY), 600)
        }
        rule.onNodeWithText("Delete this call?").assertIsDisplayed()
        assertEquals(0, deleted)
        rule.onNodeWithTag("kl-call-delete-cancel").performClick()
        rule.waitForIdle()
        assertEquals(0, deleted)
        assertEquals(listOf(a, b), current)

        full("kl-call-swipe", false)
        rule.onNodeWithTag("kl-call-delete-confirm").performClick()
        rule.waitForIdle()
        assertEquals(1, deleted)
        assertEquals(listOf(b), current)

        full("kl-call-swipe", true)
        assertEquals(listOf("b"), opened)
        assertTrue(called.isEmpty())

        val actions = rule.onNodeWithTag("kl-call-swipe").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Reply", "Delete"), actions.map { it.label })
    }

    @Test fun deletedCallsDoNotReturnFromTheChatAndNewCallsStillAppear() {
        val logged = CallRowUi("uuid", 1, "Ava", "09:05", CallDir.OUT, false, pc.security.BadgeState.SECURE)
        val chat = logged.copy(id = "chat-1", historyKey = "chat:1:10:100")
        val other = CallRowUi("chat-2", 2, "Sam", "10:00", CallDir.MISSED, false, pc.security.BadgeState.SECURE, historyKey = "chat:2:11:200")
        val initial = KeylineCallHistory.visible(listOf(logged), listOf(chat, other), emptySet())
        assertEquals(listOf(logged, other), initial)

        val removed = KeylineCallHistory.deletionKeys(logged, listOf(logged), listOf(chat, other))
        assertEquals(setOf("log:uuid", "chat:1:10:100"), removed)
        assertEquals(listOf(other), KeylineCallHistory.visible(emptyList(), listOf(chat, other), removed))
        // A late recording of the same call stays hidden.
        assertEquals(listOf(other), KeylineCallHistory.visible(listOf(logged), listOf(chat, other), removed))

        val next = chat.copy(time = "11:00", historyKey = "chat:1:12:300")
        assertEquals(listOf(next, other), KeylineCallHistory.visible(emptyList(), listOf(next, other), removed))
    }
    @Test fun oneLightHapticOccursOnlyWhenCrossingTheReplyThreshold() {
        val ticks = mutableListOf<androidx.compose.ui.hapticfeedback.HapticFeedbackType>()
        val recorder = object : androidx.compose.ui.hapticfeedback.HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: androidx.compose.ui.hapticfeedback.HapticFeedbackType) {
                ticks += hapticFeedbackType
            }
        }
        rule.setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            CompositionLocalProvider(androidx.compose.ui.platform.LocalHapticFeedback provides recorder) {
                KeylineTheme {
                    Box(Modifier.width(400.dp)) {
                        ChatRowSwipe(ChatRowUi("1", "Ava", "Hello", "09:12"), onOpen = {},
                            onDelete = { deleted++ }, onReply = { replied++ })
                    }
                }
            }
        }
        val node = rule.onNodeWithTag("kl-chat-swipe")
        node.performTouchInput {
            down(Offset(width * .05f, centerY))
            for (i in 1..8) {
                updatePointerTo(0, Offset(width * .05f + 60f * density * i / 8f, centerY))
                move(delayMillis = 40)
            }
        }
        rule.waitForIdle()
        assertTrue(ticks.isEmpty())
        none()
        node.performTouchInput {
            for (i in 1..12) {
                updatePointerTo(0, Offset(width * .05f + (60f + 200f * i / 12f) * density, centerY))
                move(delayMillis = 40)
            }
        }
        rule.waitForIdle()
        assertEquals(listOf(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress), ticks)
        none() // Nothing happens until the finger is released.
        node.performTouchInput {
            for (i in 1..8) {
                updatePointerTo(0, Offset(width * .05f + (260f - 200f * i / 8f) * density, centerY))
                move(delayMillis = 40)
            }
            up()
        }
        rule.waitForIdle()
        none() // Releasing before the threshold snaps back.
        assertEquals(1, ticks.size)

        ticks.clear()
        full("kl-chat-swipe", true)
        assertEquals(1, replied)
        assertEquals(listOf(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress), ticks)
    }

}
