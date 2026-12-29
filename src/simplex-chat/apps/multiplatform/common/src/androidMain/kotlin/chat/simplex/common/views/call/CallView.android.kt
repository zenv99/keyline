package chat.simplex.common.views.call

import SectionSpacer
import SectionView
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import android.os.PowerManager
import android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK
import android.os.PowerManager.WakeLock
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.desktop.ui.tooling.preview.Preview
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import chat.simplex.common.PcBranding
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import chat.simplex.common.helpers.applyAppLocale
import chat.simplex.common.helpers.showAllowPermissionInSettingsAlert
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*
import com.google.accompanist.permissions.*
import dev.icerock.moko.resources.StringResource
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Clock
import kotlinx.serialization.encodeToString
import java.io.Closeable

// Should be destroy()'ed and set as null when call is ended. Otherwise, it will be a leak
@SuppressLint("StaticFieldLeak")
private var staticWebView: WebView? = null

// KeyLine 2.2.10: call page loaded while the phone rings (no mic, no network), so Accept skips WebView start-up
@SuppressLint("StaticFieldLeak")
private var prewarmWebView: WebView? = null
// KeyLine 2.2.10: where a pre-warmed page's WebRTCInterface delivers (its interface is bound before any CallView exists)
@Volatile private var webRtcResponder: ((WVAPIMessage) -> Unit)? = null

/** KeyLine 2.2.10: start loading call.html for an incoming call that is ringing. Main thread. Freed if the ringing ends unanswered. */
fun prewarmCallWebView() = withApi {
  if (staticWebView != null || prewarmWebView != null || chatModel.activeCall.value != null || chatModel.showCallView.value) return@withApi
  val wv = try {
    WebView(androidAppContext).apply {
      reapplyLocale()
      setupCallWebView(this, LocalContentWebViewClient(mutableStateOf(null), callAssetLoader(androidAppContext)))
      addJavascriptInterface(WebRTCInterface { msg -> webRtcResponder?.invoke(msg) }, "WebRTCInterface")
    }
  } catch (e: Exception) {
    Log.e(TAG, "prewarmCallWebView: ${e.message}")
    return@withApi
  }
  prewarmWebView = wv
  wv.loadUrl("file:android_asset/www/android/call.html")
  KlCallTime.mark("webview pre-warm started")
  // ringing ended without a call (missed, declined, cancelled): free it. A call that started uses it and frees it as usual.
  fun idle() = chatModel.activeCallInvitation.value == null && chatModel.activeCall.value == null && !chatModel.showCallView.value
  while (prewarmWebView === wv || staticWebView === wv) {
    snapshotFlow { idle() }.first { it }
    delay(2000)
    if (!idle()) continue
    if (prewarmWebView === wv || staticWebView === wv) {
      if (prewarmWebView === wv) prewarmWebView = null
      if (staticWebView === wv) staticWebView = null
      wv.destroy()
      Log.d(TAG, "prewarmCallWebView: unused, destroyed")
    }
    break
  }
}

private fun callAssetLoader(ctx: Context) = WebViewAssetLoader.Builder()
  .addPathHandler("/assets/www/", WebViewAssetLoader.AssetsPathHandler(ctx))
  .build()

@SuppressLint("SetJavaScriptEnabled")
private fun setupCallWebView(wv: WebView, client: WebViewClient) = wv.apply {
  layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
  webChromeClient = object: WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest) {
      if (request.origin.toString().startsWith("file:/")) {
        request.grant(request.resources)
      } else {
        Log.d(TAG, "Permission request from webview denied.")
        request.deny()
      }
    }
  }
  webViewClient = client
  clearHistory()
  clearCache(true)
  setBackgroundColor(android.graphics.Color.BLACK)
  settings.allowFileAccess = true
  settings.allowContentAccess = true
  settings.javaScriptEnabled = true
  settings.mediaPlaybackRequiresUserGesture = false
  settings.cacheMode = WebSettings.LOAD_NO_CACHE
}

// WebView methods must be called on Main thread
fun activeCallDestroyWebView() = withApi {
  // Stop it when call ended
  platform.androidCallServiceSafeStop()
  staticWebView?.destroy()
  staticWebView = null
  prewarmWebView?.destroy() // KeyLine 2.2.10
  prewarmWebView = null
  Log.d(TAG, "CallView: webview was destroyed")
}

class ActiveCallState: Closeable {
  val proximityLock: WakeLock? = screenOffWakeLock()
  var wasConnected = false
  var outgoing = false
  val callAudioDeviceManager = CallAudioDeviceManagerInterface.new()
  private val networkWatch = KeylineCallNetwork().also { it.start() } // 2.2.33
  private var closed = false

  // 2.2.33: hold audio focus for the call, so other apps' music / video pause instead of playing over the call, and
  // release it when the call ends so they can resume. Nothing else changes if the request is refused.
  private val audioFocus: AudioFocusRequest? = runCatching {
    val am = androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
      .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
      .build()
      .also { am.requestAudioFocus(it) }
  }.getOrNull()

