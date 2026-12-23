package chat.simplex.app

import chat.simplex.common.platform.RecorderInterface
import chat.simplex.common.platform.VoiceRecordingLevels
import chat.simplex.common.views.chat.AudioJoiner
import chat.simplex.common.views.chat.VoiceCapture
import chat.simplex.common.views.chat.VoiceCaptureListener
import chat.simplex.common.views.chat.VoiceCaptureSession
import chat.simplex.common.views.chat.VoiceDraft
import chat.simplex.common.views.chat.VoiceEnd
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** A voice message made of segments (pause / continue), with a fake recorder, a fake joiner and a fake disk. Pure logic, no device. */
class Keyline2237WaSessionTest {
  /** Fake disk: path to size. */
  class Disk {
    val files = LinkedHashMap<String, Long>()
    private var n = 0
    fun create(prefix: String, size: Long = 1000): String { val p = "/tmp/$prefix-${++n}.m4a"; files[p] = size; return p }
    fun size(p: String) = files[p] ?: 0L
    fun delete(p: String) { files.remove(p) }
  }

  class Rec(val disk: Disk, val ms: Int) : RecorderInterface {
    var cb: ((Int?, Boolean) -> Unit)? = null
    var path = ""
    var maxMs = 0
    var prior: List<Float> = emptyList()
    var stopCalls = 0
    var started = false
    override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
      cb = onProgressUpdate; maxMs = maxDurationMs; prior = priorLevels
      path = disk.create("seg"); started = true
      VoiceRecordingLevels.filePath.value = path
      VoiceRecordingLevels.levels.value = priorLevels
      return path
    }
    override fun stop(): Int {
      stopCalls++
      RecorderInterface.stopRecording = null
      VoiceRecordingLevels.levels.value = prior + List(ms / 100) { 0.5f }
      cb?.invoke(ms, true)
      return ms
    }
    fun tick(pos: Int) { cb?.invoke(pos, false) }
    /** The recorder reaches its maximum duration by itself and stops the file (what RecorderNative does). */
    fun hitMax() { RecorderInterface.stopRecording = null; cb?.invoke(maxMs, true) }
  }

  class Joiner(val disk: Disk) : AudioJoiner {
    val calls = ArrayList<List<String>>()
    var failNext = 0
    var failAlways = false
    override fun join(inputs: List<String>, output: String): Boolean {
      calls.add(inputs)
      if (failAlways || failNext > 0) { if (failNext > 0) failNext--; disk.files.remove(output); return false }
      disk.files[output] = inputs.sumOf { disk.size(it) }
      return true
    }
  }

  class Events : VoiceCaptureListener {
    val progress = ArrayList<Pair<String, Int>>()
    val ended = ArrayList<Pair<VoiceDraft?, VoiceEnd>>()
    override fun progress(path: String, ms: Int) { progress.add(path to ms) }
    override fun ended(draft: VoiceDraft?, reason: VoiceEnd) { ended.add(draft to reason) }
  }

  private lateinit var disk: Disk
  private lateinit var joiner: Joiner
  private val recs = ArrayList<Rec>()
  private val durations = ArrayDeque<Int>()
  private val ev = Events()
  private var joinedDuration: ((String) -> Int?) = { null }

  @Before fun setUp() {
    disk = Disk(); joiner = Joiner(disk); recs.clear(); durations.clear()
    VoiceRecordingLevels.levels.value = emptyList()
    RecorderInterface.stopRecording = null
    VoiceCapture.active.value = null
  }
  @After fun tearDown() { RecorderInterface.stopRecording = null; VoiceCapture.active.value = null }

  private fun session(maxMs: Int = 300_000, j: AudioJoiner? = joiner, maxBytes: Long = 4L * 1024 * 1024) = VoiceCaptureSession(
    newRecorder = { Rec(disk, durations.removeFirst()).also { recs.add(it) } },
    joiner = j,
    newPath = { disk.create("joined", 0) },
    durationOf = { joinedDuration(it) },
    maxMs = maxMs,
    maxBytes = maxBytes,
    fileSize = { disk.size(it) },
    deleteFile = { disk.delete(it) }
  )

  @Test fun one_segment_hold_gives_that_file_and_never_joins() {
    durations.add(3000)
    val s = session()
    val p = s.start(ev)
    assertEquals(recs[0].path, p)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.mode.value)
    val d = s.finish()!!
    assertEquals(p, d.path); assertEquals(3000, d.ms); assertFalse(d.joinFailed)
    assertTrue(joiner.calls.isEmpty())
    assertEquals(listOf(p), disk.files.keys.toList())
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
    assertNull("our own stop must not look like the recorder ending by itself", ev.ended.firstOrNull())
  }

  @Test fun progress_is_total_length_across_segments() {
    durations.addAll(listOf(3000, 2000))
    val s = session(); s.start(ev)
    recs[0].tick(1200)
    s.pause()
    s.resume()
    recs[1].tick(500)
    assertEquals(listOf(recs[0].path to 1200, recs[1].path to 3500), ev.progress)
  }

  @Test fun pause_makes_a_playable_draft_and_continue_adds_a_segment_joined_on_finish() {
    durations.addAll(listOf(3000, 2000))
    val s = session(); val p1 = s.start(ev)
    val paused = s.pause()!!
    assertEquals(p1, paused.path); assertEquals(3000, paused.ms)
    assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value)
    assertTrue("nothing to join yet", joiner.calls.isEmpty())
    val p2 = s.resume()
    assertEquals(recs[1].path, p2)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.mode.value)
    val d = s.finish()!!
    assertEquals(listOf(listOf(p1, p2)), joiner.calls)
    assertEquals(5000, d.ms)
    assertEquals("only the joined clip is left", listOf(d.path), disk.files.keys.toList())
  }

  @Test fun a_second_pause_joins_everything_so_far_and_drops_the_older_joined_draft() {
    durations.addAll(listOf(2000, 2000, 2000))
    val s = session(); val p1 = s.start(ev)
    s.pause(); val p2 = s.resume()
    val j1 = s.pause()!!                                      // join [p1, p2]
    assertEquals(4000, j1.ms)
    s.resume()
    val j2 = s.pause()!!                                      // join [p1, p2, p3]
    assertEquals(6000, j2.ms)
    assertFalse("the older joined draft is deleted", disk.files.containsKey(j1.path))
    assertTrue(disk.files.keys.containsAll(listOf(p1, p2, j2.path)))   // segments stay until the clip leaves
    val d = s.finish()!!
    assertEquals(j2.path, d.path)
    assertEquals("only the draft is left after finishing", listOf(j2.path), disk.files.keys.toList())
  }

  @Test fun a_failed_join_on_pause_keeps_recording_in_a_new_segment_and_loses_nothing() {
    durations.addAll(listOf(2000, 2000, 1500))
    val s = session(); val p1 = s.start(ev)
    s.pause(); val p2 = s.resume()
    joiner.failNext = 2                                       // both attempts of the pause-time join fail
    val r = s.pause()
    assertNull(r)
    assertEquals("recording went on", VoiceCaptureSession.Mode.Recording, s.mode.value)
    assertEquals(3, recs.size)
    assertTrue(disk.files.keys.containsAll(listOf(p1, p2)))
    val d = s.finish()!!
    assertEquals(listOf(p1, p2, recs[2].path), joiner.calls.last())
    assertEquals(5500, d.ms)
    assertEquals(1, disk.files.size)
  }

  @Test fun a_failed_join_on_finish_offers_the_earlier_draft_keeps_every_file_and_says_so() {
    durations.addAll(listOf(3000, 2000))
    val s = session(); val p1 = s.start(ev)
    val earlier = s.pause()!!                                 // draft = p1 itself
    val p2 = s.resume()
    joiner.failAlways = true
    val d = s.finish()!!
    assertTrue(d.joinFailed)
    assertEquals(earlier.path, d.path); assertEquals(3000, d.ms)
    assertTrue("the last part is kept aside, not deleted", disk.files.containsKey(p2))
    assertTrue(disk.files.containsKey(p1))
    s.release(keep = d.path)
    assertEquals(listOf(d.path), disk.files.keys.toList())
  }

  @Test fun maximum_length_counts_all_segments_and_stops_a_segment_that_reaches_it() {
    durations.addAll(listOf(6000, 4000))
    val s = session(maxMs = 10_000); s.start(ev)
    assertEquals(10_000, recs[0].maxMs)
    s.pause(); s.resume()
    assertEquals("the new segment may only use what is left", 4000, recs[1].maxMs)
    recs[1].hitMax()
    assertEquals(1, ev.ended.size)
    val (d, why) = ev.ended[0]
    assertEquals(VoiceEnd.MaxLength, why)
    assertEquals(10_000, d!!.ms)
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
    assertEquals("a single joined clip is left", 1, disk.files.size)
    assertEquals("a second report from the same recorder is ignored", 1, run { recs[1].hitMax(); ev.ended.size })
    assertEquals("", s.resume())
  }

  @Test fun continue_is_refused_with_less_than_half_a_second_left_and_atLimit_says_so() {
    durations.addAll(listOf(9700))
    val s = session(maxMs = 10_000); s.start(ev); s.pause()
    assertTrue(s.atLimit())
    assertEquals("", s.resume())
    assertEquals("still paused with the draft", VoiceCaptureSession.Mode.Paused, s.mode.value)
    assertEquals(1, recs.size)
  }

  @Test fun the_size_cap_refuses_a_new_segment() {
    durations.addAll(listOf(2000))
    val s = session(maxBytes = 500); s.start(ev); s.pause()    // the segment is 1000 bytes
    assertTrue(s.atLimit())
    assertEquals("", s.resume())
  }

  @Test fun a_recorder_that_ends_by_itself_while_holding_keeps_a_draft_and_cannot_continue() {
    durations.addAll(listOf(8000))
    val s = session(maxMs = 8000); val p = s.start(ev)
    recs[0].hitMax()
    assertEquals(VoiceEnd.MaxLength, ev.ended.single().second)
    assertEquals(p, ev.ended.single().first!!.path)
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
  }

  @Test fun interrupt_while_holding_keeps_a_draft_without_continue() {
    durations.addAll(listOf(2500))
    val s = session(); s.start(ev)
    s.interrupt()
    val (d, why) = ev.ended.single()
    assertEquals(VoiceEnd.Interrupted, why); assertEquals(2500, d!!.ms)
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
    s.interrupt()
    assertEquals("a second interrupt does nothing", 1, ev.ended.size)
  }

  @Test fun interrupt_while_locked_pauses_so_it_can_continue_or_send() {
    durations.addAll(listOf(2500, 1000))
    val s = session(); s.start(ev); s.locked.value = true
    s.interrupt()
    assertEquals(VoiceCaptureSession.Mode.Paused, s.mode.value)
    assertEquals(2500, ev.ended.single().first!!.ms)
    assertTrue(s.resume().isNotEmpty())
  }

  @Test fun the_global_stop_hook_interrupts_the_session() {
    durations.addAll(listOf(2500))
    val s = session(); s.start(ev)
    RecorderInterface.stopRecording!!.invoke()
    assertEquals(VoiceEnd.Interrupted, ev.ended.single().second)
    assertNull("hook is cleared once nothing records", RecorderInterface.stopRecording)
  }

  @Test fun discard_removes_every_file_and_stops_the_recorder() {
    durations.addAll(listOf(2000, 2000, 500))
    val s = session(); s.start(ev); s.pause(); s.resume(); s.pause(); s.resume()
    assertTrue(disk.files.isNotEmpty())
    s.discard()
    assertTrue(disk.files.isEmpty())
    assertEquals(1, recs[2].stopCalls)
    assertEquals(VoiceCaptureSession.Mode.Ended, s.mode.value)
    assertFalse(s.locked.value)
  }

  @Test fun discard_while_paused_removes_the_draft_and_segments() {
    durations.addAll(listOf(2000, 2000))
    val s = session(); s.start(ev); s.pause(); s.resume(); s.pause()
    assertTrue(joiner.calls.isNotEmpty())
    s.discard()
    assertTrue(disk.files.isEmpty())
  }

  @Test fun release_keeps_only_the_sent_clip() {
    durations.addAll(listOf(2000, 2000))
    val s = session(); s.start(ev); s.pause(); s.resume(); val d = s.pause()!!
    s.release(keep = d.path)
    assertEquals(listOf(d.path), disk.files.keys.toList())
  }

  @Test fun a_blip_shorter_than_150ms_is_dropped_and_leaves_nothing() {
    durations.addAll(listOf(100))
    val s = session(); s.start(ev)
    assertNull(s.finish())
    assertTrue(disk.files.isEmpty())
  }

  @Test fun a_blip_segment_after_a_pause_is_dropped_but_the_earlier_audio_stays() {
    durations.addAll(listOf(3000, 80))
    val s = session(); val p1 = s.start(ev); s.pause(); s.resume()
    val d = s.finish()!!
    assertEquals(p1, d.path); assertEquals(3000, d.ms)
    assertEquals(listOf(p1), disk.files.keys.toList())
  }

  @Test fun the_second_segment_starts_with_the_waveform_of_the_first() {
    durations.addAll(listOf(2000, 1000))
    val s = session(); s.start(ev); s.pause(); s.resume()
    assertEquals(20, recs[1].prior.size)
  }

  @Test fun joined_duration_from_the_file_is_used_when_close_and_the_sum_when_not() {
    durations.addAll(listOf(2000, 2000))
    joinedDuration = { 4030 }
    var s = session(); s.start(ev); s.pause(); s.resume()
    assertEquals(4030, s.finish()!!.ms)
    durations.addAll(listOf(2000, 2000)); joinedDuration = { 99_999 }
    s = session(); s.start(ev); s.pause(); s.resume()
    assertEquals(4000, s.finish()!!.ms)
  }

  @Test fun without_a_joiner_the_clip_cannot_be_paused_but_still_records_and_finishes() {
    durations.addAll(listOf(3000))
    val s = session(j = null)
    assertFalse(s.pauseSupported)
    s.start(ev)
    assertEquals(3000, s.finish()!!.ms)
  }

  @Test fun starting_twice_or_after_the_end_is_refused() {
    durations.addAll(listOf(2000))
    val s = session(); s.start(ev)
    assertEquals("", s.start(ev))
    s.finish()
    assertEquals("", s.start(ev))
  }

  @Test fun a_recorder_that_cannot_start_leaves_an_idle_session() {
    val s = VoiceCaptureSession(newRecorder = { object : RecorderInterface {
      override fun start(onProgressUpdate: (Int?, Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>) = ""
      override fun stop() = 0
    } }, joiner = joiner, newPath = { disk.create("j") }, durationOf = { null }, fileSize = { disk.size(it) }, deleteFile = { disk.delete(it) })
    assertEquals("", s.start(ev))
    assertEquals(VoiceCaptureSession.Mode.Idle, s.mode.value)
  }

  @Test fun capture_registry_end_and_cancel_all() {
    durations.addAll(listOf(2000, 2000))
    var s = session(); s.start(ev); s.pause(); s.resume(); val d = s.pause()!!
    VoiceCapture.active.value = s
    VoiceCapture.end(keep = d.path)
    assertNull(VoiceCapture.active.value)
    assertEquals(listOf(d.path), disk.files.keys.toList())
    durations.addAll(listOf(2000, 2000))
    s = session(); s.start(ev); VoiceCapture.active.value = s
    VoiceCapture.cancelAll()
    assertNull(VoiceCapture.active.value)
    assertEquals(listOf(d.path), disk.files.keys.toList())     // the earlier kept clip is not this session's and stays
  }
}
