package chat.simplex.common.views.helpers

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.showToast
import chat.simplex.common.views.chat.KeylineHoldPermission
import chat.simplex.common.views.chat.KeylineHoldRelease
import chat.simplex.common.views.chat.KeylineHoldToRecord
import chat.simplex.common.views.chat.KeylineHoldToRecordPanel
import chat.simplex.common.views.chat.KeylineHoldVideoCapture
import chat.simplex.common.views.newchat.ActionButton
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.material.IconButton
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color

@Composable
actual fun ChooseAttachmentButtons(attachmentOption: MutableState<AttachmentOption?>, hide: () -> Unit) {
  KeylineCameraHoldButton(
    onTapPhoto = {
      attachmentOption.value = AttachmentOption.CameraPhoto
      hide()
    },
    onVideoReady = { uri ->
      hide()
      KeylineHoldToRecord.onVideoReady?.invoke(uri)
    }
  )
  ActionButton(Modifier.fillMaxWidth(0.33f), null, stringResource(MR.strings.gallery_image_button), icon = painterResource(MR.images.ic_add_photo)) {
    attachmentOption.value = AttachmentOption.GalleryImage
    hide()
  }
  ActionButton(Modifier.fillMaxWidth(0.50f), null, stringResource(MR.strings.gallery_video_button), icon = painterResource(MR.images.ic_smart_display)) {
    attachmentOption.value = AttachmentOption.GalleryVideo
    hide()
  }
  ActionButton(Modifier.fillMaxWidth(1f), null, stringResource(MR.strings.choose_file), icon = painterResource(MR.images.ic_note_add)) {
    attachmentOption.value = AttachmentOption.File
    hide()
  }
}

@Composable
private fun KeylineCameraHoldButton(
  onTapPhoto: () -> Unit,
  onVideoReady: (java.net.URI) -> Unit
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val density = LocalDensity.current.density
  var recording by remember { mutableStateOf(false) }
  var cancelArmed by remember { mutableStateOf(false) }
  var elapsedMs by remember { mutableStateOf(0) }
  var startedAt by remember { mutableStateOf(0L) }
  val capture = remember(context, lifecycleOwner) { KeylineHoldVideoCapture(context, lifecycleOwner) }
  var previewView by remember { mutableStateOf<PreviewView?>(null) }
  var bound by remember { mutableStateOf(false) }
  var pendingStart by remember { mutableStateOf(false) }
  var withAudio by remember { mutableStateOf(true) }

  val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
    val cam = result[Manifest.permission.CAMERA] == true ||
      ContextCompat.checkSelfPermission(androidAppContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    if (!cam) {
      showToast(generalGetString(MR.strings.toast_permission_denied))
    }
    // Next hold starts recording once grants are in place.
  }

  fun hasCam(): Boolean =
    ContextCompat.checkSelfPermission(androidAppContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

  fun hasMic(): Boolean =
    ContextCompat.checkSelfPermission(androidAppContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

  DisposableEffect(capture) {
    onDispose { capture.release() }
  }

  if (recording) {
    LaunchedEffect(startedAt) {
      while (recording) {
        elapsedMs = (System.currentTimeMillis() - startedAt).toInt().coerceAtLeast(0)
        delay(200)
      }
    }
    Popup(
      alignment = Alignment.Center,
      properties = PopupProperties(focusable = false, clippingEnabled = false)
    ) {
      KeylineHoldToRecordPanel(
        elapsedMs = elapsedMs,
        cancelArmed = cancelArmed,
        modifier = Modifier.width(320.dp)
      ) {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { ctx ->
            PreviewView(ctx).also { view ->
              previewView = view
              capture.attachPreview(view) { ok ->
                bound = ok
                if (!ok) {
                  recording = false
                  pendingStart = false
                  showToast(generalGetString(MR.strings.toast_permission_denied))
                }
              }
            }
          }
        )
        // Flip front/back. Front preview may be mirrored; the recorded file is not.
        IconButton(
          onClick = {
            val view = previewView ?: return@IconButton
            bound = false
            capture.toggleFacing(view) { ok -> bound = ok }
          },
          modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("kl-hold-flip-camera")
        ) {
          Icon(painterResource(MR.images.ic_flip_camera_android_filled), "Flip camera", tint = Color.White)
        }
      }
    }
  }

  LaunchedEffect(bound, pendingStart) {
    if (bound && pendingStart && recording) {
      pendingStart = false
      startedAt = System.currentTimeMillis()
      capture.start(withAudio, onStarted = { startedAt = System.currentTimeMillis() }) { uri ->
        recording = false
        cancelArmed = false
        if (uri != null) onVideoReady(uri)
      }
    }
  }

  val text = stringResource(MR.strings.use_camera_button)
  val icon = painterResource(MR.images.ic_camera_enhance)
  Surface(Modifier.fillMaxWidth(0.25f), shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), contentColor = LocalContentColor.current) {
    Column(
      Modifier
        .pointerInput(density) {
          awaitEachGesture {
            val down = awaitFirstDown()
            val up = withTimeoutOrNull(KeylineHoldToRecord.LONG_PRESS_MS.toLong()) { waitForUpOrCancellation() }
            if (up != null) {
              if (up.pressed.not()) onTapPhoto()
              return@awaitEachGesture
            }
            val decision = KeylineHoldToRecord.decidePermission(hasCam(), hasMic(), alreadyAskedThisPress = false)
            when (decision) {
              KeylineHoldPermission.NEED_REQUEST -> {
                permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                // Swallow the rest of this press; user holds again after the dialog.
                while (true) {
                  val ev = awaitPointerEvent()
                  if (ev.changes.all { !it.pressed }) break
                }
                return@awaitEachGesture
              }
              KeylineHoldPermission.DENIED_CAMERA -> {
                showToast(generalGetString(MR.strings.toast_permission_denied))
                while (true) {
                  val ev = awaitPointerEvent()
                  if (ev.changes.all { !it.pressed }) break
                }
                return@awaitEachGesture
              }
              KeylineHoldPermission.START_WITH_AUDIO,
              KeylineHoldPermission.START_SILENT -> {
                withAudio = decision == KeylineHoldPermission.START_WITH_AUDIO
                cancelArmed = false
                elapsedMs = 0
                startedAt = System.currentTimeMillis()
                recording = true
                pendingStart = true
                bound = false
              }
            }
            var armed = false
            var released = false
            while (!released) {
              val ev = awaitPointerEvent()
              val change = ev.changes.first()
              val dy = change.position.y - down.position.y
              armed = KeylineHoldToRecord.cancelArmed(dy, density)
              cancelArmed = armed
              if (!change.pressed) {
                change.consume()
                released = true
              }
            }
            val recorded = (System.currentTimeMillis() - startedAt).toInt()
            val action = KeylineHoldToRecord.onRelease(
              chat.simplex.common.views.chat.KeylineHoldPhase.RECORDING,
              recorded,
              cancelArmed
            )
            when (action) {
              KeylineHoldRelease.CANCEL, KeylineHoldRelease.TOO_SHORT, KeylineHoldRelease.TAP_PHOTO -> {
                capture.cancel()
                recording = false
                pendingStart = false
                cancelArmed = false
              }
              KeylineHoldRelease.SEND -> capture.stop()
            }
          }
        }
        .padding(8.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      val tint = MaterialTheme.colors.primary
      Icon(
        icon, text,
        tint = tint,
        modifier = Modifier
          .size(40.dp)
          .padding(bottom = 8.dp)
      )
      Text(
        text,
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold,
        color = tint,
        modifier = Modifier.padding(bottom = 4.dp)
      )
    }
  }
}
