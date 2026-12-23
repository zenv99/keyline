package chat.simplex.common.views.chat

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.*
import java.io.File
import kotlin.math.abs

/** One encoded audio frame group read from a recorded file; [timeUs] is its presentation time in that file. */
class AudioSample(val data: ByteArray, val timeUs: Long)

/** Reads the audio track of one recorded file (platform: MediaExtractor). */
interface AudioSegmentReader: AutoCloseable {
  val mime: String
  val sampleRate: Int
  val channels: Int
  /** The codec setup (for AAC the AudioSpecificConfig), copied unchanged into the joined file. */
  val config: ByteArray
  /** Next sample, or null at the end. */
  fun next(): AudioSample?
}

/** Writes samples to one new file (plain Kotlin: [Mp4AacWriter]). */
interface AudioSegmentWriter {
  /** Adds the audio track described by the first reader (same codec setup, so frames are copied, never re-encoded). */
  fun begin(first: AudioSegmentReader)
  fun write(s: AudioSample)
  fun finish()
  fun abort()
}

interface AudioJoiner {
  /** Joins the recorded files, in order, into [output] without re-encoding. False (and no output file) if anything fails. */
  fun join(inputs: List<String>, output: String): Boolean
  /** True if [path] can be opened and holds at least one audio sample (used to drop a tiny, unreadable part). */
  fun canRead(path: String): Boolean = true
}

/**
 * Lossless join of AAC recordings: every frame is copied as it is and the clock of each following file is moved
 * to where the one before ended (its last frame time plus one AAC frame of 1024 samples). All inputs must have
 * the same codec, sample rate and channels, which holds because every segment is recorded with the same settings.
 */
class SampleJoiner(
  private val open: (String) -> AudioSegmentReader,
  private val newWriter: (String) -> AudioSegmentWriter,
  private val deleteFile: (String) -> Unit = { File(it).delete() }
): AudioJoiner {
  override fun canRead(path: String): Boolean =
    try { open(path).use { r -> r.config; r.next() != null } } catch (e: Throwable) { false }

  override fun join(inputs: List<String>, output: String): Boolean {
    if (inputs.isEmpty()) return false
    val writer = newWriter(output)
    try {
      var started = false
      var mime = ""; var rate = 0; var channels = 0
      var config = ByteArray(0)
      var offsetUs = 0L
      var total = 0
      for (p in inputs) {
        open(p).use { r ->
          if (!started) {
            writer.begin(r)
            started = true; mime = r.mime; rate = r.sampleRate; channels = r.channels; config = r.config.copyOf()
          } else if (r.mime != mime || r.sampleRate != rate || r.channels != channels || !r.config.contentEquals(config)) {
            // frames are copied as they are, so they only play right with the first part's codec setup
            throw IllegalStateException("audio settings differ")
          }
          val frameUs = 1_000_000L * AAC_FRAME_SAMPLES / rate
          var hasBase = false
          var base = 0L
          var lastT = -1L
          while (true) {
            val s = r.next() ?: break
            // the part's own clock starts at its first sample (which may be negative); it is set once per part
            if (!hasBase) { base = s.timeUs; hasBase = true }
            val t = maxOf(0L, s.timeUs - base)
            writer.write(AudioSample(s.data, offsetUs + t))
            lastT = t
            total++
          }
          if (lastT >= 0) offsetUs += lastT + frameUs
        }
      }
      if (total == 0) throw IllegalStateException("no audio")
      writer.finish()
      return true
    } catch (e: Throwable) {
      runCatching { writer.abort() }
      runCatching { deleteFile(output) }
      return false
    }
  }

  companion object { const val AAC_FRAME_SAMPLES = 1024 }
}

/** The platform's lossless joiner, or null where there is none (then voice messages cannot be paused). */
expect fun platformAudioJoiner(): AudioJoiner?

/** A voice clip ready to play or send. [joinFailed]: the last part could not be added and is kept aside. */
class VoiceDraft(val path: String, val ms: Int, val joinFailed: Boolean = false)

enum class VoiceEnd { MaxLength, Interrupted }

interface VoiceCaptureListener {
  /** Recording in progress: path of the file being written (it changes after each continue) and total length so far. */
  fun progress(path: String, ms: Int)
  /** Recording stopped by itself (maximum length, a call, a lock screen): the clip is kept as a draft, never sent. */
  fun ended(draft: VoiceDraft?, reason: VoiceEnd)
}

/**
 * One voice message made of one or more recorded segments. A MediaRecorder file cannot be played before it is stopped,
 * so Pause stops the segment, joins everything so far into one playable draft and Continue records a new segment.
 * Audio is never dropped: the segments stay on disk until the clip is sent or deleted, and if a join fails the earlier
 * draft is kept and the recording goes on (Pause) or the best complete file is offered (Send).
 */
