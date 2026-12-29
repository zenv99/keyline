package chat.simplex.app

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

import chat.simplex.app.views.call.IncomingCallLockScreenAlertLayout
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.ui.theme.SimplexGreen
import chat.simplex.common.views.call.*
import org.junit.After
import org.junit.Before

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class KeylineIncomingAcceptBase(private val device: String) {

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

  private var oldPreview: String? = null
  private var oldLeft = false

  @Before fun setup() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    oldLeft = ChatModel.controller.appPrefs.leftHandedCalls.get()
    ChatModel.controller.appPrefs.leftHandedCalls.set(false)
    oldPreview = ChatModel.controller.appPrefs.notificationPreviewMode.get()
    ChatModel.controller.appPrefs.notificationPreviewMode.set(NotificationPreviewMode.MESSAGE.name)
  }

  @After fun restore() {
    ChatModel.controller.appPrefs.leftHandedCalls.set(oldLeft)
    oldPreview?.let { ChatModel.controller.appPrefs.notificationPreviewMode.set(it) }
  }

  private val accept = "kl-incoming-accept"
  private val decline = "kl-incoming-decline"

  private fun invitation(media: CallMediaType) = RcvCallInvitation(
    remoteHostId = null,
    user = User.sampleData,
    contact = Contact.sampleData.copy(localDisplayName = "Ava", profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "")),
    callType = CallType(media = media, capabilities = CallCapabilities(encryption = true)),
    sharedKey = "test",
    callUUID = "",
    callTs = kotlinx.datetime.Instant.fromEpochSeconds(1_736_936_100)
  )

  private fun theme(dark: Boolean) {
    chat.simplex.common.ui.theme.ThemeManager.applyTheme(
      if (dark) chat.simplex.common.ui.theme.DefaultTheme.DARK.themeName else chat.simplex.common.ui.theme.DefaultTheme.LIGHT.themeName
    )
  }

  private fun screen(lock: Boolean, dark: Boolean, media: CallMediaType) {
    theme(dark)
    rule.setContent {
      SimpleXTheme(darkTheme = dark) {
        SurfaceForTest {
          val inv = remember { invitation(media) }
          if (lock) {
            IncomingCallLockScreenAlertLayout(
              inv, CallOnLockScreen.ACCEPT, ChatModel,
              rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
              acceptCall = { log += "accept" }, openApp = { log += "open" }
            )
          } else {
            IncomingCallAlertLayout(
              inv, ChatModel,
              rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
              acceptCall = { log += "accept" }
            )
          }
        }
      }
    }
    val name = rule.onNodeWithText("Ava", useUnmergedTree = true)
    // First apply insets, then read the caller position.
    insets()
    val callerBottom = name.fetchSemanticsNode().boundsInWindow.bottom
    assertTheme(dark)
    val info = rule.onNodeWithText(invitation(media).callTypeText, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
    assertTrue("Call info below status bar", info.top >= status)
    verify(
      "keyline-" + (if (lock) "lock-" else "inapp-") + (if (media == CallMediaType.Video) "video-" else "") +
        (if (dark) "dark" else "light") + "-" + device,
      accept, decline, SimplexGreen.toArgb(), androidx.compose.ui.graphics.Color.Red.toArgb(), callerBottom
    )
  }

  private fun assertTheme(dark: Boolean) {
    val bmp = bitmap()
    val pixel = bmp.getPixel(bmp.width / 2, (bmp.height * 0.72f).toInt())
    val light = (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)) / 3
    assertTrue("expected " + (if (dark) "dark" else "light") + " background, brightness $light", if (dark) light < 100 else light > 150)
  }

  @Composable private fun SurfaceForTest(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(androidx.compose.material.MaterialTheme.colors.background)) { content() }
  }

  private fun bothHands(lock: Boolean) {
    var dark by mutableStateOf(false)
    val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    val stored = chat.simplex.common.platform.settings
    val pref = ChatModel.controller.appPrefs.leftHandedCalls
    rule.setContent {
      SimpleXTheme(darkTheme = dark) {
        SurfaceForTest {
          if (lock) IncomingCallLockScreenAlertLayout(
            invitation(CallMediaType.Audio), CallOnLockScreen.ACCEPT, ChatModel,
            rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
            acceptCall = { log += "accept" }, openApp = { log += "open" }
          ) else IncomingCallAlertLayout(
            invitation(CallMediaType.Audio), ChatModel,
            rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
            acceptCall = { log += "accept" }
          )
        }
      }
    }
    for (left in listOf(false, true, false)) {
      rule.runOnUiThread { pref.set(left) }
      assertEquals(left, stored.getBoolean("KeylineLeftHandedCalls", false))
      for (night in listOf(false, true)) {
        rule.runOnUiThread { dark = night; theme(night) }
        insets()
        val caller = rule.onNodeWithText("Ava", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
        verify(
          "keyline-" + (if (lock) "lock-" else "inapp-") + (if (left) "left-handed-" else "right-handed-") +
            (if (night) "dark-" else "light-") + device,
          accept, decline, SimplexGreen.toArgb(), androidx.compose.ui.graphics.Color.Red.toArgb(), caller.bottom, left
        )
        assertTheme(night)
      }
      clickAccept(accept)
      clickDecline(decline)
    }
  }

  @Test fun inAppBothHands() = bothHands(false)
  @Test fun lockScreenBothHands() = bothHands(true)

  @Test fun settingsSwitchDefaultsOffAndPersists() {
    val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    val stored = chat.simplex.common.platform.settings
    stored.remove("KeylineLeftHandedCalls")
    theme(false)
    assertFalse("new install defaults to right-handed", AppPreferences().leftHandedCalls.get())
    var showSettings by mutableStateOf(true)
    rule.setContent {
      SimpleXTheme(darkTheme = false) {
        SurfaceForTest {
          if (showSettings) {
            val md = remember { chat.simplex.common.views.helpers.ModalData() }
            CompositionLocalProvider(chat.simplex.common.views.helpers.LocalAppBarHandler provides md.appBarHandler) {
              chat.simplex.common.views.helpers.ModalView(close = {}) {
                chat.simplex.common.views.usersettings.CallSettingsView(ChatModel) { {} }
              }
            }
          } else {
            IncomingCallAlertLayout(
              invitation(CallMediaType.Audio), ChatModel,
              rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" }, acceptCall = { log += "accept" }
            )
          }
        }
      }
    }
    rule.onNodeWithText("Left-handed").assertIsDisplayed()
    rule.onNodeWithText("Accept button on the left.").assertIsDisplayed()
    fun toggle() {
      rule.onNodeWithTag("kl-set-left-handed").performClick()
      rule.waitForIdle()
    }
    assertEquals(false, ChatModel.controller.appPrefs.leftHandedCalls.get())
    toggle()
    assertTrue("switch turns left-handed mode on", ChatModel.controller.appPrefs.leftHandedCalls.get())
    assertTrue("left-handed mode saved", stored.getBoolean("KeylineLeftHandedCalls", false))
    assertTrue("reloaded preferences keep left-handed mode", AppPreferences().leftHandedCalls.get())
    assertEquals(AppPreferences.SHARED_PREFS_ID, pc.android.home.KeylineCallHandedness.PREFS)
    assertEquals("KeylineLeftHandedCalls", pc.android.home.KeylineCallHandedness.KEY)
    out?.let { File(it, "settings-left-handed-light-$device.png").outputStream().use { f -> bitmap().compress(Bitmap.CompressFormat.PNG, 100, f) } }

    rule.runOnUiThread { showSettings = false }
    rule.waitForIdle()
    assertTrue(bounds(accept).center.x < rule.activity.window.decorView.width / 2f)
    rule.runOnUiThread { showSettings = true }
    rule.waitForIdle()
    toggle()
    assertFalse(stored.getBoolean("KeylineLeftHandedCalls", true))
    assertFalse(AppPreferences().leftHandedCalls.get())
    rule.runOnUiThread { showSettings = false }
    rule.waitForIdle()
    assertTrue(bounds(accept).center.x > rule.activity.window.decorView.width / 2f)
  }

  @Test fun myNumberScreenReadsTheSameSettingsSwitch() {
    val pref = ChatModel.controller.appPrefs.leftHandedCalls
    var settingsShown by mutableStateOf(true)
    pc.android.home.KeylineCallHandedness.source = { pref.state.value }
    theme(false)
    rule.setContent {
      SimpleXTheme {
        SurfaceForTest {
          if (settingsShown) {
            val md = remember { chat.simplex.common.views.helpers.ModalData() }
            CompositionLocalProvider(chat.simplex.common.views.helpers.LocalAppBarHandler provides md.appBarHandler) {
              chat.simplex.common.views.usersettings.CallSettingsView(ChatModel) { {} }
            }
          } else {
            pc.android.home.KeylineTheme {
              pc.android.phonelink.JmpCallScreen(
                pc.android.phonelink.jmp.call.JmpCall("s1", "+13055550142", false, pc.android.phonelink.jmp.call.JmpCall.State.INCOMING),
                onAccept = { log += "accept" }, onDecline = { log += "decline" }, onHangUp = {},
                onMute = {}, onSpeaker = {}, onDigit = {}, onClose = {}
              )
            }
          }
        }
      }
    }
    rule.onNodeWithTag("kl-set-left-handed").performClick()
    rule.waitForIdle()
    assertTrue(pref.get())
    rule.runOnUiThread { settingsShown = false }
    rule.waitForIdle()
    val width = rule.activity.window.decorView.width
    assertTrue(bounds("kl-jmp-call-answer").center.x < width / 2f)
    assertTrue(bounds("kl-jmp-call-decline").center.x > width / 2f)
    clickAccept("kl-jmp-call-answer")
    clickDecline("kl-jmp-call-decline")

    rule.runOnUiThread { pref.set(false) }
    rule.waitForIdle()
    assertTrue(bounds("kl-jmp-call-answer").center.x > width / 2f)
    pc.android.home.KeylineCallHandedness.source = null
  }

  @Test fun inAppLightAccept() { screen(false, false, CallMediaType.Audio); clickAccept(accept) }
  @Test fun inAppDarkDecline() { screen(false, true, CallMediaType.Audio); clickDecline(decline) }
  @Test fun lockLightDecline() { screen(true, false, CallMediaType.Audio); clickDecline(decline) }
  @Test fun lockDarkAccept() { screen(true, true, CallMediaType.Video); clickAccept(accept) }

  @Test fun inAppIgnoreRemainsSeparate() {
    screen(false, false, CallMediaType.Video)
    rule.onNodeWithTag("kl-incoming-ignore").performClick()
    rule.runOnIdle { assertEquals(listOf("ignore"), log) }
    clickDecline(decline)
  }

  @Test fun lockScreenPrivacyModesArePreserved() {
    var mode by mutableStateOf(CallOnLockScreen.ACCEPT)
    ChatModel.controller.appPrefs.notificationPreviewMode.set(NotificationPreviewMode.HIDDEN.name)
    rule.setContent {
      SimpleXTheme(darkTheme = true) {
        SurfaceForTest {
          IncomingCallLockScreenAlertLayout(
            invitation(CallMediaType.Audio), mode, ChatModel,
            rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
            acceptCall = { log += "accept" }, openApp = { log += "open" }
          )
        }
      }
    }
    rule.onNodeWithText("Ava").assertDoesNotExist()
    rule.onNodeWithTag(accept).assertExists()
    rule.runOnUiThread { mode = CallOnLockScreen.SHOW }
    rule.onNodeWithTag(accept).assertDoesNotExist()
    rule.onNodeWithTag(decline).assertDoesNotExist()
  }

  @Test fun activeCallReplacesIncomingControls() {
    var incoming by mutableStateOf(true)
    var underlying = 0
    rule.setContent {
      SimpleXTheme(darkTheme = false) {
        Box(Modifier.fillMaxSize()) {
          androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().then(
            Modifier.clickableWith { underlying++ }
          ))
          if (incoming) IncomingCallAlertLayout(
            invitation(CallMediaType.Audio), ChatModel,
            rejectCall = { log += "decline" }, ignoreCall = { log += "ignore" },
            acceptCall = { log += "accept"; incoming = false }
          )
        }
      }
    }
    rule.onNodeWithTag("kl-incoming-call-screen").performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height * 0.7f)) }
    rule.runOnIdle { assertEquals(0, underlying) }
    clickAccept(accept)
    rule.onNodeWithTag(accept).assertDoesNotExist()
  }
}

private fun Modifier.clickableWith(action: () -> Unit): Modifier = clickable(onClick = action)

@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class KeylineIncomingAcceptTest : KeylineIncomingAcceptBase("w411")

@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w320dp-h640dp-xhdpi")
class KeylineIncomingAcceptSmallTest : KeylineIncomingAcceptBase("w320")
