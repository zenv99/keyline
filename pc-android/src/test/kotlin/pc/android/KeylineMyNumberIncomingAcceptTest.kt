package pc.android

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.ui.PcTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class KeylineMyNumberIncomingAcceptBase(private val device: String) {

  private val composeRule = createAndroidComposeRule<ComponentActivity>()
  private val register = object : ExternalResource() {
    override fun before() {
      val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
      val info = android.content.pm.ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = ctx.packageName
        theme = android.R.style.Theme_Material_NoActionBar
      }
      org.robolectric.Shadows.shadowOf(ctx.packageManager).addOrUpdateActivity(info)
    }
  }
  @get:Rule val chain: RuleChain = RuleChain.outerRule(register).around(composeRule)
  private val rule get() = composeRule
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
  private val log = mutableListOf<String>()
  private val d get() = rule.activity.resources.displayMetrics.density
  private val status get() = (40 * d).toInt()

  private fun insets() {
    rule.waitForIdle()
    val wi = WindowInsetsCompat.Builder()
      .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status, 0, 0))
      .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, status, 0, 0))
      .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * d).toInt()))
      .build()
    rule.runOnUiThread {
      fun walk(v: View) {
        if (v.javaClass.name.contains("AndroidComposeView")) ViewCompat.dispatchApplyWindowInsets(v, wi)
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
      }
      ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, wi)
      walk(rule.activity.window.decorView)
    }
    rule.waitForIdle()
  }

  private fun bitmap(): Bitmap {
    rule.waitForIdle()
    val v = rule.activity.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
    return bmp
  }

  private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow

  private fun verify(name: String, acceptTag: String, declineTag: String, green: Int, red: Int, top: Float, leftHanded: Boolean = false) {
    insets()
    val bmp = bitmap()
    val a = bounds(acceptTag)
    val b = bounds(declineTag)
    // Compare against the app content area; the generic test activity may have its own window decorations.
    val screen = rule.onRoot().fetchSemanticsNode().boundsInWindow
    val w = screen.right
    val h = screen.height
    assertTrue("Accept width " + a.width / d, a.width / d >= 71.9f)
    assertTrue("Accept height " + a.height / d, a.height / d >= 71.9f)
    assertEquals("Accept is square", a.width, a.height, 1f)
    assertEquals("Decline is square", b.width, b.height, 1f)
    if (leftHanded) {
      assertTrue("Accept entirely on left half: $a", a.left >= 0f && a.right <= w / 2f)
      assertTrue("Accept near left edge: $a", a.left <= 32f * d)
      assertTrue("Decline on right: $b", b.left >= w / 2f && b.right <= w)
      assertTrue("Decline near right edge: $b", w - b.right <= 32f * d)
    } else {
      assertTrue("Accept entirely on right half: $a", a.left >= w / 2f && a.right <= w)
      assertTrue("Accept near right edge: $a", w - a.right <= 32f * d)
      assertTrue("Decline on left: $b", b.left >= 0f && b.right <= w / 2f)
    }
    assertTrue("Accept vertically centered: $a of $h", abs(a.center.y - screen.center.y) <= 4f * d)
    assertTrue("Decline vertically centered: $b of $h", abs(b.center.y - screen.center.y) <= 4f * d)

    fun clickableLabel(labels: List<String>): SemanticsMatcher {
      var matcher = hasContentDescription(labels.first()) or hasText(labels.first())
      labels.drop(1).forEach { matcher = matcher or hasContentDescription(it) or hasText(it) }
      return hasClickAction() and matcher
    }
    rule.onAllNodes(clickableLabel(listOf("Accept", "Answer", "Answer call"))).assertCountEquals(1)
    rule.onAllNodes(clickableLabel(listOf("Decline", "Reject"))).assertCountEquals(1)
    val incomingActions = if (acceptTag == "kl-incoming-accept") "kl-incoming-ignore" else null
    val expected = mutableSetOf(acceptTag, declineTag)
    if (incomingActions != null) expected.add(incomingActions)
    val actual = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
    val actualTags = actual.map { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "<untagged>" } }
    assertEquals("Only the expected incoming call actions: $actualTags", expected.size, actual.size)
    assertEquals(expected, actualTags.toSet())
    assertTrue("Decline easy to tap", b.width / d >= 55.9f && b.height / d >= 55.9f)
    assertTrue("Decline smaller than Accept", b.width < a.width)
    assertTrue("Caller info below status bar: $top >= $status", top >= status)
    assertTrue("Caller info does not overlap Accept: top ends $top, $a", top <= a.top)
    rule.onNodeWithTag(acceptTag).assertIsDisplayed().assertContentDescriptionEquals("Accept")
    rule.onNodeWithTag(declineTag).assertIsDisplayed().assertContentDescriptionEquals("Decline")
    rule.onNodeWithTag(acceptTag).assert(hasClickAction())

    fun circle(r: Rect, color: Int, label: String) {
      val lx = (r.left + r.width * 0.08f).toInt()
      val ty = (r.top + r.height * 0.08f).toInt()
      assertEquals("$label left edge color", color, bmp.getPixel(lx, r.center.y.toInt()))
      assertEquals("$label top edge color", color, bmp.getPixel(r.center.x.toInt(), ty))
      val inset = (3 * d).toInt()
      for (corner in listOf(
        (r.left.toInt() + inset) to (r.top.toInt() + inset),
        (r.right.toInt() - inset) to (r.top.toInt() + inset),
        (r.left.toInt() + inset) to (r.bottom.toInt() - inset),
        (r.right.toInt() - inset) to (r.bottom.toInt() - inset)
      )) {
        assertNotEquals("$label corner is outside the circle", color, bmp.getPixel(corner.first, corner.second))
      }
    }
    circle(a, green, "Accept")
    circle(b, red, "Decline")

    out?.let { dir ->
      val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
      File(dir, "$name.png").outputStream().use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
  }

  private fun clickAccept(tag: String) {
    log.clear()
    rule.onNodeWithTag(tag).performClick()
    rule.runOnIdle { assertEquals(listOf("accept"), log) }
  }

  private fun clickDecline(tag: String) {
    log.clear()
    rule.onNodeWithTag(tag).performClick()
    rule.runOnIdle { assertEquals(listOf("decline"), log) }
  }

  private val accept = "kl-jmp-call-answer"
  private val decline = "kl-jmp-call-decline"
  private val state = mutableStateOf(JmpCall.State.INCOMING)

  private fun screen(dark: Boolean) {
    rule.setContent {
      PcTheme(dark = dark, dynamic = false) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
          KeylineTheme {
            CompositionLocalProvider(LocalContactNames provides mapOf(JmpContacts.key("+13055550142") to "Ava")) {
              JmpCallScreen(
                JmpCall("s1", "+13055550142", false, state.value),
                onAccept = { log += "accept" }, onDecline = { log += "decline" },
                onHangUp = { log += "hangup" }, onMute = {}, onSpeaker = {}, onDigit = {}, onClose = { log += "close" }
              )
            }
          }
        }
      }
    }
    insets()
    assertTrue("Title below status bar", rule.onNodeWithText(PhoneLinkCopy.CALL_TITLE).fetchSemanticsNode().boundsInWindow.top >= status)
    verify("mynumber-" + (if (dark) "dark" else "light") + "-" + device,
      accept, decline, KeylineColors.AccentDeep.toArgb(), KeylineColors.Red.toArgb(), bounds("kl-jmp-call-status").bottom)
    rule.onNodeWithTag("kl-jmp-call-notice").assertIsDisplayed().assertTextEquals(PhoneLinkCopy.JMP_NOT_E2E)
  }

  @Test fun bothHandsInLightAndDark() {
    val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    val prefs = ctx.getSharedPreferences(pc.android.home.KeylineCallHandedness.PREFS, android.content.Context.MODE_PRIVATE)
    val key = pc.android.home.KeylineCallHandedness.KEY
    val had = prefs.contains(key)
    val old = prefs.getBoolean(key, false)
    try {
      prefs.edit().remove(key).commit()
      assertFalse(prefs.getBoolean(key, false))
      var dark by mutableStateOf(false)
      rule.setContent {
        PcTheme(dark = dark, dynamic = false) {
          KeylineTheme {
            CompositionLocalProvider(LocalContactNames provides mapOf(JmpContacts.key("+13055550142") to "Ava")) {
              JmpCallScreen(
                JmpCall("s1", "+13055550142", false, JmpCall.State.INCOMING),
                onAccept = { log += "accept" }, onDecline = { log += "decline" },
                onHangUp = { log += "hangup" }, onMute = {}, onSpeaker = {}, onDigit = {}, onClose = {}
              )
            }
          }
        }
      }
      for (left in listOf(false, true, false)) {
        if (left || prefs.contains(key)) rule.runOnUiThread { prefs.edit().putBoolean(key, left).commit() }
        rule.waitForIdle()
        for (night in listOf(false, true)) {
          rule.runOnUiThread { dark = night }
          insets()
          verify(
            "mynumber-" + (if (left) "left-handed-" else "right-handed-") + (if (night) "dark-" else "light-") + device,
            accept, decline, KeylineColors.AccentDeep.toArgb(), KeylineColors.Red.toArgb(), bounds("kl-jmp-call-status").bottom, left
          )
        }
        clickAccept(accept)
        clickDecline(decline)
      }
    } finally {
      if (had) prefs.edit().putBoolean(key, old).commit() else prefs.edit().remove(key).commit()
    }
  }

  @Test fun lightAccept() { screen(false); clickAccept(accept) }
  @Test fun lightDecline() { screen(false); clickDecline(decline) }
  @Test fun darkAccept() { screen(true); clickAccept(accept) }
  @Test fun darkDecline() { screen(true); clickDecline(decline) }

  @Test fun activeCallKeepsHangUpAndHidesIncomingButtons() {
    screen(true)
    rule.runOnUiThread { state.value = JmpCall.State.ACTIVE }
    rule.onNodeWithTag(accept).assertDoesNotExist()
    rule.onNodeWithTag(decline).assertDoesNotExist()
    // 2.2.54: keep the simulated status and navigation bars, as on a real phone.
    insets()
    assertHangUpReachable()
    rule.onNodeWithTag("kl-jmp-call-hangup").performClick()
    rule.runOnIdle { assertEquals(listOf("hangup"), log) }
  }

  /** 2.2.54: Hang up is fully on screen, between the status bar and the navigation bar, and can be tapped. */
  private fun assertHangUpReachable() {
    val hang = rule.onNodeWithTag("kl-jmp-call-hangup")
    hang.assertIsDisplayed().assert(hasClickAction())
    val h = bounds("kl-jmp-call-hangup")
    val screen = rule.onRoot().fetchSemanticsNode().boundsInWindow
    val nav = 24 * d
    assertTrue("Hang up fully visible: $h of $screen", h.height / d >= 71.9f && h.width / d >= 71.9f)
    assertTrue("Hang up above the navigation bar: bottom ${h.bottom}, limit ${screen.bottom - nav}", h.bottom <= screen.bottom - nav + 0.5f)
    assertTrue("Hang up below the status bar: $h", h.top >= status)
    assertTrue("Hang up inside the screen sides: $h of $screen", h.left >= 0f && h.right <= screen.right)
    val label = rule.onNodeWithText(PhoneLinkCopy.CALL_HANG_UP, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
    assertTrue("Hang up label above the navigation bar: $label", label.bottom <= screen.bottom - nav + 0.5f && label.height > 0f)
  }

  private fun activeScreen(keypad: Boolean) {
    rule.setContent {
      PcTheme(dark = true, dynamic = false) {
        KeylineTheme {
          CompositionLocalProvider(LocalContactNames provides mapOf(JmpContacts.key("+13055550142") to "Ava")) {
            JmpCallScreen(
              JmpCall("s1", "+13055550142", true, JmpCall.State.ACTIVE),
              onAccept = { log += "accept" }, onDecline = { log += "decline" },
              onHangUp = { log += "hangup" }, onMute = {}, onSpeaker = {}, onDigit = {}, onClose = { log += "close" },
              startWithKeypad = keypad
            )
          }
        }
      }
    }
    insets()
  }

  @Test fun activeCallHangUpReachableWithSystemBars() {
    activeScreen(keypad = false)
    assertTrue("Title below status bar", rule.onNodeWithText(PhoneLinkCopy.CALL_TITLE).fetchSemanticsNode().boundsInWindow.top >= status)
    assertHangUpReachable()
    // The caller stays visible above the pinned controls (no scrolling needed).
    rule.onNodeWithTag("kl-jmp-call-name").assertIsDisplayed()
    rule.onNodeWithTag("kl-jmp-call-number").assertIsDisplayed()
    assertTrue("Number above the notice", bounds("kl-jmp-call-number").bottom <= bounds("kl-jmp-call-notice").top)
    rule.onNodeWithTag("kl-jmp-call-notice").assertIsDisplayed().assertTextEquals(PhoneLinkCopy.JMP_NOT_E2E)
    out?.let {
      val bmp = bitmap()
      File(it, "mynumber-active-hangup-" + device + ".png").outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) }
    }
    rule.onNodeWithTag("kl-jmp-call-hangup").performClick()
    rule.runOnIdle { assertEquals(listOf("hangup"), log) }
  }

  @Test fun activeCallKeypadKeepsHangUpReachableWithSystemBars() {
    activeScreen(keypad = true)
    assertHangUpReachable()
    rule.onNodeWithTag("kl-jmp-call-hangup").performClick()
    rule.runOnIdle { assertEquals(listOf("hangup"), log) }
  }
}

@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class KeylineMyNumberIncomingAcceptTest : KeylineMyNumberIncomingAcceptBase("w411")

@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class KeylineMyNumberIncomingAcceptSmallTest : KeylineMyNumberIncomingAcceptBase("w320")