  init {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      callAudioDeviceManager.start()
    }
  }

  override fun close() {
    if (closed) return
    closed = true
    networkWatch.stop() // 2.2.33
    CallSoundsPlayer.stop()
    if (wasConnected) {
      CallSoundsPlayer.vibrate()
    }
    callAudioDeviceManager.stop()
    audioFocus?.let { req -> runCatching { (androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(req) } } // 2.2.33
    dropAudioManagerOverrides()
    if (proximityLock?.isHeld == true) {
      proximityLock.release()
    }
  }

  private fun screenOffWakeLock(): WakeLock? {
    val pm = (androidAppContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
    return if (pm.isWakeLockLevelSupported(PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
      pm.newWakeLock(PROXIMITY_SCREEN_OFF_WAKE_LOCK, androidAppContext.packageName + ":proximityLock")
    } else {
      null
    }
  }
}


// Spec: spec/services/calls.md#ActiveCallView
@SuppressLint("SourceLockedOrientationActivity")
@Composable
actual fun ActiveCallView() {
  val call = remember { chatModel.activeCall }.value
  val callState = call?.androidCallState as ActiveCallState?
  val scope = rememberCoroutineScope()
  LaunchedEffect(call) {
    if (call?.callState == CallState.Connected && callState != null && !callState.wasConnected) {
      CallSoundsPlayer.vibrate(2)
      callState.wasConnected = true
      chat.simplex.common.views.keyline.KeylineCallLog.recordFromCall(call, outgoing = callState.outgoing)
    }
    if (call?.callState == CallState.Ended && callState != null && callState.wasConnected) {
      chat.simplex.common.views.keyline.KeylineCallLog.recordFromCall(call, outgoing = callState.outgoing)
    }
  }
  LaunchedEffect(callState, chatModel.activeCallViewIsCollapsed.value) {
    callState ?: return@LaunchedEffect
    if (chatModel.activeCallViewIsCollapsed.value) {
      if (callState.proximityLock?.isHeld == true) callState.proximityLock.release()
    } else {
      delay(1000)
      if (callState.proximityLock?.isHeld == false) callState.proximityLock.acquire()
    }
  }
  val showOverlay = when {
    call == null -> false
    !platform.androidPictureInPictureAllowed() -> true
    !chatModel.activeCallViewIsCollapsed.value -> true
    else -> false
  }
  val videoTop = keylineVideoTop(call?.hasVideo == true && showOverlay)
  Box(Modifier.fillMaxSize()) {
    // 2.2.12: KeyLine video calls start below the top strip with the security badges, so no badge sits over the picture.
    Box(Modifier.fillMaxSize().padding(top = videoTop)) {
    WebRTCView(chatModel.callCommand) { apiMsg ->
      Log.d(TAG, "received from WebRTCView: ${apiMsg.resp.javaClass.simpleName}")
      val call = chatModel.activeCall.value
      if (call != null) {
        val callState = call.androidCallState as ActiveCallState
        Log.d(TAG, "has active call $call")
        val callRh = call.remoteHostId
        when (val r = apiMsg.resp) {
          is WCallResponse.Capabilities -> withBGApi {
            val callType = CallType(call.initialCallType, r.capabilities)
            KlCallTime.mark("caller: mic ready, sending invitation") // KeyLine 2.2.10
            chatModel.controller.apiSendCallInvitation(callRh, call.contact, callType)
            KlCallTime.mark("caller: invitation queued")
            callState.outgoing = true
            updateActiveCall(call) { it.copy(callState = CallState.InvitationSent, localCapabilities = r.capabilities) }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
              // Starting is delayed to make Android <= 11 working good with Bluetooth
              callState.callAudioDeviceManager.start()
            } else {
              callState.callAudioDeviceManager.selectLastExternalDeviceOrDefault(call.hasVideo, true)
            }
            CallSoundsPlayer.startConnectingCallSound(scope)
            activeCallWaitDeliveryReceipt(scope)
          }
          is WCallResponse.Offer -> withBGApi {
            KlCallTime.mark("callee: offer ready (mic + ICE)") // KeyLine 2.2.10
            chatModel.controller.apiSendCallOffer(callRh, call.contact, r.offer, r.iceCandidates, call.initialCallType, r.capabilities)
            KlCallTime.mark("callee: offer queued")
            updateActiveCall(call) { it.copy(callState = CallState.OfferSent, localCapabilities = r.capabilities) }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
              // Starting is delayed to make Android <= 11 working good with Bluetooth
              callState.callAudioDeviceManager.start()
            } else {
              callState.callAudioDeviceManager.selectLastExternalDeviceOrDefault(call.hasVideo, true)
            }
          }
          is WCallResponse.Answer -> withBGApi {
            KlCallTime.mark("caller: answer ready (ICE)") // KeyLine 2.2.10
            chatModel.controller.apiSendCallAnswer(callRh, call.contact, r.answer, r.iceCandidates)
            KlCallTime.mark("caller: answer queued")
            updateActiveCall(call) { it.copy(callState = CallState.Negotiated) }
            CallSoundsPlayer.stop()
          }
          is WCallResponse.Ice -> withBGApi {
            KlCallTime.mark("extra ICE candidates sent") // KeyLine 2.2.10
            chatModel.controller.apiSendCallExtraInfo(callRh, call.contact, r.session, r.iceCandidates)
          }
          is WCallResponse.Connection ->
            // the call is restored and NOT sent to the core
            // Makes sure the core DOES NOT record the duration wrong if a reconnect happens
            if (r.state.connectionState == "reconnecting") {
              if (call.callState != CallState.Reconnecting) {
                CallSoundsPlayer.startConnectingCallSound(scope)
              }
              updateActiveCall(call) { it.copy(callState = CallState.Reconnecting) }
            } else try {
              val callStatus = json.decodeFromString<WebRTCCallStatus>("\"${r.state.connectionState}\"")
              if (callStatus == WebRTCCallStatus.Connected) {
                KlCallTime.mark("connected") // KeyLine 2.2.10
                if (call.callState == CallState.Reconnecting) {
                  CallSoundsPlayer.stop()
                }
                // connectedAt is only set ONCE, this way call duration is NOT reset when the call is restored from reconnecting
                updateActiveCall(call) { it.copy(callState = CallState.Connected, connectedAt = it.connectedAt ?: Clock.System.now()) }
              }
              withBGApi { chatModel.controller.apiCallStatus(callRh, call.contact, callStatus) }
            } catch (e: Throwable) {
              Log.d(TAG,"call status ${r.state.connectionState} not used")
            }
          is WCallResponse.Connected -> {
            KlCallTime.mark("path: local ${r.connectionInfo.localCandidateType?.value} / remote ${r.connectionInfo.remoteCandidateType?.value}") // KeyLine 2.2.10
            updateActiveCall(call) { it.copy(callState = CallState.Connected, connectionInfo = r.connectionInfo) }
          }
          is WCallResponse.PeerMedia -> {
            updateActiveCall(call) {
              val sources = it.peerMediaSources
              when (r.source) {
                CallMediaSource.Mic -> it.copy(peerMediaSources = sources.copy(mic = r.enabled))
                CallMediaSource.Camera -> it.copy(peerMediaSources = sources.copy(camera = r.enabled))
                CallMediaSource.ScreenAudio -> it.copy(peerMediaSources = sources.copy(screenAudio = r.enabled))
                CallMediaSource.ScreenVideo -> it.copy(peerMediaSources = sources.copy(screenVideo = r.enabled))
              }
            }
          }
          is WCallResponse.End -> {
            if (callState.wasConnected) {
              chat.simplex.common.views.keyline.KeylineCallLog.recordFromCall(call, outgoing = callState.outgoing)
            }
            withBGApi { chatModel.callManager.endCall(call) }
          }
          is WCallResponse.Ended -> {
            updateActiveCall(call) { it.copy(callState = CallState.Ended) }
            withBGApi { chatModel.callManager.endCall(call) }
            if (chat.simplex.common.PcBranding.KEYLINE) showCallFailedFallback(call)
          }
          is WCallResponse.Ok -> when (val cmd = apiMsg.command) {
            is WCallCommand.Answer ->
              updateActiveCall(call) { it.copy(callState = CallState.Negotiated) }
            is WCallCommand.Media -> {
              updateActiveCall(call) {
                val sources = it.localMediaSources
                when (cmd.source) {
                  CallMediaSource.Mic -> {
                    val am = androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.isMicrophoneMute = !cmd.enable
                    it.copy(localMediaSources = sources.copy(mic = cmd.enable))
                  }
                  CallMediaSource.Camera -> it.copy(localMediaSources = sources.copy(camera = cmd.enable))
                  CallMediaSource.ScreenAudio -> it.copy(localMediaSources = sources.copy(screenAudio = cmd.enable))
                  CallMediaSource.ScreenVideo -> it.copy(localMediaSources = sources.copy(screenVideo = cmd.enable))
                }
              }
            }
            is WCallCommand.Camera -> {
              updateActiveCall(call) { it.copy(localCamera = cmd.camera) }
              if (!call.localMediaSources.mic) {
                chatModel.callCommand.add(WCallCommand.Media(CallMediaSource.Mic, enable = false))
              }
            }
            is WCallCommand.End -> {
              withBGApi { chatModel.callManager.endCall(call) }
            }
            else -> {}
          }
          is WCallResponse.Error -> {
            Log.e(TAG, "ActiveCallView: command error ${r.message}")
          }
          is WCallResponse.KlRelay -> {
            // 2.2.4 this-call relay result. Peer flash is UNTESTED without two devices.
            if (r.ok) { KeylineCallFlash.thisCallRelay = true; KeylineCallFlash.show(MOVED_TO_RELAY_FLASH) }
          }
          is WCallResponse.KlDirect -> {
            Log.d(TAG, "ActiveCallView: faster call ok=${r.ok} relay=${r.relay} ${r.reason ?: ""}")
            PcFasterCall.onResult(call, r)
          }
        }
      }
    }
    }
    if (call != null && showOverlay && callState != null) {
      ActiveCallOverlay(call, chatModel, callState.callAudioDeviceManager)
    }
  }
  KeyChangeEffect(callState, call?.localMediaSources?.hasVideo) {
    if (call != null && call.hasVideo && callState != null && callState.callAudioDeviceManager.currentDevice.value?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
      // enabling speaker on user action (peer action ignored) and not disabling it again
      callState.callAudioDeviceManager.selectLastExternalDeviceOrDefault(call.hasVideo, true)
    }
  }
  val context = LocalContext.current
  DisposableEffect(Unit) {
    val activity = context as? Activity ?: return@DisposableEffect onDispose {}
    val prevVolumeControlStream = activity.volumeControlStream
    activity.volumeControlStream = AudioManager.STREAM_VOICE_CALL
    chatModel.activeCallViewIsVisible.value = true
    // After the first call, End command gets added to the list which prevents making another calls
    chatModel.callCommand.removeAll { it is WCallCommand.End }
    keepScreenOn(true)
    onDispose {
      activity.volumeControlStream = prevVolumeControlStream
      chatModel.activeCallViewIsVisible.value = false
      chatModel.callCommand.clear()
      keepScreenOn(false)
    }
  }
}

