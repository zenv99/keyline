package chat.simplex.common.platform

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import chat.simplex.common.model.*
import kotlinx.coroutines.CoroutineScope

interface RecorderInterface {
  companion object {
    // Allows to stop the recorder from outside without having the recorder in a variable
    var stopRecording: (() -> Unit)? = null
    val extension: String = "m4a"
  }
  /**
   * Starts a recording and returns its file ("" if it could not start). [maxDurationMs]: the recorder ends the file by itself at this length.
   * [priorLevels]: waveform levels of the voice message so far, when this file continues one (pause, then continue).
   */
  fun start(
    onProgressUpdate: (position: Int?, finished: Boolean) -> Unit,
    maxDurationMs: Int = chat.simplex.common.views.helpers.MAX_VOICE_MILLIS_FOR_SENDING,
    priorLevels: List<Float> = emptyList()
  ): String
  fun stop(): Int
}

expect class RecorderNative(): RecorderInterface

/**
 * KeyLine 2.2: live input levels (0..1, one per ~100 ms) of the recording in progress, for the live waveform.
 * Local UI state only: never stored with the message and never sent. Empty where the platform has no level source.
 */
object VoiceRecordingLevels {
  val levels: MutableState<List<Float>> = mutableStateOf(emptyList())
  /** Temp file the [levels] belong to. */
  val filePath: MutableState<String?> = mutableStateOf(null)
}

/**
 * KeyLine 2.2: peak levels (0..1, [bars] values) of a voice file, decoded locally (encrypted files are decrypted
 * in memory with the existing file crypto). Returns null where decoding is not supported, so the UI keeps the slider.
 */
expect fun decodeVoicePeaks(fileSource: CryptoFile, bars: Int): FloatArray?

enum class TrackState {
  PLAYING, PAUSED, REPLACED
}

data class CurrentlyPlayingState(
  val fileSource: CryptoFile,
  val onProgressUpdate: (position: Int?, state: TrackState) -> Unit,
  val smallView: Boolean,
)

interface AudioPlayerInterface {
  val currentlyPlaying: MutableState<CurrentlyPlayingState?>
  fun play(
    fileSource: CryptoFile,
    audioPlaying: MutableState<Boolean>,
    progress: MutableState<Int>,
    duration: MutableState<Int>,
    resetOnEnd: Boolean,
    smallView: Boolean,
  )
  fun stop()
  fun stop(item: ChatItem)
  fun stop(fileName: String?)
  fun pause(audioPlaying: MutableState<Boolean>, pro: MutableState<Int>)
  fun seekTo(ms: Int, pro: MutableState<Int>, filePath: String?)
  fun duration(unencryptedFilePath: String): Int?
}

expect object AudioPlayer: AudioPlayerInterface

interface SoundPlayerInterface {
  fun start(scope: CoroutineScope, sound: Boolean)
  fun stop()
}

interface CallSoundsPlayerInterface {
  fun startConnectingCallSound(scope: CoroutineScope)
  fun startInCallSound(scope: CoroutineScope)
  fun stop()
  fun vibrate(times: Int = 1)
}

expect object SoundPlayer: SoundPlayerInterface

expect object CallSoundsPlayer: CallSoundsPlayerInterface
