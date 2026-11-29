package chat.simplex.common.views.chat

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal actual fun decodePreviewOrNull(preview: String): ImageBitmap? {
  return try {
    val imageString = preview
      .removePrefix("data:image/png;base64,")
      .removePrefix("data:image/jpg;base64,")
      .removePrefix("data:image/jpeg;base64,")
    val bytes = Base64.decode(imageString, Base64.DEFAULT)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth < KEYLINE_MIN_THUMB_EDGE || bounds.outHeight < KEYLINE_MIN_THUMB_EDGE) return null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.takeIf { it.isUsableKeylineThumb() }
  } catch (_: Throwable) {
    null
  }
}

internal actual fun decodeThumbFromPath(path: String, maxEdge: Int): ImageBitmap? {
  return try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w < KEYLINE_MIN_THUMB_EDGE && h < KEYLINE_MIN_THUMB_EDGE) return null
    var sample = 1
    val edge = maxOf(w, h)
    while (edge / sample > maxEdge * 2 && sample < 32) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(path, opts)?.asImageBitmap()?.takeIf { it.isUsableKeylineThumb() }
  } catch (_: Throwable) {
    null
  }
}
