package chat.simplex.common.views.chat

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import chat.simplex.common.platform.loadImageBitmap
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO

internal actual fun decodePreviewOrNull(preview: String): ImageBitmap? {
  return try {
    val imageString = preview
      .removePrefix("data:image/png;base64,")
      .removePrefix("data:image/jpg;base64,")
      .removePrefix("data:image/jpeg;base64,")
    val bytes = Base64.getMimeDecoder().decode(imageString)
    val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
    if (image.width < KEYLINE_MIN_THUMB_EDGE || image.height < KEYLINE_MIN_THUMB_EDGE) return null
    image.toComposeImageBitmap().takeIf { it.isUsableKeylineThumb() }
  } catch (_: Throwable) {
    null
  }
}

internal actual fun decodeThumbFromPath(path: String, maxEdge: Int): ImageBitmap? {
  return try {
    File(path).inputStream().use { loadImageBitmap(it) }.takeIf { it.isUsableKeylineThumb() }
  } catch (_: Throwable) {
    null
  }
}
