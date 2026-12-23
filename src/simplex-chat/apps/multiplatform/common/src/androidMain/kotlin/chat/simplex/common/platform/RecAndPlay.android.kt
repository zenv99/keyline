package chat.simplex.common.platform

import android.media.AudioFormat

import android.content.Context
import android.media.*
import android.media.AudioManager.AudioPlaybackCallback
import android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
import android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
import android.os.Build
import androidx.compose.runtime.*
import chat.simplex.common.model.*
import chat.simplex.common.platform.AudioPlayer.duration
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.chat.PeakAccumulator
import chat.simplex.common.views.chat.VoicePeaks
import chat.simplex.res.*
import kotlinx.coroutines.*
import java.io.*

actual class RecorderNative: RecorderInterface {
  // stop() can be called from the recorder's own info listener and from the UI at the same moment: no field is cached per thread
  @Volatile private var recorder: MediaRecorder? = null
  @Volatile private var progressJob: Job? = null
  @Volatile private var filePath: String? = null
  @Volatile private var recStartedAt: Long? = null
  private fun initRecorder() =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      MediaRecorder(androidAppContext)
    } else {
      MediaRecorder()
    }

  override fun start(onProgressUpdate: (position: Int?, finished: Boolean) -> Unit, maxDurationMs: Int, priorLevels: List<Float>): String {
    VideoPlayerHolder.stopAll()
    AudioPlayer.stop()
    val rec: MediaRecorder
    recorder = initRecorder().also { rec = it }
    rec.setAudioSource(MediaRecorder.AudioSource.MIC)
    rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
    rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
    rec.setAudioChannels(1)
    rec.setAudioSamplingRate(16000)
    // Keyline 2.2.9: 24 kbps (was 32). Speech stays clear at 16 kHz mono AAC; notes up to ~21 s fit one 64 KB file chunk (was ~16 s).
    rec.setAudioEncodingBitRate(24000)
    rec.setMaxDuration(maxDurationMs)
    val fileToSave = File.createTempFile(generateNewFileName("voice", "${RecorderInterface.extension}_", tmpDir), ".tmp", tmpDir)
    fileToSave.deleteOnExit()
    val path = fileToSave.absolutePath
    filePath = path
    rec.setOutputFile(path)
    rec.prepare()
    rec.start()
    recStartedAt = System.currentTimeMillis()
    // KeyLine 2.2: live waveform. getMaxAmplitude() is the peak since the previous call; one level per two ticks (~100 ms).
    VoiceRecordingLevels.levels.value = priorLevels
    VoiceRecordingLevels.filePath.value = path
    val levels = ArrayList<Float>(priorLevels)
    var pendingPeak = 0
    var tick = 0
    progressJob = CoroutineScope(Dispatchers.Default).launch {
      while(isActive) {
        keepScreenOn(true)
        onProgressUpdate(progress(), false)
        val amp = runCatching { rec.maxAmplitude }.getOrDefault(0)
        if (amp > pendingPeak) pendingPeak = amp
        if (++tick % 2 == 0) {
          levels.add(VoicePeaks.level(pendingPeak))
          pendingPeak = 0
          VoiceRecordingLevels.levels.value = levels.toList()
        }
        delay(50)
      }
    }.apply {
      invokeOnCompletion {
        onProgressUpdate(realDuration(path), true)
      }
    }
    rec.setOnInfoListener { _, what, _ ->
      if (what == MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED || what == MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
        stop()
      }
    }
    RecorderInterface.stopRecording = { stop() }
    return path
  }

  override fun stop(): Int {
    val path = filePath ?: return 0
    RecorderInterface.stopRecording = null
    val rec = recorder
    val job = progressJob
    runCatching {
      rec?.stop()
    }
    runCatching {
      rec?.reset()
    }
    runCatching {
      rec?.release()
    }
    // Await coroutine finishes in order to send real duration to it's listener (no lock is held here: the listener runs on the job's thread)
    runBlocking {
      job?.cancelAndJoin()
    }
    progressJob = null
    filePath = null
    recorder = null
    keepScreenOn(false)
    return (realDuration(path) ?: 0).also { recStartedAt = null }
  }

  private fun progress(): Int? = recStartedAt?.let { (System.currentTimeMillis() - it).toInt() }

  /**
  * Return real duration from [AudioPlayer] if it's possible (should always be possible).
  * As a fallback, return internally counted duration
  * */
  private fun realDuration(path: String): Int? = duration(path) ?: progress()
}

