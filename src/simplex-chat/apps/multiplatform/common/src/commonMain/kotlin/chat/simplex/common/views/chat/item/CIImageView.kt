package chat.simplex.common.views.chat.item

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.*
import dev.icerock.moko.resources.compose.painterResource
import dev.icerock.moko.resources.compose.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.simplex.common.views.helpers.*
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.DEFAULT_MAX_IMAGE_WIDTH
import chat.simplex.common.views.chat.KeylineViewOnce
import chat.simplex.common.views.chat.chatViewScrollState
import chat.simplex.res.*
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.*
import kotlin.math.roundToInt

@Composable
fun CIImageView(
  image: String,
  file: CIFile?,
  imageProvider: () -> ImageGalleryProvider,
  showMenu: MutableState<Boolean>,
  smallView: Boolean,
  receiveFile: (Long) -> Unit,
  viewOncePending: Boolean = false,
  viewOnceOpened: Boolean = false,
  viewOnceLabel: String? = null,
  onViewOnceOpen: (() -> Unit)? = null,
) {
  val viewOnceView = LocalMultiplatformView()
  fun openViewOnceViewer() {
    hideKeyboard(viewOnceView)
    ModalManager.fullscreen.showCustomModal(animated = false) { close ->
      ImageFullScreenView(imageProvider, close)
    }
    if (!viewOnceOpened) onViewOnceOpen?.invoke()
  }
  if (viewOncePending) {
    if (file != null) {
      OpenWhenReceivedEffect(file, smallView) { openViewOnceViewer() }
    }
    ViewOnceMediaPlaceholder(smallView, opened = viewOnceOpened, label = viewOnceLabel, file = file) {
      KeylineViewOnce.applyTap(
        file = file,
        alreadyOpened = viewOnceOpened,
        openViewer = { openViewOnceViewer() },
        startReceive = { id ->
          if (file != null) chatModel.openWhenReceived(file, smallView)
          receiveFile(id)
        },
        waitForFile = { if (file != null) chatModel.openWhenReceived(file, smallView) },
        // 2.2.12: no "Waiting for image" popup while the image is on its way; it opens when received
        showWaitNotice = { },
        showError = { f ->
          when (val st = f.fileStatus) {
            is CIFileStatus.RcvError -> showFileErrorAlert(st.rcvFileError, f)
            is CIFileStatus.RcvWarning -> showFileErrorAlert(st.rcvFileError, temporary = true)
            is CIFileStatus.SndError -> showFileErrorAlert(st.sndFileError)
            is CIFileStatus.SndWarning -> showFileErrorAlert(st.sndFileError, temporary = true)
            else -> {}
          }
        },
        showProhibited = { f -> f.fileProhibited?.let { showProhibitedFileAlert(f, it) } },
      )
    }
    return
  }
  val blurred = remember { mutableStateOf(appPrefs.privacyMediaBlurRadius.get() > 0) }
  val previewBitmap = remember(image) { base64ToBitmap(image) }
  @Composable
  fun progressIndicator() {
    CircularProgressIndicator(
      Modifier.size(16.dp),
      color = Color.White,
      strokeWidth = 2.dp
    )
  }

  @Composable
  fun fileIcon(icon: Painter, stringId: StringResource) {
    Icon(
      icon,
      stringResource(stringId),
      Modifier.fillMaxSize(),
      tint = Color.White
    )
  }

  @Composable
  fun loadingIndicator() {
    if (file != null) {
      Box(
        Modifier
          .padding(if (smallView) 0.dp else 8.dp)
          .size(20.dp),
        contentAlignment = Alignment.Center
      ) {
        when (file.fileStatus) {
          is CIFileStatus.SndStored ->
            when (file.fileProtocol) {
              FileProtocol.XFTP -> progressIndicator()
              FileProtocol.SMP -> {}
              FileProtocol.LOCAL -> {}
            }
          is CIFileStatus.SndTransfer -> progressIndicator()
          is CIFileStatus.SndComplete -> fileIcon(painterResource(MR.images.ic_check_filled), MR.strings.icon_descr_image_snd_complete)
          is CIFileStatus.SndCancelled -> fileIcon(painterResource(MR.images.ic_close), MR.strings.icon_descr_file)
          is CIFileStatus.SndError -> fileIcon(painterResource(MR.images.ic_close), MR.strings.icon_descr_file)
          is CIFileStatus.SndWarning -> fileIcon(painterResource(MR.images.ic_warning_filled), MR.strings.icon_descr_file)
          is CIFileStatus.RcvInvitation ->
            if (file.expired && fileSizeValid(file))
              fileIcon(painterResource(MR.images.ic_close), MR.strings.icon_descr_file)
            else
              fileIcon(painterResource(MR.images.ic_arrow_downward), MR.strings.icon_descr_asked_to_receive)
          // 2.2.12: accepted but not started yet: show the spinner, not the "..." waiting icon
          is CIFileStatus.RcvAccepted -> progressIndicator()
          is CIFileStatus.RcvTransfer -> progressIndicator()
          is CIFileStatus.RcvComplete -> {}
          is CIFileStatus.RcvAborted -> fileIcon(painterResource(MR.images.ic_sync_problem), MR.strings.icon_descr_file)
          is CIFileStatus.RcvCancelled -> fileIcon(painterResource(MR.images.ic_close), MR.strings.icon_descr_file)
          is CIFileStatus.RcvError -> fileIcon(painterResource(MR.images.ic_close), MR.strings.icon_descr_file)
          is CIFileStatus.RcvWarning -> fileIcon(painterResource(MR.images.ic_warning_filled), MR.strings.icon_descr_file)
          is CIFileStatus.Invalid -> fileIcon(painterResource(MR.images.ic_question_mark), MR.strings.icon_descr_file)
        }
      }
    }
  }

  @Composable
  fun imageView(imageBitmap: ImageBitmap, onClick: () -> Unit) {
    Image(
      imageBitmap,
      contentDescription = stringResource(MR.strings.image_descr),
      // .width(DEFAULT_MAX_IMAGE_WIDTH) is a hack for image to increase IntrinsicSize of FramedItemView
      // if text is short and take all available width if text is long
      modifier = Modifier
        .width(if (imageBitmap.width * 0.97 <= imageBitmap.height) imageViewFullWidth() * 0.75f else DEFAULT_MAX_IMAGE_WIDTH)
        .combinedClickable(
          onLongClick = { showMenu.value = true },
          onClick = onClick
        )
        .onRightClick { showMenu.value = true }
        .privacyBlur(!smallView, imageBitmap, blurred, scrollState = chatViewScrollState.collectAsState(), onLongClick = { showMenu.value = true }),
      contentScale = if (smallView) ContentScale.Crop else ContentScale.FillWidth,
    )
  }

  @Composable
  fun ImageView(painter: Painter, image: String, onClick: () -> Unit) {
    // On my Android device Compose fails to display 6000x6000 px WebP image with exception:
    // IllegalStateException: Recording currently in progress - missing #endRecording() call?
    // but can display 5000px image. Using even lower value here just to feel safer.
    // It happens to WebP because it's not compressed while sending since it can be animated.
    if (painter.intrinsicSize != Size.Unspecified && painter.intrinsicSize.width <= 4320 && painter.intrinsicSize.height <= 4320) {
      Image(
        painter,
        contentDescription = stringResource(MR.strings.image_descr),
        // .width(DEFAULT_MAX_IMAGE_WIDTH) is a hack for image to increase IntrinsicSize of FramedItemView
        // if text is short and take all available width if text is long
        modifier = Modifier
          .width(if (painter.intrinsicSize.width * 0.97 <= painter.intrinsicSize.height) imageViewFullWidth() * 0.75f else DEFAULT_MAX_IMAGE_WIDTH)
          .combinedClickable(
            onLongClick = { showMenu.value = true },
            onClick = onClick
          )
          .onRightClick { showMenu.value = true }
          .privacyBlur(!smallView, previewBitmap, blurred, scrollState = chatViewScrollState.collectAsState(), onLongClick = { showMenu.value = true }),
        contentScale = if (smallView) ContentScale.Crop else ContentScale.FillWidth,
      )
    } else {
      Box(Modifier
        .width(if (painter.intrinsicSize != Size.Unspecified && painter.intrinsicSize.width * 0.97 <= painter.intrinsicSize.height) imageViewFullWidth() * 0.75f else DEFAULT_MAX_IMAGE_WIDTH)
        .combinedClickable(
          onLongClick = { showMenu.value = true },
          onClick = {}
        )
        .onRightClick { showMenu.value = true }
        .privacyBlur(!smallView, previewBitmap, blurred, scrollState = chatViewScrollState.collectAsState(), onLongClick = { showMenu.value = true }),
        contentAlignment = Alignment.Center
      ) {
        imageView(previewBitmap, onClick = onClick)
        Icon(
          painterResource(MR.images.ic_open_in_new),
          contentDescription = stringResource(MR.strings.image_descr),
          modifier = Modifier.size(30.dp),
          tint = MaterialTheme.colors.primary,
        )
      }
    }
  }

  suspend fun imageAndFilePath(file: CIFile?): Triple<ImageBitmap, ByteArray, String>? {
    val res = getLoadedImage(file)
    if (res != null) {
      val (imageBitmap: ImageBitmap, data: ByteArray) = res
      val filePath = getLoadedFilePath(file)!!
      return Triple(imageBitmap, data, filePath)
    }
    return null
  }

  val view = LocalMultiplatformView()
  if (file != null) {
    OpenWhenReceivedEffect(file, smallView) {
      hideKeyboard(view)
      ModalManager.fullscreen.showCustomModal(animated = false) { close ->
        ImageFullScreenView(imageProvider, close)
      }
    }
  }
  Box(
    Modifier.layoutId(CHAT_IMAGE_LAYOUT_ID)
      .then(
        if (!smallView) {
          val w = if (previewBitmap.width * 0.97 <= previewBitmap.height) imageViewFullWidth() * 0.75f else DEFAULT_MAX_IMAGE_WIDTH
          // Height follows the measured (clamped) width, not nominal w, else wide images get an empty strip below.
          Modifier.width(w).layout { measurable, constraints ->
            val width = constraints.maxWidth.coerceAtMost(w.roundToPx().coerceAtLeast(0))
            val height = (width * (previewBitmap.height.toFloat() / previewBitmap.width.toFloat()).coerceAtMost(2.33f)).roundToInt().coerceAtMost(constraints.maxHeight)
            val placeable = measurable.measure(Constraints.fixed(width, height))
            layout(width, height) { placeable.place(0, 0) }
          }
        } else Modifier
      )
      .desktopModifyBlurredState(blurred, showMenu),
    contentAlignment = Alignment.TopEnd
  ) {
    val res: MutableState<Triple<ImageBitmap, ByteArray, String>?> = remember { mutableStateOf(null) }
    // Hidden media is not worth reading, decoding at full size and caching.
    val revealed = !blurHidesMedia(!smallView, blurred)
    if (revealed) {
      if (chatModel.connectedToRemote()) {
        LaunchedEffect(file, CIFile.cachedRemoteFileRequests.toList()) {
          withBGApi {
            if (res.value == null || res.value!!.third != getLoadedFilePath(file)) {
              res.value = imageAndFilePath(file)
            }
          }
        }
      } else {
        LaunchedEffect(file) {
          if (res.value == null || res.value!!.third != getLoadedFilePath(file)) {
            res.value = withContext(Dispatchers.IO) { imageAndFilePath(file) }
          }
        }
      }
    }
    val loaded = if (revealed) res.value else null
    if (loaded != null && file != null) {
      val (imageBitmap, data, _) = loaded
      SimpleAndAnimatedImageView(data, imageBitmap, file, imageProvider, smallView, blurred, @Composable { painter, onClick -> ImageView(painter, image, onClick) })
    } else {
      imageView(previewBitmap, onClick = {
        if (file != null) {
          when {
            file.fileStatus is CIFileStatus.RcvInvitation || file.fileStatus is CIFileStatus.RcvAborted ->
              if (file.fileProhibited != null) {
                showProhibitedFileAlert(file, file.fileProhibited)
              } else {
                chatModel.openWhenReceived(file, smallView)
                receiveFile(file.fileId)
              }
            // 2.2.12: no "Waiting for image" popup while the image is on its way; the status icon stays
            file.fileStatus is CIFileStatus.RcvAccepted -> {}
            file.fileStatus is CIFileStatus.RcvError ->
              showFileErrorAlert(file.fileStatus.rcvFileError, file)
            file.fileStatus is CIFileStatus.RcvWarning ->
              showFileErrorAlert(file.fileStatus.rcvFileError, temporary = true)
            file.fileStatus is CIFileStatus.SndError ->
              showFileErrorAlert(file.fileStatus.sndFileError)
            file.fileStatus is CIFileStatus.SndWarning ->
              showFileErrorAlert(file.fileStatus.sndFileError, temporary = true)
            file.fileStatus is CIFileStatus.RcvTransfer -> {} // ?
            file.fileStatus is CIFileStatus.RcvComplete -> {} // ?
            file.fileStatus is CIFileStatus.RcvCancelled -> {} // TODO
            else -> {}
          }
        }
      })
    }
    // Do not show download icon when the view is blurred
    if (!smallView && (!showDownloadButton(file?.fileStatus) || !blurred.value)) {
      loadingIndicator()
    } else if (smallView && file?.showStatusIconInSmallView == true) {
      Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
        loadingIndicator()
      }
    }
  }
}

