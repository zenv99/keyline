package chat.simplex.common.views.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.desktop.ui.tooling.preview.Preview
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.simplex.common.PcBranding
import chat.simplex.common.model.CryptoFile
import chat.simplex.common.model.durationText
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.platform.AudioPlayer
import chat.simplex.common.platform.VoiceRecordingLevels
import chat.simplex.common.platform.appPlatform
import chat.simplex.res.*
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun ComposeVoiceView(
  filePath: String,
  recordedDurationMs: Int,
  finishedRecording: Boolean,
  cancelEnabled: Boolean,
  cancelVoice: () -> Unit
) {
  val progress = rememberSaveable { mutableStateOf(0) }
  val duration = rememberSaveable(recordedDurationMs) { mutableStateOf(recordedDurationMs) }
  val sentColor = MaterialTheme.appColors.sentMessage
  // KeyLine 2.2: waveform while recording (live levels) and after (peaks decoded locally); the slider stays as the fallback.
  val liveLevels = if (VoiceRecordingLevels.filePath.value == filePath) VoiceRecordingLevels.levels.value else emptyList()
  val decoded = if (finishedRecording) rememberVoicePeaks(remember(filePath) { CryptoFile.plain(filePath) }).value else null
  // Until the file is decoded (or if decoding fails), the levels captured while recording stand in.
  val peaks = decoded ?: if (finishedRecording && liveLevels.isNotEmpty()) remember(liveLevels) { VoicePeaks.normalize(liveLevels.toFloatArray()) } else null
  val showWave = if (finishedRecording) peaks != null else (appPlatform.isAndroid || liveLevels.isNotEmpty())
  Box {
    Box(
      Modifier
        .fillMaxWidth().padding(top = if (showWave) 0.dp else 22.dp)
    ) {
      val audioPlaying = rememberSaveable { mutableStateOf(false) }
      Row(
        Modifier
          .heightIn(min = 68.dp)
          .fillMaxWidth()
          .background(sentColor)
          .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(
          onClick = {
            if (!audioPlaying.value) {
              AudioPlayer.play(CryptoFile.plain(filePath), audioPlaying, progress, duration, resetOnEnd = false, smallView = false)
            } else {
              AudioPlayer.pause(audioPlaying, progress)
            }
          },
          enabled = finishedRecording
        ) {
          Icon(
            if (audioPlaying.value) painterResource(MR.images.ic_pause_filled) else painterResource(MR.images.ic_play_arrow_filled),
            stringResource(MR.strings.icon_descr_file),
            Modifier
              .padding(start = 4.dp, end = 2.dp)
              .size(36.dp),
            tint = if (finishedRecording) MaterialTheme.colors.primary else MaterialTheme.colors.secondary
          )
        }
        val numberInText = remember(recordedDurationMs, progress.value) {
          derivedStateOf {
            when {
              finishedRecording && progress.value == 0 && !audioPlaying.value -> duration.value / 1000
              finishedRecording -> progress.value / 1000
              else -> recordedDurationMs / 1000
            }
          }
        }
        Text(
          durationText(numberInText.value),
          fontSize = 18.sp,
          color = MaterialTheme.colors.secondary,
        )
        if (showWave) {
          val primary = MaterialTheme.colors.primary
          val unplayed = primary.mixWith(sentColor.copy(1f).mixWith(MaterialTheme.colors.background, sentColor.alpha), VOICE_WAVE_UNPLAYED_MIX)
          val waveModifier = Modifier.weight(1f).height(32.dp).padding(start = 12.dp, end = 8.dp)
          if (finishedRecording && peaks != null) {
            VoiceWaveform(
              peaks,
              progress = if (duration.value > 0) progress.value.toFloat() / duration.value else 0f,
              playedColor = primary,
              unplayedColor = unplayed,
              playheadColor = MaterialTheme.colors.onBackground,
              showPlayhead = audioPlaying.value || progress.value > 0,
              contentDescription = String.format(generalGetString(MR.strings.voice_message_with_duration), durationText(duration.value / 1000)),
              modifier = waveModifier,
              onSeek = { f -> AudioPlayer.seekTo((f * duration.value).toInt(), progress, filePath) }
            )
          } else {
            LiveVoiceWaveform(liveLevels, color = primary, latestColor = MaterialTheme.colors.error, modifier = waveModifier)
          }
        } else {
          Spacer(Modifier.weight(1f))
        }
        if (cancelEnabled) {
          // KeyLine 2.2.37: same circle and touch target as Stop and Send, on the same centre line (8 dp in from the edge)
          ComposePreviewCancelButton(
            contentDescription = stringResource(MR.strings.icon_descr_cancel_file_preview),
            onClick = {
              AudioPlayer.stop(filePath)
              cancelVoice()
            },
            modifier = if (PcBranding.KEYLINE) Modifier.padding(end = 4.dp) else Modifier,
            targetSize = if (PcBranding.KEYLINE) VoiceBarButtonDims.TOUCH_DP.dp else ComposePreviewCancelTargetSize,
            circleSize = if (PcBranding.KEYLINE) VoiceBarButtonDims.CIRCLE_DP.dp else ComposePreviewCancelCircleSize,
            iconSize = if (PcBranding.KEYLINE) VoiceBarButtonDims.ICON_DP.dp else ComposePreviewCancelIconSize,
            glyphInset = if (PcBranding.KEYLINE) VoiceBarButtonDims.X_INSET_DP.dp else 9.dp,
            stroke = if (PcBranding.KEYLINE) VoiceBarButtonDims.X_STROKE_DP.dp else ComposePreviewCancelStroke,
          )
        }
      }
    }

    if (!showWave) {
      if (finishedRecording) {
        FinishedRecordingSlider(sentColor, progress, duration, filePath)
      } else {
        RecordingInProgressSlider(recordedDurationMs)
      }
    }
  }
}

