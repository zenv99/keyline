package chat.simplex.app

import chat.simplex.common.views.chat.VoiceMicAction
import chat.simplex.common.views.chat.VoiceMicDims
import chat.simplex.common.views.chat.VoiceMicGesture
import chat.simplex.common.views.chat.VoiceMicPhase
import chat.simplex.common.views.chat.VoiceMicState
import chat.simplex.common.views.chat.VoiceMicStep
import chat.simplex.common.views.chat.VoiceSendGate
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * KeyLine voice mic, pure logic (no device): size, hold / drift, release sends, slide to cancel, slide up to lock,
 * diagonal drags, touch lost, and the send-once gate. Shape follows 2.2.36 (bigger mic, drift-tolerant hold, swipe-up lock);
 * the behaviour was changed for 2.2.37 to work like WhatsApp (release sends, slide left cancels, a tap only shows a hint).
 */
class Keyline236VoiceMicLockTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()
  private val sendMsgView = "common/src/commonMain/kotlin/chat/simplex/common/views/chat/SendMsgView.kt"

  private val idle = VoiceMicState()
  private fun holding() = VoiceMicGesture.press(idle).state
  private val lock = VoiceMicDims.LOCK_THRESHOLD_DP
  private val cancel = VoiceMicDims.CANCEL_THRESHOLD_DP

  // ---- size (unchanged since 2.2.36) ----

  @Test fun touch_target_is_at_least_48dp_and_bigger_than_before() {
    assertTrue(VoiceMicDims.TOUCH_DP >= 48)
    assertTrue(VoiceMicDims.TOUCH_DP >= VoiceMicDims.PRIOR_TOUCH_DP * 1.2)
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

  // ---- thresholds ----

  @Test fun cancel_threshold_is_well_beyond_drift_and_reachable_on_a_320dp_screen() {
    // a held thumb wanders about 10-30 dp: cancel needs at least three times the worst of that, and more than the lock distance
    assertTrue(cancel >= 90f)
    assertTrue(cancel > lock)
    // the mic is about 38 dp from the edge of a 320 dp screen, so about 280 dp of travel exist
    assertTrue(cancel < 200f)
  }

  @Test fun short_hold_is_one_second_and_the_clip_minimum_sits_below_it() {
    assertEquals(1000L, VoiceMicDims.SHORT_HOLD_MS)
    assertTrue(VoiceMicDims.MIN_CLIP_MS < VoiceMicDims.SHORT_HOLD_MS)
    assertTrue(VoiceMicDims.MIN_CLIP_MS >= 500)
  }

  // ---- hold / drift ----

  @Test fun press_starts_recording_and_holds() {
    val st = VoiceMicGesture.press(idle)
    assertEquals(VoiceMicAction.StartRecording, st.action)
    assertEquals(VoiceMicPhase.Holding, st.state.phase)
  }

  @Test fun second_press_while_holding_or_after_lock_does_not_start_again() {
    assertEquals(VoiceMicAction.None, VoiceMicGesture.press(holding()).action)
    val decided = VoiceMicGesture.drag(holding(), lock, 0f).state
    assertEquals(VoiceMicAction.None, VoiceMicGesture.press(decided).action)
  }

  @Test fun drift_in_every_direction_below_both_thresholds_never_locks_cancels_or_sends() {
    // changed from 2.2.36: sideways drift is now tracked too (it moves the cancel hint) but only a full cancel distance acts
    val ups = listOf(-80f, -10f, 0f, 20f, 40f, lock - 0.1f)
    val sides = listOf(-80f, -10f, 0f, 20f, 40f, 70f, cancel - 0.1f)
    for (u in ups) for (s in sides) {
      // the diagonal rule must not let a combination of two sub-threshold values act
      val st = VoiceMicGesture.drag(holding(), u, s)
      assertEquals("drift up=$u side=$s", VoiceMicAction.None, st.action)
      assertEquals("drift up=$u side=$s", VoiceMicPhase.Holding, st.state.phase)
    }
  }

  @Test fun a_wandering_path_below_the_thresholds_still_sends_on_release() {
    var s = holding()
    for ((u, c) in listOf(5f to 3f, 25f to 20f, 10f to 60f, 50f to 10f, 0f to 0f, -30f to -30f, 40f to 80f)) {
      val st = VoiceMicGesture.drag(s, u, c)
      assertEquals(VoiceMicAction.None, st.action)
      s = st.state
    }
    val rel = VoiceMicGesture.release(s, 3000L)
    assertEquals(VoiceMicAction.FinishAndSend, rel.action)
    assertEquals(VoiceMicPhase.Idle, rel.state.phase)
  }

  @Test fun drag_negative_values_are_clamped_in_state() {
    val st = VoiceMicGesture.drag(holding(), -50f, -70f).state
    assertEquals(0f, st.upDp, 0f)
    assertEquals(0f, st.cancelDp, 0f)
  }

  // ---- release ----

  @Test fun release_after_a_real_hold_sends() {
    val st = VoiceMicGesture.release(holding(), VoiceMicDims.SHORT_HOLD_MS)
    assertEquals(VoiceMicAction.FinishAndSend, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun release_just_before_one_second_is_discarded_with_a_hint() {
    val st = VoiceMicGesture.release(holding(), VoiceMicDims.SHORT_HOLD_MS - 1)
    assertEquals(VoiceMicAction.DiscardShort, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun a_quick_tap_discards_and_never_enters_a_recording_mode() {
    // changed from 2.2.36: a tap used to keep recording with Stop shown
    for (held in listOf(0L, 40L, 150L, 400L, 999L)) {
      val st = VoiceMicGesture.release(holding(), held)
      assertEquals("held=$held", VoiceMicAction.DiscardShort, st.action)
      assertEquals(VoiceMicPhase.Idle, st.state.phase)
    }
  }

  @Test fun touch_lost_while_holding_keeps_a_draft_and_never_sends_or_deletes() {
    // changed from 2.2.36 (systemCancel finished the recording): the clip is now kept as a draft, never sent
    val st = VoiceMicGesture.touchLost(holding())
    assertEquals(VoiceMicAction.FinishAsDraft, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  // ---- lock (slide up) ----

  @Test fun slide_up_past_threshold_locks() {
    val st = VoiceMicGesture.drag(holding(), lock, 0f)
    assertEquals(VoiceMicAction.LockRecording, st.action)
    assertEquals(VoiceMicPhase.Decided, st.state.phase)
  }

  @Test fun just_below_lock_threshold_does_not_lock() {
    val st = VoiceMicGesture.drag(holding(), lock - 0.1f, 0f)
    assertEquals(VoiceMicAction.None, st.action)
    assertEquals(VoiceMicPhase.Holding, st.state.phase)
  }

  @Test fun lifting_the_finger_after_lock_does_nothing() {
    val locked = VoiceMicGesture.drag(holding(), 100f, 0f).state
    for (held in listOf(0L, 500L, 1500L, 60_000L)) {
      val st = VoiceMicGesture.release(locked, held)
      assertEquals(VoiceMicAction.None, st.action)
      assertEquals(VoiceMicPhase.Idle, st.state.phase)
    }
  }

  @Test fun moving_after_lock_or_cancel_is_ignored() {
    val locked = VoiceMicGesture.drag(holding(), 100f, 0f).state
    for ((u, c) in listOf(-20f to 0f, 100f to 300f, 0f to 500f)) {
      val st = VoiceMicGesture.drag(locked, u, c)
      assertEquals(VoiceMicAction.None, st.action)
      assertEquals(VoiceMicPhase.Decided, st.state.phase)
    }
    val cancelled = VoiceMicGesture.drag(holding(), 0f, cancel).state
    assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(cancelled, lock * 2, 0f).action)
  }

  @Test fun touch_lost_after_lock_changes_nothing() {
    val locked = VoiceMicGesture.drag(holding(), 100f, 0f).state
    val st = VoiceMicGesture.touchLost(locked)
    assertEquals(VoiceMicAction.None, st.action)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  @Test fun lock_progress_runs_zero_to_one() {
    assertEquals(0f, VoiceMicGesture.lockProgress(-10f), 0f)
    assertEquals(0f, VoiceMicGesture.lockProgress(0f), 0f)
    assertEquals(0.5f, VoiceMicGesture.lockProgress(lock / 2), 1e-4f)
    assertEquals(1f, VoiceMicGesture.lockProgress(lock), 0f)
    assertEquals(1f, VoiceMicGesture.lockProgress(500f), 0f)
  }

  // ---- cancel (slide toward the start edge) ----

  @Test fun slide_to_cancel_past_threshold_cancels() {
    val st = VoiceMicGesture.drag(holding(), 0f, cancel)
    assertEquals(VoiceMicAction.CancelRecording, st.action)
    assertEquals(VoiceMicPhase.Decided, st.state.phase)
  }

  @Test fun just_below_cancel_threshold_does_not_cancel() {
    val st = VoiceMicGesture.drag(holding(), 0f, cancel - 0.1f)
    assertEquals(VoiceMicAction.None, st.action)
  }

  @Test fun lifting_after_cancel_does_nothing_and_sends_nothing() {
    val cancelled = VoiceMicGesture.drag(holding(), 0f, cancel + 50f).state
    for (held in listOf(0L, 2000L, 90_000L)) assertEquals(VoiceMicAction.None, VoiceMicGesture.release(cancelled, held).action)
  }

  @Test fun cancel_progress_runs_zero_to_one() {
    assertEquals(0f, VoiceMicGesture.cancelProgress(-5f), 0f)
    assertEquals(0.5f, VoiceMicGesture.cancelProgress(cancel / 2), 1e-4f)
    assertEquals(1f, VoiceMicGesture.cancelProgress(cancel * 3), 0f)
  }

  // ---- diagonals: only one of cancel and lock can win ----

  @Test fun a_diagonal_drag_picks_exactly_one_and_the_other_is_dead_afterwards() {
    for ((u, c) in listOf(lock to cancel, lock * 2 to cancel, lock to cancel * 2, 70f to 105f, 80f to 90f, 200f to 200f)) {
      val st = VoiceMicGesture.drag(holding(), u, c)
      assertTrue("u=$u c=$c", st.action == VoiceMicAction.LockRecording || st.action == VoiceMicAction.CancelRecording)
      // whichever won, the loser can no longer fire
      assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(st.state, 1000f, 1000f).action)
      assertEquals(VoiceMicAction.None, VoiceMicGesture.release(st.state, 5000L).action)
    }
  }

  @Test fun the_diagonal_goes_to_the_one_the_finger_is_further_along() {
    // 64 up and 70 left: lock is complete (1.0) but cancel is only 0.7 along
    assertEquals(VoiceMicAction.LockRecording, VoiceMicGesture.drag(holding(), lock, 70f).action)
    // 40 up and 100 left: cancel complete, lock 0.62
    assertEquals(VoiceMicAction.CancelRecording, VoiceMicGesture.drag(holding(), 40f, cancel).action)
    // both over: the larger share wins
    assertEquals(VoiceMicAction.CancelRecording, VoiceMicGesture.drag(holding(), lock * 1.1f, cancel * 1.5f).action)
    assertEquals(VoiceMicAction.LockRecording, VoiceMicGesture.drag(holding(), lock * 1.5f, cancel * 1.1f).action)
  }

  @Test fun first_threshold_crossed_on_a_real_path_wins() {
    var s = holding()
    // goes up first: locks at 64, even though the path later goes far left
    var st = VoiceMicGesture.drag(s, 30f, 10f); s = st.state
    st = VoiceMicGesture.drag(s, 64f, 20f)
    assertEquals(VoiceMicAction.LockRecording, st.action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(st.state, 64f, 400f).action)
    // goes left first: cancels at 100
    s = holding()
    st = VoiceMicGesture.drag(s, 10f, 60f); s = st.state
    st = VoiceMicGesture.drag(s, 20f, 100f)
    assertEquals(VoiceMicAction.CancelRecording, st.action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(st.state, 300f, 100f).action)
  }

  // ---- idle does nothing ----

  @Test fun everything_is_ignored_when_idle() {
    assertEquals(VoiceMicAction.None, VoiceMicGesture.release(idle, 5000L).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.drag(idle, 500f, 500f).action)
    assertEquals(VoiceMicAction.None, VoiceMicGesture.touchLost(idle).action)
  }

  @Test fun full_cycles_return_to_idle_and_can_repeat() {
    var st: VoiceMicStep = VoiceMicGesture.press(idle)
    st = VoiceMicGesture.drag(st.state, 80f, 0f)
    st = VoiceMicGesture.release(st.state, 900L)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
    st = VoiceMicGesture.press(st.state)
    assertEquals(VoiceMicAction.StartRecording, st.action)
    st = VoiceMicGesture.release(st.state, 4000L)
    assertEquals(VoiceMicAction.FinishAndSend, st.action)
    st = VoiceMicGesture.press(st.state)
    st = VoiceMicGesture.drag(st.state, 0f, 150f)
    assertEquals(VoiceMicAction.CancelRecording, st.action)
    st = VoiceMicGesture.release(st.state, 1000L)
    assertEquals(VoiceMicPhase.Idle, st.state.phase)
  }

  // ---- exactly-once gate ----

  @Test fun gate_fires_once_for_the_clip_it_was_armed_with_and_carries_the_timer() {
    val g = VoiceSendGate()
    assertNull(g.take("/tmp/a.m4a"))
    g.arm("/tmp/a.m4a", 30)
    assertTrue(g.isArmed())
    assertNull("another clip must not fire it", g.take("/tmp/b.m4a"))
    assertTrue(g.isArmed())
    assertEquals(30, g.take("/tmp/a.m4a")?.ttl)
    // every later look at the same clip (recomposition, a second finish callback) finds it disarmed
    for (i in 0 until 5) assertNull(g.take("/tmp/a.m4a"))
    assertFalse(g.isArmed())
  }

  @Test fun gate_disarm_cancels_a_pending_send() {
    val g = VoiceSendGate()
    g.arm("/tmp/a.m4a", null)
    g.disarm()
    assertNull(g.take("/tmp/a.m4a"))
  }

  @Test fun gate_fires_once_under_parallel_callers() {
    val g = VoiceSendGate()
    g.arm("/tmp/a.m4a", null)
    val hits = java.util.concurrent.atomic.AtomicInteger()
    val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
    val start = java.util.concurrent.CountDownLatch(1)
    repeat(8) { pool.submit { start.await(); repeat(200) { if (g.take("/tmp/a.m4a") != null) hits.incrementAndGet() } } }
    start.countDown(); pool.shutdown(); pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)
    assertEquals(1, hits.get())
  }

  @Test fun arming_a_new_clip_replaces_the_old_one() {
    val g = VoiceSendGate()
    g.arm("/tmp/a.m4a", null)
    g.arm("/tmp/b.m4a", 60)
    assertNull(g.take("/tmp/a.m4a"))
    assertEquals(60, g.take("/tmp/b.m4a")?.ttl)
  }

  // ---- wiring (source) ----

  @Test fun mic_button_follows_the_finger_and_uses_the_dimension_constants() {
    val t = src(sendMsgView)
    assertTrue(t.contains("awaitFirstDown"))
    assertTrue(t.contains("VoiceMicGesture.drag("))
    assertTrue(t.contains("VoiceMicGesture.touchLost("))
    assertTrue(t.contains("VoiceMicDims.TOUCH_DP"))
    assertTrue(t.contains("VoiceMicDims.CIRCLE_DP"))
    assertTrue(t.contains("VoiceMicDims.ICON_DP"))
    assertTrue(t.contains("HapticFeedbackType.LongPress"))
    // leaving the button bounds must not cancel: no bounds-based tap detection on the mic
    val mic = t.substringAfter("private fun RecordVoiceButton(").substringBefore("private fun LockHint")
    assertFalse(mic.contains("waitForUpOrCancellation"))
    assertFalse(mic.contains("detectTapGestures"))
    assertFalse(mic.contains("interactionSourceWithTapDetection"))
    // the mic is kept off the system back gesture, and a synthesized lift is never a release
    assertTrue(mic.contains("voiceMicGestureExclusion()"))
    assertTrue(mic.contains("isRealLift(change)"))
  }

  @Test fun recording_and_sending_go_through_the_session_and_the_gate() {
    val t = src(sendMsgView)
    val body = t.substringBefore("private fun DisallowedVoiceButton")
    assertTrue(body.contains("VoiceMicAction.FinishAndSend -> finishRecording(null, send = true)"))
    assertTrue(body.contains("VoiceMicAction.FinishAsDraft -> finishRecording(null, send = false)"))
    assertTrue(body.contains("voiceUi.gate.take(p.voice)"))
    assertTrue(body.contains("VoiceCapture.active.value = s"))
    // no old tap-to-record path is left
    assertFalse(body.contains("stopRecOnNextClick"))
    assertFalse(body.contains("EnterTapMode"))
    assertFalse(body.contains("StopRecordButton"))
  }

  @Test fun version_is_2_2_39_vc474() {
    assertEquals("2.2.42", chat.simplex.common.PcBranding.VERSION_NAME)
    val g = File(mp, "android/build.gradle.kts").readText()
    assertTrue(g.contains("val keylineVersionName = \"2.2.42\""))
    assertTrue(g.contains("it.versionCode.set(477)"))
    val log = File(mp, "../../../../fastlane/metadata/android/en-US/changelogs/477.txt").readText()
    assertTrue(log.startsWith("KeyLine 2.2.42:"))
  }
}