actual object AudioPlayer: AudioPlayerInterface {
  private val player = MediaPlayer().apply {
    setAudioAttributes(
      AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()
    )
    (androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
      .registerAudioPlaybackCallback(object: AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
          if (configs?.any { it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION } == true) {
            // In a process of making a call
            RecorderInterface.stopRecording?.invoke()
            AudioPlayer.stop()
          }
          super.onPlaybackConfigChanged(configs)
        }
      }, null)
  }
  private val helperPlayer: MediaPlayer =  MediaPlayer().apply {
        setAudioAttributes(
          AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
        )
  }
  override val currentlyPlaying: MutableState<CurrentlyPlayingState?> = mutableStateOf(null)
  private var progressJob: Job? = null

  // Returns real duration of the track
  private fun start(fileSource: CryptoFile, smallView: Boolean, seek: Int? = null, onProgressUpdate: (position: Int?, state: TrackState) -> Unit): Int? {
    val absoluteFilePath = if (fileSource.isAbsolutePath) fileSource.filePath else getAppFilePath(fileSource.filePath)
    if (!File(absoluteFilePath).exists()) {
      Log.e(TAG, "No such file: ${fileSource.filePath}")
      return null
    }

    VideoPlayerHolder.stopAll()
    RecorderInterface.stopRecording?.invoke()
    val current = currentlyPlaying.value
    if (current == null || current.fileSource.filePath != fileSource.filePath || smallView != current.smallView) {
      stopListener()
      player.reset()
      runCatching {
        if (fileSource.cryptoArgs != null) {
          player.setDataSource(CryptoMediaSource(readCryptoFile(absoluteFilePath, fileSource.cryptoArgs)))
        } else {
          player.setDataSource(absoluteFilePath)
        }
      }.onFailure {
        Log.e(TAG, it.stackTraceToString())
        AlertManager.shared.showAlertMsg(generalGetString(MR.strings.unknown_error), it.stackTraceToString())
        return null
      }
      runCatching { player.prepare() }.onFailure {
        // Can happen when audio file is broken
        Log.e(TAG, it.stackTraceToString())
        AlertManager.shared.showAlertMsg(generalGetString(MR.strings.unknown_error), it.stackTraceToString())
        return null
      }
    }
    if (seek != null) player.seekTo(seek)
    player.start()
    currentlyPlaying.value = CurrentlyPlayingState(fileSource, onProgressUpdate, smallView)
    progressJob = CoroutineScope(Dispatchers.Default).launch {
      onProgressUpdate(player.currentPosition, TrackState.PLAYING)
      while(isActive && player.isPlaying) {
        keepScreenOn(true)
        // Even when current position is equal to duration, the player has isPlaying == true for some time,
        // so help to make the playback stopped in UI immediately
        if (player.currentPosition == player.duration) {
          onProgressUpdate(player.currentPosition, TrackState.PLAYING)
          break
        }
        delay(50)
        onProgressUpdate(player.currentPosition, TrackState.PLAYING)
      }
      /*
      * Since coroutine is still NOT canceled, means player ended (no stop/no pause). But in some cases
      * the player can show position != duration even if they actually equal.
      * Let's say to a listener that the position == duration in case of coroutine finished without cancel
      * */
      if (isActive) {
        onProgressUpdate(player.duration, TrackState.PAUSED)
      }
      keepScreenOn(false)
      onProgressUpdate(null, TrackState.PAUSED)

      if (smallView && isActive) {
        stopListener()
      }
    }
    return player.duration
  }

  private fun pause(): Int {
    progressJob?.cancel()
    progressJob = null
    player.pause()
    keepScreenOn(false)
    return player.currentPosition
  }

  override fun stop() {
    if (currentlyPlaying.value == null) return
    player.stop()
    stopListener()
    keepScreenOn(false)
  }

  override fun stop(item: ChatItem) = stop(item.file?.fileName)

  // FileName or filePath are ok
  override fun stop(fileName: String?) {
    if (fileName != null && currentlyPlaying.value?.fileSource?.filePath?.endsWith(fileName) == true) {
      stop()
    }
  }

  private fun stopListener() {
    val afterCoroutineCancel: CompletionHandler = {
      // Notify prev audio listener about stop
      currentlyPlaying.value?.onProgressUpdate?.invoke(null, TrackState.REPLACED)
      currentlyPlaying.value = null
    }
    /** Preventing race by calling a code AFTER coroutine ends, so [TrackState] will be:
     * [TrackState.PLAYING] -> [TrackState.PAUSED] -> [TrackState.REPLACED] (in this order)
     * */
    if (progressJob != null) {
      progressJob?.invokeOnCompletion(afterCoroutineCancel)
    } else {
      afterCoroutineCancel(null)
    }
    progressJob?.cancel()
    progressJob = null
  }

  override fun play(
    fileSource: CryptoFile,
    audioPlaying: MutableState<Boolean>,
    progress: MutableState<Int>,
    duration: MutableState<Int>,
    resetOnEnd: Boolean,
    smallView: Boolean,
  ) {
    if (progress.value == duration.value) {
      progress.value = 0
    }
    val realDuration = start(fileSource, smallView, progress.value) { pro, state ->
      if (pro != null) {
        progress.value = pro
      }
      if (pro == null || pro == duration.value) {
        audioPlaying.value = false
        if (pro == duration.value) {
          progress.value = if (resetOnEnd) 0 else duration.value
        } else if (state == TrackState.REPLACED) {
          progress.value = 0
        }
      }
    }
    audioPlaying.value = realDuration != null
    // Update to real duration instead of what was received in ChatInfo
    realDuration?.let { duration.value = it }
  }

  override fun pause(audioPlaying: MutableState<Boolean>, pro: MutableState<Int>) {
    pro.value = pause()
    audioPlaying.value = false
    keepScreenOn(false)
  }

  override fun seekTo(ms: Int, pro: MutableState<Int>, filePath: String?) {
    pro.value = ms
    if (currentlyPlaying.value?.fileSource?.filePath == filePath) {
      player.seekTo(ms)
    }
  }

  override fun duration(unencryptedFilePath: String): Int? {
    var res: Int? = null
    kotlin.runCatching {
      helperPlayer.setDataSource(unencryptedFilePath)
      helperPlayer.prepare()
      if (helperPlayer.duration <= 0) {
        Log.e(TAG, "Duration of audio is incorrect: ${helperPlayer.duration}")
      } else {
        res = helperPlayer.duration
      }
      helperPlayer.reset()
    }
    return res
  }
}

