package chat.simplex.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.CryptoFile
import chat.simplex.common.model.SharedPreference
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.*
import chat.simplex.res.MR
import kotlinx.coroutines.launch
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/**
 * Test support for the voice message controls: the app's real SendMsgView (and ComposeVoiceView above it) in a Robolectric activity,
 * stacked the way ComposeView stacks them, with a fake recorder and disk behind the session. COMPUTER render, not a phone.
 * Every state is set BEFORE the first composition (the shared test sandbox does not recompose after the first composition when other
 * test classes ran before), so checks never wait for a recomposition; touches are real MotionEvents sent to the compose view.
 */
/** Robolectric's test activity has no display association; the app's orientation lock asks the activity for its display. */
class WaActivity : ComponentActivity() {
  @Suppress("DEPRECATION")
  override fun getDisplay(): android.view.Display = windowManager.defaultDisplay
}

object WaHarness {
  /**
   * Fail-fast guard: if one test runs longer than [LIMIT_MS] (a spinning coroutine or looper under idleFor never returns),
   * the stack of every thread is written to the temp folder as kl2237-spin-*.txt and the test JVM is halted, so a spin fails in
   * minutes with a stack trace instead of hanging. Every build() restarts the clock.
   */
  @Volatile var LIMIT_MS = 150_000L
  @Volatile private var deadline = Long.MAX_VALUE
  @Volatile private var label = ""
  private val watchdog by lazy {
    Thread {
      while (true) {
        Thread.sleep(1000)
        if (System.currentTimeMillis() > deadline) {
          val sampled = HashMap<String, Int>()
          val clock0 = android.os.SystemClock.uptimeMillis()
          val mainT = Thread.getAllStackTraces().keys.firstOrNull { it.name.contains("Main Thread") }
          if (mainT != null) repeat(300) {
            val st = mainT.stackTrace
            val key = st.filter { e -> e.className.contains("invokeSuspend") || e.methodName.contains("invokeSuspend") || e.className.startsWith("chat.simplex") || e.className.contains("Recomposer") || e.className.contains("MotionDurationScale") || e.className.contains("AndroidUiFrameClock") || e.className.contains("Animat") || e.className.contains("Choreographer") }.take(6).joinToString(" <- ") { e -> e.className.substringAfterLast('.') + "." + e.methodName + ":" + e.lineNumber }
            sampled.merge(key, 1, Int::plus); Thread.sleep(7)
          }
          val sb = StringBuilder("clock $clock0 -> ${android.os.SystemClock.uptimeMillis()} ms over the samples; paused=${runCatching { org.robolectric.shadows.ShadowChoreographer.isPaused() }}\n");
          sb.append("main-thread samples (300):\n"); sampled.entries.sortedByDescending { it.value }.forEach { sb.append("  ${it.value}x ${it.key}\n") }
          sb.append("test exceeded ${LIMIT_MS} ms: $label\n")
          for ((t, st) in Thread.getAllStackTraces()) { sb.append("\n== ${t.name} (${t.state})\n"); st.forEach { sb.append("  at $it\n") } }
          runCatching { File(System.getProperty("java.io.tmpdir"), "kl2237-spin-${System.currentTimeMillis()}.txt").writeText(sb.toString()) }
          System.err.println("WATCHDOG: $label spun for over ${LIMIT_MS} ms; thread stacks saved to the temp folder (kl2237-spin-*.txt)")
          Runtime.getRuntime().halt(3)
        }
      }
    }.apply { isDaemon = true; name = "wa-watchdog"; start() }
  }
  /** Call from @After: no test is running, so the guard must not fire during later, unrelated tests of the same run. */
  fun disarm() { deadline = Long.MAX_VALUE }
  private fun arm(name: String) { label = name; deadline = System.currentTimeMillis() + LIMIT_MS; watchdog }
  fun str(name: String): String = generalGetString(MR.strings.values().first { androidAppContext.resources.getResourceEntryName(it.resourceId) == name })

  enum class Preset {
    /** Nothing recorded: the mic. */
    Idle,
    /** Finger holding the mic, recording (not locked). */
    Holding,
    /** Hands-free recording (locked): X, Pause, Send. */
    Locked,
    /** Paused: X, Continue, Send, draft playable. */
    Paused,
    /** A finished draft with no session (interrupted hold, max length, restored draft): X, Send. */
    Draft,
    /** A finished draft that is too short to send. */
    ShortDraft
  }

