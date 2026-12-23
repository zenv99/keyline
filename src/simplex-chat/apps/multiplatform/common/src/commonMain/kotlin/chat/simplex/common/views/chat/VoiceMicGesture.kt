package chat.simplex.common.views.chat

/** KeyLine 2.2.36: voice mic size constants (dp). The "PRIOR" values are what 2.2.35 shipped. */
object VoiceMicDims {
  const val PRIOR_TOUCH_DP = 48
  const val PRIOR_CIRCLE_DP = 44
  const val PRIOR_ICON_DP = 26

  /** Whole round button is the touch target. */
  const val TOUCH_DP = 60
  const val CIRCLE_DP = 60
  const val ICON_DP = 36

  /** Drag up this far (dp) while holding to lock hands-free. */
  const val LOCK_THRESHOLD_DP = 64f

  /** A press shorter than this (ms) is a tap: recording goes on, tap Stop to finish. */
  const val TAP_MAX_MS = 1000L

  /** Lock hint above the mic. */
  const val HINT_WIDTH_DP = 48
  const val HINT_GAP_DP = 12
}

enum class VoiceMicPhase { Idle, Holding, Locked }

enum class VoiceMicAction {
  None,
  /** Finger down on the mic: start the recorder. */
  StartRecording,
  /** Dragged up past the threshold: keep recording after release, show Stop. */
  LockRecording,
  /** Quick tap: keep recording, show Stop (existing tap-to-record). */
  EnterTapMode,
  /** Stop the recorder and add the audio (existing stopRecordingAndAddAudio). */
  FinishRecording,
  /** Stop and delete the recording (existing cancelVoice). */
  CancelRecording
}

/** upDp: how far (dp) the finger is above where it went down; 0 or less when level or below. */
data class VoiceMicState(val phase: VoiceMicPhase = VoiceMicPhase.Idle, val upDp: Float = 0f)

data class VoiceMicStep(val state: VoiceMicState, val action: VoiceMicAction)

/**
 * Pure hold / drift / lock state machine for the voice mic. No Compose, no recorder: the UI feeds it
 * press, drag, release and system-cancel and runs the returned action with the existing recording callbacks.
 * Finger drift never cancels: only a system cancel or a release ends a hold.
 */
object VoiceMicGesture {
  private fun step(phase: VoiceMicPhase, up: Float, action: VoiceMicAction) = VoiceMicStep(VoiceMicState(phase, up), action)

  fun press(s: VoiceMicState): VoiceMicStep =
    if (s.phase == VoiceMicPhase.Idle) step(VoiceMicPhase.Holding, 0f, VoiceMicAction.StartRecording)
    else VoiceMicStep(s, VoiceMicAction.None)

  /** Finger moved; any sideways or downward drift is ignored, only the upward distance is tracked. */
  fun drag(s: VoiceMicState, upDp: Float): VoiceMicStep = when (s.phase) {
    VoiceMicPhase.Holding ->
      if (upDp >= VoiceMicDims.LOCK_THRESHOLD_DP) step(VoiceMicPhase.Locked, upDp, VoiceMicAction.LockRecording)
      else step(VoiceMicPhase.Holding, upDp.coerceAtLeast(0f), VoiceMicAction.None)
    else -> VoiceMicStep(s, VoiceMicAction.None)
  }

  /** Finger lifted. Locked keeps recording; a short press is a tap; a longer hold finishes. */
  fun release(s: VoiceMicState, heldMs: Long): VoiceMicStep = when (s.phase) {
    VoiceMicPhase.Holding ->
      if (heldMs < VoiceMicDims.TAP_MAX_MS) step(VoiceMicPhase.Locked, 0f, VoiceMicAction.EnterTapMode)
      else step(VoiceMicPhase.Idle, 0f, VoiceMicAction.FinishRecording)
    else -> VoiceMicStep(s, VoiceMicAction.None)
  }

  /** The system or a parent took the touch. A hold finishes (as before); Locked keeps recording. */
  fun systemCancel(s: VoiceMicState): VoiceMicStep = when (s.phase) {
    VoiceMicPhase.Holding -> step(VoiceMicPhase.Idle, 0f, VoiceMicAction.FinishRecording)
    else -> VoiceMicStep(s, VoiceMicAction.None)
  }

  /** Stop pressed while Locked. */
  fun stop(s: VoiceMicState): VoiceMicStep =
    if (s.phase == VoiceMicPhase.Locked) step(VoiceMicPhase.Idle, 0f, VoiceMicAction.FinishRecording)
    else VoiceMicStep(s, VoiceMicAction.None)

  /** Cancel / delete while Holding or Locked. */
  fun cancel(s: VoiceMicState): VoiceMicStep =
    if (s.phase == VoiceMicPhase.Idle) VoiceMicStep(s, VoiceMicAction.None)
    else step(VoiceMicPhase.Idle, 0f, VoiceMicAction.CancelRecording)

  /** 0..1 progress of the upward drag toward the lock threshold. */
  fun lockProgress(upDp: Float): Float = (upDp / VoiceMicDims.LOCK_THRESHOLD_DP).coerceIn(0f, 1f)
}