class VoiceCaptureSession(
  private val newRecorder: () -> RecorderInterface = { RecorderNative() },
  private val joiner: AudioJoiner? = platformAudioJoiner(),
  private val newPath: () -> String = ::newVoiceTempPath,
  private val durationOf: (String) -> Int? = { AudioPlayer.duration(it) },
  private val maxMs: Int = MAX_VOICE_MILLIS_FOR_SENDING,
  private val maxBytes: Long = MAX_VOICE_BYTES,
  private val fileSize: (String) -> Long = { File(it).length() },
  private val deleteFile: (String) -> Unit = { File(it).delete() },
) {
  enum class Mode { Idle, Recording, Paused, Ended }

  private class Segment(val path: String, val ms: Int)

  val mode: MutableState<Mode> = mutableStateOf(Mode.Idle)
  /** True once the mic was locked (or recording was started hands-free): the lock controls (delete, pause, send) are shown. */
  val locked: MutableState<Boolean> = mutableStateOf(false)

  /**
   * [lock] guards the state and is only ever held for short, non-waiting work. [opLock] makes Send, Pause, Delete, Interrupt and the
   * other actions run one at a time. A recorder is stopped holding only [opLock]: stopping waits for the recorder's own callbacks, and
   * those take [lock], so [lock] must be free then. Callbacks never take [opLock].
   */
  private val lock = Any()
  private val opLock = Any()
  private var listener: VoiceCaptureListener? = null
  private val segments = ArrayList<Segment>()
  private var draft: VoiceDraft? = null
  private val retained = LinkedHashSet<String>()
  private var current: RecorderInterface? = null
  private var currentPath: String? = null
  private var stopping = false
  /** The length the recorder reported while it was being stopped (used only if stop() itself gives no length). */
  private var lateMs: Int? = null
  private var segmentStartedAtNanos = 0L
  private var levels: List<Float> = emptyList()

  val pauseSupported: Boolean get() = joiner != null
  val totalMs: Int get() = synchronized(lock) { segments.sumOf { it.ms } }
  val currentDraft: VoiceDraft? get() = synchronized(lock) { draft }

  /** Starts the first segment. Returns the file being written, or "" if the recorder could not start. */
  fun start(l: VoiceCaptureListener): String = synchronized(opLock) {
    synchronized(lock) {
      if (mode.value != Mode.Idle) return ""
      listener = l
      startSegment()
    }
  }

  private fun startSegment(): String {
    val prior = segments.sumOf { it.ms }
    val remaining = maxMs - prior
    if (remaining < MIN_SEGMENT_MS) return ""
    if (segments.sumOf { fileSize(it.path) } >= maxBytes) return ""
    val rec = newRecorder()
    val path = rec.start({ pos, fin -> onRecorder(rec, prior, pos, fin) }, remaining, levels)
    if (path.isEmpty()) return ""
    current = rec
    currentPath = path
    segmentStartedAtNanos = System.nanoTime()
    stopping = false
    lateMs = null
    mode.value = Mode.Recording
    RecorderInterface.stopRecording = { interrupt() }
    return path
  }

  private fun onRecorder(rec: RecorderInterface, prior: Int, pos: Int?, fin: Boolean) {
    var endedDraft: VoiceDraft? = null
    var ended = false
    var progressPath: String? = null
    synchronized(lock) {
      // a callback of an old segment (or one that arrives after the segment was closed) never touches the current one
      if (rec !== current) return
      if (stopping) {
        // we are stopping this segment: its length comes from stop(); keep what the recorder says as a fallback
        if (fin && pos != null) lateMs = pos
        return
      }
      if (!fin) {
        progressPath = currentPath
      } else {
        // the recorder reached the maximum length (or gave up) by itself; the file is already complete
        commitSegment(pos ?: 0)
        endedDraft = settle(keepOpen = false)
        ended = true
      }
    }
    if (ended) listener?.ended(endedDraft, VoiceEnd.MaxLength)
    else progressPath?.let { listener?.progress(it, prior + (pos ?: 0)) }
  }

  private class Detached(val rec: RecorderInterface, val path: String, val startedAtNanos: Long, val capMs: Int)

  /** Closes the running segment and keeps it if it holds real audio. [ms]: its length. Called with [lock] held; never waits on the recorder. */
  private fun commitSegment(ms: Int) {
    val path = currentPath ?: return
    levels = VoiceRecordingLevels.levels.value
    current = null
    currentPath = null
    RecorderInterface.stopRecording = null
    if (ms >= MIN_SEGMENT_KEEP_MS && fileSize(path) > 0) {
      // a very short part can be a file nothing can read: drop that one (nothing was audible in it) so it cannot make every later join fail.
      // A longer damaged part is kept: the join then fails and the parts are kept as a draft that cannot be sent.
      if (ms < TINY_PART_MS && joiner?.canRead(path) == false) deleteFile(path) else segments.add(Segment(path, ms))
    } else deleteFile(path)
  }

  /**
   * Stops the running segment, if any. Call with [opLock] held and [lock] NOT held: the segment is marked as stopping under [lock],
   * the recorder is stopped with [lock] free (its callbacks need it), then the result is saved under [lock] again.
   */
  private fun stopRunning() {
    val d = synchronized(lock) {
      val rec = current ?: return
      val path = currentPath ?: return
      stopping = true
      lateMs = null
      Detached(rec, path, segmentStartedAtNanos, maxMs - segments.sumOf { it.ms })
    }
    val got = try { d.rec.stop() } catch (t: Throwable) { 0 }
    // stop() answers 0 when the recorder already stopped itself (its maximum length, racing this stop) and the final length may not
    // have been reported yet: the finished file is kept anyway, with the length the recorder reported, else read from the file, else timed
    var ms = if (got > 0) got else synchronized(lock) { lateMs } ?: 0
    if (ms <= 0) ms = runCatching { durationOf(d.path) }.getOrNull() ?: 0
    if (ms <= 0 && fileSize(d.path) > 0) ms = ((System.nanoTime() - d.startedAtNanos) / 1_000_000L).toInt().coerceIn(0, maxOf(d.capMs, 0))
    synchronized(lock) {
      if (current !== d.rec) return
      commitSegment(ms)
    }
  }

  private fun isRecording(): Boolean = synchronized(lock) { mode.value == Mode.Recording }

  /** One playable file for all segments so far (the segment itself when there is one), or null if the join failed. */
  private fun buildDraft(): VoiceDraft? {
    if (segments.isEmpty()) return null
    val total = segments.sumOf { it.ms }
    if (segments.size == 1) return VoiceDraft(segments[0].path, total)
    val j = joiner ?: return null
    repeat(2) {
      val out = newPath()
      if (j.join(segments.map { it.path }, out) && fileSize(out) > 0) {
        val real = durationOf(out)?.takeIf { abs(it - total) <= 1500 } ?: total
        return VoiceDraft(out, real)
      }
      deleteFile(out)
    }
    return null
  }

  private fun setDraft(d: VoiceDraft) {
    val old = draft
    draft = d
    if (old != null && old.path != d.path && segments.none { it.path == old.path }) deleteFile(old.path)
  }

  /** Best complete file when the join failed: the earlier draft, else the longest segment. Every other file stays on disk. */
  private fun fallbackDraft(): VoiceDraft? {
    val old = draft
    val fb = if (old != null) VoiceDraft(old.path, old.ms, joinFailed = true)
      else segments.maxByOrNull { it.ms }?.let { VoiceDraft(it.path, it.ms, joinFailed = true) }
    segments.forEach { if (it.path != fb?.path) retained.add(it.path) }
    return fb
  }

  /** After the running segment was closed: make the playable draft; stay Paused (can continue) or end. */
  private fun settle(keepOpen: Boolean): VoiceDraft? {
    val d = buildDraft()
    if (d == null) {
      val fb = fallbackDraft()
      draft = fb
      mode.value = Mode.Ended
      return fb
    }
    setDraft(d)
    if (keepOpen && joiner != null) {
      mode.value = Mode.Paused
    } else {
      segments.filter { it.path != d.path }.forEach { deleteFile(it.path) }
      mode.value = Mode.Ended
    }
    return d
  }

  /**
   * Pause: the draft is playable. Null if it could not be made: then recording goes on in a new segment (nothing is lost),
   * or, if that cannot start either, the best complete clip is offered through [VoiceCaptureListener.ended].
   */
  fun pause(): VoiceDraft? {
    var fallbackEnded = false
    var result: VoiceDraft? = null
    synchronized(opLock) {
      if (!isRecording()) return null
      stopRunning()
      synchronized(lock) {
        if (mode.value != Mode.Recording) return null
        val d = buildDraft()
        if (d != null) {
          setDraft(d)
          mode.value = Mode.Paused
          result = d
        } else if (segments.isNotEmpty() && startSegment().isNotEmpty()) {
          result = null
        } else {
          result = fallbackDraft().also { draft = it }
          mode.value = Mode.Ended
          fallbackEnded = true
        }
      }
    }
    if (fallbackEnded) listener?.ended(result, VoiceEnd.Interrupted)
    return if (fallbackEnded) null else result
  }

  /** Continue after a pause. Returns the file being written, or "" (still paused) at the maximum length or if the recorder fails. */
  fun resume(): String = synchronized(opLock) {
    synchronized(lock) {
      if (mode.value != Mode.Paused) return ""
      startSegment()
    }
  }

  /** True when no more can be recorded (maximum length, or too big a file). */
  fun atLimit(): Boolean = synchronized(lock) { segments.sumOf { it.ms } + MIN_SEGMENT_MS > maxMs || segments.sumOf { fileSize(it.path) } >= maxBytes }

  /** Stop for good (Send, or a stop that keeps the clip): the finished clip, or null if nothing real was recorded. */
  fun finish(): VoiceDraft? = synchronized(opLock) {
    if (isRecording()) stopRunning()
    synchronized(lock) {
      when (mode.value) {
        Mode.Recording -> {
          if (segments.isEmpty()) { mode.value = Mode.Ended; draft = null; null } else settle(keepOpen = false)
        }
        Mode.Paused -> {
          val d = draft
          if (d != null) {
            segments.filter { it.path != d.path }.forEach { deleteFile(it.path) }
            mode.value = Mode.Ended
          }
          d
        }
        else -> draft
      }
    }
  }

  /** A call, a lock screen or the app going away while recording: keep the clip as a draft (paused if hands-free), never send it. */
  fun interrupt() {
    var d: VoiceDraft? = null
    var did = false
    synchronized(opLock) {
      if (!isRecording()) return
      stopRunning()
      synchronized(lock) {
        if (mode.value != Mode.Recording) return
        d = if (segments.isEmpty()) { mode.value = Mode.Ended; null } else settle(keepOpen = locked.value)
        did = true
      }
    }
    if (did) listener?.ended(d, VoiceEnd.Interrupted)
  }

  /** Delete: stops and removes every file of this clip. */
  fun discard() = synchronized(opLock) {
    if (isRecording()) stopRunning()
    synchronized(lock) {
      allFiles().forEach { deleteFile(it) }
      segments.clear(); retained.clear(); draft = null
      mode.value = Mode.Ended
      locked.value = false
      RecorderInterface.stopRecording = null
    }
  }

  /** The clip left this session (sent, or saved as a draft elsewhere): delete every temporary file except [keep]. */
  fun release(keep: String?) = synchronized(opLock) {
    if (isRecording()) stopRunning()
    synchronized(lock) {
      allFiles().filter { it != keep }.forEach { deleteFile(it) }
      segments.clear(); retained.clear()
      draft = keep?.let { VoiceDraft(it, draft?.ms ?: 0) }
      mode.value = Mode.Ended
      RecorderInterface.stopRecording = null
    }
  }

  /** Every temporary file this session still holds. */
  fun allFiles(): List<String> = synchronized(lock) {
    (segments.map { it.path } + listOfNotNull(draft?.path) + retained + listOfNotNull(currentPath)).distinct()
  }

  companion object {
    /** A segment shorter than this is dropped (the recorder cannot make a valid file from it). */
    const val MIN_SEGMENT_KEEP_MS = 150
    /** No new segment is started with less time than this left. */
    const val MIN_SEGMENT_MS = 500
    /** A part shorter than this is checked to be readable before it is kept (a recorder can leave a broken file when stopped this early). */
    const val TINY_PART_MS = 300
    /** About four times what the maximum length takes at 24 kbps. */
    const val MAX_VOICE_BYTES = 4L * 1024 * 1024
  }
}

/** The voice message being made right now (only one at a time, like the recorder). */
object VoiceCapture {
  val active: MutableState<VoiceCaptureSession?> = mutableStateOf(null)

  /** The clip was sent or moved into a draft: remove every temporary segment except [keep]. */
  fun end(keep: String?) {
    val s = active.value ?: return
    active.value = null
    s.release(keep)
  }

  /** Delete the clip and everything made for it. */
  fun cancelAll() {
    val s = active.value ?: return
    active.value = null
    s.discard()
  }
}

fun newVoiceTempPath(): String {
  val f = File.createTempFile(generateNewFileName("voice", "${RecorderInterface.extension}_", tmpDir), ".tmp", tmpDir)
  f.deleteOnExit()
  return f.absolutePath
}

enum class VoiceHint { HoldToRecord, TooShort, CantPause, MaxLength, LastPartMissing }

/** What the voice controls show right now. Kept outside the composables so the same instance serves a whole send bar. */
class VoiceUiState(val newSession: () -> VoiceCaptureSession = { VoiceCaptureSession() }) {
  val mic: MutableState<VoiceMicState> = mutableStateOf(VoiceMicState())
  val hint: MutableState<VoiceHint?> = mutableStateOf(null)
  val gate = VoiceSendGate()
}