  class Cfg(
    val preset: Preset = Preset.Idle,
    val dark: Boolean = false,
    val fontScale: Float = 1f,
    val rtl: Boolean = false,
    val mic: VoiceMicState = VoiceMicState(),
    val hint: VoiceHint? = null,
    val allowedVoice: Boolean = true,
    val grantMic: Boolean = true,
    val timed: Boolean = false,
    val text: String = "",
    val sendEnabled: Boolean = true,
    val joiner: Boolean = true,
    val maxMs: Int = 300_000,
    val durations: List<Int> = listOf(3000, 2500, 2000, 2000, 2000, 2000, 2000, 2000),
    val clipMs: Int = 5200,
    val pointerOnlyScene: Boolean = false
  )

  class R(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    override fun toString() = "%.1fx%.1f centre(%.1f,%.1f) x:%.1f..%.1f y:%.1f..%.1f".format(w, h, cx, cy, l, r, t, b)
  }

  class Env(durations: List<Int>, joiner: Boolean, val maxMs: Int) {
    val disk = Keyline2237WaSessionTest.Disk()
    val joiner = Keyline2237WaSessionTest.Joiner(disk)
    val recs = ArrayList<Keyline2237WaSessionTest.Rec>()
    val durations = ArrayDeque(durations)
    val useJoiner = joiner
    fun newSession() = VoiceCaptureSession(
      newRecorder = { Keyline2237WaSessionTest.Rec(disk, durations.removeFirst()).also { recs.add(it) } },
      joiner = if (useJoiner) joiner else null,
      newPath = { disk.create("joined", 0) },
      durationOf = { null },
      maxMs = maxMs,
      fileSize = { disk.size(it) },
      deleteFile = { disk.delete(it) }
    )
  }

  class Scene(
    val cfg: Cfg, val env: Env, val controller: ActivityController<WaActivity>, val act: ComponentActivity, val root: View, val density: Float,
    val composeState: MutableState<ComposeState>, val recState: MutableState<RecordingState>, val voiceUi: VoiceUiState,
    val sends: MutableList<Int?>, val cancels: IntArray, val path: String
  ) {
    var downTime = 1_000_000L
    var clock = 1_000_000L

    fun idle() = repeat(10) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }

