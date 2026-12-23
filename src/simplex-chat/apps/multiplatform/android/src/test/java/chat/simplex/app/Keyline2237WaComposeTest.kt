package chat.simplex.app

import android.content.pm.ActivityInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import chat.simplex.app.WaHarness.Cfg
import chat.simplex.app.WaHarness.Preset
import chat.simplex.common.platform.RecorderInterface
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.generalGetString
import chat.simplex.common.model.*
import chat.simplex.res.MR
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Voice messages that work like WhatsApp, driven through the app's real SendMsgView and ComposeVoiceView with real touch events
 * (computer render under Robolectric; the recorder and the disk behind it are fakes, nothing here ran on a phone).
 * Every state is set before the first composition so these run in the normal suite.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class Keyline2237WaComposeTest {
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }
  @After fun tearDown() { WaHarness.disarm(); VoiceCapture.active.value = null; RecorderInterface.stopRecording = null }

  private fun str(r: dev.icerock.moko.resources.StringResource) = generalGetString(r)

  /** Hold for [heldMs], move along [path] (dx, dy in dp from the down point), lift. Returns the scene. */
  private fun hold(cfg: Cfg = Cfg(), heldMs: Long = 2000, path: List<Pair<Float, Float>> = emptyList(), lift: Pair<Float, Float> = 0f to 0f): WaHarness.Scene {
    val s = WaHarness.build(cfg)
    val p = s.down(); s.sync()
    val step = if (path.isEmpty()) 0 else heldMs / path.size
    for ((dx, dy) in path) { s.move(p, dx, dy, afterMs = step); s.sync() }
    s.up(p, lift.first, lift.second, afterMs = if (path.isEmpty()) heldMs else 16); s.sync()
    return s
  }

  // ---- 1. hold and release sends once ----

  @Test fun hold_and_release_sends_the_clip_exactly_once() {
    val s = hold()
    assertEquals(1, s.env.recs.size)
    assertEquals(listOf<Int?>(null), s.sends)
    // the same finished clip showing up again (recomposition, a second finish callback, a re-sync) never sends again
    repeat(4) { s.sync() }
    s.composeState.value = s.composeState.value.copy(preview = ComposePreview.NoPreview); s.idle()
    s.sync()
    assertEquals("still one send", 1, s.sends.size)
    assertEquals(0, s.cancels[0])
  }

  @Test fun a_release_that_arrives_twice_or_after_a_cancel_cannot_send_twice() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.up(p, afterMs = 1500); s.sync()
    // a stray cancel and a second lift after the release change nothing
    s.cancelTouch(p); s.up(p); s.sync()
    assertEquals(1, s.sends.size)
  }

  @Test fun the_clip_is_sent_only_after_it_is_in_the_compose_state() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.up(p, afterMs = 1500)       // recState is Finished, but ComposeView's collector has not put the clip in the compose state yet
    assertEquals("nothing is sent before the clip is a finished voice preview", 0, s.sends.size)
    assertTrue(s.recState.value is RecordingState.Finished)
    s.sync()
    assertEquals(1, s.sends.size)
  }

  @Test fun drift_in_every_direction_neither_sends_early_nor_cancels() {
    val drifts = listOf(0f to -30f, 0f to 30f, -30f to 0f, 30f to 0f, -30f to -30f, 30f to 30f, -50f to -50f, -99f to 0f, 0f to -63f, 60f to -60f)
    val s = hold(path = drifts, heldMs = 3000, lift = 20f to -10f)
    assertEquals("no early send, no cancel: exactly one send at the lift", 1, s.sends.size)
    assertEquals(0, s.cancels[0])
    assertFalse("never locked by drift", s.session()?.locked?.value == true)
  }

  @Test fun a_finger_that_wanders_and_stops_for_a_long_time_still_sends_once_on_release() {
    val s = hold(path = listOf(-40f to -20f, -60f to -10f, -20f to -30f), heldMs = 60_000)
    assertEquals(1, s.sends.size); assertEquals(0, s.cancels[0])
  }

  // ---- 2. slide to cancel ----

  @Test fun sliding_left_cancels_and_deletes_the_clip_and_the_lift_afterwards_sends_nothing() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.move(p, -60f, 0f); s.sync()
    assertEquals("still recording at 60dp", 0, s.cancels[0])
    s.move(p, -110f, 0f); s.sync()
    assertEquals(1, s.cancels[0])
    assertNull("the session is gone", s.session())
    assertTrue("every recorded file is deleted", s.env.disk.files.isEmpty())
    assertEquals(NOT_STARTED, s.recState.value::class.simpleName)
    s.up(p, -110f, 0f, afterMs = 2000); s.sync()
    assertEquals(0, s.sends.size); assertEquals(1, s.cancels[0])
  }

  @Test fun right_to_left_mirrors_the_slide_to_cancel() {
    val s = WaHarness.build(Cfg(rtl = true))
    val mic = s.mic()!!.boundsInRoot
    assertTrue("the mic sits at the left edge in right-to-left", mic.center.x < s.root.width / 2f)
    val p = s.down(); s.sync()
    s.move(p, -150f, 0f); s.sync()       // toward the screen edge: this is not the cancel direction
    assertEquals(0, s.cancels[0])
    s.move(p, 110f, 0f); s.sync()        // toward the inside of the screen: cancel
    assertEquals(1, s.cancels[0])
    s.up(p, 110f, 0f, afterMs = 2000); s.sync()
    assertEquals(0, s.sends.size)
  }

  @Test fun a_slide_that_stops_short_of_the_threshold_then_lifts_sends() {
    val s = hold(path = listOf(-99f to 0f), heldMs = 2000)
    assertEquals(1, s.sends.size); assertEquals(0, s.cancels[0])
  }

  @Test fun a_diagonal_drag_cancels_or_locks_never_both() {
    // far more left than up: cancel
    var s = WaHarness.build(Cfg()); var p = s.down(); s.sync()
    s.move(p, -110f, -70f); s.sync()
    assertEquals(1, s.cancels[0]); assertNull(s.session())
    s.up(p, -110f, -70f, afterMs = 3000); s.sync()
    assertEquals(0, s.sends.size)
    // far more up than left: lock
    s = WaHarness.build(Cfg()); p = s.down(); s.sync()
    s.move(p, -70f, -110f); s.sync()
    assertEquals(0, s.cancels[0]); assertTrue(s.session()!!.locked.value)
    s.move(p, -300f, -110f); s.sync()       // later moves cannot cancel a locked clip
    assertEquals(0, s.cancels[0])
    s.up(p, -300f, -110f, afterMs = 3000); s.sync()
    assertEquals(0, s.sends.size); assertEquals(VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
  }

  // ---- 3. slide up to lock ----

  @Test fun sliding_up_locks_and_lifting_afterwards_presses_nothing() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.move(p, 0f, -63f); s.sync()
    assertFalse("63 dp is not enough", s.session()!!.locked.value)
    s.move(p, 0f, -65f); s.sync()
    assertTrue(s.session()!!.locked.value)
    s.up(p, 0f, -65f, afterMs = 1500); s.sync()
    assertEquals("the lift sent nothing", 0, s.sends.size)
    assertEquals("the lift deleted nothing", 0, s.cancels[0])
    assertEquals(VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
    assertEquals(1, s.env.recs.size)
  }

  @Test fun locked_shows_delete_pause_and_send_with_pause_never_where_send_is() {
    val s = WaHarness.build(Cfg(Preset.Locked))
    val x = s.cancelButton()!!.boundsInRoot; val pause = s.pauseOrContinue()!!.boundsInRoot; val send = s.send()!!.boundsInRoot
    assertNull("the mic is gone", s.mic())
    for (b in listOf(x, pause, send)) { assertEquals(60f * s.density, b.width, 1f); assertEquals(60f * s.density, b.height, 1f) }
    assertEquals("Pause is the button to the left of Send", send.center.x - 60f * s.density, pause.center.x, 1f)
    assertTrue("they do not overlap", pause.right <= send.left + 1f)
    assertEquals("same line", send.center.y, pause.center.y, 1f)
    assertEquals(WaHarness.str("voice_pause"), s.pauseOrContinue()!!.config.getOrNull(SemanticsProperties.ContentDescription)!!.first())
    assertEquals("the rotation is locked while recording", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, s.act.requestedOrientation)
    // the same Send button as in a plain voice draft (built last: a second scene replaces the first; the typed-text Send is a different, untouched button)
    val draftSend = WaHarness.build(Cfg(Preset.Draft)).send()!!.boundsInRoot
    assertEquals("Send keeps the place it has in a draft", draftSend.center.x, send.center.x, 1f)
    assertEquals("Send keeps its line", draftSend.center.y, send.center.y, 1f)
  }

  @Test fun send_works_directly_while_recording_and_sends_once() {
    val s = WaHarness.build(Cfg(Preset.Locked))
    s.click(s.send())
    assertEquals("the clip is finished first and only sent when it is in the compose state", 0, s.sends.size)
    s.sync()
    assertEquals(1, s.sends.size)
    repeat(3) { s.sync() }
    assertEquals(1, s.sends.size)
  }

  @Test fun pause_makes_a_draft_and_continue_starts_a_new_segment() {
    var s = WaHarness.build(Cfg(Preset.Locked))
    s.click(s.pauseOrContinue())
    assertEquals(VoiceCaptureSession.Mode.Paused, s.session()!!.mode.value)
    assertTrue("a playable draft", s.recState.value is RecordingState.Finished)
    assertEquals(0, s.sends.size)
    // paused scene: Continue instead of Pause, same place; continue records again
    s = WaHarness.build(Cfg(Preset.Paused))
    assertEquals(WaHarness.str("voice_continue"), s.pauseOrContinue()!!.config.getOrNull(SemanticsProperties.ContentDescription)!!.first())
    val before = s.env.recs.size
    s.click(s.pauseOrContinue())
    assertEquals(before + 1, s.env.recs.size)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
    assertTrue(s.recState.value is RecordingState.Started)
  }

  @Test fun a_paused_draft_can_be_sent_or_deleted() {
    var s = WaHarness.build(Cfg(Preset.Paused))
    s.click(s.send())
    assertEquals(listOf<Int?>(null), s.sends)
    s = WaHarness.build(Cfg(Preset.Paused))
    s.click(s.cancelButton())
    assertEquals(1, s.cancels[0]); assertNull(s.session()); assertTrue(s.env.disk.files.isEmpty())
    assertEquals(0, s.sends.size)
  }

  @Test fun a_pause_whose_join_fails_keeps_recording_and_says_so() {
    val s = WaHarness.build(Cfg(Preset.Locked))
    s.click(s.pauseOrContinue()); s.click(s.pauseOrContinue())     // pause (one part: no join), continue (a second part)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
    s.env.joiner.failAlways = true
    s.click(s.pauseOrContinue())                                  // pause needs a join of two parts: it fails
    assertEquals("nothing is lost: it records on", VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
    assertTrue("a short notice is on screen: ${s.texts()}", s.texts().contains(WaHarness.str("voice_cant_pause")))
    assertEquals(0, s.sends.size); assertEquals(0, s.cancels[0])
    assertTrue("every part is still on disk", s.env.disk.files.size >= 3)
  }

  @Test fun send_while_recording_with_a_failed_join_sends_nothing_and_keeps_the_audio_as_a_draft() {
    val s = WaHarness.build(Cfg(Preset.Locked))
    s.click(s.pauseOrContinue()); s.click(s.pauseOrContinue())
    s.env.joiner.failAlways = true
    s.click(s.send()); s.sync()
    assertEquals("an incomplete clip is never sent on its own", 0, s.sends.size)
    assertTrue("the notice says the last part is not in it: ${s.texts()}", s.texts().contains(WaHarness.str("voice_last_part_missing")))
    val p = s.composeState.value.preview
    assertTrue("the earlier complete clip is the draft", p is ComposePreview.VoicePreview && p.finished)
    assertTrue("the last part is kept, not deleted", s.env.disk.files.size >= 2)
    s.click(s.send()); s.sync()                                    // the user chooses to send what there is
    assertEquals(listOf<Int?>(null), s.sends)
  }

  @Test fun the_pause_and_send_controls_are_equal_size_in_both_states() {
    for (preset in listOf(Preset.Locked, Preset.Paused)) {
      val s = WaHarness.build(Cfg(preset))
      val a = s.pauseOrContinue()!!.boundsInRoot; val b = s.send()!!.boundsInRoot
      assertEquals(a.width, b.width, 1f); assertEquals(a.height, b.height, 1f)
    }
  }

  // ---- 4. tap and short clips ----

  @Test fun a_quick_tap_sends_nothing_keeps_nothing_and_shows_the_hold_hint() {
    for (held in listOf(30L, 200L, 600L, 999L)) {
      val s = WaHarness.build(Cfg())
      val p = s.down(); s.sync()
      s.up(p, afterMs = held); s.sync()
      assertEquals("held $held", 0, s.sends.size)
      assertEquals(1, s.cancels[0])
      assertEquals(VoiceHint.HoldToRecord, s.voiceUi.hint.value)
      assertTrue("nothing left on disk", s.env.disk.files.isEmpty())
      assertNull(s.session())
      assertTrue(s.recState.value === RecordingState.NotStarted)
    }
  }

  @Test fun one_second_is_enough() {
    val s = hold(heldMs = 1000)
    assertEquals(1, s.sends.size)
  }

  @Test fun a_clip_shorter_than_the_minimum_is_never_sent_even_when_the_hold_was_long() {
    val s = WaHarness.build(Cfg(durations = listOf(400)))
    val p = s.down(); s.sync()
    s.up(p, afterMs = 1500); s.sync()
    assertEquals(0, s.sends.size)
    assertEquals(VoiceHint.TooShort, s.voiceUi.hint.value)
    assertTrue(s.env.disk.files.isEmpty())
  }

  @Test fun sending_a_draft_that_is_too_short_deletes_it_with_a_hint() {
    val s = WaHarness.build(Cfg(Preset.ShortDraft))
    s.click(s.send())
    assertEquals(0, s.sends.size); assertEquals(1, s.cancels[0]); assertEquals(VoiceHint.TooShort, s.voiceUi.hint.value)
  }

  @Test fun the_tap_hint_and_the_slide_hint_are_shown_as_text() {
    var s = WaHarness.build(Cfg(hint = VoiceHint.HoldToRecord))
    assertTrue(s.texts().contains(WaHarness.str("voice_hold_to_record")))
    s = WaHarness.build(Cfg(Preset.Holding, mic = VoiceMicState(VoiceMicPhase.Holding)))
    assertTrue(s.texts().contains(WaHarness.str("voice_slide_to_cancel")))
  }

  @Test fun a_screen_reader_can_start_hands_free_recording() {
    val s = WaHarness.build(Cfg())
    val mic = s.mic()!!
    val action = mic.config[SemanticsActions.CustomActions].single()
    assertEquals(WaHarness.str("voice_record_hands_free"), action.label)
    assertEquals(WaHarness.str("voice_record_hands_free"), mic.config[SemanticsActions.OnClick].label)
    action.action()
    assertTrue(s.session()!!.locked.value)
    assertEquals(VoiceCaptureSession.Mode.Recording, s.session()!!.mode.value)
    assertEquals("no send, no hint, no cancel", 0, s.sends.size + s.cancels[0])
  }

  // ---- 5. interruptions never send ----

  @Test fun the_system_taking_the_touch_keeps_a_draft_and_sends_nothing() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.move(p, 5f, -5f, afterMs = 1200); s.sync()
    s.cancelTouch(p, 5f, -5f, afterMs = 300); s.sync()
    s.up(p); s.sync()       // a lift after the cancel is a new, stray event
    assertEquals(0, s.sends.size)
    assertEquals(0, s.cancels[0])
    val rs = s.recState.value
    assertTrue("kept as a finished draft", rs is RecordingState.Finished)
    val pv = s.composeState.value.preview as ComposePreview.VoicePreview
    assertTrue(pv.finished)
    assertTrue("the file is still there", s.env.disk.files.containsKey(pv.voice))
  }

  @Test fun a_call_during_the_hold_keeps_a_draft_and_the_lift_afterwards_sends_nothing() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    RecorderInterface.stopRecording!!.invoke()      // what a call (or Android silencing the mic) triggers
    s.sync()
    assertTrue(s.recState.value is RecordingState.Finished)
    s.up(p, afterMs = 2500); s.sync()
    assertEquals(0, s.sends.size); assertEquals(0, s.cancels[0])
    assertTrue(s.composeState.value.preview.let { it is ComposePreview.VoicePreview && it.finished })
  }

  @Test fun reaching_the_maximum_length_while_holding_keeps_a_draft_and_never_sends() {
    val s = WaHarness.build(Cfg())
    val p = s.down(); s.sync()
    s.env.recs[0].hitMax(); s.sync()
    assertEquals(VoiceHint.MaxLength, s.voiceUi.hint.value)
    assertEquals(300_000, (s.recState.value as RecordingState.Finished).durationMs)
    s.up(p, afterMs = 400_000); s.sync()
    assertEquals(0, s.sends.size)
    assertTrue(s.composeState.value.preview.let { it is ComposePreview.VoicePreview && it.finished })
  }

  @Test fun the_app_going_to_the_background_stops_a_hold_as_a_draft_and_pauses_a_locked_recording() {
    var s = WaHarness.build(Cfg(Preset.Holding))
    s.controller.pause().stop(); s.idle()
    assertEquals(VoiceCaptureSession.Mode.Ended, s.session()!!.mode.value)
    assertTrue(s.recState.value is RecordingState.Finished)
    assertEquals(0, s.sends.size)
    s = WaHarness.build(Cfg(Preset.Locked))
    s.controller.pause().stop(); s.idle()
    assertEquals(VoiceCaptureSession.Mode.Paused, s.session()!!.mode.value)
    assertTrue(s.recState.value is RecordingState.Finished)
    assertEquals(0, s.sends.size)
  }

  @Test fun a_held_mic_locks_the_rotation() {
    val s = WaHarness.build(Cfg(Preset.Holding, mic = VoiceMicState(VoiceMicPhase.Holding)))
    assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, s.act.requestedOrientation)
  }

  @Test fun without_the_microphone_permission_the_button_starts_nothing() {
    val s = WaHarness.build(Cfg(grantMic = false))
    assertNull("no recording mic is shown, only the permission button", s.mic())
    val b = s.nodes().firstOrNull { s.desc(it) == WaHarness.str("icon_descr_record_voice_message") && it.config.contains(SemanticsActions.OnClick) }
    assertNotNull(b)
    runCatching { s.click(b) }      // opens the permission prompt; the prompt itself cannot show here
    assertNull(s.session()); assertEquals(0, s.env.recs.size); assertEquals(0, s.sends.size)
  }

  @Test fun with_voice_turned_off_in_the_chat_the_mic_is_the_old_disabled_button_and_records_nothing() {
    val s = WaHarness.build(Cfg(allowedVoice = false))
    assertNull(s.mic())
    assertEquals(0, s.env.recs.size)
  }

  @Test fun a_disabled_send_does_not_send_a_released_clip() {
    val s = hold(Cfg(sendEnabled = false))
    assertEquals(0, s.sends.size)
    assertTrue("the clip stays as a draft", s.composeState.value.preview.let { it is ComposePreview.VoicePreview && it.finished })
    val send = WaHarness.build(Cfg(Preset.Draft, sendEnabled = false)).send()!!
    assertTrue(send.config.contains(SemanticsProperties.Disabled))
  }

  // ---- 6. other previews, text, back gesture ----

  @Test fun ordinary_text_still_shows_the_text_send_and_no_voice_controls() {
    val s = WaHarness.build(Cfg(text = "Hello"))
    assertNull(s.mic()); assertNull(s.pauseOrContinue()); assertNotNull(s.send())
    s.click(s.send())
    assertEquals(listOf<Int?>(null), s.sends)
  }

  @Test fun the_mic_is_kept_off_the_system_back_gesture() {
    val s = WaHarness.build(Cfg())
    s.idle()
    val rects = s.root.systemGestureExclusionRects
    val mic = s.mic()!!.boundsInRoot
    assertTrue("an exclusion rectangle covers the mic: $rects", rects.any { it.left <= mic.left + 1 && it.right >= mic.right - 1 && it.top <= mic.top + 1 && it.bottom >= mic.bottom - 1 })
  }

  companion object { const val NOT_STARTED = "NotStarted" }
}
