package chat.simplex.common.views.chat.item

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
  // 2.2.12: press and hold plays at 2x, release goes back to 1x (YouTube / Instagram style)
  var fast by remember { mutableStateOf(false) }
  DisposableEffect(player) {
    onDispose { player.setPlaybackSpeed(1f) }
  }
  Box(Modifier.fillMaxSize()) {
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
        // Observe touches without taking them: tap (controls), swipe to close and paging keep working.
        val hold = HoldToSpeedUp(ViewConfiguration.get(ctx).scaledTouchSlop.toFloat(),
          isPlaying = { player.player.isPlaying },
          setSpeed = { speed -> player.setPlaybackSpeed(speed); fast = speed != 1f })
        setOnTouchListener { _, e -> hold.onTouch(e); false }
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
    onRelease = { view -> view.player = null; player.setPlaybackSpeed(1f) }
  )
  if (fast) {
    Text(
      "2x",
      color = Color.White,
      fontSize = 14.sp,
      modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp)
        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp)
    )
  }
  }
}

/**
 * 2.2.12: press and hold on a playing video -> 2x until the finger lifts or the touch turns into a swipe / second finger.
 * Only watches the events; nothing is consumed.
 */
class HoldToSpeedUp(
  private val slop: Float,
  private val isPlaying: () -> Boolean,
  private val setSpeed: (Float) -> Unit,
  private val handler: Handler = Handler(Looper.getMainLooper()),
  private val holdMs: Long = ViewConfiguration.getLongPressTimeout().toLong(),
) {
  private var downX = 0f
  private var downY = 0f
  private var pending = false
  var fast = false
    private set
  private val start = Runnable {
    pending = false
    if (isPlaying()) { fast = true; setSpeed(2f) }
  }

  private fun cancelPending() {
    if (pending) { handler.removeCallbacks(start); pending = false }
  }

  private fun endFast() {
    if (fast) { fast = false; setSpeed(1f) }
  }

  fun onTouch(e: MotionEvent) {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downX = e.x; downY = e.y
        cancelPending(); endFast()
        pending = true
        handler.postDelayed(start, holdMs)
      }
      MotionEvent.ACTION_MOVE ->
        if (pending && (kotlin.math.abs(e.x - downX) > slop || kotlin.math.abs(e.y - downY) > slop)) cancelPending()
      MotionEvent.ACTION_POINTER_DOWN -> { cancelPending(); endFast() }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cancelPending(); endFast() }
    }
  }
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
