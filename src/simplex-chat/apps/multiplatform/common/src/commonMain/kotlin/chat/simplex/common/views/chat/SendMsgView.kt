package chat.simplex.common.views.chat

import chat.simplex.common.PcBranding
import androidx.compose.animation.core.*
import androidx.compose.desktop.ui.tooling.preview.Preview
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import chat.simplex.common.model.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.item.ItemAction
import chat.simplex.common.views.helpers.*
import chat.simplex.common.model.ChatItem
import chat.simplex.common.platform.*
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.stringResource
import dev.icerock.moko.resources.compose.painterResource
import kotlinx.coroutines.*
import java.net.URI

// Spec: spec/client/compose.md#SendMsgView
@Composable
fun SendMsgView(
  composeState: MutableState<ComposeState>,
  showVoiceRecordIcon: Boolean,
  recState: MutableState<RecordingState>,
  isDirectChat: Boolean,
  liveMessageAlertShown: SharedPreference<Boolean>,
  sendMsgEnabled: Boolean,
  userCantSendReason: Pair<String, String?>?,
  sendButtonEnabled: Boolean,
  sendToConnect: (() -> Unit)? = null,
  hideSendButton: Boolean = false,
  nextConnect: Boolean,
  needToAllowVoiceToContact: Boolean,
  allowedVoiceByPrefs: Boolean,
  sendButtonColor: Color = MaterialTheme.colors.primary,
  allowVoiceToContact: () -> Unit,
  timedMessageAllowed: Boolean = false,
  showSign: Boolean = false,
  signMessageAlertShown: SharedPreference<Boolean> = SharedPreference(get = { false }, set = {}),
  customDisappearingMessageTimePref: SharedPreference<Int>? = null,
  placeholder: String,
  sendMessage: (Int?) -> Unit,
  sendSignedMessage: () -> Unit = {},
  sendLiveMessage: (suspend () -> Unit)? = null,
  updateLiveMessage: (suspend () -> Unit)? = null,
  cancelLiveMessage: (() -> Unit)? = null,
  editPrevMessage: () -> Unit,
  onFilesPasted: (List<URI>) -> Unit,
  onMessageChange: (ComposeMessage) -> Unit,
  textStyle: MutableState<TextStyle>,
  focusRequester: FocusRequester? = null,
  cancelVoice: () -> Unit = {},
  voiceUi: VoiceUiState = remember { VoiceUiState() },
  ) {
  val showCustomDisappearingMessageDialog = remember { mutableStateOf(false) }
  // KeyLine 2.2.37: WhatsApp-style voice message. The clip lives in a VoiceCaptureSession; the finger gesture is VoiceMicGesture.
  val voiceSession = VoiceCapture.active.value
  val voiceMode = voiceSession?.mode?.value
  val voiceRecording = voiceMode == VoiceCaptureSession.Mode.Recording
  val voiceLocked = voiceSession != null && voiceSession.locked.value && (voiceRecording || voiceMode == VoiceCaptureSession.Mode.Paused)
  val voicePaused = voiceLocked && voiceMode == VoiceCaptureSession.Mode.Paused
  val cancelVoiceNow = rememberUpdatedState(cancelVoice)
  val sendNowInputs = rememberUpdatedState(Triple(sendMsgEnabled && sendButtonEnabled && allowedVoiceByPrefs, sendToConnect, sendMessage))
  fun showHint(h: VoiceHint) { voiceUi.hint.value = h }
  val voiceListener = remember(recState, voiceUi) {
    object : VoiceCaptureListener {
      override fun progress(path: String, ms: Int) {
        if (recState.value is RecordingState.Started) recState.value = RecordingState.Started(path, ms)
      }
      override fun ended(draft: VoiceDraft?, reason: VoiceEnd) {
        if (recState.value !is RecordingState.Started) return
        if (draft == null) { cancelVoiceNow.value(); return }
        recState.value = RecordingState.Finished(draft.path, draft.ms)
        if (reason == VoiceEnd.MaxLength) showHint(VoiceHint.MaxLength)
        if (draft.joinFailed) showHint(VoiceHint.LastPartMissing)
      }
    }
  }
  fun startRecording() {
    if (recState.value !is RecordingState.NotStarted) return
    voiceUi.gate.disarm()
    VoiceCapture.cancelAll()
    val s = voiceUi.newSession()
    val path = s.start(voiceListener)
    if (path.isEmpty()) { s.discard(); return }
    VoiceCapture.active.value = s
    recState.value = RecordingState.Started(path)
  }
  /** Stops the clip being recorded and returns it; false if nothing is recording (already stopped, sent or deleted). */
  fun finishRecording(sendTtl: Int?, send: Boolean): Boolean {
    val s = VoiceCapture.active.value ?: return false
    if (s.mode.value != VoiceCaptureSession.Mode.Recording || recState.value !is RecordingState.Started) return false
    val d = s.finish()
    if (d == null) { cancelVoiceNow.value(); return true }
    // a join that failed is never sent: the earlier complete clip stays a draft, the notice says the last part is not in it, and Send then is the user's own choice
    if (send && !d.joinFailed) voiceUi.gate.arm(d.path, sendTtl)
    recState.value = RecordingState.Finished(d.path, d.ms)
    if (d.joinFailed) showHint(VoiceHint.LastPartMissing)
    return true
  }
  fun voiceSend(ttl: Int?) {
    val p = composeState.value.preview
    if (p !is ComposePreview.VoicePreview) { sendMessage(ttl); return }
    voiceUi.gate.disarm()
    if (finishRecording(ttl, send = true)) return
    if (p.durationMs < VoiceMicDims.MIN_CLIP_MS) { cancelVoiceNow.value(); showHint(VoiceHint.TooShort); return }
    sendMessage(ttl)
  }
  fun pauseRecording() {
    val s = VoiceCapture.active.value ?: return
    val d = s.pause()
    if (d != null) recState.value = RecordingState.Finished(d.path, d.ms)
    else if (s.mode.value == VoiceCaptureSession.Mode.Recording) showHint(VoiceHint.CantPause)
  }
  fun continueRecording() {
    val s = VoiceCapture.active.value ?: return
    val path = s.resume()
    if (path.isNotEmpty()) recState.value = RecordingState.Started(path, s.totalMs)
    else showHint(if (s.atLimit()) VoiceHint.MaxLength else VoiceHint.CantPause)
  }
  fun voiceAction(a: VoiceMicAction) {
    when (a) {
      VoiceMicAction.StartRecording -> startRecording()
      VoiceMicAction.LockRecording -> VoiceCapture.active.value?.locked?.value = true
      VoiceMicAction.CancelRecording -> cancelVoiceNow.value()
      VoiceMicAction.FinishAndSend -> finishRecording(null, send = true)
      VoiceMicAction.FinishAsDraft -> finishRecording(null, send = false)
      VoiceMicAction.DiscardShort -> { cancelVoiceNow.value(); showHint(VoiceHint.HoldToRecord) }
      VoiceMicAction.None -> {}
    }
  }
  fun voiceHandsFree() {
    startRecording()
    VoiceCapture.active.value?.locked?.value = true
  }
  // the clip is in the compose state (finished): if it was let go or sent while recording, it is sent now, once
  LaunchedEffect(Unit) {
    snapshotFlow { composeState.value.preview }.collect { p ->
      if (p !is ComposePreview.VoicePreview || !p.finished) return@collect
      val go = voiceUi.gate.take(p.voice) ?: return@collect
      val cs = composeState.value
      if (p.durationMs < VoiceMicDims.MIN_CLIP_MS) { cancelVoiceNow.value(); showHint(VoiceHint.TooShort); return@collect }
      val (allowed, toConnect, send) = sendNowInputs.value
      if (!allowed || cs.inProgress || !cs.sendEnabled()) return@collect
      if (toConnect != null) toConnect() else send(go.ttl)
    }
  }
  LaunchedEffect(voiceUi.hint.value) { if (voiceUi.hint.value != null) { delay(VoiceMicDims.HINT_MS); voiceUi.hint.value = null } }
  // leaving the chat (or the whole screen) while recording keeps the clip as a draft
  DisposableEffect(Unit) { onDispose { VoiceCapture.active.value?.interrupt() } }
  // screen off or another app in front: Android silences a background microphone, so the recording stops and is kept as a draft
  VoiceStopWhenAppStops(active = voiceRecording) { VoiceCapture.active.value?.interrupt() }
  // rotation would break a recording in progress
  if (voiceLocked || voiceUi.mic.value.phase != VoiceMicPhase.Idle) LockToCurrentOrientationUntilDispose()
  val padding = if (appPlatform.isAndroid) PaddingValues(vertical = 8.dp) else PaddingValues(top = 3.dp, bottom = 4.dp)
  Box(Modifier.padding(padding)) {
    val cs = composeState.value
    val showVoiceButton = !nextConnect && cs.message.text.isEmpty() && showVoiceRecordIcon && !composeState.value.editing &&
        !composeState.value.forwarding && cs.liveMessage == null && (cs.preview is ComposePreview.NoPreview || recState.value is RecordingState.Started) && (cs.contextItem !is ComposeContextItem.ReportedItem) && !voiceLocked
    val showDeleteTextButton = rememberSaveable { mutableStateOf(false) }
    val sendMsgButtonDisabled = !sendMsgEnabled || !cs.sendEnabled() ||
      (!allowedVoiceByPrefs && cs.preview is ComposePreview.VoicePreview) ||
        cs.endLiveDisabled ||
        !sendButtonEnabled
    val clicksOnTextFieldDisabled = !sendMsgEnabled || cs.preview is ComposePreview.VoicePreview || cs.inProgress
    PlatformTextField(
      composeState,
      sendMsgEnabled,
      disabledText = userCantSendReason?.first,
      sendMsgButtonDisabled,
      textStyle,
      showDeleteTextButton,
      if (clicksOnTextFieldDisabled) "" else placeholder,
      showVoiceButton,
      onMessageChange,
      editPrevMessage,
      onFilesPasted,
      focusRequester
    ) {
      if (!cs.inProgress) {
        if (sendToConnect != null) {
          sendToConnect()
        } else {
          sendMessage(null)
        }
      }
    }
    if (clicksOnTextFieldDisabled) {
      if (userCantSendReason != null) {
        Box(
          Modifier
            .matchParentSize()
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {
              AlertManager.shared.showAlertMsg(
                title = generalGetString(MR.strings.cant_send_message_alert_title),
                text = userCantSendReason.second
              )
            })
        )
      } else {
        Box(
          Modifier
            .matchParentSize()
        )
      }
    }
    if (showDeleteTextButton.value) {
      DeleteTextButton(composeState)
    }
    if (voiceLocked && voiceSession?.pauseSupported == true) {
      // locked or paused: Pause / Continue sits left of Send and never moves into its place
      Box(Modifier.align(Alignment.BottomEnd).padding(end = VoiceBarButtonDims.TOUCH_DP.dp)) {
        PauseContinueButton(voicePaused) { if (voicePaused) continueRecording() else pauseRecording() }
      }
    }
    // notices (can't pause, last part not added, maximum length) while the mic is not on screen: locked, paused or a draft
    voiceUi.hint.value?.let { hint ->
      if (!(showVoiceButton && sendMsgEnabled)) {
        val buttons = if (voiceLocked && voiceSession?.pauseSupported == true) 2 else 1
        Box(Modifier.align(Alignment.BottomEnd).padding(end = (buttons * VoiceBarButtonDims.TOUCH_DP).dp).height(VoiceBarButtonDims.TOUCH_DP.dp), contentAlignment = Alignment.CenterEnd) {
          VoiceHintPill(hint)
        }
      }
    }
    Box(Modifier.align(Alignment.BottomEnd).padding(bottom = if (appPlatform.isAndroid) 0.dp else 5.sp.toDp() * fontSizeSqrtMultiplier)) {
      val sendButtonSize = remember { Animatable(36f) }
      val sendButtonAlpha = remember { Animatable(1f) }
      val scope = rememberCoroutineScope()
      LaunchedEffect(Unit) {
        // Making LiveMessage alive when screen orientation was changed
        if (cs.liveMessage != null && sendLiveMessage != null && updateLiveMessage != null) {
          startLiveMessage(scope, sendLiveMessage, updateLiveMessage, sendButtonSize, sendButtonAlpha, composeState, liveMessageAlertShown)
        }
      }
      when {
        cs.progressByTimeout -> ComposeProgressIndicator()
        cs.contextItem is ComposeContextItem.ReportedItem -> {
          SendMsgButton(painterResource(MR.images.ic_check_filled), sendButtonSize, sendButtonAlpha, sendButtonColor, !sendMsgButtonDisabled, sendToConnect, sendMessage)
        }
        showVoiceButton && sendMsgEnabled -> {
          Row(verticalAlignment = Alignment.CenterVertically) {
            when {
              needToAllowVoiceToContact || !allowedVoiceByPrefs -> {
                DisallowedVoiceButton {
                  if (needToAllowVoiceToContact) {
                    showNeedToAllowVoiceAlert(allowVoiceToContact)
                  } else {
                    showDisabledVoiceAlert(isDirectChat)
                  }
                }
              }
              !allowedToRecordVoiceByPlatform() ->
                VoiceButtonWithoutPermissionByPlatform()
              else -> {
                VoiceHintsView(voiceUi)
                RecordVoiceView(voiceUi, onAction = ::voiceAction, onHandsFree = ::voiceHandsFree)
              }
            }
            // Keyline 1.0.2: no "live message" (lightning) button, WhatsApp style.
            if (!PcBranding.KEYLINE
              && sendLiveMessage != null
              && updateLiveMessage != null
              && (cs.preview !is ComposePreview.VoicePreview || !voiceLocked)
              && cs.contextItem is ComposeContextItem.NoContextItem
            ) {
              Spacer(Modifier.width(12.dp))
              StartLiveMessageButton {
                if (composeState.value.preview is ComposePreview.NoPreview) {
                  startLiveMessage(scope, sendLiveMessage, updateLiveMessage, sendButtonSize, sendButtonAlpha, composeState, liveMessageAlertShown)
                }
              }
            }
          }
        }
        cs.liveMessage?.sent == false && cs.message.text.isEmpty() -> {
          CancelLiveMessageButton {
            cancelLiveMessage?.invoke()
          }
        }
        else -> {
          val cs = composeState.value
          val voiceBar = cs.preview is ComposePreview.VoicePreview
          val icon = if (cs.editing || cs.liveMessage != null) painterResource(MR.images.ic_check_filled) else painterResource(MR.images.ic_arrow_upward)
          val showDropdown = rememberSaveable { mutableStateOf(false) }

          @Composable
          fun MenuItems(): List<@Composable () -> Unit> {
            val menuItems = mutableListOf<@Composable () -> Unit>()

            if (cs.liveMessage == null && !cs.editing && !nextConnect || sendMsgEnabled) {
              if (
                cs.preview !is ComposePreview.VoicePreview &&
                cs.contextItem is ComposeContextItem.NoContextItem &&
                sendLiveMessage != null && updateLiveMessage != null
              ) {
                menuItems.add {
                  ItemAction(
                    generalGetString(MR.strings.send_live_message),
                    BoltFilled,
                    onClick = {
                      startLiveMessage(scope, sendLiveMessage, updateLiveMessage, sendButtonSize, sendButtonAlpha, composeState, liveMessageAlertShown)
                      showDropdown.value = false
                    }
                  )
                }
              }
              if (PcBranding.KEYLINE && timedMessageAllowed && !cs.editing && cs.preview is ComposePreview.MediaPreview) {
                // View once: a standard timed message that disappears 30 s after the recipient opens it (works with any client
                // that supports disappearing messages); the full-screen viewer blocks screenshots for timed media.
                menuItems.add {
                  ItemAction(
                    "View once (30 s after opened)",
                    painterResource(MR.images.ic_visibility_off),
                    onClick = {
                      sendMessage(30)
                      showDropdown.value = false
                    }
                  )
                }
              }
              if (timedMessageAllowed && !cs.editing) {
                menuItems.add {
                  ItemAction(
                    generalGetString(MR.strings.disappearing_message),
                    painterResource(MR.images.ic_timer),
                    onClick = {
                      showCustomDisappearingMessageDialog.value = true
                      showDropdown.value = false
                    }
                  )
                }
              }
              // hidden until message signing is user-facing (recipient-only stage)
//              if (showSign && !cs.editing) {
//                menuItems.add {
//                  ItemAction(
//                    generalGetString(MR.strings.sign_message),
//                    painterResource(MR.images.ic_verified),
//                    onClick = {
//                      if (signMessageAlertShown.state.value) {
//                        sendSignedMessage()
//                      } else {
//                        AlertManager.shared.showAlertDialog(
//                          title = generalGetString(MR.strings.sign_message),
//                          text = generalGetString(MR.strings.sign_message_desc),
//                          confirmText = generalGetString(MR.strings.send_verb),
//                          onConfirm = {
//                            signMessageAlertShown.set(true)
//                            sendSignedMessage()
//                          }
//                        )
//                      }
//                      showDropdown.value = false
//                    }
//                  )
//                }
//              }
            }

            return menuItems
          }

          if (!hideSendButton) {
            val menuItems = MenuItems()
            if (menuItems.isNotEmpty()) {
              SendMsgButton(icon, sendButtonSize, sendButtonAlpha, sendButtonColor, !sendMsgButtonDisabled, sendToConnect, if (voiceBar) ::voiceSend else sendMessage, voiceBar) { showDropdown.value = true }
              DefaultDropdownMenu(showDropdown) {
                menuItems.forEach { composable -> composable() }
              }
              CustomDisappearingMessageDialog(
                showCustomDisappearingMessageDialog,
                sendMessage = if (voiceBar) ::voiceSend else sendMessage,
                customDisappearingMessageTimePref = customDisappearingMessageTimePref
              )
            } else {
              SendMsgButton(icon, sendButtonSize, sendButtonAlpha, sendButtonColor, !sendMsgButtonDisabled, sendToConnect, if (voiceBar) ::voiceSend else sendMessage, voiceBar)
            }
          }
        }
      }
    }
  }
}