@Composable
fun imageViewFullWidth(): Dp {
  val approximatePadding = 100.dp
  return with(LocalDensity.current) { minOf(DEFAULT_MAX_IMAGE_WIDTH, LocalWindowWidth() - approximatePadding) }
}

private fun showDownloadButton(status: CIFileStatus?): Boolean =
  status is CIFileStatus.RcvInvitation || status is CIFileStatus.RcvAborted

@Composable
expect fun SimpleAndAnimatedImageView(
  data: ByteArray,
  imageBitmap: ImageBitmap,
  file: CIFile?,
  imageProvider: () -> ImageGalleryProvider,
  smallView: Boolean,
  blurred: State<Boolean>,
  ImageView: @Composable (painter: Painter, onClick: () -> Unit) -> Unit
)


@Composable
fun ViewOnceMediaPlaceholder(smallView: Boolean, opened: Boolean = false, label: String? = null, file: CIFile? = null, onOpen: () -> Unit) {
  val w = if (smallView) 48.dp else 180.dp
  val h = if (smallView) 48.dp else 140.dp
  val base = label ?: if (opened) "Opened" else "View once"
  // 2.2.22: while the file is on its way, show "Downloading…" / "Downloading… 42%" with a spinner and progress bar.
  val downloading = !opened && KeylineViewOnce.isDownloading(file)
  val label = KeylineViewOnce.cardLabel(file, base, opened)
  val pct = if (downloading) KeylineViewOnce.downloadPercent(file) else null
  Box(
    Modifier
      .size(w, h)
      .background(Color(0xFF1A1F2B))
      .clickable(enabled = !opened, onClick = onOpen),
    contentAlignment = Alignment.Center
  ) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      if (downloading) {
        if (pct != null) {
          CircularProgressIndicator(progress = pct / 100f, modifier = Modifier.size(if (smallView) 18.dp else 32.dp), color = Color.White, strokeWidth = 3.dp)
        } else {
          CircularProgressIndicator(modifier = Modifier.size(if (smallView) 18.dp else 32.dp), color = Color.White, strokeWidth = 3.dp)
        }
      } else {
        Icon(
          painterResource(MR.images.ic_visibility_off),
          contentDescription = label,
          modifier = Modifier.size(if (smallView) 18.dp else 32.dp),
          tint = Color.White
        )
      }
      if (!smallView) {
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.body2)
        if (downloading && pct != null) {
          Spacer(Modifier.height(6.dp))
          LinearProgressIndicator(progress = pct / 100f, modifier = Modifier.width(120.dp).height(4.dp), color = Color.White, backgroundColor = Color(0xFF3A4152))
        }
      }
    }
  }
}
