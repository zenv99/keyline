package chat.simplex.app

import chat.simplex.common.views.call.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.33 (vc468): faster incoming-call wake, audio focus, Android 8-11 audio routing, network-change recovery. */
class Keyline233CarrierCallsTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val repo = mp.parentFile.parentFile.parentFile
  private fun src(path: String) = File(mp, path).readText()

  // ---- network change decision (behaviour) ----

  @Test fun first_network_report_is_not_a_change() {
    assertFalse(KeylineCallNetwork.networkChanged(null, "100"))
    assertFalse(KeylineCallNetwork.networkChanged(null, "100", lostSince = true))
  }

  @Test fun switching_wifi_to_mobile_data_is_a_change() {
    assertTrue(KeylineCallNetwork.networkChanged("100", "205"))
    assertFalse(KeylineCallNetwork.networkChanged("100", "100"))
  }

  @Test fun same_network_coming_back_after_loss_is_a_change() {
    assertTrue(KeylineCallNetwork.networkChanged("100", "100", lostSince = true))
  }

  @Test fun only_connected_or_reconnecting_calls_are_nudged() {
    assertTrue(KeylineCallNetwork.shouldNudge(CallState.Connected))
    assertTrue(KeylineCallNetwork.shouldNudge(CallState.Reconnecting))
    for (s in listOf(CallState.WaitCapabilities, CallState.InvitationSent, CallState.InvitationAccepted, CallState.OfferSent,
      CallState.OfferReceived, CallState.AnswerReceived, CallState.Negotiated, CallState.Ended)) {
      assertFalse(s.name, KeylineCallNetwork.shouldNudge(s))
    }
  }

  @Test fun network_command_serializes_as_klNetwork_for_call_js() {
    val json = kotlinx.serialization.json.Json.encodeToString(WVAPICall.serializer(), WVAPICall(command = WCallCommand.KlNetwork))
    assertTrue(json, json.contains("\"klNetwork\""))
  }

  // ---- call.js recovery ----

  @Test fun call_js_handles_network_change_only_for_dropped_connected_calls() {
    val js = src("common/src/commonMain/resources/assets/www/call.js")
    assertTrue(js.contains("case \"klNetwork\":"))
    val fn = js.substringAfter("function networkChanged() {").substringBefore("async function receiveRestartSession")
    assertTrue(fn.contains("!wasConnected || !canReconnect"))
    assertTrue(fn.contains("state == \"connected\" || state == \"completed\""))
    assertTrue(fn.contains("connectionHandler()"))
    assertTrue(fn.contains("if (isIceRestarter())"))
    assertTrue(fn.contains("restartIce()"))
    assertTrue(js.contains("networkChanged,\n"))
    // upstream reconnect timings unchanged
    assertTrue(js.contains("let reconnectTimeout = 30000;"))
    assertTrue(js.contains("let iceRestartInterval = 10000;"))
  }

  @Test fun call_page_watcher_is_started_and_stopped_with_the_call() {
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
    assertTrue(v.contains("KeylineCallNetwork().also { it.start() }"))
    assertTrue(v.contains("networkWatch.stop()"))
    val n = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/KeylineCallNetwork.android.kt")
    assertTrue(n.contains("unregisterNetworkCallback"))
  }

  // ---- audio focus ----

  @Test fun audio_focus_requested_for_call_and_released_on_close() {
    val v = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallView.android.kt")
    val state = v.substringAfter("class ActiveCallState").substringBefore("// Spec:")
    assertTrue(state.contains("AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)"))
    assertTrue(state.contains("USAGE_VOICE_COMMUNICATION"))
    assertTrue(state.contains("am.requestAudioFocus(it)"))
    val close = state.substringAfter("override fun close()")
    assertTrue(close.contains("abandonAudioFocusRequest(req)"))
    assertTrue(close.indexOf("abandonAudioFocusRequest") < close.indexOf("dropAudioManagerOverrides()"))
  }

  // ---- Android 8-11 routing ----

  @Test fun pre_s_audio_manager_reads_outputs_on_start() {
    val m = src("common/src/androidMain/kotlin/chat/simplex/common/views/call/CallAudioDeviceManager.kt")
    val pre = m.substringAfter("class PreSCallAudioDeviceManager")
    val start = pre.substringAfter("override fun start()").substringBefore("override fun stop()")
    assertTrue(start.contains("publishOutputs()"))
    assertTrue(start.contains("selectLastExternalDeviceOrDefault("))
    assertTrue(pre.contains("cachedOutputs.ifEmpty { readOutputs() }"))
    assertTrue(pre.contains("?: cachedOutputs.lastOrNull { it.id == id }"))
  }

  @Test fun speaker_toggle_targets_still_correct() {
    val ear = android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
    val spk = android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    val bt = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    assertEquals(spk, speakerToggleTargetType(ear, listOf(ear, spk)))
    assertEquals(ear, speakerToggleTargetType(spk, listOf(ear, spk)))
    assertEquals(spk, speakerToggleTargetType(null, listOf(ear, spk)))
    assertEquals(bt, speakerToggleTargetType(spk, listOf(spk, bt)))
    assertNull(speakerToggleTargetType(ear, emptyList()))
  }

  // ---- incoming call wake ----

  @Test fun incoming_call_holds_short_wake_lock_released_when_notification_cancelled() {
    val n = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")
    assertTrue(n.contains("const val CALL_RING_WAKE_MS: Long = 20_000L"))
    assertTrue(n.contains("wl.acquire(CALL_RING_WAKE_MS)"))
    assertTrue(n.contains("it.setReferenceCounted(false)"))
    val notify = n.substringAfter("fun notifyCallInvitation").substringBefore("Lock-screen stand-in")
    assertTrue(notify.indexOf("if (isAppOnForeground) return false") < notify.indexOf("holdCallRingWakeLock()"))
    val cancel = n.substringAfter("fun cancelCallNotification() {").substringBefore("}")
    assertTrue(cancel.contains("releaseCallRingWakeLock()"))
    // full-screen lock-screen call intent unchanged
    assertTrue(notify.contains(".setFullScreenIntent(fullScreenPendingIntent, true)"))
  }
}