actual typealias SoundPlayer = chat.simplex.common.helpers.SoundPlayer
actual typealias CallSoundsPlayer = chat.simplex.common.helpers.CallSoundsPlayer

class CryptoMediaSource(val data: ByteArray) : MediaDataSource() {
  override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
    if (position >= data.size) return -1

    val endPosition: Int = (position + size).toInt()
    var sizeLeft: Int = size
    if (endPosition > data.size) {
      sizeLeft -= endPosition - data.size
    }

    System.arraycopy(data, position.toInt(), buffer, offset, sizeLeft)
    return sizeLeft
  }

  override fun getSize(): Long = data.size.toLong()
  override fun close() {}
}

/**
 * KeyLine 2.2: local waveform peaks with the platform decoder (MediaExtractor + MediaCodec, no new libraries).
 * Encrypted files are read with the existing readCryptoFile into memory only; PCM is streamed into
 * [PeakAccumulator] buckets and never kept or written.
 */
actual fun decodeVoicePeaks(fileSource: CryptoFile, bars: Int): FloatArray? {
  val path = if (fileSource.isAbsolutePath) fileSource.filePath else getAppFilePath(fileSource.filePath)
  if (!File(path).exists()) return null
  val extractor = MediaExtractor()
  var codec: MediaCodec? = null
  try {
    val args = fileSource.cryptoArgs
    if (args != null) extractor.setDataSource(CryptoMediaSource(readCryptoFile(path, args))) else extractor.setDataSource(path)
    val track = (0 until extractor.trackCount).firstOrNull {
      extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    } ?: return null
    extractor.selectTrack(track)
    val format = extractor.getTrackFormat(track)
    val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
    val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
    val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 16000
    val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
    if (durationUs <= 0L) return null
    val acc = PeakAccumulator(bars, durationUs * rate / 1_000_000L, channels)
    val c = MediaCodec.createDecoderByType(mime).also { codec = it }
    c.configure(format, null, null, 0)
    c.start()
    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
    fun encodingOf(fmt: android.media.MediaFormat): Int =
      if (android.os.Build.VERSION.SDK_INT >= 24 && fmt.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING))
        fmt.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
    pcmEncoding = encodingOf(format)
    val deadline = System.currentTimeMillis() + 8_000
    while (System.currentTimeMillis() < deadline) {
      if (!inputDone) {
        val inIdx = c.dequeueInputBuffer(10_000)
        if (inIdx >= 0) {
          val buf = c.getInputBuffer(inIdx)!!
          val size = extractor.readSampleData(buf, 0)
          if (size < 0) {
            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
          } else {
            c.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
            extractor.advance()
          }
        }
      }
      val outIdx = c.dequeueOutputBuffer(info, 10_000)
      if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        pcmEncoding = encodingOf(c.outputFormat)
        continue
      }
      if (outIdx >= 0) {
        if (info.size > 0) {
          val out = c.getOutputBuffer(outIdx)!!
          out.position(info.offset); out.limit(info.offset + info.size)
          out.order(java.nio.ByteOrder.nativeOrder())
          when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
              val floats = out.asFloatBuffer()
              while (floats.hasRemaining()) {
                val f = floats.get().coerceIn(-1f, 1f)
                acc.add((f * 32767f).toInt())
              }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
              while (out.hasRemaining()) {
                val u = out.get().toInt() and 0xFF
                acc.add((u - 128) * 256)
              }
            }
            else -> {
              val shorts = out.asShortBuffer()
              while (shorts.hasRemaining()) acc.add(shorts.get())
            }
          }
        }
        c.releaseOutputBuffer(outIdx, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return acc.result()
      }
    }
    Log.e(TAG, "voice waveform decode timed out")
    return null
  } finally {
    runCatching { codec?.stop() }
    runCatching { codec?.release() }
    runCatching { extractor.release() }
  }
}
