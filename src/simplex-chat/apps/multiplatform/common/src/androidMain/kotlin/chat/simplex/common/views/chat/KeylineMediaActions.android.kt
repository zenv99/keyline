package chat.simplex.common.views.chat

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.view.ContentInfoCompat
import androidx.core.content.FileProvider
import chat.simplex.common.helpers.APPLICATION_ID
import chat.simplex.common.helpers.toUri
import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.*
import chat.simplex.res.*
import java.io.File

const val KEYLINE_COPIED = "Copied."

/**
 * KeyLine 2.2.12: Copy an image. The clip holds a content:// URI from the app's FileProvider with the image MIME type;
 * Android grants the app that pastes it read access to that URI. An encrypted file is decrypted to one private temp copy
 * (app_temp/keyline_clip), replaced by the next copy. Android 13+ shows its own "copied" confirmation, so the toast is
 * only shown below 13 (developer.android.com/develop/ui/views/touch-and-input/copy-paste).
 */
actual fun keylineCopyImage(ci: ChatItem) {
  val src = getLoadedFileSource(ci.file)
  val name = ci.file?.fileName
  if (src == null || name == null) { showToast(generalGetString(MR.strings.file_not_found)); return }
  val uri: Uri = try {
    if (src.cryptoArgs != null) {
      val dir = File(tmpDir, "keyline_clip").apply { deleteRecursively(); mkdirs() }
      val out = File(dir, keylineClipFileName(name))
      decryptCryptoFile(getAppFilePath(src.filePath), src.cryptoArgs, out.absolutePath)
      FileProvider.getUriForFile(androidAppContext, "$APPLICATION_ID.provider", out)
    } else getAppFileUri(src.filePath).toUri()
  } catch (e: Exception) {
    Log.e(TAG, "keylineCopyImage: " + e.stackTraceToString())
    showToast(generalGetString(MR.strings.file_not_found)); return
  }
  val desc = ClipDescription("Image", arrayOf(imageMimeType(name)))
  // Android 13+: keep the image out of the clipboard preview and keyboard suggestions.
  if (Build.VERSION.SDK_INT >= 33) desc.extras = android.os.PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
  val clip = ClipData(desc, ClipData.Item(uri))
  (androidAppContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
  if (Build.VERSION.SDK_INT < 33) showToast(KEYLINE_COPIED)
}

/** KeyLine 2.2.12: a paste or drop with images: the image URIs (to attach) and whatever is left for the text field. */
fun keylineSplitPastedImages(payload: ContentInfoCompat): Pair<List<Uri>, ContentInfoCompat?> {
  if (!payload.clip.description.hasMimeType("image/*")) return emptyList<Uri>() to payload
  val split = payload.partition { item: ClipData.Item -> item.uri != null } // android.util.Pair
  val images: ContentInfoCompat? = split.first
  val rest: ContentInfoCompat? = split.second
  val clip = images?.clip ?: return emptyList<Uri>() to rest
  // Only content:// URIs: a file:// URI from another app could point at this app's own private files.
  return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri?.takeIf { u -> u.scheme == "content" } } to rest
}

/** File name for the decrypted copy: the sender's name without any folder part; "image" if nothing usable is left. */
fun keylineClipFileName(name: String): String {
  val n = File(name).name
  return if (n.isBlank() || n == "." || n == "..") "image" else n
}