@Composable
expect fun allowedToRecordVoiceByPlatform(): Boolean

@Composable
expect fun VoiceButtonWithoutPermissionByPlatform()

@Composable
expect fun Modifier.voiceMicGestureExclusion(): Modifier

/**
 * False for the lift Compose synthesizes when the system cancels a touch (call, screen lock, system gesture): it arrives already
 * consumed and with no time passed since the last event (checked against real ACTION_UP and ACTION_CANCEL in a test).
 */
internal fun isRealLift(change: PointerInputChange): Boolean = !change.isConsumed && change.uptimeMillis > change.previousUptimeMillis

@Composable
expect fun VoiceStopWhenAppStops(active: Boolean, onStop: () -> Unit)

@Composable
private fun CustomDisappearingMessageDialog(
  showMenu: MutableState<Boolean>,
  sendMessage: (Int?) -> Unit,
  customDisappearingMessageTimePref: SharedPreference<Int>?
) {
  DefaultDropdownMenu(showMenu) {
    Text(
      generalGetString(MR.strings.send_disappearing_message),
      Modifier.padding(vertical = DEFAULT_PADDING_HALF, horizontal = DEFAULT_PADDING * 1.5f),
      fontSize = 16.sp,
      color = MaterialTheme.colors.secondary
    )

    ItemAction(generalGetString(MR.strings.send_disappearing_message_30_seconds)) {
      sendMessage(30)
      showMenu.value = false
    }
    ItemAction(generalGetString(MR.strings.send_disappearing_message_1_minute)) {
      sendMessage(60)
      showMenu.value = false
    }
    ItemAction(generalGetString(MR.strings.send_disappearing_message_5_minutes)) {
      sendMessage(300)
      showMenu.value = false
    }
    ItemAction(generalGetString(MR.strings.send_disappearing_message_custom_time)) {
      showMenu.value = false
      val selectedDisappearingMessageTime = mutableStateOf(customDisappearingMessageTimePref?.get?.invoke() ?: 300)
      showCustomTimePickerDialog(
        selectedDisappearingMessageTime,
        title = generalGetString(MR.strings.delete_after),
        confirmButtonText = generalGetString(MR.strings.send_disappearing_message_send),
        confirmButtonAction = { ttl ->
          sendMessage(ttl)
          customDisappearingMessageTimePref?.set?.invoke(ttl)
        },
        cancel = { showMenu.value = false }
      )
    }
  }
}