    @OptIn(InternalComposeUiApi::class)
    private fun viewRoot() = root as ViewRootForTest
    @OptIn(InternalComposeUiApi::class)
    fun nodes(): List<SemanticsNode> = mutableListOf<SemanticsNode>().also { walk(viewRoot().semanticsOwner.rootSemanticsNode, it) }
    private fun walk(n: SemanticsNode, acc: MutableList<SemanticsNode>) { acc.add(n); n.children.forEach { walk(it, acc) } }
    fun desc(n: SemanticsNode): String? = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(",")
    fun texts(): List<String> = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList() }
    fun dp(b: androidx.compose.ui.geometry.Rect) = R(b.left / density, b.top / density, b.right / density, b.bottom / density)
    fun node(description: String) = nodes().firstOrNull { desc(it) == description }
    fun nodeByDescription(vararg d: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { x -> x in d } == true }
    fun mic(): SemanticsNode? = nodes().firstOrNull { it.config.contains(SemanticsActions.CustomActions) }
    fun send(): SemanticsNode? = nodes().firstOrNull { desc(it) == WaHarness.str("icon_descr_send_message") }
    fun pauseOrContinue(): SemanticsNode? = nodes().firstOrNull { desc(it) == WaHarness.str("voice_pause") || desc(it) == WaHarness.str("voice_continue") }
    fun cancelButton(): SemanticsNode? = nodes().firstOrNull { desc(it) == WaHarness.str("icon_descr_cancel_file_preview") }
    fun click(n: SemanticsNode?) { n!!.config[SemanticsActions.OnClick].action!!.invoke(); idle() }

    private fun send(action: Int, x: Float, y: Float, t: Long) {
      val ev = MotionEvent.obtain(downTime, t, action, x, y, 0)
      root.dispatchTouchEvent(ev); ev.recycle()
      idle()
    }
    /** Finger down at the centre of the mic. Returns the down point (px). */
    fun down(): Pair<Float, Float> {
      val b = mic()!!.boundsInRoot
      downTime = clock
      val p = Pair(b.center.x, b.center.y)
      send(MotionEvent.ACTION_DOWN, p.first, p.second, clock)
      return p
    }
    /** Move to dx dp right and dy dp down of the down point after waiting [afterMs]. */
    fun move(from: Pair<Float, Float>, dxDp: Float, dyDp: Float, afterMs: Long = 16) {
      clock += afterMs
      send(MotionEvent.ACTION_MOVE, from.first + dxDp * density, from.second + dyDp * density, clock)
    }
    fun up(from: Pair<Float, Float>, dxDp: Float = 0f, dyDp: Float = 0f, afterMs: Long = 16) {
      clock += afterMs
      send(MotionEvent.ACTION_UP, from.first + dxDp * density, from.second + dyDp * density, clock)
    }
    fun cancelTouch(from: Pair<Float, Float>, dxDp: Float = 0f, dyDp: Float = 0f, afterMs: Long = 16) {
      clock += afterMs
      send(MotionEvent.ACTION_CANCEL, from.first + dxDp * density, from.second + dyDp * density, clock)
    }

    /** What ComposeView's recording collector does with recState (the compose state gets the voice preview); called after each step. */
    fun sync() {
      when (val s = recState.value) {
        is RecordingState.Started -> composeState.value = composeState.value.copy(preview = ComposePreview.VoicePreview(s.filePath, s.progressMs, false))
        is RecordingState.Finished -> if (s.durationMs > 300) composeState.value = composeState.value.copy(preview = ComposePreview.VoicePreview(s.filePath, s.durationMs, true))
          else cancelVoiceLikeComposeView()
        RecordingState.NotStarted -> {}
      }
      idle()
    }

    fun cancelVoiceLikeComposeView() {
      VoiceCapture.cancelAll()
      recState.value = RecordingState.NotStarted
      composeState.value = composeState.value.copy(preview = ComposePreview.NoPreview)
      cancels[0]++
    }

    fun session() = VoiceCapture.active.value
    fun bitmap(): Bitmap {
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
      v.draw(Canvas(bmp))
      return bmp
    }
    var recomposer: androidx.compose.runtime.Recomposer? = null
    fun dispose() { runCatching { controller.pause().stop().destroy() }; runCatching { recomposer?.cancel() } }
  }

  private fun speech(n: Int): FloatArray = VoicePeaks.normalize(FloatArray(n) { i ->
    val tt = i / (n - 1f)
    val env = sin(Math.PI * tt).toFloat()
    val syl = abs(sin(tt * 23f + 1.7f)) * (0.45f + 0.55f * abs(sin(tt * 5.3f + 3.4f)))
    (VoicePeaks.MIN_LEVEL + 0.92f * env * syl).coerceIn(VoicePeaks.MIN_LEVEL, 1f)
  })

  /**
   * Robolectric reuses one main thread for every test of the class but gives each test a new Looper and Choreographer, while Compose
   * caches its main UI dispatcher for the whole process (AndroidUiDispatcher.Main). From the second test on, that cached dispatcher
   * posts to a dead looper, so no LaunchedEffect or state collector ever starts again. Each scene gets its own dispatcher on its own looper.
   */
  private fun newUiDispatcherContext(): kotlin.coroutines.CoroutineContext {
    val ctor = androidx.compose.ui.platform.AndroidUiDispatcher::class.java.getDeclaredConstructor(android.view.Choreographer::class.java, android.os.Handler::class.java)
    ctor.isAccessible = true
    val d = ctor.newInstance(android.view.Choreographer.getInstance(), android.os.Handler.createAsync(Looper.getMainLooper())) as androidx.compose.ui.platform.AndroidUiDispatcher
    return d + d.frameClock
  }

  fun build(cfg: Cfg): Scene {
    arm(Thread.currentThread().stackTrace.firstOrNull { it.className.startsWith("chat.simplex.app.Keyline2237") && !it.className.contains("Harness") }?.let { it.className.substringAfterLast('.') + "." + it.methodName } ?: "?")
    VoiceCapture.active.value = null
    RecorderInterface.stopRecording = null
    androidAppContext = ApplicationProvider.getApplicationContext()
    if (cfg.grantMic) shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
    else shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
    ThemeManager.applyTheme(if (cfg.dark) DefaultTheme.DARK.themeName else DefaultTheme.LIGHT.themeName)
    val env = Env(cfg.durations, cfg.joiner, cfg.maxMs)
    val controller = Robolectric.buildActivity(WaActivity::class.java)
    val act = controller.setup().get()
    val density = act.resources.displayMetrics.density
    val path = File(System.getProperty("java.io.tmpdir"), "kl2237-wa-voice-${cfg.preset.name}.m4a").apply { writeBytes(ByteArray(64)) }.absolutePath
    VoiceWaveformCache.putForPreview(CryptoFile.plain(path), speech(VoicePeaks.DECODE_BARS))
    VoiceRecordingLevels.filePath.value = path
    VoiceRecordingLevels.levels.value = speech(120).toList()

    val recState = mutableStateOf<RecordingState>(RecordingState.NotStarted)
    val voiceUi = VoiceUiState(newSession = { env.newSession() })
    voiceUi.mic.value = cfg.mic
    voiceUi.hint.value = cfg.hint
    var preview: ComposePreview = ComposePreview.NoPreview
    when (cfg.preset) {
      Preset.Idle -> {}
      Preset.Holding, Preset.Locked, Preset.Paused -> {
        val s = env.newSession()
        val live = s.start(object : VoiceCaptureListener {
          override fun progress(path: String, ms: Int) { if (recState.value is RecordingState.Started) recState.value = RecordingState.Started(path, ms) }
          override fun ended(draft: VoiceDraft?, reason: VoiceEnd) { if (recState.value is RecordingState.Started && draft != null) recState.value = RecordingState.Finished(draft.path, draft.ms) }
        })
        VoiceCapture.active.value = s
        if (cfg.preset != Preset.Holding) s.locked.value = true
        if (cfg.preset == Preset.Paused) {
          val d = s.pause()!!
          recState.value = RecordingState.Finished(d.path, d.ms)
          preview = ComposePreview.VoicePreview(d.path, d.ms, true)
          VoiceWaveformCache.putForPreview(CryptoFile.plain(d.path), speech(VoicePeaks.DECODE_BARS))
        } else {
          recState.value = RecordingState.Started(live, 5200)
          preview = ComposePreview.VoicePreview(live, 5200, false)
          VoiceRecordingLevels.filePath.value = live
        }
      }
      Preset.Draft -> { recState.value = RecordingState.Finished(path, cfg.clipMs); preview = ComposePreview.VoicePreview(path, cfg.clipMs, true) }
      Preset.ShortDraft -> { recState.value = RecordingState.Finished(path, 500); preview = ComposePreview.VoicePreview(path, 500, true) }
    }
    val composeState = mutableStateOf(ComposeState(message = ComposeMessage(cfg.text), preview = preview, useLinkPreviews = false))
    val sends = ArrayList<Int?>()
    val cancels = IntArray(1)
    lateinit var scene: Scene
    val dirRtl = cfg.rtl
    // Compose's Popup (the swipe-up lock hint) polls its position once per frame, forever, while it is shown. A phone
    // does that harmlessly, one cheap callback per vsync; Robolectric's paused looper never goes idle while it runs. Compose's
    // own test rule solves this the same way: a Recomposer whose effect context carries an InfiniteAnimationPolicy that stops infinite loops.
    val noInfiniteLoops = object : androidx.compose.ui.platform.InfiniteAnimationPolicy {
      override suspend fun <R> onInfiniteOperation(block: suspend () -> R): R = throw kotlinx.coroutines.CancellationException("infinite frame loop stopped in test")
    }
    val effectContext = newUiDispatcherContext() + noInfiniteLoops
    val recomposer = androidx.compose.runtime.Recomposer(effectContext)
    kotlinx.coroutines.CoroutineScope(effectContext).launch { recomposer.runRecomposeAndApplyChanges() }
    act.setContent(recomposer) {
      CompositionLocalProvider(
        LocalDensity provides Density(density, cfg.fontScale),
        LocalLayoutDirection provides (if (dirRtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
      ) {
        SimpleXTheme(darkTheme = cfg.dark) {
          Column(Modifier.fillMaxSize().background(MaterialTheme.colors.background), verticalArrangement = Arrangement.Bottom) {
            val p = composeState.value.preview
            if (p is ComposePreview.VoicePreview) {
              ComposeVoiceView(p.voice, p.durationMs, finishedRecording = p.finished, cancelEnabled = true, cancelVoice = { scene.cancelVoiceLikeComposeView() })
            }
            Surface(color = MaterialTheme.colors.background, contentColor = MaterialTheme.colors.onBackground) {
              Column {
                Divider()
                Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.Bottom) {
                  SendMsgView(
                    composeState, showVoiceRecordIcon = true, recState, isDirectChat = true,
                    liveMessageAlertShown = SharedPreference(get = { false }, set = {}),
                    sendMsgEnabled = true, userCantSendReason = null, sendButtonEnabled = cfg.sendEnabled,
                    nextConnect = false, needToAllowVoiceToContact = false, allowedVoiceByPrefs = cfg.allowedVoice,
                    allowVoiceToContact = {}, placeholder = "Message", sendMessage = { sends.add(it) }, editPrevMessage = {},
                    onFilesPasted = {}, onMessageChange = {}, textStyle = remember { mutableStateOf(TextStyle.Default) },
                    timedMessageAllowed = cfg.timed,
                    cancelVoice = { scene.cancelVoiceLikeComposeView() },
                    voiceUi = voiceUi
                  )
                }
              }
            }
          }
        }
      }
    }
    fun idle() = repeat(14) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
    idle()
    val views = mutableListOf<View>().also { findViews(act.window.decorView, it) }
    val root = views.filterIsInstance<ViewRootForTest>().first() as View
    scene = Scene(cfg, env, controller, act, root, density, composeState, recState, voiceUi, sends, cancels, path)
    scene.recomposer = recomposer
    return scene
  }

  private fun findViews(v: View, out: MutableList<View>) { out.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) findViews(v.getChildAt(i), out) }
}
