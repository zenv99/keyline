package chat.simplex.common.views.chat

/** KeyLine voice mic constants (dp unless noted). The "PRIOR" values are what 2.2.35 shipped. */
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

  /**
   * Drag this far (dp) toward the start edge (left; right in right-to-left) to cancel and delete.
   * Well beyond normal finger drift (a held thumb wanders roughly 10-30 dp), yet still reachable on a 320 dp wide screen
   * (the mic sits about 38 dp from the edge, leaving about 280 dp of travel).
   */
  const val CANCEL_THRESHOLD_DP = 100f

  /** A hold released before this (ms, finger time) is a tap or a slip: nothing is sent, nothing is kept. */
  const val SHORT_HOLD_MS = 1000L

  /** A recorded clip shorter than this (ms) is never sent. A hold of 1 s records about 0.85 s, so this sits below that. */
  const val MIN_CLIP_MS = 700

  /** How long a short hint stays (ms). */
  const val HINT_MS = 1800L

  /** Lock hint above the mic. */
  const val HINT_WIDTH_DP = 48
  const val HINT_GAP_DP = 12
}

enum class VoiceMicPhase {
  Idle,
  Holding,
  /** The finger is still down after it locked or cancelled: everything it does until it lifts is ignored. */
  Decided
}

enum class VoiceMicAction {
  None,
  /** Finger down on the mic: start the recorder. */
  StartRecording,
  /** Dragged up past the lock threshold: keep recording hands-free. */
  LockRecording,
  /** Dragged toward the start edge past the cancel threshold: stop and delete. */
  CancelRecording,
  /** Finger lifted after a real hold: stop, wait for the clip in the compose state, send it once. */
  FinishAndSend,
  /** Finger lifted too soon (a tap or a slip): stop, delete, show the hold hint. */
  DiscardShort,
  /** The touch was taken away (call, screen lock, system gesture): stop and keep the clip as a draft, never send. */
  FinishAsDraft
}

/** upDp: how far above where it went down; cancelDp: how far toward the start edge. Both 0 or more. */
data class VoiceMicState(val phase: VoiceMicPhase = VoiceMicPhase.Idle, val upDp: Float = 0f, val cancelDp: Float = 0f)

data class VoiceMicStep(val state: VoiceMicState, val action: VoiceMicAction)

/**
 * Pure hold / drift / lock / cancel state machine for the voice mic. No Compose, no recorder: the UI feeds it
 * press, drag, release and touch-lost and runs the returned action.
 * Drift never sends and never cancels: below the thresholds the finger can go anywhere. Lock and cancel are decided once
 * (the first one to cross its threshold wins, and a diagonal drag picks the one it is further along), then the rest of the touch is ignored.
 */
object VoiceMicGesture {
  private val none = VoiceMicAction.None
  private fun step(phase: VoiceMicPhase, up: Float, side: Float, action: VoiceMicAction) = VoiceMicStep(VoiceMicState(phase, up, side), action)

  fun press(s: VoiceMicState): VoiceMicStep =
    if (s.phase == VoiceMicPhase.Idle) step(VoiceMicPhase.Holding, 0f, 0f, VoiceMicAction.StartRecording)
    else VoiceMicStep(s, none)

  /** Finger moved: upDp above the down point, cancelDp toward the start edge (negative or zero when the other way). */
  fun drag(s: VoiceMicState, upDp: Float, cancelDp: Float): VoiceMicStep {
    if (s.phase != VoiceMicPhase.Holding) return VoiceMicStep(s, none)
    val up = upDp.coerceAtLeast(0f)
    val side = cancelDp.coerceAtLeast(0f)
    val lock = up / VoiceMicDims.LOCK_THRESHOLD_DP
    val cancel = side / VoiceMicDims.CANCEL_THRESHOLD_DP
    return when {
      lock >= 1f && lock >= cancel -> step(VoiceMicPhase.Decided, up, side, VoiceMicAction.LockRecording)
      cancel >= 1f -> step(VoiceMicPhase.Decided, up, side, VoiceMicAction.CancelRecording)
      else -> step(VoiceMicPhase.Holding, up, side, none)
    }
  }

  /** Finger lifted. A hold sends, a short one is discarded; after a lock or cancel the lift does nothing. */
  fun release(s: VoiceMicState, heldMs: Long): VoiceMicStep = when (s.phase) {
    VoiceMicPhase.Holding ->
      if (heldMs < VoiceMicDims.SHORT_HOLD_MS) step(VoiceMicPhase.Idle, 0f, 0f, VoiceMicAction.DiscardShort)
      else step(VoiceMicPhase.Idle, 0f, 0f, VoiceMicAction.FinishAndSend)
    VoiceMicPhase.Decided -> step(VoiceMicPhase.Idle, 0f, 0f, none)
    VoiceMicPhase.Idle -> VoiceMicStep(s, none)
  }

  /** The system or a parent took the touch: keep what was recorded as a draft, never send it. */
  fun touchLost(s: VoiceMicState): VoiceMicStep = when (s.phase) {
    VoiceMicPhase.Holding -> step(VoiceMicPhase.Idle, 0f, 0f, VoiceMicAction.FinishAsDraft)
    VoiceMicPhase.Decided -> step(VoiceMicPhase.Idle, 0f, 0f, none)
    VoiceMicPhase.Idle -> VoiceMicStep(s, none)
  }

  /** 0..1 progress of the upward drag toward the lock threshold. */
  fun lockProgress(upDp: Float): Float = (upDp / VoiceMicDims.LOCK_THRESHOLD_DP).coerceIn(0f, 1f)

  /** 0..1 progress of the sideways drag toward the cancel threshold. */
  fun cancelProgress(cancelDp: Float): Float = (cancelDp / VoiceMicDims.CANCEL_THRESHOLD_DP).coerceIn(0f, 1f)
}

/**
 * Exactly-once send for a hold that was let go (or Send pressed while recording): armed with the path of the clip that is being
 * finished, it fires once, only when that same clip shows up finished in the compose state, and never again.
 */
class SendNow(val ttl: Int?)

class VoiceSendGate {
  private var path: String? = null
  private var ttl: Int? = null

  @Synchronized fun arm(clipPath: String, timerSeconds: Int?) { path = clipPath; ttl = timerSeconds }

  @Synchronized fun disarm() { path = null; ttl = null }

  @Synchronized fun isArmed(): Boolean = path != null

  /** Null when not armed or another clip; otherwise the send happens now (carrying the timer seconds, or null for none). Disarms at once. */
  @Synchronized fun take(clipPath: String): SendNow? {
    if (path == null || path != clipPath) return null
    val t = ttl
    path = null; ttl = null
    return SendNow(t)
  }
}
