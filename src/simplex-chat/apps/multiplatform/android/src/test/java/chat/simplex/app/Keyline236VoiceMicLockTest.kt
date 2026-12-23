package chat.simplex.app

import chat.simplex.common.views.chat.VoiceMicAction
import chat.simplex.common.views.chat.VoiceMicDims
import chat.simplex.common.views.chat.VoiceMicGesture
import chat.simplex.common.views.chat.VoiceMicPhase
import chat.simplex.common.views.chat.VoiceMicState
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** KeyLine 2.2.36 (vc471): bigger voice mic, drift-tolerant hold to record, swipe up to lock. Pure logic, no device. */
class Keyline236VoiceMicLockTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val sendMsgView = "common/src/commonMain/kotlin/chat/simplex/common/views/chat/SendMsgView.kt"

  private val idle = VoiceMicState()
  private fun holding() = VoiceMicGesture.press(idle).state

  // ---- size ----

  @Test fun touch_target_is_at_least_48dp_and_bigger_than_before() {
    assertTrue(VoiceMicDims.TOUCH_DP >= 48)
    assertTrue(VoiceMicDims.TOUCH_DP >= VoiceMicDims.PRIOR_TOUCH_DP * 1.2)
    // the visible circle fits inside the touch target
    assertTrue(VoiceMicDims.CIRCLE_DP <= VoiceMicDims.TOUCH_DP)
  }

  @Test fun visible_circle_and_icon_are_at_least_20_percent_bigger() {
    assertTrue(VoiceMicDims.CIRCLE_DP >= VoiceMicDims.PRIOR_CIRCLE_DP * 1.2)
    assertTrue(VoiceMicDims.ICON_DP >= VoiceMicDims.PRIOR_ICON_DP * 1.2)
    assertTrue(VoiceMicDims.ICON_DP < VoiceMicDims.CIRCLE_DP)
  }

  @Test fun prior_sizes_are_what_2_2_35_shipped() {
    assertEquals(48, VoiceMicDims.PRIOR_TOUCH_DP)
    assertEquals(44, VoiceMicDims.PRIOR_CIRCLE_DP)
    assertEquals(26, VoiceMicDims.PRIOR_ICON_DP)
  }

  @Test fun lock_threshold_is_between_56_and_72dp() {
    assertTrue(VoiceMicDims.LOCK_THRESHOLD_DP in 56f..72f)
  }

  // ---- hold / drift ----

  @Test fun press_starts_recording_and_holds() {
    val st = VoiceMicGesture.press(idle)
    assertEquals(VoiceMicAction.StartRecording, st.action)
    assertEquals(VoiceMicPhase.Holding, st.state.phase)
  }

  @Test fun second_press_while_holding_or_locked_does_not_start_again() {
    assertEquals(VoiceMicAction.None, VoiceMicGesture.press(holding()).action)
    val locked = VoiceMicGesture.drag(holding(), VoiceMicDims.LOCK_THRESHOLD_DP).state
    assertEquals(VoiceMicAction.None, VoiceMicGesture.press(locked).action)
  }

  @Test fun slight_drift_keeps_recording_and_never_cancels() {
    var s = holding()
    // sideways in both directions, down, and a little up, all below the lock threshold; the up amount is tracked, nothing else matters
    for (up in listOf(0f, -4f, -30f, -200f, 3f, 10f, 25f, 40f, 63.9f)) {
      val st = VoiceMicGesture.drag(s, up)
      assertEquals("drift up=$up", VoiceMicAction.None, st.action)
      assertEquals("drift up=$up", VoiceMicPhase.Holding, st.state.phase)
      s = st.state
    }
  }

  @Test fun drag_below_zero_is_clamped_in_state() {
    assertEquals(0f, VoiceMicGesture.drag(holding(), -50f).state.upDp, 0f)
  }

  @Test fun drift_then_release_after_hold_finishes_normally() {
    val s = VoiceMicGesture.drag(holding(), 30f).state
    val st = VoiceMicGesture.release(s, 3000L)
    assertEquals(VoiceMicAction.FinishRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun system_cancel_while_holding_finishes_like_before_and_never_deletes() {
    val st = VoiceMicGesture.systemCancel(holding())
    assertEquals(VoiceMicAction.FinishRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  // ---- lock ----

  @Test fun swipe_up_past_threshold_locks() {
    val st = VoiceMicGesture.drag(holding(), VoiceMicDims.LOCK_THRESHOLD_DP)
    assertEquals(VoiceMicAction.LockRecording, st.action)
    assertEquals(VoiceMicPhase.Locked, st.state.phase)
  }

  @Test fun just_below_threshold_does_not_lock() {
    val st = VoiceMicGesture.drag(holding(), VoiceMicDims.LOCK_THRESHOLD_DP - 0.1f)
    assertEquals(VoiceMicAction.None, st.action)
    assertEquals(VoiceMicPhase.Holding, st.state.phase)
  }

  @Test fun releasing_while_locked_keeps_recording_on() {
    val locked = VoiceMicGesture.drag(holding(), 100f).state
    for (held in listOf(0L, 500L, 1500L, 60_000L)) {
      val st = VoiceMicGesture.release(locked, held)
      assertEquals(VoiceMicAction.None, st.action)
      assertEquals(VoiceMicPhase.Locked, st.state.phase)
    }
  }

  @Test fun drag_back_down_after_lock_stays_locked() {
    val locked = VoiceMicGesture.drag(holding(), 100f).state
    val st = VoiceMicGesture.drag(locked, -20f)
    assertEquals(VoiceMicAction.None, st.action)
    assertEquals(VoiceMicPhase.Locked, st.state.phase)
  }

  @Test fun system_cancel_while_locked_keeps_recording() {
    val locked = VoiceMicGesture.drag(holding(), 100f).state
    val st = VoiceMicGesture.systemCancel(locked)
    assertEquals(VoiceMicAction.None, st.action)
    assertEquals(VoiceMicPhase.Locked, st.state.phase)
  }

  @Test fun lock_progress_runs_zero_to_one() {
    assertEquals(0f, VoiceMicGesture.lockProgress(-10f), 0f)
    assertEquals(0f, VoiceMicGesture.lockProgress(0f), 0f)
    assertEquals(0.5f, VoiceMicGesture.lockProgress(VoiceMicDims.LOCK_THRESHOLD_DP / 2), 1e-4f)
    assertEquals(1f, VoiceMicGesture.lockProgress(VoiceMicDims.LOCK_THRESHOLD_DP), 0f)
    assertEquals(1f, VoiceMicGesture.lockProgress(500f), 0f)
  }

  // ---- release without lock, tap ----

  @Test fun hold_and_release_without_lock_finishes_recording() {
    val st = VoiceMicGesture.release(holding(), VoiceMicDims.TAP_MAX_MS)
    assertEquals(VoiceMicAction.FinishRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun quick_tap_keeps_recording_with_stop_shown_as_before() {
    val st = VoiceMicGesture.release(holding(), VoiceMicDims.TAP_MAX_MS - 1)
    assertEquals(VoiceMicAction.EnterTapMode, st.action)
    assertEquals(VoiceMicPhase.Locked, st.state.phase)
  }

  @Test fun tap_max_is_the_one_second_of_before() {
    assertEquals(1000L, VoiceMicDims.TAP_MAX_MS)
  }

  // ---- locked controls ----

  @Test fun locked_stop_finishes_and_goes_idle() {
    val locked = VoiceMicGesture.drag(holding(), 100f).state
    val st = VoiceMicGesture.stop(locked)
    assertEquals(VoiceMicAction.FinishRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun locked_cancel_deletes_and_goes_idle() {
    val locked = VoiceMicGesture.drag(holding(), 100f).state
    val st = VoiceMicGesture.cancel(locked)
    assertEquals(VoiceMicAction.CancelRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun cancel_while_holding_deletes() {
    val st = VoiceMicGesture.cancel(holding())
    assertEquals(VoiceMicAction.CancelRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun stop_and_cancel_when_idle_do_nothing() {
    assertEquals(VoiceMicAction.None, VoiceMicGesture.stop(idle).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.cancel(idle).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.release(idle, 5000L).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(idle, 500f).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.systemCancel(idle).action)
  }

  @Test fun stop_while_holding_does_nothing() {
    assertEquals(VoiceMicAction.None, VoiceMicGesture.stop(holding()).action)
  }

  @Test fun full_cycles_return_to_idle_and_can_repeat() {
    // hold, lock, release, stop
    var st = VoiceMicGesture.press(idle)
    st = VoiceMicGesture.drag(st.state, 80f)
    st = VoiceMicGesture.release(st.state, 900L)
    st = VoiceMicGesture.stop(st.state)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
    // hold and release again
    st = VoiceMicGesture.press(st.state)
    assertEquals(VoiceMicAction.StartRecording, st.action)
    st = VoiceMicGesture.release(st.state, 4000L)
    assertEquals(VoiceMicAction.FinishRecording, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  // ---- wiring (source) ----

  @Test fun mic_button_follows_the_finger_and_uses_the_dimension_constants() {
    val t = src(sendMsgView)
    assertTrue(t.contains("awaitFirstDown"))
    assertTrue(t.contains("VoiceMicGesture.drag("))
    assertTrue(t.contains("VoiceMicGesture.systemCancel("))
    assertTrue(t.contains("VoiceMicDims.TOUCH_DP"))
    assertTrue(t.contains("VoiceMicDims.CIRCLE_DP"))
    assertTrue(t.contains("VoiceMicDims.ICON_DP"))
    assertTrue(t.contains("HapticFeedbackType.LongPress"))
    // leaving the button bounds must not cancel: no bounds-based tap detection on the mic
    val mic = t.substringAfter("private fun RecordVoiceButton(").substringBefore("private fun LockHint")
    assertFalse(mic.contains("waitForUpOrCancellation"))
    assertFalse(mic.contains("detectTapGestures"))
    assertFalse(mic.contains("interactionSourceWithTapDetection"))
  }

  @Test fun locked_and_finished_reuse_the_existing_recording_callbacks() {
    val t = src(sendMsgView)
    val view = t.substringAfter("private fun RecordVoiceView(").substringBefore("private fun DisallowedVoiceButton")
    assertTrue(view.contains("VoiceMicAction.LockRecording, VoiceMicAction.EnterTapMode -> stopRecOnNextClick.value = true"))
    assertTrue(view.contains("VoiceMicAction.FinishRecording -> stopRecordingAndAddAudio()"))
    assertTrue(view.contains("StopRecordButton {"))
    assertTrue(view.contains("rec.start {"))
  }

  @Test fun version_is_2_2_37_vc472() {
    assertEquals("2.2.37", chat.simplex.common.PcBranding.VERSION_NAME)
    val g = File(mp, "android/build.gradle.kts").readText()
    assertTrue(g.contains("val keylineVersionName = \"2.2.37\""))
    assertTrue(g.contains("it.versionCode.set(472)"))
    val log = File(mp, "../../../../fastlane/metadata/android/en-US/changelogs/472.txt").readText()
    assertTrue(log.startsWith("KeyLine 2.2.37:"))
  }
}