@Composable
private fun BoxScope.DeleteTextButton(composeState: MutableState<ComposeState>) {
  IconButton(
    { composeState.value = composeState.value.copy(message = ComposeMessage()) },
    Modifier.align(Alignment.TopEnd).size(36.dp)
  ) {
    Icon(painterResource(MR.images.ic_close), null, Modifier.padding(7.dp).size(36.dp), tint = MaterialTheme.colors.secondary)
  }
}

@Composable
private fun RecordVoiceView(voiceUi: VoiceUiState, onAction: (VoiceMicAction) -> Unit, onHandsFree: () -> Unit) {
  RecordVoiceButton(voiceUi.mic, onAction, onHandsFree)
}

/** Slide-to-cancel hint left of the mic while it is held: it follows the finger and fades toward the cancel point. */
@Composable
private fun SlideToCancelHint(cancelDp: Float) {
  val progress = VoiceMicGesture.cancelProgress(cancelDp)
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  Row(
    Modifier
      // follows the finger by growing the gap to the mic (so nothing is cut off), and keeps clear of the mic circle when it grows
      .padding(end = 8.dp + (cancelDp * 0.6f).dp)
      // covers the "Voice message" placeholder it passes over instead of printing on top of it (the cover stays solid, the hint fades)
      .background(MaterialTheme.colors.background)
      .graphicsLayer { alpha = 1f - 0.6f * progress },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    Icon(
      painterResource(MR.images.ic_arrow_back_ios_new),
      null,
      Modifier.size(16.dp).graphicsLayer { scaleX = if (rtl) -1f else 1f },
      tint = MaterialTheme.colors.secondary
    )
    Text(stringResource(MR.strings.voice_slide_to_cancel), color = MaterialTheme.colors.secondary, maxLines = 1, softWrap = false)
  }
}