@Composable
private fun ActiveCallOverlay(call: Call, chatModel: ChatModel, callAudioDeviceManager: CallAudioDeviceManagerInterface) {
  ActiveCallOverlayLayout(
    call = call,
    devices = remember(callAudioDeviceManager) { callAudioDeviceManager.devices }.value,
    currentDevice = remember(callAudioDeviceManager) { callAudioDeviceManager.currentDevice },
    dismiss = { withBGApi { chatModel.callManager.endCall(call) } },
    toggleAudio = { chatModel.callCommand.add(WCallCommand.Media(CallMediaSource.Mic, enable = !call.localMediaSources.mic)) },
    selectDevice = { callAudioDeviceManager.selectDevice(it.id) },
    toggleVideo = {
      if (ContextCompat.checkSelfPermission(androidAppContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
        chatModel.callCommand.add(WCallCommand.Media(CallMediaSource.Camera, enable = !call.localMediaSources.camera))
      } else {
        updateActiveCall(call) { it.copy(wantsToEnableCamera = true) }
      }
    },
    toggleSound = { callAudioDeviceManager.toggleSpeaker() },
    flipCamera = {
      if (PcBranding.KEYLINE) keylineFlipCamera(call, chatModel.callCommand)
      else chatModel.callCommand.add(WCallCommand.Camera(call.localCamera.flipped))
    }
  )
}

@Composable
fun ActiveCallOverlayDisabled(call: Call) {
  ActiveCallOverlayLayout(
    call = call,
    devices = emptyList(),
    currentDevice = remember { mutableStateOf(null) },
    enabled = false,
    dismiss = {},
    toggleAudio = {},
    selectDevice = {},
    toggleVideo = {},
    toggleSound = {},
    flipCamera = {}
  )
}

private fun dropAudioManagerOverrides() {
  val am = androidAppContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  am.mode = AudioManager.MODE_NORMAL
  // Clear selected communication device to default value after we changed it in call
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    am.clearCommunicationDevice()
  } else {
    am.isSpeakerphoneOn = false
    am.stopBluetoothSco()
  }
}

