package chat.simplex.app

import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.chatModel
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.call.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowCamera
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager

/** Simulated cameras and calls only; no real call is placed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
open class KeylineFlipCameraTest {
  protected val rule = createAndroidComposeRule<ComponentActivity>()
  private val register = object : ExternalResource() {
    override fun before() {
      val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
      val info = android.content.pm.ActivityInfo().apply {
        name = ComponentActivity::class.java.name
        packageName = ctx.packageName
        theme = android.R.style.Theme_Material_NoActionBar
      }
      shadowOf(ctx.packageManager).addOrUpdateActivity(info)
    }
  }
  @get:Rule val chain: RuleChain = RuleChain.outerRule(register).around(rule)

  private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
  private val manager get() = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
  private val d get() = rule.activity.resources.displayMetrics.density
  private val status get() = (40 * d).toInt()
  protected val flip = "kl-call-flip-camera"
  private var current by mutableStateOf<Call?>(null)
  private var oldCall: Call? = null
  private var usedWeb = false
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }
    .first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }

  @Before fun setUp() {
    androidAppContext = ctx
    oldCall = chatModel.activeCall.value
    chatModel.callCommand.clear()
    KeylineCallFlash.showSheet = false
    KeylineCallFlash.showTrustedInfo = false
    KeylineCallFlash.clear()
    KeylineCallFlash.previewVpnOn = true
    ShadowCameraManager.reset()
    ShadowCamera.clearCameraInfo()
  }

  @After fun tearDown() {
    chatModel.callCommand.clear()
    chatModel.activeCall.value = oldCall
    KeylineCallFlash.showSheet = false
    KeylineCallFlash.previewVpnOn = null
    if (usedWeb) {
      val cls = Class.forName("chat.simplex.common.views.call.CallView_androidKt")
      for (name in listOf("staticWebView", "prewarmWebView", "webRtcResponder")) {
        cls.getDeclaredField(name).apply { isAccessible = true }.set(null, null)
      }
    }
    ShadowCameraManager.reset()
    ShadowCamera.clearCameraInfo()
  }

  private fun cameras(vararg facings: Int) {
    facings.forEachIndexed { i, facing ->
      val ch = ShadowCameraCharacteristics.newCameraCharacteristics()
      shadowOf(ch).set(CameraCharacteristics.LENS_FACING, facing)
      shadowOf(manager).addCamera(i.toString(), ch)
    }
  }

  protected fun dual() = cameras(CameraCharacteristics.LENS_FACING_BACK, CameraCharacteristics.LENS_FACING_FRONT)

  protected fun call(video: Boolean, peerVideo: Boolean = false): Call = Call(
    remoteHostId = null,
    userProfile = Profile.sampleData,
    contact = Contact.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "")
    ),
    callUUID = "flip-test",
    callState = CallState.Connected,
    initialCallType = if (video || peerVideo) CallMediaType.Video else CallMediaType.Audio,
    localMediaSources = CallMediaSources(mic = true, camera = video),
    peerMediaSources = CallMediaSources(mic = true, camera = peerVideo),
    localCapabilities = CallCapabilities(encryption = true),
    hasSharedKey = true,
    androidCallState = {}
  )

  private fun theme(dark: Boolean) {
    chat.simplex.common.ui.theme.ThemeManager.applyTheme(
      if (dark) chat.simplex.common.ui.theme.DefaultTheme.DARK.themeName
      else chat.simplex.common.ui.theme.DefaultTheme.LIGHT.themeName
    )
  }

  private fun findWebView(v: View): WebView? {
    if (v is WebView) return v
    if (v is ViewGroup) for (i in 0 until v.childCount) findWebView(v.getChildAt(i))?.let { return it }
    return null
  }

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

  protected fun show(initial: Call, dark: Boolean = false, web: Boolean = false) {
    current = initial
    chatModel.activeCall.value = initial
    usedWeb = web
    theme(dark)
    rule.runOnUiThread {
      androidx.core.view.WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false)
    }
    rule.setContent {
      SimpleXTheme(darkTheme = dark) {
        val c = current!!
        Box(Modifier.fillMaxSize().background(Color.Black)) {
          if (web) {
            Box(Modifier.fillMaxSize().padding(top = keylineVideoTop(c.hasVideo))) {
              WebRTCView(chatModel.callCommand) {}
            }
          } else if (c.hasVideo) {
            // A stand-in for the camera picture, starting below the top strip as in a real call.
            Box(Modifier.fillMaxSize().padding(top = keylineVideoTop(true)).background(Color(0xFF3C6B57)))
            Box(
              Modifier.align(Alignment.TopEnd).padding(top = keylineVideoTop(true) + 16.dp, end = 16.dp)
                .width(110.dp).height(146.dp)
                .background(Color(0xFF141923), RoundedCornerShape(16.dp))
            )
          }
          ActiveCallOverlayLayout(
            call = c,
            devices = emptyList<AudioDeviceInfo>(),
            currentDevice = remember { mutableStateOf<AudioDeviceInfo?>(null) },
            enabled = true,
            dismiss = {},
            toggleAudio = {},
            selectDevice = {},
            toggleVideo = {},
            toggleSound = {},
            flipCamera = { keylineFlipCamera(current!!, chatModel.callCommand) }
          )
        }
      }
    }
    insets()
  }

  private fun bounds(tag: String): Rect =
    rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow

  private fun assertHidden() {
    rule.onNodeWithTag(flip).assertDoesNotExist()
    rule.onNodeWithText("Flip camera").assertDoesNotExist()
    rule.onAllNodesWithContentDescription("Flip camera").assertCountEquals(0)
  }

  private fun assertCameraCommand(webView: WebView, camera: String) {
    val sent = shadowOf(webView).lastEvaluatedJavascript
    assertNotNull(sent)
    assertTrue(sent, sent!!.startsWith("processCommand("))
    val body = sent.substring("processCommand(".length, sent.length - 1)
    val command = org.json.JSONObject(body).getJSONObject("command")
    assertEquals("camera", command.getString("type"))
    assertEquals(camera, command.getString("camera"))
  }

  private val narrow get() = rule.activity.resources.configuration.screenWidthDp < 318
  private fun flipInBar() = rule.onAllNodesWithTag(flip).fetchSemanticsNodes().isNotEmpty()
  /** Taps flip in the bottom bar, or, when it moved to the "..." sheet on narrow screens, taps it there. */
  private fun tapFlip() {
    if (flipInBar()) {
      rule.onNodeWithTag(flip).performClick()
    } else {
      assertTrue("narrow screen expected", narrow)
      rule.onNodeWithContentDescription("More").performClick()
      rule.waitForIdle()
      rule.onNodeWithText("Flip camera").performClick()
    }
    rule.waitForIdle()
  }

  @Test fun tappingFlipSendsBackAndFrontCameraCommandsToWebView() {
    dual()
    show(call(video = true), web = true)
    val webView = findWebView(rule.activity.window.decorView)
    assertNotNull("call WebView", webView)
    rule.runOnUiThread {
      val w = webView!!
      w.webViewClient.onPageFinished(w, "file:///android_asset/www/android/call.html")
    }
    rule.waitForIdle()

    if (!narrow) rule.onNodeWithTag(flip).assertIsDisplayed().assertIsEnabled()
    tapFlip()
    assertCameraCommand(webView!!, "environment")

    rule.runOnUiThread { current = current!!.copy(localCamera = VideoCamera.Environment) }
    rule.waitForIdle()
    tapFlip()
    assertCameraCommand(webView, "user")

    val source = File(mp, "common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt").readText()
    val production = source.substringAfter("private fun ActiveCallOverlay(").substringBefore("fun ActiveCallOverlayDisabled(")
    assertTrue(production.contains("keylineFlipCamera(call, chatModel.callCommand)"))
  }

  @Test fun queuedFlipCommandsToggleFromThePendingCamera() {
    dual()
    show(call(video = true))
    tapFlip()
    tapFlip()
    rule.runOnIdle {
      assertEquals(
        listOf<WCallCommand>(WCallCommand.Camera(VideoCamera.Environment), WCallCommand.Camera(VideoCamera.User)),
        chatModel.callCommand.toList()
      )
    }
  }

  @Test fun hiddenForAudioOnlyCallsAndWhenLocalVideoIsOff() {
    dual()
    show(call(video = false))
    assertHidden()
    rule.runOnUiThread { KeylineCallFlash.showSheet = true }
    rule.waitForIdle()
    assertHidden()
    rule.runOnUiThread {
      KeylineCallFlash.showSheet = false
      current = current!!.copy(localMediaSources = CallMediaSources(mic = true, camera = true))
    }
    rule.waitForIdle()
    if (narrow) {
      rule.onNodeWithTag(flip).assertDoesNotExist()
      rule.onNodeWithContentDescription("More").performClick()
      rule.waitForIdle()
      rule.onNodeWithText("Flip camera").assertIsDisplayed()
      rule.runOnUiThread { KeylineCallFlash.showSheet = false }
      rule.waitForIdle()
    } else rule.onNodeWithTag(flip).assertIsDisplayed()

    rule.runOnUiThread {
      current = current!!.copy(
        localMediaSources = CallMediaSources(mic = true, camera = false),
        peerMediaSources = CallMediaSources(mic = true, camera = true)
      )
    }
    rule.waitForIdle()
    assertHidden()

    rule.runOnUiThread {
      keylineFlipCamera(call(video = false), chatModel.callCommand)
      assertTrue(chatModel.callCommand.isEmpty())
      current = call(video = true).copy(callState = CallState.Ended)
    }
    rule.waitForIdle()
    assertHidden()
  }

  @Test fun hiddenOnPhoneWithOnlyBackCamera() {
    cameras(CameraCharacteristics.LENS_FACING_BACK)
    singleCameraCheck()
  }

  @Test fun hiddenOnPhoneWithOnlyFrontCamera() {
    cameras(CameraCharacteristics.LENS_FACING_FRONT)
    singleCameraCheck()
  }

  @Test fun hiddenOnPhoneWithSeveralCamerasFacingTheSameWay() {
    cameras(CameraCharacteristics.LENS_FACING_BACK, CameraCharacteristics.LENS_FACING_BACK)
    singleCameraCheck()
  }

  @Test fun hiddenOnPhoneWithNoCamera() {
    singleCameraCheck()
  }

  private fun singleCameraCheck() {
    assertFalse(keylineCanFlipCamera(ctx))
    show(call(video = true))
    assertHidden()
    rule.runOnUiThread { KeylineCallFlash.showSheet = true }
    rule.waitForIdle()
    assertHidden()
    rule.runOnUiThread { assertTrue(chatModel.callCommand.isEmpty()) }
  }

  @Test fun moreMenuStillFlipsCamera() {
    dual()
    show(call(video = true))
    rule.runOnUiThread { KeylineCallFlash.showSheet = true }
    rule.waitForIdle()
    rule.onNodeWithText("Flip camera").performClick()
    rule.runOnIdle {
      assertEquals(listOf<WCallCommand>(WCallCommand.Camera(VideoCamera.Environment)), chatModel.callCommand.toList())
      assertFalse(KeylineCallFlash.showSheet)
    }
  }

  @Test fun disabledCallControlsCannotFlip() {
    dual()
    val c = call(video = true)
    rule.setContent {
      SimpleXTheme(darkTheme = true) { ActiveCallOverlayDisabled(c) }
    }
    rule.waitForIdle()
    if (narrow) {
      rule.onNodeWithTag(flip).assertDoesNotExist()
      rule.onNodeWithContentDescription("More").assertIsNotEnabled()
    } else rule.onNodeWithTag(flip).assertIsNotEnabled()
  }

  @Test fun lightVideoControls() = screenshot(false)
  @Test fun darkVideoControls() = screenshot(true)

  private fun screenshot(dark: Boolean) {
    dual()
    show(call(video = true), dark = dark)
    // Below about 318 dp six 48 dp controls do not fit, so the flip button lives in the "..." sheet instead.
    val narrow = rule.activity.resources.configuration.screenWidthDp < 318
    if (narrow) rule.onNodeWithTag(flip).assertDoesNotExist() else rule.onNodeWithTag(flip).assertIsDisplayed().assertContentDescriptionEquals("Flip camera").assert(hasClickAction())
    val bar = bounds("kl-call-control-pill")
    val f = if (narrow) bar else bounds(flip)
    val top = bounds("kl-video-top-strip")
    val screen = rule.onRoot().fetchSemanticsNode().boundsInWindow

    // The strip's background extends behind the status bar; its contents start below it.
    val minimize = bounds("kl-call-minimize")
    val badges = bounds("kl-video-badge-row")
    assertTrue("minimize below status bar: " + minimize, minimize.top >= screen.top + status - 1)
    assertTrue("badges below status bar: " + badges + " / " + top, badges.top >= screen.top + status - 1)
    assertTrue("flip below status bar", f.top >= status)
    assertTrue("flip in the lower half", f.center.y > screen.center.y)
    assertTrue("flip is large enough: " + (f.width / d) + " x " + (f.height / d), f.width / d >= 47.5f && f.height / d >= 47.5f)

    val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
      .map { it.boundsInWindow }
      .filter { it.center.y >= bar.top && it.center.y <= bar.bottom }
      .sortedBy { it.left }
    assertEquals((if (narrow) "five" else "six") + " controls in the bottom bar: " + nodes, if (narrow) 5 else 6, nodes.size)
    nodes.forEach { n ->
      assertTrue("control inside bar: " + n + " / " + bar, n.left >= bar.left - 1 && n.right <= bar.right + 1 && n.top >= bar.top - 1 && n.bottom <= bar.bottom + 1)
    }
    nodes.zipWithNext().forEach { (a, b) -> assertTrue("controls overlap: " + a + " " + b, a.right <= b.left + 1) }
    nodes.forEach { n ->
      assertTrue("control at least 48 dp: " + (n.width / d) + " x " + (n.height / d), n.width / d >= 47.5f && n.height / d >= 47.5f)
    }
    val hangUp = rule.onNodeWithContentDescription("Hang up").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
    assertTrue("Hang up at least 48 dp: " + (hangUp.width / d), hangUp.width / d >= 47.5f && hangUp.height / d >= 47.5f)
    assertTrue("Hang up inside screen: " + hangUp + " / " + screen, hangUp.left >= screen.left - 1 && hangUp.right <= screen.right + 1 && hangUp.bottom <= screen.bottom + 1)
    assertTrue("bar above navigation area", bar.bottom <= screen.bottom - 24 * d + 1)

    val dir = System.getenv("KEYLINE_SCREENSHOT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
    if (dir != null) {
      rule.waitForIdle()
      val v = rule.activity.window.decorView
      val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
      rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
      val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
      val canvas = android.graphics.Canvas(copy)
      val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 14 * d
      }
      if (screen.top < status) canvas.drawText("12:00", 20 * d, screen.top + 26 * d, paint)
      val width = rule.activity.resources.configuration.screenWidthDp
      val name = "video-call-flip-" + (if (dark) "dark" else "light") + "-w" + width
      File(dir, name + ".png").outputStream().use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
  }
}

@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w320dp-h640dp-xhdpi")
class KeylineFlipCameraSmallTest : KeylineFlipCameraTest()

/** Narrower than 320 dp: six 48 dp controls do not fit, so flip moves into the "..." sheet. */
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w300dp-h640dp-xhdpi")
class KeylineFlipCameraNarrowTest : KeylineFlipCameraTest() {
  @Test fun moreSheetStillOffersFlipCamera() {
    dual()
    show(call(video = true))
    rule.onNodeWithTag(flip).assertDoesNotExist()
    rule.onNodeWithContentDescription("More").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("Flip camera").assertIsDisplayed()
  }
}