@Composable
private fun VoiceHintPill(hint: VoiceHint) {
  val text = when (hint) {
    VoiceHint.HoldToRecord -> stringResource(MR.strings.voice_hold_to_record)
    VoiceHint.TooShort -> stringResource(MR.strings.voice_too_short)
    VoiceHint.CantPause -> stringResource(MR.strings.voice_cant_pause)
    VoiceHint.MaxLength -> stringResource(MR.strings.voice_max_length)
    VoiceHint.LastPartMissing -> stringResource(MR.strings.voice_last_part_missing)
  }
  Text(
    text,
    Modifier
      .padding(end = 4.dp)
      .clip(RoundedCornerShape(16.dp))
      .background(MaterialTheme.colors.surface)
      .padding(horizontal = 12.dp, vertical = 6.dp),
    color = MaterialTheme.colors.onSurface,
    style = MaterialTheme.typography.body2,
    maxLines = 1,
    softWrap = false
  )
}

/** Left of the mic: slide-to-cancel while it is held, else the short hint (hold to record, too short). */
@Composable
private fun VoiceHintsView(voiceUi: VoiceUiState) {
  val mic = voiceUi.mic.value
  val hint = voiceUi.hint.value
  if (mic.phase == VoiceMicPhase.Holding || mic.phase == VoiceMicPhase.Decided) SlideToCancelHint(mic.cancelDp)
  else if (hint != null) VoiceHintPill(hint)
}

