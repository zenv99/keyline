package chat.simplex.app

import android.Manifest
import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.CryptoFile
import chat.simplex.common.model.SharedPreference
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.*
import chat.simplex.res.MR
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/**
 * KeyLine voice bar: the cancel X and the Send arrow (and Stop while recording) drawn by the app's real composables
 * (ComposeVoiceView above SendMsgView, stacked the way ComposeView stacks them), measured from the real layout and the
 * rendered pixels. RENDER on the computer under Robolectric, not a phone. Images are written only when KEYLINE_SCREENSHOT_DIR is set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline237VoiceButtonsRender {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  /** A rectangle in dp, in the compose root. */
  data class R(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    override fun toString() = "%.1fx%.1f centre(%.1f,%.1f) x:%.1f..%.1f y:%.1f..%.1f".format(w, h, cx, cy, l, r, t, b)
  }
  /** touch = semantics bounds; circle = filled accent-colour area of the rendered pixels; icon = the glyph drawn inside the circle. */
  data class Btn(val touch: R, val circle: R?, val icon: R?)
  /** MicSlot = recording just started, before the tap: the 60 dp mic sits exactly where Stop appears. Recording = after tapping it (Stop). */
  enum class Mode { Recorded, Recording, MicSlot, Text, File }
  data class Scene(val width: R, val cancel: Btn?, val action: Btn?, val actionName: String, val bmp: Bitmap, val cancelClicks: Int, val crowding: List<String>)

  private fun speech(n: Int): FloatArray = VoicePeaks.normalize(FloatArray(n) { i ->
    val tt = i / (n - 1f)
    val env = sin(Math.PI * tt).toFloat()
    val syl = abs(sin(tt * 23f + 1.7f)) * (0.45f + 0.55f * abs(sin(tt * 5.3f + 3.4f)))
    (VoicePeaks.MIN_LEVEL + 0.92f * env * syl).coerceIn(VoicePeaks.MIN_LEVEL, 1f)
  })

  private fun str(name: String) = generalGetString(MR.strings.values().first { androidAppContext.resources.getResourceEntryName(it.resourceId) == name })

  private fun findViews(v: View, out: MutableList<View>) { out.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) findViews(v.getChildAt(i), out) }

  private fun walk(n: SemanticsNode, acc: MutableList<SemanticsNode>) { acc.add(n); n.children.forEach { walk(it, acc) } }

  private fun desc(n: SemanticsNode): String? = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(",")

  /** recording = hands-free recording after a tap (X above Stop); otherwise the finished clip (X above Send). */
  @OptIn(InternalComposeUiApi::class)
  private fun scene(mode: Mode, dark: Boolean, fontScale: Float, name: String?, cancelEnabled: Boolean = true): Scene {
    val recording = mode == Mode.Recording || mode == Mode.MicSlot
    var cancelClicks = 0
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
    val path = File(System.getProperty("java.io.tmpdir"), "kl237-voice-${if (recording) "rec" else "done"}.m4a").apply { writeBytes(ByteArray(64)) }.absolutePath
    VoiceWaveformCache.putForPreview(CryptoFile.plain(path), speech(VoicePeaks.DECODE_BARS))
    VoiceRecordingLevels.filePath.value = path
    VoiceRecordingLevels.levels.value = speech(120).toList()
    // the theme comes from the app's theme manager (the darkTheme argument of SimpleXTheme is ignored by the app)
    ThemeManager.applyTheme(if (dark) DefaultTheme.DARK.themeName else DefaultTheme.LIGHT.themeName)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val density = act.resources.displayMetrics.density
    var primary = 0
    val composeState = mutableStateOf(when (mode) {
      Mode.Text -> ComposeState(message = ComposeMessage("Hello"), useLinkPreviews = false)
      Mode.File -> ComposeState(useLinkPreviews = false)
      else -> ComposeState(preview = ComposePreview.VoicePreview(path, 5200, !recording), useLinkPreviews = false)
    })
    val recState = mutableStateOf<RecordingState>(when (mode) {
      Mode.Recording, Mode.MicSlot -> RecordingState.Started(path, 5200)
      Mode.Recorded -> RecordingState.Finished(path, 5200)
      else -> RecordingState.NotStarted
    })
    val nudge = mutableStateOf(0)
    act.setContent {
      CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
        SimpleXTheme(darkTheme = dark) {
          val primaryNow = MaterialTheme.colors.primary.toArgb()
          SideEffect { primary = primaryNow }
          nudge.value
          Column(Modifier.fillMaxSize().background(MaterialTheme.colors.background), verticalArrangement = Arrangement.Bottom) {
            when (mode) {
              Mode.File -> ComposeFileView("test.txt", cancelFile = { cancelClicks++ }, cancelEnabled = cancelEnabled)
              Mode.Text -> {}
              else -> ComposeVoiceView(path, 5200, finishedRecording = !recording, cancelEnabled = cancelEnabled, cancelVoice = { cancelClicks++ })
            }
            Surface(color = MaterialTheme.colors.background, contentColor = MaterialTheme.colors.onBackground) {
              Column {
                Divider()
                Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.Bottom) {
                  SendMsgView(
                    composeState, showVoiceRecordIcon = true, recState, isDirectChat = true,
                    liveMessageAlertShown = SharedPreference(get = { false }, set = {}),
                    sendMsgEnabled = true, userCantSendReason = null, sendButtonEnabled = true,
                    nextConnect = false, needToAllowVoiceToContact = false, allowedVoiceByPrefs = true,
                    allowVoiceToContact = {}, placeholder = "", sendMessage = {}, editPrevMessage = {},
                    onFilesPasted = {}, onMessageChange = {}, textStyle = remember { mutableStateOf(TextStyle.Default) }
                  )
                }
              }
            }
          }
        }
      }
    }
    // state changed by the test (the mic click) is pushed to Compose by hand, so this does not depend on which test ran before
    fun idle() = repeat(14) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
    idle()
    val views = mutableListOf<View>().also { findViews(act.window.decorView, it) }
    val root = views.filterIsInstance<ViewRootForTest>().first()
    fun nodes(): List<SemanticsNode> = mutableListOf<SemanticsNode>().also { walk(root.semanticsOwner.rootSemanticsNode, it) }
    fun micNode() = nodes().filter { it.config.contains(SemanticsActions.OnClick) && desc(it) == null && it.boundsInRoot.width in 55f * density..65f * density }.maxByOrNull { it.boundsInRoot.bottom }
    if (mode == Mode.Recording) {
      // tap the mic (real semantics click action): recording goes on hands-free and Stop replaces the mic
      val mic = nodes().filter { it.config.contains(SemanticsActions.OnClick) && desc(it) == null && it.boundsInRoot.width in 55f * density..65f * density }.maxByOrNull { it.boundsInRoot.bottom }
      assertNotNull("mic button not found", mic)
      // Compose in the shared test sandbox can miss a state write made straight from a semantics action until something else
      // has recomposed once; the nudge below makes that deterministic (it only re-reads a counter, nothing is drawn from it)
      nudge.value++
      idle()
      mic!!.config[SemanticsActions.OnClick].action!!.invoke()
      idle()
    }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    val loc = IntArray(2); (root as View).getLocationInWindow(loc)
    val all = nodes()
    fun dp(b: androidx.compose.ui.geometry.Rect) = R(b.left / density, b.top / density, b.right / density, b.bottom / density)
    fun px(b: androidx.compose.ui.geometry.Rect) = intArrayOf(b.left.toInt() + loc[0], b.top.toInt() + loc[1], b.right.toInt() + loc[0], b.bottom.toInt() + loc[1])
    fun close(c: Int, ref: Int, tol: Int) = (0..2).all { abs(((c shr (it * 8)) and 255) - ((ref shr (it * 8)) and 255)) <= tol }
    fun btn(n: SemanticsNode?): Btn? {
      if (n == null) return null
      val tb = px(n.boundsInRoot)
      var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
      for (y in tb[1].coerceAtLeast(0) until tb[3].coerceAtMost(bmp.height)) for (x in tb[0].coerceAtLeast(0) until tb[2].coerceAtMost(bmp.width))
        if (close(bmp.getPixel(x, y), primary, 6)) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
      if (r < 0) return Btn(dp(n.boundsInRoot), null, null)
      val circle = R((l - loc[0]) / density, (t - loc[1]) / density, (r + 1 - loc[0]) / density, (b + 1 - loc[1]) / density)
      // glyph: pixels inside the circle (inset 3 px from its edge) that are not the accent colour
      val inset = 3
      var il = Int.MAX_VALUE; var it_ = Int.MAX_VALUE; var ir = -1; var ib = -1
      for (y in (t + inset)..(b - inset)) for (x in (l + inset)..(r - inset)) {
        val dx = x - (l + r) / 2f; val dy = y - (t + b) / 2f
        val rad = (r - l) / 2f - inset
        if (dx * dx + dy * dy > rad * rad) continue
        if (!close(bmp.getPixel(x, y), primary, 40)) { if (x < il) il = x; if (x > ir) ir = x; if (y < it_) it_ = y; if (y > ib) ib = y }
      }
      val icon = if (ir < 0) null else R((il - loc[0]) / density, (it_ - loc[1]) / density, (ir + 1 - loc[0]) / density, (ib + 1 - loc[1]) / density)
      return Btn(dp(n.boundsInRoot), circle, icon)
    }
    val cancelDesc = str("icon_descr_cancel_file_preview")
    val sendDesc = str("icon_descr_send_message")
    val recDesc = str("icon_descr_record_voice_message")
    val cancel = all.firstOrNull { desc(it) == cancelDesc }
    val send = all.firstOrNull { desc(it) == sendDesc }
    val stop = all.firstOrNull { desc(it) == recDesc && it.config.contains(SemanticsActions.OnClick) }
    // the X really cancels: run its click action
    cancel?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
    val rootR = dp(root.semanticsOwner.rootSemanticsNode.boundsInRoot)
    if (name != null && out != null) File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val actionName = when (mode) { Mode.Recording -> "stop"; Mode.MicSlot -> "mic"; else -> "send" }
    val actionNode = when (mode) { Mode.Recording -> stop; Mode.MicSlot -> micNode(); Mode.File -> null; else -> send }
    val c = btn(cancel); val a = btn(actionNode)
    // anything else that overlaps the X's touch area (the timer, the play button and the waveform must stay clear of it)
    val crowding = if (cancel == null) emptyList() else all.filter { n ->
      n !== cancel && n.children.isEmpty() && n.boundsInRoot.width < 300f * density && n.boundsInRoot.overlaps(cancel.boundsInRoot)
    }.map { (desc(it) ?: "node") + " " + dp(it.boundsInRoot) }
    val line = "SCENE $name width=%.0fdp font=%.1f dark=%s recording=%s | cancel touch=%s circle=%s icon=%s | %s touch=%s circle=%s icon=%s".format(
      rootR.w, fontScale, dark, recording, c?.touch, c?.circle, c?.icon, actionName, a?.touch, a?.circle, a?.icon)
    println(line + (if (crowding.isEmpty()) "" else " | CROWDING " + crowding))
    if (name != null && out != null) File(out, "measurements.txt").appendText(line + "\n")
    return Scene(rootR, c, a, actionName, bmp, cancelClicks, crowding)
  }

  private fun all(name: String, fontScale: Float) {
    for (mode in listOf(Mode.Recorded, Mode.Recording, Mode.Text, Mode.File)) for (dark in listOf(false, true))
      scene(mode, dark, fontScale, "$name-${mode.name.lowercase()}-${if (dark) "dark" else "light"}")
  }

  /** The picture runs tap the mic to reach the Stop state: after the first composition, a state write does not recompose when other test classes ran before this one in the same sandbox (checked with a plain counter, no app code), so they run alone (KEYLINE_SCREENSHOT_DIR set), like the other render suites. */
  @Test fun render_normal_width_font_1() { Assume.assumeTrue(out != null); all("normal-f1", 1f) }

  @Config(qualifiers = "w320dp-h640dp-xxhdpi")
  @Test fun render_narrow_320_font_2() { Assume.assumeTrue(out != null); all("narrow320-f2", 2f) }

  // ---- assertions on the real layout and the rendered pixels (the images above are the same scenes) ----

  private fun near(msg: String, a: Float, b: Float, tol: Float) = assertEquals(msg + " (" + a + " vs " + b + ")", a.toDouble(), b.toDouble(), tol.toDouble())

  private fun sameSizeAndLine(sc: Scene) {
    val x = sc.cancel!!; val a = sc.action!!; val n = sc.actionName
    assertTrue("X touch target at least 48dp", x.touch.w >= 48f && x.touch.h >= 48f)
    assertTrue("$n touch target at least 48dp", a.touch.w >= 48f && a.touch.h >= 48f)
    near("touch width X vs $n", x.touch.w, a.touch.w, 0.5f)
    near("touch height X vs $n", x.touch.h, a.touch.h, 0.5f)
    near("circle width X vs $n", x.circle!!.w, a.circle!!.w, 1f)
    near("circle height X vs $n", x.circle.h, a.circle.h, 1f)
    near("one centre line, touch X vs $n", x.touch.cx, a.touch.cx, 0.5f)
    near("one centre line, circle X vs $n", x.circle.cx, a.circle.cx, 0.5f)
    // glyph weight: the X and the send arrow fill the same box (Stop's square is a solid shape, so only its centre is compared)
    assertNotNull(x.icon); assertNotNull(a.icon)
    if (n == "send") { near("glyph width X vs send", x.icon!!.w, a.icon!!.w, 2f); near("glyph height X vs send", x.icon.h, a.icon.h, 2f) }
    near("glyph centre X vs $n", x.icon!!.cx, a.icon!!.cx, 0.5f)
  }

  private fun checkAll(fontScale: Float, tag: String) {
    for (dark in listOf(false, true)) {
      val recorded = scene(Mode.Recorded, dark, fontScale, null)
      val micSlot = scene(Mode.MicSlot, dark, fontScale, null)
      sameSizeAndLine(recorded)
      sameSizeAndLine(micSlot)
      // the X does not jump sideways between the two states, and Send sits where the mic / Stop sits
      near("$tag X x recorded vs recording", recorded.cancel!!.touch.cx, micSlot.cancel!!.touch.cx, 0.5f)
      near("$tag Send x vs mic x", recorded.action!!.touch.cx, micSlot.action!!.touch.cx, 0.5f)
      near("$tag Send vs mic circle", recorded.action.circle!!.w, micSlot.action.circle!!.w, 1f)
      near("$tag Send vs mic bottom", recorded.action.touch.b, micSlot.action.touch.b, 0.5f)
      // the mic size from 2.2.36 is untouched
      near("mic touch", micSlot.action.touch.w, 60f, 0.5f)
      near("mic circle", micSlot.action.circle!!.w, 60f, 1f)
      // nothing else sits under the X's touch area (timer, play button, waveform stay clear)
      assertEquals("$tag recorded crowding", emptyList<String>(), recorded.crowding)
      assertEquals("$tag recording crowding", emptyList<String>(), micSlot.crowding)
      // the X cancels (its click action ran once) and still has its description
      assertEquals(1, recorded.cancelClicks)
      assertEquals(1, micSlot.cancelClicks)
    }
  }

  /** After tapping the mic: X above Stop, Stop still the 60 dp circle with the 18 dp square. Isolated run only (see the render tests). */
  private fun checkStopState(fontScale: Float, tag: String) {
    Assume.assumeTrue("Stop state needs a tap and a recomposition; run with KEYLINE_SCREENSHOT_DIR set", out != null)
    for (dark in listOf(false, true)) {
      val recording = scene(Mode.Recording, dark, fontScale, null)
      sameSizeAndLine(recording)
      val a = recording.action!!
      near("Stop touch", a.touch.w, 60f, 0.5f)
      near("Stop circle", a.circle!!.w, 60f, 1f)
      near("Stop icon", a.icon!!.w, 18f, 1f)
      assertEquals("$tag Stop crowding", emptyList<String>(), recording.crowding)
      assertEquals(1, recording.cancelClicks)
    }
  }

  @Test fun x_send_and_stop_are_equal_at_normal_width() = checkAll(1f, "411dp/1.0")

  @Test fun stop_state_at_normal_width() = checkStopState(1f, "411dp/1.0")

  @Config(qualifiers = "w320dp-h640dp-xxhdpi")
  @Test fun stop_state_at_320dp_and_font_2() = checkStopState(2f, "320dp/2.0")

  @Config(qualifiers = "w320dp-h640dp-xxhdpi")
  @Test fun x_send_and_stop_are_equal_at_320dp_and_font_2() {
    checkAll(2f, "320dp/2.0")
    assertEquals(320f, scene(Mode.Recorded, false, 2f, null).width.w, 0.5f)
  }

  @Test fun send_in_ordinary_text_messages_is_unchanged() {
    for (dark in listOf(false, true)) {
      val s = scene(Mode.Text, dark, 1f, null)
      assertNull(s.cancel)
      val a = s.action!!
      near("text Send touch", a.touch.w, 48f, 0.5f)
      assertTrue("text Send circle stays the small one", a.circle!!.w in 26f..29f)
      near("text Send sits 32dp in from the right edge", s.width.r - a.touch.cx, 32f, 0.5f)
    }
  }

  @Test fun x_on_other_previews_is_unchanged() {
    for (dark in listOf(false, true)) {
      val s = scene(Mode.File, dark, 1f, null)
      val x = s.cancel!!
      near("file X touch", x.touch.w, 56f, 0.5f)
      assertTrue("file X circle", x.circle!!.w in 52f..55f)
      near("file X sits 32dp in from the right edge", s.width.r - x.touch.cx, 32f, 0.5f)
      assertEquals(1, s.cancelClicks)
    }
  }

  @Test fun x_is_not_drawn_when_cancel_is_disabled() {
    val s = scene(Mode.Recorded, false, 1f, null, cancelEnabled = false)
    assertNull(s.cancel)
  }

  @Test fun source_keeps_the_shared_x_defaults_and_the_mic_untouched() {
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val chat = "common/src/commonMain/kotlin/chat/simplex/common/views/chat/"
    val cancel = File(mp, chat + "ComposePreviewCancelButton.kt").readText()
    assertTrue(cancel.contains("val ComposePreviewCancelIconSize = 48.dp"))
    assertTrue(cancel.contains("val ComposePreviewCancelCircleSize = 54.dp"))
    assertTrue(cancel.contains("val ComposePreviewCancelTargetSize = 56.dp"))
    assertTrue(cancel.contains("val ComposePreviewCancelStroke = 5.5.dp"))
    val dims = File(mp, chat + "VoiceMicGesture.kt").readText()
    assertTrue(dims.contains("const val TOUCH_DP = 60") && dims.contains("const val CIRCLE_DP = 60") && dims.contains("const val ICON_DP = 36"))
    assertTrue(dims.contains("const val LOCK_THRESHOLD_DP = 64f"))
    val voice = File(mp, chat + "ComposeVoiceView.kt").readText()
    assertTrue(voice.contains("const val TOUCH_DP = VoiceMicDims.TOUCH_DP") && voice.contains("const val CIRCLE_DP = VoiceMicDims.CIRCLE_DP"))
  }
}
