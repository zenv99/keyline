package chat.simplex.common.views.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.net.URI

enum class KeylineHoldPermission {
  START_WITH_AUDIO,
  START_SILENT,
  NEED_REQUEST,
  DENIED_CAMERA
}

enum class KeylineHoldRelease {
  TAP_PHOTO,
  TOO_SHORT,
  SEND,
  CANCEL
}

enum class KeylineHoldPhase {
  IDLE,
  HOLDING,
  RECORDING,
  CANCEL_ARMED
}

object KeylineHoldToRecord {
  const val LONG_PRESS_MS = 350
  const val MIN_VIDEO_MS = 600
  const val CANCEL_SLIDE_DP = 72f

  var onVideoReady: ((URI) -> Unit)? = null

  fun decidePermission(cameraGranted: Boolean, micGranted: Boolean, alreadyAskedThisPress: Boolean): KeylineHoldPermission {
    if (!cameraGranted) {
      return if (alreadyAskedThisPress) KeylineHoldPermission.DENIED_CAMERA else KeylineHoldPermission.NEED_REQUEST
    }
    return if (micGranted) KeylineHoldPermission.START_WITH_AUDIO else KeylineHoldPermission.START_SILENT
  }

  fun afterPointerDown(elapsedMs: Int): KeylineHoldPhase =
    if (elapsedMs >= LONG_PRESS_MS) KeylineHoldPhase.RECORDING else KeylineHoldPhase.HOLDING

  fun cancelArmed(dyPx: Float, density: Float): Boolean =
    dyPx <= -CANCEL_SLIDE_DP * density

  fun onRelease(phase: KeylineHoldPhase, recordedMs: Int, cancelArmed: Boolean): KeylineHoldRelease {
    if (phase == KeylineHoldPhase.IDLE || phase == KeylineHoldPhase.HOLDING) return KeylineHoldRelease.TAP_PHOTO
    if (cancelArmed) return KeylineHoldRelease.CANCEL
    if (recordedMs < MIN_VIDEO_MS) return KeylineHoldRelease.TOO_SHORT
    return KeylineHoldRelease.SEND
  }

  fun formatTimer(elapsedMs: Int): String {
    val total = (elapsedMs / 1000).coerceAtLeast(0)
    val m = total / 60
    val s = total % 60
    return "$m:${s.toString().padStart(2, '0')}"
  }
}

@Composable
fun KeylineRecordingIndicator(
  elapsedMs: Int,
  cancelArmed: Boolean,
  modifier: Modifier = Modifier
) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(
      Modifier
        .size(10.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colors.error)
    )
    Spacer(Modifier.width(8.dp))
    Text(
      KeylineHoldToRecord.formatTimer(elapsedMs),
      color = if (cancelArmed) MaterialTheme.colors.error else Color.White
    )
  }
}

@Composable
fun KeylineHoldToRecordPanel(
  elapsedMs: Int,
  cancelArmed: Boolean,
  modifier: Modifier = Modifier,
  preview: @Composable BoxScope.() -> Unit = {
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0E14)))
  }
) {
  Column(
    modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(Color(0xFF0B0E14))
  ) {
    Box(
      Modifier
        .fillMaxWidth()
        .height(220.dp)
    ) {
      preview()
      KeylineRecordingIndicator(
        elapsedMs,
        cancelArmed,
        Modifier.align(Alignment.TopCenter).padding(12.dp)
      )
      Text(
        if (cancelArmed) "Release to cancel" else "Slide up to cancel",
        color = if (cancelArmed) MaterialTheme.colors.error else Color.White,
        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
      )
    }
  }
}