/** Pause while recording hands-free; Continue (a mic) while paused. Same size as Send, and always to the left of it. */
@Composable
private fun PauseContinueButton(paused: Boolean, onClick: () -> Unit) {
  IconButton(onClick, Modifier.size(VoiceBarButtonDims.TOUCH_DP.dp)) {
    Box(
      Modifier.size(VoiceBarButtonDims.CIRCLE_DP.dp).clip(CircleShape).border(2.dp, MaterialTheme.colors.primary, CircleShape),
      contentAlignment = Alignment.Center
    ) {
      Icon(
        painterResource(if (paused) MR.images.ic_keyboard_voice_filled else MR.images.ic_pause_filled),
        stringResource(if (paused) MR.strings.voice_continue else MR.strings.voice_pause),
        tint = MaterialTheme.colors.primary,
        modifier = Modifier.size(VoiceBarButtonDims.ICON_DP.dp)
      )
    }
  }
}

@Composable
private fun DisallowedVoiceButton(onClick: () -> Unit) {
  IconButton(onClick, Modifier.size(36.dp)) {
    Icon(
      painterResource(MR.images.ic_keyboard_voice),
      stringResource(MR.strings.icon_descr_record_voice_message),
      tint = MaterialTheme.colors.secondary,
      modifier = Modifier
        .size(36.dp)
        .padding(4.dp)
    )
  }
}