/** KeyLine 2.2.12: height of the top strip under the status bar (minimize button, and the security badges on video calls). */
val KEYLINE_TOP_STRIP_HEIGHT = 48.dp

/** Where a KeyLine video starts: below the status bar and the top strip. 0 when the strip is not shown. */
@Composable
fun keylineVideoTop(stripShown: Boolean): Dp =
  if (stripShown && PcBranding.KEYLINE) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + KEYLINE_TOP_STRIP_HEIGHT else 0.dp

@Composable
fun ActiveCallOverlayLayout(
  call: Call,
  devices: List<AudioDeviceInfo>,
  currentDevice: State<AudioDeviceInfo?>,
  enabled: Boolean = true,
  dismiss: () -> Unit,
  toggleAudio: () -> Unit,
  selectDevice: (AudioDeviceInfo) -> Unit,
  toggleVideo: () -> Unit,
  toggleSound: () -> Unit,
  flipCamera: () -> Unit
) {
  if (PcBranding.KEYLINE) {
    KeylineCallOverlayWhatsAppStyle(
      call, devices, currentDevice, enabled, dismiss, toggleAudio, selectDevice, toggleVideo, toggleSound, flipCamera
    )
    return
  }
  Column {
    CallAppBar(
      title = {
        if (call.hasVideo) {
          Text(call.contact.chatViewName, Modifier.offset(x = (-4).dp).padding(end = DEFAULT_PADDING), color = Color(0xFFFFFFD8), style = MaterialTheme.typography.h2, overflow = TextOverflow.Ellipsis, maxLines = 1)
        }
      },
      onBack = { chatModel.activeCallViewIsCollapsed.value = true }
    )
    if (chat.simplex.common.PcBranding.KEYLINE) KeylineCallIpBadge(call) else PcCallSecurity(call, dismiss)
    Column(Modifier.padding(horizontal = DEFAULT_PADDING)) {
      @Composable
      fun SelectSoundDevice(size: Dp) {
        if (devices.size == 2 &&
          devices.all { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || isSpeakerType(it.type) } ||
          currentDevice.value == null ||
          devices.none { it.id == currentDevice.value?.id }
        ) {
          val isSpeaker = currentDevice.value.isBuiltinSpeaker() // 2.2.11: SPEAKER_SAFE too
          ToggleSoundButton(enabled, isSpeaker, false, toggleSound, size = size)
        } else {
          ExposedDropDownSettingWithIcon(
            devices.map { Triple(it, it.icon, if (it.name != null) generalGetString(it.name!!) else it.productName.toString()) },
            currentDevice,
            fontSize = 18.sp,
            boxSize = size,
            listIconSize = 30.dp,
            iconColor = Color(0xFFFFFFD8),
            background = controlButtonsBackground(),
            minWidth = 300.dp,
            onSelected = {
              if (it != null) {
                selectDevice(it)
              }
            }
          )
        }
      }

      when (call.hasVideo) {
        true -> VideoCallInfoView(call)
        false -> {
          Spacer(Modifier.fillMaxHeight().weight(1f))
          Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
          ) {
            ProfileImage(size = 192.dp, image = call.contact.profile.image, icon = call.contact.chatIconName)
            AudioCallInfoView(call)
          }
        }
      }
      Box(Modifier.fillMaxWidth().fillMaxHeight().weight(1f), contentAlignment = Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          if (!chat.simplex.common.PcBranding.KEYLINE) {
            PcFasterCallButton(call) // Keyline 1.0.5
            DisabledBackgroundCallsButton()
          }
          if (PcBranding.KEYLINE) KeylineCallFlashAndSheet(flipCamera = if (call.localMediaSources.camera) flipCamera else null)
        }
      }

      BoxWithConstraints(Modifier.navigationBarsPadding().padding(start = 6.dp, end = 6.dp, bottom = DEFAULT_PADDING).align(Alignment.CenterHorizontally)) {
        val size = ((maxWidth - DEFAULT_PADDING_HALF * 4) / 5).coerceIn(0.dp, 60.dp)
        // limiting max width for tablets/wide screens, will be displayed in the center
        val padding = ((min(420.dp, maxWidth) - size * 5) / 4).coerceAtLeast(0.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(padding), verticalAlignment = Alignment.CenterVertically) {
          ToggleMicButton(call, enabled, toggleAudio, size = size)
          SelectSoundDevice(size = size)
          ControlButton(painterResource(MR.images.ic_call_end_filled), MR.strings.icon_descr_hang_up, enabled = enabled, dismiss, background = Color.Red, size = size, iconPaddingPercent = 0.166f)
          if (call.localMediaSources.camera) {
            ControlButton(painterResource(MR.images.ic_flip_camera_android_filled), MR.strings.icon_descr_flip_camera, enabled, flipCamera, size = size)
            ControlButton(painterResource(MR.images.ic_videocam_filled), MR.strings.icon_descr_video_off, enabled, toggleVideo, size = size)
          } else {
            Spacer(Modifier.size(size))
            ControlButton(painterResource(MR.images.ic_videocam_off), MR.strings.icon_descr_video_on, enabled, toggleVideo, size = size)
          }
        }
      }
    }
  }
}


