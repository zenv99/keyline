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
import chat.simplex.common.model.ChatPagination
import chat.simplex.common.model.MsgContent
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.platform.chatModel
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.helpers.AppBarTitle
import chat.simplex.common.platform.ColumnWithScrollBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/**
 * 2.2.6: starred messages are looked up in the chat database, not in `chat.chatItems`.
 * `chat.chatItems` is the chat-list preview (one item: the last message), so after a restart or an update
 * the starred list matched nothing and fell back to the short text saved when the star was set.
 */
object KeylineStarredItems {
  /** Starred items outside the most recent page are fetched one by one, up to this many. */
  const val MAX_LOOKUPS = 100

  /** Tests and renders only: stands in for the chat database (there is no chat core under Robolectric). */
  var dbFetchForTest: (suspend (Chat, ChatPagination) -> List<ChatItem>)? = null

  private suspend fun fetch(chat: Chat, p: ChatPagination): List<ChatItem> =
    dbFetchForTest?.invoke(chat, p) ?: KeylineContactMedia.fetchPage(chat, null, p)

  /**
   * Resolves starred ids to chat items: in-memory items first, then the most recent database page,
   * then a small page around each id still missing. Ids not found keep their saved preview.
   */
  suspend fun resolve(
    entries: List<StarredEntry>,
    inMemory: List<ChatItem>,
    fetch: suspend (ChatPagination) -> List<ChatItem>,
  ): Map<Long, ChatItem> {
    val wanted = entries.map { it.itemId }.toSet()
    val found = HashMap<Long, ChatItem>()
    fun take(items: List<ChatItem>) = items.forEach { if (it.id in wanted) found[it.id] = it }
    take(inMemory)
    if (found.keys.containsAll(wanted)) return found
    take(fetch(ChatPagination.Last(KeylineContactMedia.PAGE)))
    wanted.filterNot { it in found }.take(MAX_LOOKUPS).forEach { id ->
      take(fetch(ChatPagination.Around(id, 1)))
    }
    return found
  }

  private val lastLoaded = ConcurrentHashMap<String, Map<Long, ChatItem>>()

  /** The last resolved items for this chat in this session (shown at once on reopen, then refreshed). */
  fun cached(chat: Chat): Map<Long, ChatItem>? = lastLoaded[KeylineContactMedia.cacheKey(chat)]

  suspend fun load(chat: Chat, entries: List<StarredEntry>): Map<Long, ChatItem> =
    resolve(entries, KeylineContactMedia.inMemory(chat)) { p -> fetch(chat, p) }
      .also { lastLoaded[KeylineContactMedia.cacheKey(chat)] = it }
}

@Composable
fun KeylineStarredMessagesView(chat: Chat) {
  KeylineStarred.revision
  val entries = KeylineStarred.entries(chat.id)
  val entryKey = entries.map { it.itemId }
  var items by remember(chat.id) { mutableStateOf(KeylineStarredItems.cached(chat) ?: KeylineContactMedia.inMemory(chat).associateBy { it.id }) }
  LaunchedEffect(chat.id, entryKey, chatModel.chatRunning.value) {
    if (entries.isNotEmpty()) items = withContext(Dispatchers.IO) { KeylineStarredItems.load(chat, entries) }
  }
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