@Composable
fun VoiceButtonWithoutPermission(onClick: () -> Unit) {
  IconButton(onClick, Modifier.size(if (PcBranding.KEYLINE) VoiceMicDims.TOUCH_DP.dp else 36.dp)) {
    if (PcBranding.KEYLINE) KeylineMicCircle() else {
      Icon(
        painterResource(MR.images.ic_keyboard_voice_filled),
        stringResource(MR.strings.icon_descr_record_voice_message),
        tint = MaterialTheme.colors.primary,
        modifier = Modifier
          .size(34.dp)
          .padding(4.dp)
      )
    }
  }
}

@Composable
private fun RecordVoiceButton(micState: MutableState<VoiceMicState>, onAction: (VoiceMicAction) -> Unit, onHandsFree: () -> Unit) {
  val dens = LocalDensity.current
  val haptic = LocalHapticFeedback.current
  val onActionNow = rememberUpdatedState(onAction)
  val onHandsFreeNow = rememberUpdatedState(onHandsFree)
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val holding = micState.value.phase == VoiceMicPhase.Holding
  val scale = animateFloatAsState(if (holding) 1.12f else 1f)
  val recordHandsFree = stringResource(MR.strings.voice_record_hands_free)
  fun dispatch(step: VoiceMicStep) {
    micState.value = step.state
    if (step.action == VoiceMicAction.LockRecording) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    onActionNow.value(step.action)
  }
  Box(
    Modifier
      .size(VoiceMicDims.TOUCH_DP.dp)
      .voiceMicGestureExclusion()
      .semantics {
        role = Role.Button
        // screen reader: activate and the custom action both start hands-free recording (a touch tap only shows the hold hint)
        onClick(label = recordHandsFree) { onHandsFreeNow.value(); true }
        customActions = listOf(CustomAccessibilityAction(recordHandsFree) { onHandsFreeNow.value(); true })
      }
      .pointerInput(Unit) {
        // Custom gesture loop: the finger is followed wherever it goes, so drifting off the button never drops the recording.
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          down.consume()
          dispatch(VoiceMicGesture.press(micState.value))
          while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || change.isConsumed) {
              dispatch(VoiceMicGesture.touchLost(micState.value))
              break
            }
            if (!change.pressed) {
              // a lift the system synthesized (call, screen lock, system gesture) is a lost touch, never a release
              val real = isRealLift(change)
              change.consume()
              if (real) dispatch(VoiceMicGesture.release(micState.value, change.uptimeMillis - down.uptimeMillis))
              else dispatch(VoiceMicGesture.touchLost(micState.value))
              break
            }
            val up = (down.position.y - change.position.y) / dens.density
            val towardStart = (if (rtl) change.position.x - down.position.x else down.position.x - change.position.x) / dens.density
            dispatch(VoiceMicGesture.drag(micState.value, up, towardStart))
            change.consume()
          }
        }
      },
    contentAlignment = Alignment.Center
  ) {
    Box(Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }) {
      if (PcBranding.KEYLINE) KeylineMicCircle() else {
        Icon(
          painterResource(MR.images.ic_keyboard_voice_filled),
          stringResource(MR.strings.icon_descr_record_voice_message),
          tint = MaterialTheme.colors.primary,
          modifier = Modifier
            .size(34.dp)
            .padding(4.dp)
        )
      }
    }
    if (holding) LockHint(micState.value.upDp)
  }
}

