package chat.simplex.common.views.chat.item

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import chat.simplex.common.model.ChatItem
import chat.simplex.common.model.CryptoFile
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.CurrentColors
import chat.simplex.common.views.chat.ProviderMedia
import chat.simplex.common.views.helpers.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.net.URI

interface ImageGalleryProvider {
  val initialIndex: Int
  val totalMediaSize: MutableState<Int>
  fun getMedia(index: Int): ProviderMedia?
  fun currentPageChanged(index: Int)
  fun scrollToStart()
  fun onDismiss(index: Int)
  /** True for View once / short-TTL media so FLAG_SECURE blanks screenshots. Default false (PC-109). */
  fun shouldSecurePage(index: Int): Boolean = false
  /** KeyLine 2.2.12: the chat item on this page, for the viewer's menu. */
  fun itemAt(index: Int): ChatItem? = null
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun ImageFullScreenView(
  imageProvider: () -> ImageGalleryProvider,
  close: () -> Unit,
  /** KeyLine 2.2.12: menu items for the item on screen (top-right menu and long-press). Null = upstream viewer. */
  actions: (@Composable (ChatItem, MutableState<Boolean>) -> Unit)? = null,
) {
  val showActions = remember { mutableStateOf(false) }
  var controlsVisible by remember { mutableStateOf(true) }
  val provider = remember { imageProvider() }
  val pagerState = rememberPagerState(
    initialPage = provider.initialIndex,
    initialPageOffsetFraction = 0f
  ) {
    provider.totalMediaSize.value
  }
  val firstValidPageBeforeScrollingToStart = remember { mutableStateOf(0) }
  val goBack = { provider.onDismiss(pagerState.currentPage); close() }
  BackHandler(onBack = goBack)
  // Only View once / short-TTL media set FLAG_SECURE. Clearing on close (and when
  // paging to a normal item) keeps PC-109 normal screenshots working.
  DisposableEffect(pagerState.currentPage) {
    val secure = provider.shouldSecurePage(pagerState.currentPage)
    if (secure) chat.simplex.common.views.keyline.PcUiHooks.secureWindow?.invoke(true)
    onDispose {
      if (secure) chat.simplex.common.views.keyline.PcUiHooks.secureWindow?.invoke(false)
    }
  }
  // Pager doesn't ask previous page at initialization step who knows why. By not doing this, prev page is not checked and can be blank,
  // which makes this blank page visible for a moment. Prevent it by doing the check ourselves
  LaunchedEffect(Unit) {
    if (provider.getMedia(provider.initialIndex - 1) == null) {
      firstValidPageBeforeScrollingToStart.value = provider.initialIndex
      provider.scrollToStart()
      pagerState.scrollToPage(0)
      firstValidPageBeforeScrollingToStart.value = 0
    }
  }
  val scope = rememberCoroutineScope()
  val zoomStates = remember { mutableMapOf<Int, ImageZoomState>() }
  val playersToRelease = rememberSaveable { mutableSetOf<URI>() }
  DisposableEffectOnGone(
    always = {
      platform.androidSetStatusAndNavigationBarAppearance(false, false, blackNavBar = true)
      chatModel.fullscreenGalleryVisible.value = true
    },
    whenDispose = {
      val c = CurrentColors.value.colors
      platform.androidSetStatusAndNavigationBarAppearance(c.isLight, c.isLight)
      chatModel.fullscreenGalleryVisible.value = false
    },
    whenGone = {
      playersToRelease.forEach { VideoPlayerHolder.release(it, true, true) }
    }
  )

  @Composable
  fun Content(index: Int) {
    // Index can be huge but in reality at that moment pager state scrolls to 0 and that page should have index 0 too if it's the first one.
    // Or index 1 if it's the second page
    val pageKey = index
    val index = index - firstValidPageBeforeScrollingToStart.value
    Column(
      Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      var settledCurrentPage by remember { mutableStateOf(pagerState.currentPage) }
      LaunchedEffect(pagerState) {
        snapshotFlow {
          if (!pagerState.isScrollInProgress) pagerState.currentPage else settledCurrentPage
        }.collect {
          settledCurrentPage = it
        }
      }
      LaunchedEffect(settledCurrentPage) {
        // Make this pager with infinity scrolling with only 3 pages at a time when left and right pages constructs in real time
        if (settledCurrentPage != provider.initialIndex)
          provider.currentPageChanged(index)
      }
      val media = provider.getMedia(index)
      if (media == null) {
        // No such image. Let's shrink total pages size or scroll to start of the list of pages to remove blank page automatically
        SideEffect {
          scope.launch {
            when (settledCurrentPage) {
              index - 1 -> provider.totalMediaSize.value = settledCurrentPage + 1
              index + 1 -> {
                provider.scrollToStart()
                pagerState.scrollToPage(0)
              }
              // Current media was deleted or moderated, close gallery
              index -> close()
            }
          }
        }
      } else {
        val zoomState = remember { ImageZoomState() }
        DisposableEffect(zoomState) { // 2.2.12: the swipe-to-close reads the zoom of the page on screen
          zoomStates[pageKey] = zoomState
          onDispose { if (zoomStates[pageKey] === zoomState) zoomStates.remove(pageKey) }
        }
        LaunchedEffect(settledCurrentPage) { zoomState.reset() }
        val aspect = (media as? ProviderMedia.Image)?.let { it.image.width.toFloat() / it.image.height.coerceAtLeast(1) }
        val modifier = Modifier
          .imageZoomable(
            zoomState,
            aspect,
            onTap = { controlsVisible = !controlsVisible },
            onLongPress = if (actions != null) ({ showActions.value = true }) else null,
          )
          .fillMaxSize()
        if (media is ProviderMedia.Image) {
          val (data: ByteArray, imageBitmap: ImageBitmap) = media
          FullScreenImageView(modifier, data, imageBitmap)
        } else if (media is ProviderMedia.Video) {
          val preview = remember(media.uri.path) { base64ToBitmap(media.preview) }
          val uriDecrypted = remember(media.uri.path) { mutableStateOf(if (media.fileSource?.cryptoArgs == null) media.uri else media.fileSource.decryptedGet()) }
          val decrypted = uriDecrypted.value
          if (decrypted != null) {
            // settledCurrentPage finishes **only** when fully swiped
            // So we use pagerState.currentPage that changes right away as the screen is being dragged
            val isCurrentPage = index == pagerState.currentPage && kotlin.math.abs(pagerState.currentPageOffsetFraction) < 0.3f
            VideoView(modifier, decrypted, preview, isCurrentPage, close)
            DisposableEffect(Unit) {
              onDispose { playersToRelease.add(decrypted) }
            }
          } else if (media.fileSource != null) {
            VideoViewEncrypted(uriDecrypted, media.fileSource, preview, close)
          }
        }
      }
    }
  }
  // 2.2.12: swipe up or down closes the viewer (only while not zoomed; pinch, paging and video controls are untouched)
  Box(Modifier.fillMaxSize().gallerySwipeDismiss({ zoomStates[pagerState.currentPage]?.scale ?: 1f }, goBack)) {
    if (appPlatform.isAndroid) {
      HorizontalPager(state = pagerState) { index -> Content(index) }
    } else {
      Content(pagerState.currentPage)
    }
    AnimatedVisibility(
      visible = controlsVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
    ) {
      Row(
        Modifier
          .fillMaxWidth()
          .background(Color.Black.copy(alpha = 0.45f))
          .statusBarsPadding()
          .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(goBack, Modifier.testTag("kl-media-back")) {
          Icon(painterResource(MR.images.ic_arrow_back_ios_new), "Close", tint = Color.White)
        }
        if (actions != null) {
          val current = provider.itemAt(pagerState.currentPage - firstValidPageBeforeScrollingToStart.value)
          if (current != null) {
            Box {
              IconButton({ showActions.value = true }, Modifier.testTag("kl-media-more")) {
                Icon(painterResource(MR.images.ic_more_vert), "More", tint = Color.White)
              }
              DefaultDropdownMenu(showActions) { actions(current, showActions) }
            }
          }
        }
      }
    }
  }
}

@Composable
expect fun FullScreenImageView(modifier: Modifier, data: ByteArray, imageBitmap: ImageBitmap)

@Composable
private fun VideoViewEncrypted(uriUnencrypted: MutableState<URI?>, fileSource: CryptoFile, defaultPreview: ImageBitmap, close: () -> Unit) {
  LaunchedEffect(Unit) {
    withBGApi {
      uriUnencrypted.value = fileSource.decryptedGetOrCreate()
      if (uriUnencrypted.value == null) {
        close()
      }
    }
  }
  Box(contentAlignment = Alignment.Center) {
    VideoPreviewImageViewFullScreen(defaultPreview, {}, {})
    VideoDecryptionProgress() {}
  }
}

@Composable
private fun VideoView(modifier: Modifier, uri: URI, defaultPreview: ImageBitmap, currentPage: Boolean, close: () -> Unit) {
  val player = remember(uri) { VideoPlayerHolder.getOrCreate(uri, true, defaultPreview, 0L, true) }
  val isCurrentPage = rememberUpdatedState(currentPage)
  val play = {
    player.play(true)
  }
  val stop = {
    player.stop()
  }
  LaunchedEffect(Unit) {
    snapshotFlow { isCurrentPage.value }
      .distinctUntilChanged()
      .collect {
        // Keyline 2.2.10: a viewer that is composed again while the video is already playing (rotation, recreate) must not
        // call play(): it seeks to the last saved progress and the picture jumps back and replays a moment.
        if (it) { if (fullScreenVideoNeedsPlay(player.videoPlaying.value)) play() } else stop()
        player.enableSound(true)
      }
  }

  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    FullScreenVideoView(player, modifier, close)
  }
}

/** True when the current page must start playback; false when it is already playing (keep it running, no seek). */
fun fullScreenVideoNeedsPlay(alreadyPlaying: Boolean): Boolean = !alreadyPlaying

@Composable
expect fun FullScreenVideoView(player: VideoPlayer, modifier: Modifier, close: () -> Unit)