/**
 * KeyLine 2.2.37: the cancel X, Stop and Send on the voice bar are one size: a 60 dp circle that is also the 60 dp touch target,
 * with a 36 dp icon box (the X is drawn inside it with a 9 dp inset and a 4 dp stroke so it weighs the same as the send arrow).
 * Tied to the mic so all four voice buttons stay equal.
 */
object VoiceBarButtonDims {
  const val TOUCH_DP = VoiceMicDims.TOUCH_DP
  const val CIRCLE_DP = VoiceMicDims.CIRCLE_DP
  const val ICON_DP = VoiceMicDims.ICON_DP
  const val X_INSET_DP = 9
  const val X_STROKE_DP = 4
}

/** KeyLine 2.2: share of the accent in unplayed waveform bars (the slider's inactive track uses 0.24, too faint for thin bars). */
const val VOICE_WAVE_UNPLAYED_MIX = 0.45f

@Composable
fun FinishedRecordingSlider(backgroundColor: Color, progress: MutableState<Int>, duration: MutableState<Int>, filePath: String) {
  val dp4 = with(LocalDensity.current) { 4.dp.toPx() }
  val dp10 = with(LocalDensity.current) { 10.dp.toPx() }
  val primary = MaterialTheme.colors.primary
  val inactiveTrackColor = MaterialTheme.colors.primary.mixWith(
    backgroundColor.copy(1f).mixWith(MaterialTheme.colors.background, backgroundColor.alpha),
    0.24f)
  Slider(
    progress.value.toFloat(),
    onValueChange = { AudioPlayer.seekTo(it.toInt(), progress, filePath) },
    Modifier
      .fillMaxWidth()
      .drawBehind {
        drawRect(primary, Offset(0f, (size.height - dp4) / 2), size = androidx.compose.ui.geometry.Size(dp10, dp4))
        drawRect(inactiveTrackColor, Offset(size.width - dp10, (size.height - dp4) / 2), size = androidx.compose.ui.geometry.Size(dp10, dp4))
      },
    colors = SliderDefaults.colors(inactiveTrackColor = inactiveTrackColor),
    valueRange = 0f..duration.value.toFloat()
  )
}

@Composable
fun RecordingInProgressSlider(recordedDurationMs: Int) {
  val thumbPosition = remember { Animatable(0f) }
  val recDuration = rememberUpdatedState(recordedDurationMs)
  LaunchedEffect(Unit) {
    snapshotFlow { recDuration.value }
      .distinctUntilChanged()
      .collect {
        thumbPosition.animateTo(it.toFloat(), audioProgressBarAnimationSpec())
      }
  }
  val dp4 = with(LocalDensity.current) { 4.dp.toPx() }
  val dp10 = with(LocalDensity.current) { 10.dp.toPx() }
  val primary = MaterialTheme.colors.primary
  val inactiveTrackColor = Color.Transparent
  Slider(
    thumbPosition.value,
    onValueChange = {},
    Modifier
      .fillMaxWidth()
      .drawBehind {
        drawRect(primary, Offset(0f, (size.height - dp4) / 2), size = androidx.compose.ui.geometry.Size(dp10, dp4))
      },
    colors = SliderDefaults.colors(disabledInactiveTrackColor = inactiveTrackColor, disabledActiveTrackColor = primary, thumbColor = Color.Transparent, disabledThumbColor = Color.Transparent),
    enabled = false,
    valueRange = 0f..MAX_VOICE_MILLIS_FOR_SENDING.toFloat()
  )
}

@Preview
@Composable
fun PreviewComposeAudioView() {
  SimpleXTheme {
    ComposeFileView(
      "test.txt",
      cancelFile = {},
      cancelEnabled = true
    )
  }
}