/** Swipe-up lock hint above the mic: a lock that fills in as the finger rises, an arrow that fades. */
@Composable
private fun LockHint(upDp: Float) {
  val progress = VoiceMicGesture.lockProgress(upDp)
  val gapPx = with(LocalDensity.current) { VoiceMicDims.HINT_GAP_DP.dp.roundToPx() }
  val position = remember(gapPx) {
    object: PopupPositionProvider {
      override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(
          anchorBounds.center.x - popupContentSize.width / 2,
          (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(0)
        )
    }
  }
  Popup(popupPositionProvider = position, properties = PopupProperties(focusable = false)) {
    Column(
      Modifier
        .width(VoiceMicDims.HINT_WIDTH_DP.dp)
        .clip(RoundedCornerShape(VoiceMicDims.HINT_WIDTH_DP.dp / 2))
        .background(MaterialTheme.colors.surface)
        .padding(vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Icon(
        painterResource(MR.images.ic_lock),
        null,
        Modifier.size(24.dp),
        tint = lerp(MaterialTheme.colors.secondary, MaterialTheme.colors.primary, progress)
      )
      Icon(
        painterResource(MR.images.ic_arrow_upward),
        null,
        Modifier.size(20.dp).alpha(1f - progress),
        tint = MaterialTheme.colors.secondary
      )
    }
  }
}

@Composable
fun ComposeProgressIndicator() {
  CircularProgressIndicator(Modifier.size(36.dp).padding(4.dp), color = MaterialTheme.colors.secondary, strokeWidth = 2.5.dp)
}

@Composable
private fun CancelLiveMessageButton(
  onClick: () -> Unit
) {
  IconButton(onClick, Modifier.size(36.dp)) {
    Icon(
      painterResource(MR.images.ic_close),
      stringResource(MR.strings.icon_descr_cancel_live_message),
      tint = MaterialTheme.colors.primary,
      modifier = Modifier
        .size(36.dp)
        .padding(4.dp)
    )
  }
}

@Composable
private fun SendMsgButton(
  icon: Painter,
  sizeDp: Animatable<Float, AnimationVector1D>,
  alpha: Animatable<Float, AnimationVector1D>,
  sendButtonColor: Color,
  enabled: Boolean,
  sendToConnect: (() -> Unit)?,
  sendMessage: (Int?) -> Unit,
  // KeyLine 2.2.37: on a voice message Send is the same 60 dp circle as Stop and the cancel X; ordinary messages keep the small one
  voiceBar: Boolean = false,
  onLongClick: (() -> Unit)? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val big = PcBranding.KEYLINE && voiceBar
  val ripple = remember(big) { ripple(bounded = false, radius = if (big) (VoiceBarButtonDims.TOUCH_DP / 2).dp else 24.dp) }
  Box(
    modifier = Modifier.requiredSize(if (big) VoiceBarButtonDims.TOUCH_DP.dp else if (PcBranding.KEYLINE) 48.dp else 36.dp)
      .combinedClickable(
        onClick = {
          if (sendToConnect != null) {
            sendToConnect()
          } else {
            sendMessage(null)
          }
        },
        onLongClick = onLongClick,
        enabled = enabled,
        role = Role.Button,
        interactionSource = interactionSource,
        indication = ripple
      )
      .onRightClick { onLongClick?.invoke() },
    contentAlignment = Alignment.Center
  ) {
    Icon(
      icon,
      stringResource(MR.strings.icon_descr_send_message),
      tint = Color.White,
      modifier = (if (big)
        Modifier
          .size(VoiceBarButtonDims.CIRCLE_DP.dp)
          .alpha(alpha.value)
          .clip(CircleShape)
          .background(if (enabled) sendButtonColor else MaterialTheme.colors.secondary.copy(alpha = 0.75f))
          .padding(((VoiceBarButtonDims.CIRCLE_DP - VoiceBarButtonDims.ICON_DP) / 2).dp)
      else
        Modifier
          .size(sizeDp.value.dp)
          .padding(4.dp)
          .alpha(alpha.value)
          .clip(CircleShape)
          .background(if (enabled) sendButtonColor else MaterialTheme.colors.secondary.copy(alpha = 0.75f))
          .padding(3.dp))
    )
  }
}

@Composable
private fun StartLiveMessageButton(onClick: () -> Unit) {
  val interactionSource = remember { MutableInteractionSource() }
  val ripple = remember { ripple(bounded = false, radius = 24.dp) }
  Box(
    modifier = Modifier.requiredSize(36.dp)
      .clickable(
        onClick = onClick,
        role = Role.Button,
        interactionSource = interactionSource,
        indication = ripple
      ),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      BoltFilled,
      stringResource(MR.strings.icon_descr_send_message),
      tint = MaterialTheme.colors.primary,
      modifier = Modifier
        .size(36.dp)
        .padding(4.dp)
    )
  }
}

private fun startLiveMessage(
  scope: CoroutineScope,
  send: suspend () -> Unit,
  update: suspend () -> Unit,
  sendButtonSize: Animatable<Float, AnimationVector1D>,
  sendButtonAlpha: Animatable<Float, AnimationVector1D>,
  composeState: MutableState<ComposeState>,
  liveMessageAlertShown: SharedPreference<Boolean>
) {
  fun run() {
    scope.launch {
      while (composeState.value.liveMessage != null) {
        sendButtonSize.animateTo(if (sendButtonSize.value == 36f) 32f else 36f, tween(700, 50))
      }
      sendButtonSize.snapTo(36f)
    }
    scope.launch {
      while (composeState.value.liveMessage != null) {
        sendButtonAlpha.animateTo(if (sendButtonAlpha.value == 1f) 0.75f else 1f, tween(700, 50))
      }
      sendButtonAlpha.snapTo(1f)
    }
    scope.launch {
      delay(3000)
      while (composeState.value.liveMessage != null) {
        update()
        delay(3000)
      }
    }
  }

  fun start() = withBGApi {
    if (composeState.value.liveMessage == null) {
      send()
    }
    run()
  }

  if (liveMessageAlertShown.state.value) {
    start()
  } else {
    AlertManager.shared.showAlertDialog(
      title = generalGetString(MR.strings.live_message),
      text = generalGetString(MR.strings.send_live_message_desc),
      confirmText = generalGetString(MR.strings.send_verb),
      onConfirm = {
        liveMessageAlertShown.set(true)
        start()
      })
  }
}

private fun showNeedToAllowVoiceAlert(onConfirm: () -> Unit) {
  AlertManager.shared.showAlertDialog(
    title = generalGetString(MR.strings.allow_voice_messages_question),
    text = generalGetString(MR.strings.you_need_to_allow_to_send_voice),
    confirmText = generalGetString(MR.strings.allow_verb),
    dismissText = generalGetString(MR.strings.cancel_verb),
    onConfirm = onConfirm,
  )
}

private fun showDisabledVoiceAlert(isDirectChat: Boolean) {
  AlertManager.shared.showAlertMsg(
    title = generalGetString(MR.strings.voice_messages_prohibited),
    text = generalGetString(
      if (isDirectChat)
        MR.strings.ask_your_contact_to_enable_voice
      else
        MR.strings.only_group_owners_can_enable_voice
    )
  )
}

@Preview/*(
  uiMode = Configuration.UI_MODE_NIGHT_YES,
  showBackground = true,
  name = "Dark Mode"
)*/
@Composable
fun PreviewSendMsgView() {
  val smallFont = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onBackground)
  val textStyle = remember { mutableStateOf(smallFont) }
  SimpleXTheme {
    SendMsgView(
      composeState = remember { mutableStateOf(ComposeState(useLinkPreviews = true)) },
      showVoiceRecordIcon = false,
      recState = remember { mutableStateOf(RecordingState.NotStarted) },
      isDirectChat = true,
      liveMessageAlertShown = SharedPreference(get = { true }, set = { }),
      sendMsgEnabled = true,
      userCantSendReason = null,
      sendButtonEnabled = true,
      nextConnect = false,
      needToAllowVoiceToContact = false,
      allowedVoiceByPrefs = true,
      allowVoiceToContact = {},
      timedMessageAllowed = false,
      placeholder = "",
      sendMessage = {},
      editPrevMessage = {},
      onMessageChange = { _ -> },
      onFilesPasted = {},
      textStyle = textStyle,
    )
  }
}