@Composable
fun KeylineCallOverlayWhatsAppStyle(
  call: Call,
  devices: List<AudioDeviceInfo>,
  currentDevice: State<AudioDeviceInfo?>,
  enabled: Boolean = true,
  dismiss: () -> Unit,
  toggleAudio: () -> Unit,
  selectDevice: (AudioDeviceInfo) -> Unit,
  toggleVideo: () -> Unit,
  toggleSound: () -> Unit,
  flipCamera: () -> Unit,
) {
  val cream = Color(0xFFFFFFD8)
  val callBg = Color(0xFF0B0F17)
  val surface = Color(0xFF141923)
  val text = Color(0xFFECF2FF)
  val muted = Color(0xFF9AA0A6)
  val avatarFill = Color(0xFF2F855A)
  val btnBg = Color.White.copy(alpha = 0.12f)
  Box(Modifier.fillMaxSize().then(if (call.hasVideo) Modifier else Modifier.background(callBg))) {
    Column(Modifier.fillMaxSize()) {
      // 2.2.12: on a video call this is its own strip above the picture (status bar + 48.dp, solid), holding the security
      // badge row; ActiveCallView starts the video below it, so nothing sits over the video.
      Box(
        Modifier
          .fillMaxWidth()
          .then(if (call.hasVideo && PcBranding.KEYLINE) Modifier.background(callBg).testTag("kl-video-top-strip") else Modifier)
          .statusBarsPadding()
          .padding(horizontal = 4.dp)
          .height(KEYLINE_TOP_STRIP_HEIGHT)
      ) {
        IconButton(
          onClick = { chatModel.activeCallViewIsCollapsed.value = true },
          modifier = Modifier.align(Alignment.CenterStart).testTag("kl-call-minimize")
        ) {
          Icon(
            painterResource(MR.images.ic_keyboard_arrow_down),
            contentDescription = "Minimize",
            tint = cream,
            modifier = Modifier.size(28.dp)
          )
        }
        if (call.hasVideo) Box(Modifier.align(Alignment.Center)) { KeylineCallVideoBadgeRow(call) }
      }
      // Video calls: no text over the picture. Name and status only while connecting; the "..." sheet keeps relay and flip.
      val videoCall = call.hasVideo
      val showName = !videoCall || call.callState != CallState.Connected
      if (showName) Text(
        call.contact.chatViewName,
        color = text,
        fontSize = 28.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).testTag("kl-call-name")
      )
      if (showName) {
        Spacer(Modifier.height(4.dp))
        Text(
          call.callState.text,
          color = muted,
          fontSize = 16.sp,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().testTag("kl-call-status")
        )
      }
      if (!videoCall) {
        Spacer(Modifier.height(10.dp))
        KeylineCallIpBadge(call)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { KeylineCallTrustedChip(call) } // KeyLine 2.2.10
        Spacer(Modifier.height(6.dp))
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(painterResource(MR.images.ic_lock), contentDescription = null, tint = muted, modifier = Modifier.size(12.dp))
          Spacer(Modifier.width(5.dp))
          Text("End-to-end encrypted", color = muted, fontSize = 12.sp)
        }
        KeylineTorLateNote(muted, Modifier.fillMaxWidth().padding(top = 4.dp)) // 2.2.12
      }
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (!call.hasVideo) {
          Box(Modifier.size(320.dp).clip(CircleShape).background(avatarFill.copy(alpha = 0.16f)))
          Box(Modifier.size(250.dp).clip(CircleShape).background(avatarFill.copy(alpha = 0.22f)))
          Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            ProfileImage(size = 200.dp, image = call.contact.profile.image, icon = call.contact.chatIconName)
          }
        }
      }
      val cameraContext = LocalContext.current
      val canFlipCamera = remember(cameraContext) { keylineCanFlipCamera(cameraContext) }
      val showFlip = keylineShowFlipCamera(call, canFlipCamera)
      KeylineCallFlashAndSheet(flipCamera = if (showFlip) flipCamera else null, showFlash = !videoCall)
      BoxWithConstraints(Modifier.fillMaxWidth()) {
      val compactControls = showFlip && maxWidth < 400.dp
      val tinyControls = showFlip && maxWidth < 344.dp
      val outerSide = if (tinyControls) 4.dp else if (compactControls) 8.dp else 16.dp
      val innerSide = if (tinyControls) 4.dp else if (compactControls) 8.dp else 14.dp
      val endExtra = if (tinyControls) 4.dp else 8.dp
      // 2.2.55: call controls never shrink below 48 dp. If six controls of 48 dp do not fit, the flip button
      // stays in the "..." sheet (which already lists Flip camera) and the row keeps five controls.
      val available = maxWidth - (outerSide + innerSide) * 2
      val gaps = if (tinyControls) 10.dp else 20.dp
      val sixSize = ((available - gaps - endExtra) / 6).coerceAtMost(52.dp)
      val flipInBar = showFlip && sixSize >= 48.dp
      val controlSize = if (flipInBar) sixSize else 52.dp
      Row(
        Modifier
          .navigationBarsPadding()
          .padding(start = outerSide, end = outerSide, bottom = 22.dp)
          .fillMaxWidth()
          .clip(RoundedCornerShape(40.dp))
          .background(surface)
          .then(if (showFlip) Modifier.padding(horizontal = innerSide, vertical = 14.dp) else Modifier.padding(14.dp))
          .testTag("kl-call-control-pill"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        val isSpeaker = currentDevice.value.isBuiltinSpeaker() // 2.2.11: SPEAKER_SAFE too
        ControlButton(painterResource(MR.images.ic_more_horiz), MR.strings.icon_descr_more_button, enabled, {
          KeylineCallFlash.showSheet = !KeylineCallFlash.showSheet
        }, background = btnBg, size = controlSize)
        if (call.localMediaSources.camera) {
          ControlButton(painterResource(MR.images.ic_videocam_filled), MR.strings.icon_descr_video_off, enabled, toggleVideo, background = btnBg, size = controlSize)
        } else {
          ControlButton(painterResource(MR.images.ic_videocam_off), MR.strings.icon_descr_video_on, enabled, toggleVideo, background = btnBg, size = controlSize)
        }
        if (flipInBar) {
          ControlButton(painterResource(MR.images.ic_flip_camera_android_filled), MR.strings.icon_descr_flip_camera, enabled, flipCamera,
            background = btnBg, size = controlSize, modifier = Modifier.testTag("kl-call-flip-camera"))
        }
        ToggleSoundButton(enabled, isSpeaker, false, toggleSound, size = controlSize)
        ToggleMicButton(call, enabled, toggleAudio, size = controlSize)
        ControlButton(
          painterResource(MR.images.ic_call_end_filled),
          MR.strings.icon_descr_hang_up,
          enabled, dismiss,
          background = Color(0xFFE53935),
          size = if (flipInBar) controlSize + endExtra else 60.dp,
          iconPaddingPercent = 0.18f,
          iconTint = Color.White
        )
      }
      }
    }
  }
}

