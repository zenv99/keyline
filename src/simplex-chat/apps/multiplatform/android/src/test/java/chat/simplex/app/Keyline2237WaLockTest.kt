package chat.simplex.app

import chat.simplex.common.platform.RecorderInterface
import chat.simplex.common.platform.VoiceRecordingLevels
import chat.simplex.common.views.chat.AudioJoiner
import chat.simplex.common.views.chat.VoiceCaptureListener
import chat.simplex.common.views.chat.VoiceCaptureSession
import chat.simplex.common.views.chat.VoiceDraft
import chat.simplex.common.views.chat.VoiceEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The session against recorders that behave like the real one: they call back from their own thread, and stop() waits for that
 * thread to finish (RecorderNative.stop() does runBlocking { progressJob.cancelAndJoin() } and the job's completion handler calls back).
 * A recorder is never stopped while the session's state lock is held, so none of these may hang. Every action has a timeout.
 */
class Keyline2237WaLockTest {
  class SDisk {
    private val files = LinkedHashMap<String, Long>()
    private var n = 0
    @Synchronized fun create(prefix: String, size: Long = 1000): String { val p = "/tmp/$prefix-${++n}.m4a"; files[p] = size; return p }
    @Synchronized fun size(p: String) = files[p] ?: 0L
    @Synchronized fun delete(p: String) { files.remove(p) }
    @Synchronized fun put(p: String, size: Long) { files[p] = size }
    @Synchronized fun keys(): Set<String> = files.keys.toSet()
  }

  class SJoiner(val disk: SDisk) : AudioJoiner {
    override fun join(inputs: List<String>, output: String): Boolean { disk.put(output, inputs.sumOf { disk.size(it) }); return true }
  }

  /** Thread-based recorder: progress ticks from its own thread; when the thread ends (stopped, or the maximum length) it reports the final length. */
  class LiveRec(val disk: SDisk, val ms: Int, val stopReturns: Int = ms) : RecorderInterface {
    @Volatile var cancelled = false
    @Volatile var hit = false
    val stopCalls = AtomicInteger()
    @Volatile var cb: ((Int?, Boolean) -> Unit)? = null
    @Volatile var path = ""
    private var th: Thread? = null
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      cb = onProgressUpdate
      path = disk.create("seg")
      VoiceRecordingLevels.filePath.value = path
      VoiceRecordingLevels.levels.value = priorLevels
      th = Thread({
        try {
          var pos = 0
          while (!cancelled && !hit) { onProgressUpdate(pos, false); pos += 10; Thread.sleep(1) }
        } finally {
          onProgressUpdate(if (hit) maxDurationMs else ms, true)
        }
      }, "kl-rec").apply { isDaemon = true; start() }
      return path
    }
    override fun stop(): Int {
      stopCalls.incrementAndGet()
      RecorderInterface.stopRecording = null
      cancelled = true
      th?.join()
      return stopReturns
    }
  }

  /** The same structure as RecorderNative: a coroutine job ticks; its completion handler reports the final length; stop() is runBlocking { cancelAndJoin() }. */
  class CoRec(val disk: SDisk, val ms: Int) : RecorderInterface {
    val stopCalls = AtomicInteger()
    private var job: Job? = null
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      val path = disk.create("seg")
      VoiceRecordingLevels.filePath.value = path
      VoiceRecordingLevels.levels.value = priorLevels
      job = CoroutineScope(Dispatchers.Default).launch {
        var pos = 0
        while (isActive) { onProgressUpdate(pos, false); pos += 10; delay(1) }
      }.apply { invokeOnCompletion { onProgressUpdate(ms, true) } }
      return path
    }
    override fun stop(): Int {
      stopCalls.incrementAndGet()
      RecorderInterface.stopRecording = null
      runBlocking { job?.cancelAndJoin() }
      job = null
      return ms
    }
  }

  /** The recorder already stopped itself (its own maximum-length stop): stop() answers 0 at once. The final length is reported before it returns, later, or never. */
  class SelfStoppedRec(val disk: SDisk, val size: Long = 1000, val reportBeforeReturn: Int? = null, val reportLater: Int? = null) : RecorderInterface {
    val stopCalls = AtomicInteger()
    @Volatile var cb: ((Int?, Boolean) -> Unit)? = null
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      cb = onProgressUpdate
      return disk.create("seg", size).also { VoiceRecordingLevels.filePath.value = it; VoiceRecordingLevels.levels.value = priorLevels }
    }
    override fun stop(): Int {
      stopCalls.incrementAndGet(); RecorderInterface.stopRecording = null
      reportBeforeReturn?.let { cb?.invoke(it, true) }
      reportLater?.let { v -> Thread({ Thread.sleep(60); cb?.invoke(v, true) }, "kl-rec").apply { isDaemon = true; start() } }
      return 0
    }
  }

  /** What RecorderNative does: stop() answers 0 once filePath is cleared, the info listener (own thread) stops it at the maximum length, the job reports the final length. */
  class NativeLikeRec(val disk: SDisk, val ms: Int, val infoDelayMs: Long) : RecorderInterface {
    @Volatile var filePath: String? = null
    @Volatile var cancelled = false
    val stops = AtomicInteger()
    private var th: Thread? = null
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      val p = disk.create("seg"); filePath = p
      VoiceRecordingLevels.filePath.value = p; VoiceRecordingLevels.levels.value = priorLevels
      th = Thread({ try { while (!cancelled) { onProgressUpdate(10, false); Thread.sleep(1) } } finally { onProgressUpdate(ms, true) } }, "kl-rec").apply { isDaemon = true; start() }
      Thread({ Thread.sleep(infoDelayMs); stop() }, "kl-info").apply { isDaemon = true; start() }   // MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
      return p
    }
    override fun stop(): Int {
      stops.incrementAndGet()
      filePath ?: return 0
      RecorderInterface.stopRecording = null
      cancelled = true
      Thread.sleep(2)
      th?.join()
      filePath = null
      return ms
    }
  }

  class Events : VoiceCaptureListener {
    val progress = CopyOnWriteArrayList<Pair<String, Int>>()
    val ended = CopyOnWriteArrayList<Pair<VoiceDraft?, VoiceEnd>>()
    @Volatile var onEnded: ((VoiceDraft?, VoiceEnd) -> Unit)? = null
    override fun progress(path: String, ms: Int) { progress.add(path to ms) }
    override fun ended(draft: VoiceDraft?, reason: VoiceEnd) { ended.add(draft to reason); onEnded?.invoke(draft, reason) }
  }

  private lateinit var disk: SDisk
  private val recs = CopyOnWriteArrayList<RecorderInterface>()
  private val lengths = ConcurrentLinkedDeque<Int>()
  private lateinit var ev: Events
  private val pool = Executors.newCachedThreadPool { r -> Thread(r, "kl-op").apply { isDaemon = true } }

  @Before fun setUp() { disk = SDisk(); recs.clear(); lengths.clear(); ev = Events(); RecorderInterface.stopRecording = null }
  @After fun tearDown() { RecorderInterface.stopRecording = null; pool.shutdownNow() }

  private fun session(maxMs: Int = 300_000, co: Boolean = false) = VoiceCaptureSession(
    newRecorder = { val ms = lengths.pollFirst() ?: 3000; (if (co) CoRec(disk, ms) else LiveRec(disk, ms)).also { recs.add(it) } },
    joiner = SJoiner(disk),
    newPath = { disk.create("joined", 0) },
    durationOf = { null },
    maxMs = maxMs,
    maxBytes = 4L * 1024 * 1024,
    fileSize = { disk.size(it) },
    deleteFile = { disk.delete(it) }
  )

  private fun stackOfOurThreads(): String =
    Thread.getAllStackTraces().filter { it.key.name.startsWith("kl-") || it.key.name.contains("DefaultDispatcher") }
      .entries.joinToString("\n") { it.key.name + ":\n" + it.value.take(12).joinToString("\n") { f -> "    at $f" } }

  private fun <T> wait(f: Future<T>, ms: Long = 6000): T =
    try { f.get(ms, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) { fail("HANG (no answer in $ms ms)\n" + stackOfOurThreads()); throw e }

  private fun <T> within(ms: Long = 6000, f: () -> T): T = wait(pool.submit(Callable { f() }), ms)

  /** Runs two actions at the same moment and waits for both. */
  private fun <A, B> race(a: () -> A, b: () -> B): Pair<A, B> {
    val gate = CyclicBarrier(2)
    val fa = pool.submit(Callable { gate.await(); a() })
    val fb = pool.submit(Callable { gate.await(); b() })
    return wait(fa) to wait(fb)
  }

  private fun lockIt(s: VoiceCaptureSession) { s.locked.value = true }
  private fun started(s: VoiceCaptureSession, vararg ms: Int): String { ms.forEach { lengths.add(it) }; return within { s.start(ev) }.also { assertTrue(it.isNotEmpty()) } }
  private fun live(i: Int) = recs[i] as LiveRec

  // ---- every way of stopping, with a recorder that calls back from its own thread ----

  @Test fun let_go_sends_the_clip_and_the_recorder_is_stopped_once() {
    val s = session(); started(s, 3000); Thread.sleep(20)
    val d = within { s.finish() }!!
    assertEquals(3000, d.ms); assertEquals(setOf(d.path), disk.keys()); assertEquals(1, live(0).stopCalls.get())
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value); assertTrue(ev.ended.isEmpty())
  }

  @Test fun send_while_locked_stops_and_keeps_the_clip() {
    val s = session(); started(s, 4200); lockIt(s); Thread.sleep(20)
    val d = within { s.finish() }!!
    assertEquals(4200, d.ms); assertEquals(setOf(d.path), disk.keys()); assertEquals(1, live(0).stopCalls.get())
  }

  @Test fun pause_then_continue_then_send_joins_both_parts() {
    val s = session(); started(s, 2000, 1500); lockIt(s); Thread.sleep(10)
    val p = within { s.pause() }!!
    assertEquals(2000, p.ms); assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value)
    assertTrue(within { s.resume() }.isNotEmpty()); Thread.sleep(10)
    val d = within { s.finish() }!!
    assertEquals(3500, d.ms); assertEquals(setOf(d.path), disk.keys())
    assertEquals(1, live(0).stopCalls.get()); assertEquals(1, live(1).stopCalls.get())
  }

  @Test fun delete_while_recording_removes_everything() {
    val s = session(); started(s, 3000); lockIt(s); Thread.sleep(10)
    within { s.discard() }
    assertTrue(disk.keys().isEmpty()); assertEquals(1, live(0).stopCalls.get()); assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
  }

  @Test fun slide_cancel_while_recording_removes_everything() {
    val s = session(); started(s, 3000); Thread.sleep(10)
    within { s.discard() }
    assertTrue(disk.keys().isEmpty()); assertEquals(1, live(0).stopCalls.get()); assertTrue(ev.ended.isEmpty())
  }

  @Test fun release_after_send_keeps_only_the_sent_clip_and_does_not_hang() {
    val s = session(); started(s, 2000, 1500); lockIt(s)
    val p = within { s.pause() }!!; within { s.resume() }; Thread.sleep(10)
    within { s.release(p.path) }
    assertEquals(setOf(p.path), disk.keys()); assertEquals(1, live(1).stopCalls.get())
  }

  @Test fun a_call_while_holding_keeps_a_draft_and_tells_the_screen_once() {
    val s = session(); started(s, 3000); Thread.sleep(10)
    within { s.interrupt() }
    assertEquals(1, ev.ended.size); val d = ev.ended[0].first!!
    assertEquals(VoiceEnd.Interrupted, ev.ended[0].second); assertEquals(3000, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun a_screen_lock_while_locked_pauses_and_can_continue() {
    val s = session(); started(s, 2500, 1000); lockIt(s); Thread.sleep(10)
    within { s.interrupt() }
    assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value); assertEquals(1, ev.ended.size)
    assertTrue(within { s.resume() }.isNotEmpty()); val d = within { s.finish() }!!
    assertEquals(3500, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun the_recorder_hitting_the_maximum_by_itself_keeps_a_draft() {
    val s = session(maxMs = 4000); started(s, 3000); Thread.sleep(10)
    live(0).hit = true
    val t0 = System.currentTimeMillis(); while (ev.ended.isEmpty() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(2)
    assertEquals(1, ev.ended.size); assertEquals(VoiceEnd.MaxLength, ev.ended[0].second)
    assertEquals(4000, ev.ended[0].first!!.ms); assertEquals(setOf(ev.ended[0].first!!.path), disk.keys()); assertEquals(0, live(0).stopCalls.get())
  }

  // ---- the same through the real RecorderNative structure (coroutine job, completion handler, runBlocking cancelAndJoin) ----

  @Test fun native_structure_let_go() {
    val s = session(co = true); started(s, 3000); Thread.sleep(20)
    val d = within { s.finish() }!!
    assertEquals(setOf(d.path), disk.keys()); assertEquals(3000, d.ms); assertEquals(1, (recs[0] as CoRec).stopCalls.get())
  }

  @Test fun native_structure_pause_continue_send() {
    val s = session(co = true); started(s, 2000, 1000); lockIt(s); Thread.sleep(10)
    assertNotNull(within { s.pause() }); assertTrue(within { s.resume() }.isNotEmpty()); Thread.sleep(10)
    val d = within { s.finish() }!!
    assertEquals(3000, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun native_structure_delete_and_interrupt() {
    val s = session(co = true); started(s, 3000); Thread.sleep(10)
    within { s.interrupt() }
    assertEquals(1, ev.ended.size); assertEquals(1, disk.keys().size)
    within { s.discard() }
    assertTrue(disk.keys().isEmpty())
    val s2 = session(co = true); started(s2, 3000); Thread.sleep(10)
    within { s2.discard() }
    assertTrue(disk.keys().isEmpty())
  }

  // ---- two things at once while the recorder is being stopped ----

  @Test fun a_double_send_stops_once_and_both_get_the_same_clip() {
    repeat(25) {
      recs.clear(); disk = SDisk()
      val s = session(); started(s, 3000); Thread.sleep(3)
      val (a, b) = race({ s.finish() }, { s.finish() })
      assertNotNull(a); assertNotNull(b)
      assertEquals(a!!.path, b!!.path); assertEquals(3000, a.ms); assertEquals(setOf(a.path), disk.keys()); assertEquals(1, live(0).stopCalls.get())
    }
  }

  @Test fun send_racing_with_an_interruption_loses_nothing_and_stops_once() {
    for (lockedMic in listOf(false, true)) repeat(25) {
      recs.clear(); disk = SDisk(); ev = Events()
      val s = session(); started(s, 3000); if (lockedMic) lockIt(s); Thread.sleep(3)
      val (d, _) = race({ s.finish() }, { s.interrupt() })
      assertNotNull(d); assertEquals(3000, d!!.ms); assertTrue("clip kept", disk.keys().contains(d.path)); assertEquals(setOf(d.path), disk.keys())
      assertEquals(1, live(0).stopCalls.get()); assertTrue(ev.ended.size <= 1)
      ev.ended.forEach { assertEquals(d.path, it.first!!.path) }
    }
  }

  @Test fun delete_racing_with_send_leaves_nothing_behind() {
    repeat(25) {
      recs.clear(); disk = SDisk()
      val s = session(); started(s, 3000); Thread.sleep(3)
      val (d, _) = race({ s.finish() }, { s.discard() })
      // finish may have answered before the delete: the delete still removes the files; either way nothing is left and nothing hangs
      assertTrue(disk.keys().isEmpty()); assertEquals(1, live(0).stopCalls.get())
      assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value); if (d != null) assertEquals(3000, d.ms)
    }
  }

  @Test fun pause_racing_with_an_interruption_stops_once_and_keeps_the_audio() {
    repeat(25) {
      recs.clear(); disk = SDisk(); ev = Events()
      val s = session(); started(s, 3000); lockIt(s); Thread.sleep(3)
      race({ s.pause() }, { s.interrupt() })
      assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value); assertEquals(1, live(0).stopCalls.get())
      assertEquals(1, disk.keys().size); assertTrue(ev.ended.size <= 1)
      assertEquals(3000, s.totalMs)
    }
  }

  @Test fun send_racing_with_the_recorder_ending_by_itself_keeps_the_clip() {
    repeat(25) {
      recs.clear(); disk = SDisk(); ev = Events()
      val s = session(maxMs = 4000); started(s, 3000); Thread.sleep(3)
      val (d, _) = race({ s.finish() }, { live(0).hit = true })
      assertNotNull(d); assertEquals(setOf(d!!.path), disk.keys()); assertTrue(live(0).stopCalls.get() <= 1)
      Thread.sleep(30); assertTrue(ev.ended.size <= 1); assertEquals(setOf(d.path), disk.keys())
      assertTrue("length is the stopped length or the maximum", d.ms == 3000 || d.ms == 4000)
    }
  }

  // ---- callbacks that arrive late or from the wrong segment ----

  @Test fun the_final_length_from_the_callback_is_used_when_stop_gives_none() {
    val s = session(); lengths.add(0)
    // a recorder whose stop() returns 0 but whose last callback has the real length
    val sess = VoiceCaptureSession(newRecorder = { LiveRec(disk, 1234, stopReturns = 0).also { recs.add(it) } }, joiner = SJoiner(disk),
      newPath = { disk.create("joined", 0) }, durationOf = { null }, fileSize = { disk.size(it) }, deleteFile = { disk.delete(it) })
    within { sess.start(ev) }; Thread.sleep(10)
    val d = within { sess.finish() }!!
    assertEquals(1234, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun a_late_callback_of_an_old_segment_does_not_touch_the_new_one() {
    val s = session(); started(s, 2000, 1500); lockIt(s); Thread.sleep(10)
    within { s.pause() }; within { s.resume() }; Thread.sleep(10)
    val old = live(0)
    old.cb!!.invoke(99_999, true); old.cb!!.invoke(88_888, false)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.mode.value)
    assertTrue(ev.progress.none { it.second >= 88_888 }); assertTrue(ev.ended.isEmpty())
    val d = within { s.finish() }!!
    assertEquals(3500, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun a_late_callback_after_stop_changes_nothing() {
    val s = session(); started(s, 3000); Thread.sleep(10)
    val d = within { s.finish() }!!
    live(0).cb!!.invoke(7777, true); live(0).cb!!.invoke(5, false)
    assertEquals(3000, s.currentDraft!!.ms); assertEquals(d.path, s.currentDraft!!.path); assertEquals(setOf(d.path), disk.keys()); assertTrue(ev.ended.isEmpty())
  }

  // ---- the screen's reaction runs on the recorder's thread, outside every lock ----

  @Test fun the_screen_deleting_the_clip_from_the_ended_callback_does_not_hang() {
    val s = session(maxMs = 4000); started(s, 3000)
    ev.onEnded = { _, _ -> s.discard() }
    live(0).hit = true
    val t0 = System.currentTimeMillis(); while (ev.ended.isEmpty() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(2)
    assertEquals(1, ev.ended.size)
    val t1 = System.currentTimeMillis(); while (disk.keys().isNotEmpty() && System.currentTimeMillis() - t1 < 5000) Thread.sleep(2)
    assertTrue(disk.keys().isEmpty()); assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
  }

  @Test fun a_tiny_clip_ended_by_a_call_makes_the_screen_delete_it_without_hanging() {
    val s = session(); started(s, 100); Thread.sleep(5)
    ev.onEnded = { d, _ -> if (d == null) s.discard() }
    within { s.interrupt() }
    assertEquals(1, ev.ended.size); assertNull(ev.ended[0].first); assertTrue(disk.keys().isEmpty())
  }

  @Test fun the_global_stop_hook_from_another_thread_while_the_recorder_ticks() {
    val s = session(); started(s, 3000); Thread.sleep(5)
    within { RecorderInterface.stopRecording!!.invoke() }
    assertEquals(1, ev.ended.size); assertEquals(1, live(0).stopCalls.get()); assertEquals(1, disk.keys().size)
  }

  // ---- the recorder's own auto-stop racing Send: the finished last part is never lost ----

  private fun sessionOf(durationOf: (String) -> Int?, maxMs: Int = 300_000, rec: () -> RecorderInterface) = VoiceCaptureSession(
    newRecorder = { rec().also { recs.add(it) } }, joiner = SJoiner(disk), newPath = { disk.create("joined", 0) }, durationOf = durationOf,
    maxMs = maxMs, maxBytes = 4L * 1024 * 1024, fileSize = { disk.size(it) }, deleteFile = { disk.delete(it) })

  @Test fun stop_answers_zero_and_the_final_length_has_not_arrived_yet_the_part_is_kept_with_the_length_read_from_the_file() {
    val s = sessionOf({ 4800 }) { SelfStoppedRec(disk, reportLater = 4900) }
    within { s.start(ev) }; Thread.sleep(5)
    val d = within { s.finish() }!!
    assertEquals(4800, d.ms); assertEquals(setOf(d.path), disk.keys()); assertTrue(disk.size(d.path) > 0)
    Thread.sleep(150)   // the late callback now arrives: it changes nothing
    assertEquals(4800, s.currentDraft!!.ms); assertTrue(ev.ended.isEmpty()); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun stop_answers_zero_and_the_callback_comes_before_the_commit_the_reported_length_wins() {
    val s = sessionOf({ 9999 }) { SelfStoppedRec(disk, reportBeforeReturn = 4700) }
    within { s.start(ev) }
    val d = within { s.finish() }!!
    assertEquals(4700, d.ms); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun stop_answers_zero_and_nothing_else_is_known_the_part_is_kept_with_its_timed_length() {
    val s = sessionOf({ null }, maxMs = 300_000) { SelfStoppedRec(disk) }
    within { s.start(ev) }; Thread.sleep(400)
    val d = within { s.finish() }!!
    assertTrue("timed length: ${d.ms}", d.ms in 350..5000); assertEquals(setOf(d.path), disk.keys())
  }

  @Test fun the_timed_length_never_goes_past_what_the_session_has_left() {
    val s = sessionOf({ null }, maxMs = 1000) { SelfStoppedRec(disk) }
    within { s.start(ev) }; Thread.sleep(1300)
    val d = within { s.finish() }!!
    assertEquals(1000, d.ms)
  }

  @Test fun stop_answers_zero_and_the_file_is_empty_nothing_is_kept() {
    val s = sessionOf({ 4800 }) { SelfStoppedRec(disk, size = 0) }
    within { s.start(ev) }
    assertNull(within { s.finish() }); assertTrue(disk.keys().isEmpty())
  }

  @Test fun a_later_part_ended_by_the_recorder_while_sending_keeps_both_parts() {
    var n = 0
    val s = sessionOf({ 2500 }) { if (n++ == 0) LiveRec(disk, 2000) else SelfStoppedRec(disk) }
    lockIt(s); within { s.start(ev) }; Thread.sleep(5)
    assertNotNull(within { s.pause() }); assertTrue(within { s.resume() }.isNotEmpty())
    val d = within { s.finish() }!!
    assertEquals(setOf(d.path), disk.keys()); assertEquals("2000 + the length read from the file", 4500, d.ms)
  }

  @Test fun send_racing_the_recorders_own_maximum_length_stop_never_loses_the_last_part() {
    repeat(40) { i ->
      recs.clear(); disk = SDisk(); ev = Events()
      val s = sessionOf({ 4000 }, maxMs = 4000) { NativeLikeRec(disk, 4000, infoDelayMs = (i % 4).toLong()) }
      within { s.start(ev) }
      Thread.sleep((i % 5).toLong())
      val d = within { s.finish() }
      assertNotNull("round $i", d); assertEquals("round $i", 4000, d!!.ms); assertEquals("round $i", setOf(d.path), disk.keys()); assertTrue(disk.size(d.path) > 0)
      Thread.sleep(20)
      assertEquals("round $i", setOf(d.path), disk.keys()); assertTrue(ev.ended.size <= 1)
      ev.ended.forEach { assertEquals(d.path, it.first!!.path) }
    }
  }

  @Test fun recorder_native_fields_are_volatile_and_stop_holds_no_lock_while_it_waits() {
    val mp = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "settings.gradle.kts").exists() && java.io.File(it, "common").isDirectory }
    val t = java.io.File(mp, "common/src/androidMain/kotlin/chat/simplex/common/platform/RecAndPlay.android.kt").readText()
    for (f in listOf("recorder: MediaRecorder?", "progressJob: Job?", "filePath: String?", "recStartedAt: Long?")) assertTrue("volatile $f", t.contains("@Volatile private var $f"))
    val stop = t.substring(t.indexOf("override fun stop(): Int {"), t.indexOf("private fun progress()"))
    assertTrue("stop reads each field once", stop.contains("val rec = recorder") && stop.contains("val job = progressJob"))
    assertFalse("no lock around cancelAndJoin", stop.contains("synchronized") || stop.contains("withLock") || stop.contains("Mutex"))
  }
}