@Preview/*(
  uiMode = Configuration.UI_MODE_NIGHT_YES,
  showBackground = true,
  name = "Dark Mode"
)*/
@Composable
fun PreviewSendMsgViewEditing() {
  val smallFont = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onBackground)
  val textStyle = remember { mutableStateOf(smallFont) }
  val composeStateEditing = ComposeState(editingItem = ChatItem.getSampleData(), useLinkPreviews = true)
  SimpleXTheme {
    SendMsgView(
      composeState = remember { mutableStateOf(composeStateEditing) },
      showVoiceRecordIcon = false,
      recState = remember { mutableStateOf(RecordingState.NotStarted) },
      isDirectChat = true,
      liveMessageAlertShown = SharedPreference(get = { true }, set = { }),
      sendMsgEnabled = true,
      userCantSendReason = null,
      sendButtonEnabled = true,
      nextConnect = false,
      needToAllowVoiceToContact = false,
      allowedVoiceByPrefs = true,
      allowVoiceToContact = {},
      timedMessageAllowed = false,
      placeholder = "",
      sendMessage = {},
      editPrevMessage = {},
      onMessageChange = { _ -> },
      onFilesPasted = {},
      textStyle = textStyle,
    )
  }
}

@Preview/*(
  uiMode = Configuration.UI_MODE_NIGHT_YES,
  showBackground = true,
  name = "Dark Mode"
)*/
@Composable
fun PreviewSendMsgViewInProgress() {
  val smallFont = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onBackground)
  val textStyle = remember { mutableStateOf(smallFont) }
  val composeStateInProgress = ComposeState(preview = ComposePreview.FilePreview("test.txt", getAppFileUri("test.txt")), inProgress = true, useLinkPreviews = true)
  SimpleXTheme {
    SendMsgView(
      composeState = remember { mutableStateOf(composeStateInProgress) },
      showVoiceRecordIcon = false,
      recState = remember { mutableStateOf(RecordingState.NotStarted) },
      isDirectChat = true,
      liveMessageAlertShown = SharedPreference(get = { true }, set = { }),
      sendMsgEnabled = true,
      userCantSendReason = null,
      sendButtonEnabled = true,
      nextConnect = false,
      needToAllowVoiceToContact = false,
      allowedVoiceByPrefs = true,
      allowVoiceToContact = {},
      timedMessageAllowed = false,
      placeholder = "",
      sendMessage = {},
      editPrevMessage = {},
      onMessageChange = { _ -> },
      onFilesPasted = {},
      textStyle = textStyle,
    )
  }
}


/** Keyline 2.2.36: round mic button (60dp circle, 36dp icon), swapped for the send button once there is text. */
@Composable
private fun KeylineMicCircle() {
  Box(
    Modifier.size(VoiceMicDims.CIRCLE_DP.dp).clip(CircleShape).background(MaterialTheme.colors.primary),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      painterResource(MR.images.ic_keyboard_voice_filled),
      stringResource(MR.strings.icon_descr_record_voice_message),
      tint = Color.White,
      modifier = Modifier.size(VoiceMicDims.ICON_DP.dp)
    )
  }
}