@Composable
private fun ControlButton(icon: Painter, iconText: StringResource, enabled: Boolean = true, action: () -> Unit, background: Color = controlButtonsBackground(), size: Dp, iconPaddingPercent: Float = 0.2f, iconTint: Color? = null, modifier: Modifier = Modifier) {
  ControlButtonWrap(enabled, action, background, size, modifier) {
    Icon(icon, stringResource(iconText), tint = iconTint ?: if (enabled) Color(0xFFFFFFD8) else MaterialTheme.colors.secondary, modifier = Modifier.padding(size * iconPaddingPercent).fillMaxSize())
  }
}

@Composable
private fun ControlButtonWrap(enabled: Boolean = true, action: () -> Unit, background: Color = controlButtonsBackground(), size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val ripple = remember { ripple(bounded = false, radius = size / 2, color = background.lighter(0.1f)) }
  Box(
    modifier
      .background(background, CircleShape)
      .size(size)
      .clickable(
        onClick = action,
        role = Role.Button,
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple,
        enabled = enabled
      ),
    contentAlignment = Alignment.Center
  ) {
    content()
  }
}

@Composable
private fun ToggleMicButton(call: Call, enabled: Boolean = true, toggleAudio: () -> Unit, size: Dp) {
  if (call.localMediaSources.mic) {
    ControlButton(painterResource(MR.images.ic_mic), MR.strings.icon_descr_audio_off, enabled, toggleAudio, size = size)
  } else {
    ControlButton(painterResource(MR.images.ic_mic_off), MR.strings.icon_descr_audio_on, enabled, toggleAudio, size = size)
  }
}

@Composable
private fun ToggleSoundButton(enabled: Boolean, speaker: Boolean, muted: Boolean, toggleSound: () -> Unit, size: Dp) {
  when {
    muted -> ControlButton(painterResource(MR.images.ic_volume_off), MR.strings.icon_descr_sound_muted, enabled, toggleSound, size = size)
    speaker -> ControlButton(painterResource(MR.images.ic_volume_up), MR.strings.icon_descr_speaker_off, enabled, toggleSound, size = size)
    else -> ControlButton(painterResource(MR.images.ic_volume_down), MR.strings.icon_descr_speaker_on, enabled, toggleSound, size = size)
  }
}

@Composable
fun controlButtonsBackground(): Color = if (chatModel.activeCall.value?.peerMediaSources?.hasVideo == true) Color.Black.copy(0.2f) else Color.White.copy(0.2f)

@Composable
fun AudioCallInfoView(call: Call) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    InfoText(call.contact.chatViewName, style = MaterialTheme.typography.h2)
    InfoText(call.callState.text)
    if (!chat.simplex.common.PcBranding.KEYLINE) {
      val connInfo = call.connectionInfo
      val connInfoText = if (connInfo == null) ""  else " (${connInfo.text})"
      InfoText(call.encryptionStatus + connInfoText)
    }
  }
}

@Composable
fun VideoCallInfoView(call: Call) {
  Column(horizontalAlignment = Alignment.Start) {
    InfoText(call.callState.text)
    if (!chat.simplex.common.PcBranding.KEYLINE) {
      val connInfo = call.connectionInfo
      val connInfoText = if (connInfo == null) ""  else " (${connInfo.text})"
      InfoText(call.encryptionStatus + connInfoText)
    }
  }
}

@Composable
fun InfoText(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.body2) =
  Text(text, modifier, color = Color(0xFFFFFFD8), style = style)

