package chat.simplex.common.views.chat

import android.Manifest
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import java.nio.ByteBuffer

@Composable
actual fun allowedToRecordVoiceByPlatform(): Boolean {
  val permissionsState = rememberMultiplePermissionsState(listOf(Manifest.permission.RECORD_AUDIO))
  return permissionsState.allPermissionsGranted
}

@Composable
actual fun VoiceButtonWithoutPermissionByPlatform() {
  val permissionsState = rememberMultiplePermissionsState(listOf(Manifest.permission.RECORD_AUDIO))
  VoiceButtonWithoutPermission { permissionsState.launchMultiplePermissionRequest() }
}


/**
 * Lossless join of voice segments: the phone's own MediaExtractor reads the recorded files, the frames are copied as they are and
 * written by [Mp4AacWriter] (plain Kotlin, tested on the computer with ffmpeg). No re-encoding, no new library.
 */
actual fun platformAudioJoiner(): AudioJoiner? = SampleJoiner(
  open = { AndroidSegmentReader(it) },
  newWriter = { Mp4AacWriter(it) }
)

private class AndroidSegmentReader(path: String): AudioSegmentReader {
  private val extractor = MediaExtractor()
  val format: MediaFormat
  private val buffer = ByteBuffer.allocate(256 * 1024)

  init {
    try {
      extractor.setDataSource(path)
      val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        ?: throw IllegalStateException("no audio track")
      extractor.selectTrack(index)
      format = extractor.getTrackFormat(index)
    } catch (e: Throwable) {
      extractor.release()
      throw e
    }
  }

  override val mime: String get() = format.getString(MediaFormat.KEY_MIME) ?: ""
  override val sampleRate: Int get() = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
  override val channels: Int get() = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
  override val config: ByteArray get() = format.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } } ?: throw IllegalStateException("no codec setup")

  override fun next(): AudioSample? {
    buffer.clear()
    val n = extractor.readSampleData(buffer, 0)
    if (n < 0) return null
    val data = ByteArray(n)
    val view = buffer.duplicate()
    view.position(0)
    view.limit(n)
    view.get(data)
    val sample = AudioSample(data, extractor.sampleTime)
    extractor.advance()
    return sample
  }

  override fun close() { extractor.release() }
}

/** The mic sits at the screen edge: keep the system back gesture off it so a slide to cancel is not taken as Back. */
@Composable
actual fun Modifier.voiceMicGestureExclusion(): Modifier = this.systemGestureExclusion()

/** Locked hands-free recording must not go on in the background (Android silences it there): the screen going off or another app stops it. */
@Composable
actual fun VoiceStopWhenAppStops(active: Boolean, onStop: () -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val onStopNow = rememberUpdatedState(onStop)
  val activeNow = rememberUpdatedState(active)
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP && activeNow.value) onStopNow.value() }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
}
