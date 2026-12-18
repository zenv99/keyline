package chat.simplex.common.views.chat

import android.annotation.SuppressLint
import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import chat.simplex.common.model.ChatModel
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import chat.simplex.common.platform.tmpDir
import chat.simplex.common.views.helpers.generateNewFileName
import java.io.File
import java.net.URI
import java.util.concurrent.Executor

class KeylineHoldVideoCapture(
  private val context: Context,
  private val lifecycleOwner: LifecycleOwner
) {
  private var cameraProvider: ProcessCameraProvider? = null
  private var videoCapture: VideoCapture<Recorder>? = null
  private var recording: Recording? = null
  private var outFile: File? = null
  private var previewBound = false
  @Volatile private var cancelled = false
  private var onFinalized: ((URI?) -> Unit)? = null
  /** Front camera: PreviewView may mirror the preview only. The saved/sent file is never flipped. */
  var facingFront: Boolean = false
    private set

  fun attachPreview(previewView: PreviewView, onBound: (Boolean) -> Unit) {
    // COMPATIBLE (TextureView) lets PreviewView CSS-mirror a front-camera self-preview, like WhatsApp.
    // VideoCapture still writes an unmirrored file; do not set isReversedHorizontal or flip the bitmap.
    previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    val future = ProcessCameraProvider.getInstance(context)
    val exec: Executor = ContextCompat.getMainExecutor(context)
    future.addListener({ bind(previewView, onBound) }, exec)
  }

  fun toggleFacing(previewView: PreviewView, onBound: (Boolean) -> Unit) {
    if (recording != null) return
    facingFront = !facingFront
    bind(previewView, onBound)
  }

  private fun bind(previewView: PreviewView, onBound: (Boolean) -> Unit) {
    val exec: Executor = ContextCompat.getMainExecutor(context)
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      try {
        val provider = future.get()
        cameraProvider = provider
        val recorder = Recorder.Builder()
          // 2.2.22: 1.6 Mbps at 720p is clear enough for chat; a 20 s clip is about 4 MB and is sent without conversion
          .setTargetVideoEncodingBitRate(1_600_000)
          .setQualitySelector(
            QualitySelector.fromOrderedList(
              listOf(Quality.HD, Quality.SD, Quality.LOWEST),
              FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
            )
          )
          .build()
        val capture = VideoCapture.withOutput(recorder)
        videoCapture = capture
        val preview = Preview.Builder().build().also {
          it.setSurfaceProvider(previewView.surfaceProvider)
        }
        provider.unbindAll()
        val selector = if (facingFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
        previewBound = true
        onBound(true)
      } catch (e: Throwable) {
        Log.e(TAG, "KeylineHoldVideoCapture bind error ${e.message}")
        onBound(false)
      }
    }, exec)
  }

  @SuppressLint("MissingPermission")
  fun start(withAudio: Boolean, onStarted: () -> Unit, onFinalized: (URI?) -> Unit) {
    val capture = videoCapture
    if (capture == null || !previewBound) {
      onFinalized(null)
      return
    }
    cancelled = false
    this.onFinalized = onFinalized
    val file = File(tmpDir, generateNewFileName("VID", "mp4", tmpDir))
    file.parentFile?.mkdirs()
    ChatModel.filesToDelete.add(file)
    outFile = file
    try {
      val pending = capture.output.prepareRecording(context, FileOutputOptions.Builder(file).build())
      val started = if (withAudio) pending.withAudioEnabled() else pending
      recording = started.start(ContextCompat.getMainExecutor(context)) { event ->
        when (event) {
          is VideoRecordEvent.Start -> onStarted()
          is VideoRecordEvent.Finalize -> {
            recording = null
            val uri = if (!cancelled && !event.hasError() && file.exists() && file.length() > 0L) {
              file.toURI()
            } else {
              file.delete()
              null
            }
            this.onFinalized?.invoke(uri)
            this.onFinalized = null
          }
        }
      }
    } catch (e: Throwable) {
      Log.e(TAG, "KeylineHoldVideoCapture start error ${e.message}")
      file.delete()
      this.onFinalized = null
      onFinalized(null)
    }
  }

  fun stop() {
    cancelled = false
    try { recording?.stop() } catch (_: Throwable) {}
  }

  fun cancel() {
    cancelled = true
    try { recording?.stop() } catch (_: Throwable) {}
    outFile?.delete()
    outFile = null
  }

  fun release() {
    cancel()
    try { cameraProvider?.unbindAll() } catch (_: Throwable) {}
    previewBound = false
    videoCapture = null
    cameraProvider = null
  }
}