@Composable
private fun DisabledBackgroundCallsButton() {
  var show by remember { mutableStateOf(!platform.androidIsBackgroundCallAllowed()) }
  if (show) {
    Row(
      Modifier
        .padding(bottom = 24.dp)
        .clickable {
          withLongRunningApi {
            show = !platform.androidAskToAllowBackgroundCalls()
          }
        }
        .background(WarningOrange.copy(0.3f), RoundedCornerShape(50))
        .padding(start = 14.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(stringResource(MR.strings.system_restricted_background_in_call_title), color = WarningOrange)
      Spacer(Modifier.width(8.dp))
      IconButton(onClick = { show = false }, Modifier.size(22.dp)) {
        Icon(painterResource(MR.images.ic_close), null, tint = WarningOrange)
      }
    }
  }
}

//@Composable
//fun CallViewDebug(close: () -> Unit) {
//  val callCommand = remember { mutableStateOf<WCallCommand?>(null)}
//  val commandText = remember { mutableStateOf("{\"command\": {\"type\": \"start\", \"media\": \"video\", \"aesKey\": \"FwW+t6UbnwHoapYOfN4mUBUuqR7UtvYWxW16iBqM29U=\"}}") }
//  val clipboard = ContextCompat.getSystemService(LocalContext.current, ClipboardManager::class.java)
//
//  BackHandler(onBack = close)
//  Column(
//    horizontalAlignment = Alignment.CenterHorizontally,
//    verticalArrangement = Arrangement.spacedBy(12.dp),
//    modifier = Modifier
//      .themedBackground()
//      .fillMaxSize()
//  ) {
//    WebRTCView(callCommand) { apiMsg ->
//      // for debugging
//      // commandText.value = apiMsg
//      commandText.value = json.encodeToString(apiMsg)
//    }
//
//    TextEditor(Modifier.height(180.dp), text = commandText)
//
//    Row(
//      Modifier
//        .fillMaxWidth()
//        .padding(bottom = 6.dp),
//      horizontalArrangement = Arrangement.SpaceBetween
//    ) {
//      Button(onClick = {
//        val clip: ClipData = ClipData.newPlainText("js command", commandText.value)
//        clipboard?.setPrimaryClip(clip)
//      }) { Text("Copy") }
//      Button(onClick = {
//        try {
//          val apiCall: WVAPICall = json.decodeFromString(commandText.value)
//          commandText.value = ""
//          println("sending: ${commandText.value}")
//          callCommand.value = apiCall.command
//        } catch(e: Error) {
//          println("error parsing command: ${commandText.value}")
//          println(e)
//        }
//      }) { Text("Send") }
//      Button(onClick = {
//        commandText.value = ""
//      }) { Text("Clear") }
//    }
//  }
//}

@Composable
fun CallPermissionsView(pipActive: Boolean, hasVideo: Boolean, cancel: () -> Unit) {
  val audioPermission = rememberPermissionState(Manifest.permission.RECORD_AUDIO)
  val cameraPermission = rememberPermissionState(Manifest.permission.CAMERA)
  val permissionsState = rememberMultiplePermissionsState(
    permissions = if (hasVideo) {
      listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    } else {
      listOf(Manifest.permission.RECORD_AUDIO)
    }
  )
  val context = LocalContext.current
  val buttonEnabled = remember { mutableStateOf(true) }
  LaunchedEffect(Unit) {
    if (!pipActive) {
      permissionsState.launchMultiplePermissionRequestWithFallback(buttonEnabled, context::showAllowPermissionInSettingsAlert)
    }
  }

  if (pipActive) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
      if (audioPermission.status is PermissionStatus.Denied) {
        Icon(
          painterResource(MR.images.ic_call_500),
          stringResource(MR.strings.permissions_record_audio),
          Modifier.size(22.dp),
          tint = Color(0xFFFFFFD8)
        )
      }
      if (hasVideo && cameraPermission.status is PermissionStatus.Denied) {
        Icon(
          painterResource(MR.images.ic_videocam),
          stringResource(MR.strings.permissions_camera),
          Modifier.size(22.dp),
          tint = Color(0xFFFFFFD8)
        )
      }
    }
  } else {
    ModalView(background = Color.Black, showAppBar = false, close = {}) {
      Column {
        Spacer(Modifier.height(AppBarHeight * fontSizeSqrtMultiplier))
        AppBarTitle(stringResource(MR.strings.permissions_required))
        Spacer(Modifier.weight(1f))
        val onClick = {
          if (permissionsState.shouldShowRationale) {
            context.showAllowPermissionInSettingsAlert()
          } else {
            permissionsState.launchMultiplePermissionRequestWithFallback(buttonEnabled, context::showAllowPermissionInSettingsAlert)
          }
        }
        Text(stringResource(MR.strings.permissions_grant), Modifier.fillMaxWidth().padding(horizontal = DEFAULT_PADDING), textAlign = TextAlign.Center, color = Color(0xFFFFFFD8))
        SectionSpacer()
        SectionView {
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val text = if (hasVideo && audioPermission.status is PermissionStatus.Denied && cameraPermission.status is PermissionStatus.Denied) {
              stringResource(MR.strings.permissions_camera_and_record_audio)
            } else if (audioPermission.status is PermissionStatus.Denied) {
              stringResource(MR.strings.permissions_record_audio)
            } else if (hasVideo && cameraPermission.status is PermissionStatus.Denied) {
              stringResource(MR.strings.permissions_camera)
            } else null
            if (text != null) {
              GrantPermissionButton(text, buttonEnabled.value, onClick)
            }
          }
        }

        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().padding(bottom = DEFAULT_PADDING), contentAlignment = Alignment.Center) {
          SimpleButtonFrame(cancel, Modifier.height(60.dp)) {
            Text(stringResource(MR.strings.call_service_notification_end_call), fontSize = 20.sp, color = Color(0xFFFFFFD8))
          }
        }
      }
    }
  }
}

@Composable
private fun GrantPermissionButton(text: String, enabled: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .clickable(enabled = enabled, onClick = onClick)
      .heightIn(min = 30.dp)
      .background(WarningOrange.copy(0.3f), RoundedCornerShape(50)),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(text, Modifier.padding(horizontal = DEFAULT_PADDING, vertical = DEFAULT_PADDING_HALF), fontSize = 20.sp, color = WarningOrange)
  }
}

/**
 * The idea of this function is to ask system to show permission dialog and to see if it's really doing it.
 * Otherwise, show alert with a button that opens settings for manual permission granting
 * */
private fun MultiplePermissionsState.launchMultiplePermissionRequestWithFallback(buttonEnabled: MutableState<Boolean>, fallback: () -> Unit) {
  buttonEnabled.value = false
  val lifecycleOwner = ProcessLifecycleOwner.get().lifecycle
  var useFallback = true
  val observer = LifecycleEventObserver { _, event ->
    if (event == Lifecycle.Event.ON_PAUSE) {
      useFallback = false
      buttonEnabled.value = true
    }
  }
  lifecycleOwner.addObserver(observer)
  withBGApi {
    delay(2000)
    if (useFallback && chatModel.activeCall.value != null) {
      fallback()
    }
    buttonEnabled.value = true
  }.invokeOnCompletion {
    // Main thread only
    withApi {
      lifecycleOwner.removeObserver(observer)
    }
  }
  launchMultiplePermissionRequest()
}

