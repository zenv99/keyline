package chat.simplex.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.*
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.keyline.KeylineCallLog
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.CallDir
import pc.android.home.CallRowUi
import pc.security.BadgeState

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline2253MessageSwipeTest {
  private val composeRule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
  private val registerActivityRule = object : org.junit.rules.ExternalResource() {
    override fun before() {
      val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
      androidAppContext = ctx
      val info = android.content.pm.ActivityInfo().apply {
        name = androidx.activity.ComponentActivity::class.java.name
        packageName = ctx.packageName
      }
      org.robolectric.Shadows.shadowOf(ctx.packageManager).addOrUpdateActivity(info)
    }
  }
  @get:Rule val ruleChain: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(registerActivityRule).around(composeRule)
  private val rule get() = composeRule

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    KeylineCallLog.clearForTest()
  }

  @OptIn(ExperimentalMaterialApi::class)
  @Test fun messageReplyRequiresADeliberateHorizontalSwipe() {
    var replies = 0
    var density = 1f
    rule.setContent {
      density = LocalDensity.current.density
      val gate = rememberMessageSwipeGate()
      val holder = remember { arrayOfNulls<DismissState>(1) }
      val state = rememberDismissState(initialValue = DismissValue.Default) {
        if (it == DismissValue.DismissedToEnd && gate.allows(holder[0]?.offset?.value ?: 0f)) replies++
        false
      }
      holder[0] = state
      val distance = with(LocalDensity.current) { messageReplyDistanceDp.dp.toPx() }
      Box(Modifier.width(360.dp).testTag("container")) {
        Box(SwipeToDismissModifier(state, setOf(DismissDirection.StartToEnd), distance, gate)
          .fillMaxWidth().height(64.dp)) { Text("Hello") }
      }
    }
    fun drag(dx: Float, dy: Float = 0f, duration: Long = 600) {
      rule.onNodeWithTag("container").performTouchInput {
        val start = Offset(20f * density, centerY)
        swipe(start, start + Offset(dx * density, dy * density), duration)
      }
      rule.waitForIdle()
    }
    drag(20f)
    drag(40f)
    drag(80f)
    drag(70f, duration = 40)
    drag(110f, 180f)
    drag(-20f)
    assertEquals(0, replies)
    drag(150f) // Less than half of the 360 dp row.
    assertEquals(0, replies)
    drag(250f)
    assertEquals(1, replies)
  }

  @Test fun deletedCallStaysRemovedFromTheCallsList() {
    val a = CallRowUi("a", 1, "Ava", "09:05", CallDir.OUT, false, BadgeState.SECURE)
    val b = CallRowUi("b", 2, "Sam", "10:00", CallDir.IN, true, BadgeState.SECURE)
    val mirrored = a.copy(id = "chat-1", historyKey = "chat:1:3:1000")
    KeylineCallLog.recordRecent(a)
    KeylineCallLog.recordRecent(b)
    KeylineCallLog.deleteCall(a, listOf(mirrored))
    assertEquals(listOf("b"), KeylineCallLog.recentCalls().map { it.id })
    assertEquals(listOf("b"), KeylineCallLog.visibleCalls(listOf(mirrored)).map { it.id })
    assertTrue(KeylineCallLog.deletedCalls().contains("chat:1:3:1000"))

    val next = mirrored.copy(time = "11:00", historyKey = "chat:1:4:2000")
    assertEquals(setOf("b", "chat-1"), KeylineCallLog.visibleCalls(listOf(next)).map { it.id }.toSet())
    assertTrue(KeylineCallLog.visibleCalls(listOf(next)).any { it.historyKey == next.historyKey })
  }
}
