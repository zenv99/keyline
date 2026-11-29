package chat.simplex.common.views.chat

import SectionItemView
import SectionView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import chat.simplex.common.model.Chat
import chat.simplex.common.model.ChatItem
import chat.simplex.common.model.MsgContent
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.platform.chatModel
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.helpers.AppBarTitle
import chat.simplex.common.platform.ColumnWithScrollBar
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-only starred/favorited chat items (KeyLine 2.2.4).
 * WhatsApp-style stars stay on this device; nothing is sent and no protocol field is added.
 * Upstream SimpleX has only chat-level [ChatSettings.favorite], not per-item stars.
 */
data class StarredEntry(val chatId: String, val itemId: Long, val preview: String)

object KeylineStarred {
  private val lock = Any()
  private val cache = ConcurrentHashMap<String, MutableList<StarredEntry>>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_starred_items.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file
      cache.clear()
      loaded = false
      revision++
    }
  }

  fun previewOf(item: ChatItem): String {
    val t = item.content.text.ifBlank { item.text }.trim()
    if (t.isNotEmpty()) return t
    return when (item.content.msgContent) {
      is MsgContent.MCImage -> "Photo"
      is MsgContent.MCVideo -> "Video"
      is MsgContent.MCVoice -> "Voice message"
      is MsgContent.MCFile -> "File"
      else -> "Message"
    }
  }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) {
        f.readLines().forEach { line ->
          val p = line.split('\t')
          if (p.size >= 2) {
            val itemId = p[1].toLongOrNull() ?: return@forEach
            val preview = p.getOrElse(2) { "" }.replace("\\t", "\t").replace("\\n", "\n")
            cache.getOrPut(p[0]) { mutableListOf() }.add(StarredEntry(p[0], itemId, preview))
          }
        }
      }
      loaded = true
    }
  }

  private fun persist() {
    val lines = cache.values.flatten().map { e ->
      "${e.chatId}\t${e.itemId}\t${e.preview.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")}"
    }
    val f = file()
    f.parentFile?.mkdirs()
    f.writeText(lines.joinToString("\n"))
  }

  fun entries(chatId: String): List<StarredEntry> {
    ensureLoaded()
    return synchronized(lock) { cache[chatId]?.toList() ?: emptyList() }
  }

  fun count(chatId: String): Int = entries(chatId).size

  fun isStarred(chatId: String, itemId: Long): Boolean = entries(chatId).any { it.itemId == itemId }

  fun toggle(chatId: String, itemId: Long, preview: String): Boolean {
    ensureLoaded()
    synchronized(lock) {
      val list = cache.getOrPut(chatId) { mutableListOf() }
      val existing = list.indexOfFirst { it.itemId == itemId }
      val nowStarred = if (existing >= 0) {
        list.removeAt(existing)
        false
      } else {
        list.add(0, StarredEntry(chatId, itemId, preview.take(160)))
        true
      }
      persist()
      revision++
      return nowStarred
    }
  }
}

@Composable
fun KeylineStarredMessagesView(chat: Chat) {
  KeylineStarred.revision
  val entries = KeylineStarred.entries(chat.id)
  val items = chat.chatItems.associateBy { it.id }
  ColumnWithScrollBar {
    AppBarTitle("Starred messages")
    if (entries.isEmpty()) {
      Text(
        "No starred messages in this chat.",
        Modifier.padding(DEFAULT_PADDING),
        color = MaterialTheme.colors.secondary
      )
    } else {
      SectionView {
        entries.forEach { e ->
          val ci = items[e.itemId]
          val preview = (ci?.let { KeylineStarred.previewOf(it) } ?: e.preview).ifBlank { "Starred message" }
          SectionItemView({
            chatModel.openAroundItemId.value = e.itemId
          }) {
            Text(preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
  }
}