@Composable
fun WebRTCView(callCommand: SnapshotStateList<WCallCommand>, onResponse: (WVAPIMessage) -> Unit) {
  val webView = remember { mutableStateOf<WebView?>(null) }
  fun processCommand(wv: WebView, cmd: WCallCommand) {
    val apiCall = WVAPICall(command = cmd)
    wv.evaluateJavascript("processCommand(${json.encodeToString(apiCall)})", null)
  }
  DisposableEffect(Unit) {
    onDispose {
      //      val wv = webView.value
      //      if (wv != null) processCommand(wv, WCallCommand.End)
      //      webView.value?.destroy()
      webView.value = null
    }
  }
  val wv = webView.value
  if (wv != null) {
    LaunchedEffect(Unit) {
      while (isActive) {
        // waiting for the first command would miss a command equal to the previous one
        snapshotFlow { callCommand.isNotEmpty() }.first { it }
        while (callCommand.isNotEmpty()) {
          val cmd = callCommand.removeFirstOrNull()
          Log.d(TAG, "WebRTCView LaunchedEffect executing ${cmd?.javaClass?.simpleName}")
          if (cmd != null) {
            processCommand(wv, cmd)
          }
        }
      }
    }
  }
  val assetLoader = WebViewAssetLoader.Builder()
    .addPathHandler("/assets/www/", WebViewAssetLoader.AssetsPathHandler(LocalContext.current))
    .build()

  Box(Modifier.fillMaxSize()) {
    AndroidView(
      factory = {
        try {
          webRtcResponder = onResponse // KeyLine 2.2.10: a pre-warmed page delivers here
          // KeyLine 2.2.10: a page pre-warmed on ring that is still loading: keep its load, our client marks it ready
          val loading = if (staticWebView == null) prewarmWebView else null
          prewarmWebView = null
          (staticWebView ?: loading ?: WebView(androidAppContext)).apply {
            reapplyLocale()
            setupCallWebView(this, LocalContentWebViewClient(webView, assetLoader))
            this.addJavascriptInterface(WebRTCInterface(onResponse), "WebRTCInterface")
            if (staticWebView == null) {
              if (loading == null) this.loadUrl("file:android_asset/www/android/call.html")
            } else {
              webView.value = this
            }
          }
        } catch (e: Exception) {
          Log.e(TAG, "Error initializing WebView: ${e.stackTraceToString()}")
          if (e.stackTraceToString().contains("/lib64")) {
            AlertManager.shared.showAlertMsg(generalGetString(MR.strings.error), generalGetString(MR.strings.error_initializing_web_view_wrong_arch).format(e.stackTraceToString()))
          } else {
            AlertManager.shared.showAlertMsg(generalGetString(MR.strings.error), generalGetString(MR.strings.error_initializing_web_view).format(e.stackTraceToString()))
          }
          return@AndroidView View(androidAppContext)
        }
      }
    ) { /* WebView */ }
  }
}

// for debugging
// class WebRTCInterface(private val onResponse: (String) -> Unit) {
class WebRTCInterface(private val onResponse: (WVAPIMessage) -> Unit) {
  @JavascriptInterface
  fun postMessage(message: String) {
    Log.d(TAG, "WebRTCInterface.postMessage")
    try {
      // for debugging
      // onResponse(message)
      onResponse(json.decodeFromString(message))
    } catch (e: Exception) {
      Log.e(TAG, "failed parsing WebView message")
    }
  }
}

private fun updateActiveCall(initial: Call, transform: (Call) -> Call) {
  val activeCall = chatModel.activeCall.value
  if (activeCall != null && activeCall.contact.apiId == initial.contact.apiId) {
    chatModel.activeCall.value = transform(activeCall)
  } else {
    Log.d(TAG, "withActiveCall: ignoring, not in call with the contact ${activeCall?.contact?.id}")
  }
}

/*
* Creating WebView automatically drops user's custom app locale to default system locale.
* Preventing it by re-applying custom locale
* https://issuetracker.google.com/issues/109833940
* */
private fun reapplyLocale() {
  mainActivity.get()?.applyAppLocale(appPrefs.appLanguage)
  callActivity.get()?.applyAppLocale(appPrefs.appLanguage)
}

private class LocalContentWebViewClient(val webView: MutableState<WebView?>, private val assetLoader: WebViewAssetLoader) : WebViewClientCompat() {
  override fun shouldInterceptRequest(
    view: WebView,
    request: WebResourceRequest
  ): WebResourceResponse? {
    return assetLoader.shouldInterceptRequest(request.url)
  }

  override fun onPageFinished(view: WebView, url: String) {
    super.onPageFinished(view, url)
    if (prewarmWebView === view) prewarmWebView = null // KeyLine 2.2.10: pre-warmed page is now the ready call page
    view.evaluateJavascript("sendMessageToNative = (msg) => WebRTCInterface.postMessage(JSON.stringify(msg))", null)
    webView.value = view
    staticWebView = view
    Log.d(TAG, "WebRTCView: webview ready")
    KlCallTime.mark("webview ready") // KeyLine 2.2.10
    // for debugging
    // view.evaluateJavascript("sendMessageToNative = ({resp}) => WebRTCInterface.postMessage(JSON.stringify({command: resp}))", null)
  }
}

@Preview
@Composable
fun PreviewActiveCallOverlayVideo() {
  SimpleXTheme {
    ActiveCallOverlayLayout(
      call = Call(
        remoteHostId = null,
        userProfile = Profile.sampleData,
        contact = Contact.sampleData,
        callState = CallState.Negotiated,
        initialCallType = CallMediaType.Video,
        peerMediaSources = CallMediaSources(),
        callUUID = "",
        connectionInfo = ConnectionInfo(
          RTCIceCandidate(RTCIceCandidateType.Host, "tcp"),
          RTCIceCandidate(RTCIceCandidateType.Host, "tcp")
        ),
        androidCallState = {}
      ),
      devices = emptyList(),
      currentDevice = remember { mutableStateOf(null) },
      dismiss = {},
      toggleAudio = {},
      selectDevice = {},
      toggleVideo = {},
      toggleSound = {},
      flipCamera = {},
    )
  }
}

@Preview
@Composable
fun PreviewActiveCallOverlayAudio() {
  SimpleXTheme {
    ActiveCallOverlayLayout(
      call = Call(
        remoteHostId = null,
        userProfile = Profile.sampleData,
        contact = Contact.sampleData,
        callState = CallState.Negotiated,
        initialCallType = CallMediaType.Audio,
        peerMediaSources = CallMediaSources(),
        callUUID = "",
        connectionInfo = ConnectionInfo(
          RTCIceCandidate(RTCIceCandidateType.Host, "udp"),
          RTCIceCandidate(RTCIceCandidateType.Host, "udp")
        ),
        androidCallState = {}
      ),
      devices = emptyList(),
      currentDevice = remember { mutableStateOf(null) },
      dismiss = {},
      toggleAudio = {},
      selectDevice = {},
      toggleVideo = {},
      toggleSound = {},
      flipCamera = {}
    )
  }
}
