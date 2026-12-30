package pc.android.phonelink

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpImagePrep
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * 2.2.55: tap a picture in a My Number text to see it full screen. Pinch to zoom, double-tap to zoom in or out, drag to
 * move a zoomed picture. Close, Save and Share sit in the top bar, which stays below the phone's status bar.
 * The caption, when the picture has one, is shown at the bottom.
 */
@Composable
internal fun JmpImageViewer(
    file: File,
    caption: String?,
    onSave: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            runCatching { JmpImagePrep.decodeBounded(file, 2048)?.asImageBitmap() }.getOrNull()
        }
    }
    var scale by remember(file.absolutePath) { mutableStateOf(1f) }
    var offset by remember(file.absolutePath) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val image = bmp
    val aspect = if (image != null && image.height > 0) image.width.toFloat() / image.height.toFloat() else null

    fun clamp(s: Float, o: Offset): Offset {
        val w = box.width.toFloat(); val h = box.height.toFloat()
        if (w <= 0f || h <= 0f) return Offset.Zero
        val cw = if (aspect == null) w else if (aspect > w / h) w else h * aspect
        val ch = if (aspect == null) h else if (aspect > w / h) w / aspect else h
        val mx = max(0f, (cw * s - w) / 2f)
        val my = max(0f, (ch * s - h) / 2f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Swallow taps so nothing under the viewer reacts.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }
            .testTag("kl-jmp-viewer"),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { box = it }
                .pointerInput(file.absolutePath) {
                    var lastTapUp = 0L
                    var lastTapPos = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var moved = false
                        var multi = false
                        var zoomed = false
                        val slop = viewConfiguration.touchSlop
                        var lastUp = down.uptimeMillis
                        while (true) {
                            val ev = awaitPointerEvent()
                            ev.changes.maxOfOrNull { it.uptimeMillis }?.let { lastUp = it }
                            val pressed = ev.changes.count { it.pressed }
                            if (pressed >= 2) multi = true
                            val zoom = ev.calculateZoom()
                            val pan = ev.calculatePan()
                            val centroid = ev.calculateCentroid()
                            if (multi || scale > 1f) {
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val old = scale
                                    val ns = (old * zoom).coerceIn(1f, 6f)
                                    val z = ns / old
                                    val cx = centroid.x - size.width / 2f
                                    val cy = centroid.y - size.height / 2f
                                    val nx = cx - z * (cx - offset.x) + pan.x
                                    val ny = cy - z * (cy - offset.y) + pan.y
                                    scale = ns
                                    offset = if (ns <= 1f) Offset.Zero else clamp(ns, Offset(nx, ny))
                                    if (zoom != 1f) zoomed = true
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                            if (!moved && ev.changes.any { (it.position - down.position).getDistance() > slop }) moved = true
                            if (pressed == 0) break
                        }
                        val up = lastUp
                        val quick = up - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                        if (!moved && !multi && !zoomed && quick) {
                            if (up - lastTapUp < viewConfiguration.doubleTapTimeoutMillis &&
                                (down.position - lastTapPos).getDistance() < slop * 4) {
                                // Double tap: zoom in on the tapped spot, or back out to fit.
                                if (scale > 1.05f) {
                                    scale = 1f; offset = Offset.Zero
                                } else {
                                    val ns = 2.5f
                                    val tx = down.position.x - size.width / 2f
                                    val ty = down.position.y - size.height / 2f
                                    scale = ns
                                    offset = clamp(ns, Offset(-tx * (ns - 1f), -ty * (ns - 1f)))
                                }
                                lastTapUp = 0L
                            } else {
                                lastTapUp = up
                                lastTapPos = down.position
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = PhoneLinkCopy.MEDIA_PHOTO,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale
                            translationX = offset.x; translationY = offset.y
                        }
                        .testTag("kl-jmp-viewer-image"),
                )
            } else {
                Text(PhoneLinkCopy.MEDIA_PHOTO, color = Color.White, fontSize = 15.sp)
            }
        }
        // Top bar: padded below the status bar (and any cutout).
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .testTag("kl-jmp-viewer-bar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clickable(onClick = onClose).testTag("kl-jmp-viewer-close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, "Close", tint = Color.White, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.weight(1f))
            if (onSave != null) {
                Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onSave).padding(horizontal = 14.dp).testTag("kl-jmp-viewer-save"), contentAlignment = Alignment.Center) {
                    Text(PhoneLinkCopy.SAVE_MEDIA, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (onShare != null) {
                Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onShare).padding(horizontal = 14.dp).testTag("kl-jmp-viewer-share"), contentAlignment = Alignment.Center) {
                    Text(PhoneLinkCopy.SHARE_MEDIA, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (!caption.isNullOrBlank()) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("kl-jmp-viewer-caption"),
            ) {
                Text(caption, color = Color.White, fontSize = 15.sp)
            }
        }
    }
}

/**
 * Tap on a picture opens it. A hold is left alone so the bubble's hold menu (Copy, Select text, Share) still opens,
 * and a quick tap is taken so a failed picture does not also retry.
 */
internal fun Modifier.tapPicture(key: Any?, onTap: () -> Unit): Modifier = this.pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var moved = false
        var cancelled = false
        val slop = viewConfiguration.touchSlop
        while (true) {
            val ev = awaitPointerEvent(PointerEventPass.Main)
            if (ev.changes.any { (it.position - down.position).getDistance() > slop }) moved = true
            if (ev.changes.count { it.pressed } > 1) cancelled = true
            if (ev.changes.none { it.pressed }) {
                val up = ev.changes.firstOrNull { it.id == down.id }
                val quick = up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                if (!moved && !cancelled && quick && up != null && !up.isConsumed) {
                    up.consume()
                    onTap()
                }
                break
            }
        }
    }
}
