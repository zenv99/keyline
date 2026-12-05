package chat.simplex.common.views.chat.item

import android.os.Build
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.isVisible
import chat.simplex.common.platform.VideoPlayer
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.helpers.boundedImageSize
import chat.simplex.res.*
import coil.ImageLoader
import coil.compose.rememberAsyncImagePainter
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import com.google.android.exoplayer2.ui.StyledPlayerView
import dev.icerock.moko.resources.compose.stringResource

@Composable
actual fun FullScreenImageView(modifier: Modifier, data: ByteArray, imageBitmap: ImageBitmap) {
  val size = remember(data) { boundedImageSize(data) }
  // I'm using a new private instance of imageLoader here because if I use one instance in multiple places
  // after end of composition here a GIF from the first instance will be paused automatically which isn't what I want
  Image(
    rememberAsyncImagePainter(
      ImageRequest.Builder(LocalContext.current).data(data = data).size(size).build(),
      placeholder = BitmapPainter(imageBitmap), // show original image while it's still loading by coil
      imageLoader = imageLoader
    ),
    contentDescription = stringResource(MR.strings.image_descr),
    contentScale = ContentScale.Fit,
    modifier = modifier,
  )
}

@Composable
actual fun FullScreenVideoView(player: VideoPlayer, modifier: Modifier, close: () -> Unit) {
  // Keyline 2.2.10: the Activity is no longer recreated on rotation, so the resize mode must follow the configuration
  // (it used to be set once in factory, which was enough only because rotation rebuilt the view).
  val configuration = LocalConfiguration.current
  val landscape = fullScreenVideoIsLandscape(configuration.screenWidthDp, configuration.screenHeightDp)
  AndroidView(
    factory = { ctx ->
      StyledPlayerView(ctx).apply {
        resizeMode = fullScreenVideoResizeMode(landscape)
        setShowPreviousButton(false)
        setShowNextButton(false)
        setShowSubtitleButton(false)
        setShowVrButton(false)
        controllerAutoShow = false
        findViewById<View>(com.google.android.exoplayer2.R.id.exo_controls_background).setBackgroundColor(Color.Black.copy(alpha = 0.3f).toArgb())
        findViewById<View>(com.google.android.exoplayer2.R.id.exo_settings).isVisible = false
        this.player = player.player
      }
    },
    modifier,
    update = { view ->
      val mode = fullScreenVideoResizeMode(landscape)
      if (view.resizeMode != mode) view.resizeMode = mode
      // Same ExoPlayer instance (kept by VideoPlayerHolder): playback continues across the turn, only the view follows the size
      if (view.player !== player.player) view.player = player.player
    },
    // Detach before the holder releases the player, so the view does not hold the surface of a dying player
    onRelease = { view -> view.player = null }
  )
}

fun fullScreenVideoIsLandscape(widthDp: Int, heightDp: Int): Boolean = widthDp > heightDp

fun fullScreenVideoResizeMode(landscape: Boolean): Int =
  if (landscape) AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT else AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH

private val imageLoader = ImageLoader.Builder(androidAppContext)
  .networkObserverEnabled(false)
  .components {
    if (Build.VERSION.SDK_INT >= 28) {
      add(ImageDecoderDecoder.Factory())
    } else {
      add(GifDecoder.Factory())
    }
  }
  .build()
