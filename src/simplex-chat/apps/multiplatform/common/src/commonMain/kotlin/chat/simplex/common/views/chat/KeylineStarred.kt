package chat.simplex.common.views.chat

import SectionItemView
import SectionView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.simplex.common.model.*
import chat.simplex.common.model.CC as StarredCC
import chat.simplex.common.model.API as StarredAPI
import chat.simplex.common.model.CR as StarredCR
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.ui.theme.MessagePreviewLight
import chat.simplex.common.views.chat.item.ImageFullScreenView
import chat.simplex.common.views.chatlist.openChat
import chat.simplex.common.views.helpers.AppBarTitle
import chat.simplex.common.views.helpers.ModalManager
import chat.simplex.common.views.helpers.getLoadedImage
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

  sealed class Lookup {
    data class Found(val item: ChatItem): Lookup()
    object Gone: Lookup()
    data class Unavailable(val fallback: ChatItem?): Lookup()
  }

  /** Reads the tapped message again, quietly, so a deleted message or a finished download is seen as it is now. */
  suspend fun current(chat: Chat, entry: StarredEntry, shown: ChatItem?): Lookup {
    if (entry.chatId != chat.id) return Lookup.Gone
    val test = dbFetchForTest
    if (test != null) {
      val item = test(chat, ChatPagination.Around(entry.itemId, 0)).firstOrNull { it.id == entry.itemId }
      return if (item != null) Lookup.Found(item) else Lookup.Gone
    }
    val info = chat.chatInfo
    if (chatModel.chatRunning.value != true) return Lookup.Unavailable(shown)
    try {
      val r = chatModel.controller.sendCmd(
        chat.remoteHostId,
        StarredCC.ApiGetChat(info.chatType, info.apiId, null, null, ChatPagination.Around(entry.itemId, 0)),
        log = false
      )
      if (r is StarredAPI.Result && r.res is StarredCR.ApiChat) {
        val item = r.res.chat.chatItems.firstOrNull { it.id == entry.itemId }
        return if (item != null && r.res.chat.id == chat.id) Lookup.Found(item) else Lookup.Gone
      }
      val e = (r as? StarredAPI.Error)?.err
      if (e is ChatError.ChatErrorStore && e.storeError is StoreError.ChatItemNotFound) return Lookup.Gone
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // The caller shows a short message instead of a database error.
    }
    return Lookup.Unavailable(shown)
  }

  suspend fun load(chat: Chat, entries: List<StarredEntry>): Map<Long, ChatItem> {
    val memory = KeylineContactMedia.inMemory(chat)
    // Prefer the database: a chat-list preview can still say a file is downloading after it has arrived.
    val found = loadFresh(entries, memory) { p -> fetch(chat, p) }
    lastLoaded[KeylineContactMedia.cacheKey(chat)] = found
    return found
  }

  suspend fun loadFresh(
    entries: List<StarredEntry>,
    inMemory: List<ChatItem>,
    fetch: suspend (ChatPagination) -> List<ChatItem>,
  ): Map<Long, ChatItem> {
    val wanted = entries.map { it.itemId }.toSet()
    if (wanted.isEmpty()) return emptyMap()
    val found = HashMap<Long, ChatItem>()
    fun take(list: List<ChatItem>) = list.forEach { if (it.id in wanted) found[it.id] = it }
    take(inMemory)
    val recent = fetch(ChatPagination.Last(KeylineContactMedia.PAGE))
    take(recent)
    val fromDb = recent.map { it.id }.toSet()
    wanted.filter { id ->
      id !in fromDb && (found[id] == null || found[id]?.file?.loaded == false)
    }.take(MAX_LOOKUPS).forEach { id ->
      take(fetch(ChatPagination.Around(id, 1)))
    }
    return found
  }
}

data class KeylineStarredRowData(
  val sender: String,
  val preview: String,
  val date: String?,
  val notice: String?,
)

sealed class KeylineStarredAction {
  object ViewPhoto: KeylineStarredAction()
  object OpenChat: KeylineStarredAction()
  data class Notice(val message: String): KeylineStarredAction()
}

object KeylineStarredDisplay {
  private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")
  private val videoExtensions = setOf("mp4", "mov", "m4v", "webm", "mkv", "3gp")

  fun deleted(ci: ChatItem): Boolean = ci.isDeletedContent || ci.meta.itemDeleted != null

  private fun extension(ci: ChatItem): String =
    (ci.file?.fileName ?: "").substringAfterLast('.', "").lowercase()

  /** A photo sent as a file is still a photo. */
  fun isPhoto(ci: ChatItem): Boolean =
    ci.content.msgContent is MsgContent.MCImage ||
      (ci.content.msgContent is MsgContent.MCFile && extension(ci) in imageExtensions)

  fun isVideo(ci: ChatItem): Boolean =
    ci.content.msgContent is MsgContent.MCVideo ||
      (ci.content.msgContent is MsgContent.MCFile && extension(ci) in videoExtensions)

  fun pending(ci: ChatItem): Boolean = when (ci.file?.fileStatus) {
    is CIFileStatus.RcvInvitation, is CIFileStatus.RcvAccepted, is CIFileStatus.RcvTransfer -> true
    else -> false
  }

  fun missingText(ci: ChatItem): String = when {
    isPhoto(ci) -> "Photo no longer on this phone."
    isVideo(ci) -> "Video no longer on this phone."
    ci.content.msgContent is MsgContent.MCVoice -> "Voice message no longer on this phone."
    else -> "File no longer on this phone."
  }

  fun hasAttachment(ci: ChatItem): Boolean =
    ci.file != null || ci.content.msgContent is MsgContent.MCImage ||
      ci.content.msgContent is MsgContent.MCVideo || ci.content.msgContent is MsgContent.MCFile ||
      ci.content.msgContent is MsgContent.MCVoice

  fun fileOnPhone(ci: ChatItem): Boolean = try {
    getLoadedFilePath(ci.file) != null
  } catch (_: Exception) {
    false
  }

  fun sender(chat: Chat, ci: ChatItem?): String {
    val chatName = chat.chatInfo.displayName.ifBlank { chat.chatInfo.chatViewName }
    if (ci == null) return chatName
    val sender = when {
      ci.chatDir.sent -> "You"
      ci.chatDir is CIDirection.GroupRcv -> ci.memberDisplayName?.takeIf { it.isNotBlank() } ?: chatName
      else -> chatName
    }
    return if (sender == chatName || chatName.isBlank()) sender else "$sender · $chatName"
  }

  fun row(chat: Chat, entry: StarredEntry, ci: ChatItem?): KeylineStarredRowData {
    if (ci == null) {
      return KeylineStarredRowData(sender(chat, null), entry.preview.ifBlank { "Starred message" }, null, null)
    }
    val date = localDate(ci.meta.itemTs)
    if (deleted(ci)) return KeylineStarredRowData(sender(chat, ci), "Message deleted", date, null)
    if (ci.isViewOnceLocked()) {
      return KeylineStarredRowData(sender(chat, ci), ci.viewOnceLabel(), date, null)
    }
    val caption = ci.content.text.trim()
    val fileName = ci.file?.fileName?.takeIf { it.isNotBlank() }
    val preview = when (val mc = ci.content.msgContent) {
      is MsgContent.MCImage -> caption.ifBlank { "Photo" }
      is MsgContent.MCVideo -> caption.ifBlank { "Video" }
      is MsgContent.MCVoice -> caption.ifBlank { "Voice message · " + durationText(mc.duration) }
      is MsgContent.MCFile -> caption.ifBlank { fileName ?: "File" }
      else -> KeylineStarred.previewOf(ci).ifBlank { "Starred message" }
    }
    val notice = when {
      !hasAttachment(ci) -> null
      pending(ci) -> "Not downloaded yet"
      !fileOnPhone(ci) -> missingText(ci)
      else -> null
    }
    return KeylineStarredRowData(sender(chat, ci), preview, date, notice)
  }

  fun action(ci: ChatItem): KeylineStarredAction {
    if (deleted(ci)) return KeylineStarredAction.Notice("Message deleted.")
    if (ci.isViewOnceLocked()) return KeylineStarredAction.OpenChat
    if (hasAttachment(ci) && !fileOnPhone(ci)) {
      return if (pending(ci)) KeylineStarredAction.OpenChat else KeylineStarredAction.Notice(missingText(ci))
    }
    return if (isPhoto(ci)) KeylineStarredAction.ViewPhoto else KeylineStarredAction.OpenChat
  }

  /** The existing viewer only shows image and video messages; adapt media sent as a file for viewing only. */
  fun viewerItem(ci: ChatItem): ChatItem =
    if (ci.content.msgContent is MsgContent.MCFile && isPhoto(ci)) {
      ci.copy(content = CIContent.RcvMsgContent(MsgContent.MCImage(ci.content.text, "")))
    } else if (ci.content.msgContent is MsgContent.MCFile && isVideo(ci)) {
      ci.copy(content = CIContent.RcvMsgContent(MsgContent.MCVideo(ci.content.text, "", 0)))
    } else ci

  suspend fun thumbnail(ci: ChatItem): ImageBitmap? {
    if (deleted(ci) || ci.isViewOnceLocked()) return null
    if (!isPhoto(ci) && !isVideo(ci)) return null
    try {
      loadKeylineMediaThumb(viewerItem(ci))?.let { return it }
      // Decrypt in memory through the existing image loader when an encrypted photo has no preview.
      if (isPhoto(ci) && ci.file?.fileSource?.cryptoArgs != null && fileOnPhone(ci)) {
        return getLoadedImage(ci.file)?.first
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
    }
    return null
  }
}

/** Tests replace chat navigation because there is no chat core under Robolectric. */
object KeylineStarredNavigation {
  var openForTest: (suspend (Chat, Long) -> Boolean)? = null

  suspend fun open(chat: Chat, itemId: Long): Boolean {
    openForTest?.let { return it(chat, itemId) }
    if (chatModel.chatRunning.value != true) return false
    withContext(Dispatchers.Main) { chatModel.openAroundItemId.value = null }
    openChat(secondaryChatsCtx = null, rhId = chat.remoteHostId, chatType = chat.chatInfo.chatType,
      apiId = chat.chatInfo.apiId, openAroundItemId = itemId)
    return chatModel.chatId.value == chat.id &&
      chatModel.chatsContext.chatItems.value.any { it.id == itemId }
  }
}

@Composable
fun KeylineStarredMessagesView(chat: Chat) {
  KeylineStarred.revision
  val entries = KeylineStarred.entries(chat.id)
  val entryKey = entries.map { it.itemId }
  var items by remember(chat.id) { mutableStateOf(KeylineStarredItems.cached(chat) ?: KeylineContactMedia.inMemory(chat).associateBy { it.id }) }
  val scope = rememberCoroutineScope()
  var busy by remember(chat.id) { mutableStateOf(false) }
  var notice by remember(chat.id) { mutableStateOf<Pair<Long, String>?>(null) }
  val currentChat = chatModel.getChat(chat.id)?.takeIf { it.remoteHostId == chat.remoteHostId } ?: chat

  LaunchedEffect(chat.id, entryKey, chatModel.chatRunning.value) {
    if (entries.isNotEmpty()) items = withContext(Dispatchers.IO) { KeylineStarredItems.load(chat, entries) }
  }

  fun onTap(entry: StarredEntry) {
    if (busy) return
    busy = true
    notice = null
    val scopeKey = KeylineContactMedia.cacheKey(chat)
    scope.launch {
      try {
        val lookup = withContext(Dispatchers.IO) { KeylineStarredItems.current(chat, entry, items[entry.itemId]) }
        if (scopeKey != KeylineContactMedia.cacheKey(chat)) return@launch
        val ci = when (lookup) {
          is KeylineStarredItems.Lookup.Found -> lookup.item
          is KeylineStarredItems.Lookup.Gone -> null
          is KeylineStarredItems.Lookup.Unavailable -> lookup.fallback
        }
        if (ci == null) {
          notice = entry.itemId to if (lookup is KeylineStarredItems.Lookup.Gone)
            "Message no longer on this phone." else "Can't open this now. Try again."
          return@launch
        }
        items = items + (entry.itemId to ci)
        when (val action = withContext(Dispatchers.IO) { KeylineStarredDisplay.action(ci) }) {
          is KeylineStarredAction.Notice -> notice = entry.itemId to action.message
          is KeylineStarredAction.ViewPhoto -> {
            val view = KeylineStarredDisplay.viewerItem(ci)
            val decoded = withContext(Dispatchers.IO) { getLoadedImage(view.file) }
            if (scopeKey != KeylineContactMedia.cacheKey(chat)) return@launch
            if (decoded == null) {
              notice = entry.itemId to if (KeylineStarredDisplay.fileOnPhone(ci))
                "Can't open this photo." else "Photo no longer on this phone."
            } else {
              ModalManager.fullscreen.showCustomModal(animated = false) { close ->
                ImageFullScreenView({ providerForGallery(listOf(view), view.id, chat) {} }, close) { item, show ->
                  KeylineMediaActionItems(if (item.id == ci.id) ci else item, chat, show)
                }
              }
            }
          }
          is KeylineStarredAction.OpenChat -> {
            val opened = if (lookup is KeylineStarredItems.Lookup.Unavailable && KeylineStarredNavigation.openForTest == null) {
              false
            } else {
              withContext(Dispatchers.IO) { KeylineStarredNavigation.open(chat, ci.id) }
            }
            if (opened) {
              ModalManager.closeAllModalsEverywhere()
            } else {
              notice = entry.itemId to "Can't open this message. Try again."
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        notice = entry.itemId to "Can't open this message. Try again."
      } finally {
        busy = false
      }
    }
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
          key(e.chatId, e.itemId) {
            val ci = items[e.itemId]
            val row = KeylineStarredDisplay.row(currentChat, e, ci)
            SectionItemView({ onTap(e) }) {
              Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("kl-starred-" + e.itemId),
                verticalAlignment = Alignment.CenterVertically
              ) {
                KeylineStarredThumb(e.itemId, ci)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                  val rowTextColor = MaterialTheme.colors.onSurface
                  val rowSecondaryColor = if (MaterialTheme.colors.isLight) MessagePreviewLight else MaterialTheme.colors.secondary
                  if (row.sender.isNotBlank()) {
                    Text(row.sender, maxLines = 1, overflow = TextOverflow.Ellipsis,
                      color = rowTextColor, style = MaterialTheme.typography.subtitle2)
                  }
                  Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis, color = rowTextColor)
                  row.date?.let {
                    Text(it, color = rowSecondaryColor, style = MaterialTheme.typography.caption,
                      maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                  val message = if (notice?.first == e.itemId) notice?.second else row.notice
                  if (message != null) {
                    Text(message, color = rowSecondaryColor, style = MaterialTheme.typography.body2)
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun KeylineStarredThumb(id: Long, ci: ChatItem?) {
  val hidden = ci == null || KeylineStarredDisplay.deleted(ci) || ci.isViewOnceLocked()
  val media = !hidden && ci != null && (KeylineStarredDisplay.isPhoto(ci) || KeylineStarredDisplay.isVideo(ci))
  var bmp by remember(id, ci, hidden) {
    mutableStateOf<ImageBitmap?>(
      if (media && ci != null) decodeKeylinePreviewBitmap(ci.keylineMediaPreview()) else null
    )
  }
  LaunchedEffect(id, ci, hidden) {
    if (media && ci != null) {
      val loaded = withContext(Dispatchers.IO) { KeylineStarredDisplay.thumbnail(ci) }
      if (loaded != null) bmp = loaded
    }
  }
  val blurRadius = ChatController.appPrefs.privacyMediaBlurRadius.state.value
  val currentBmp = if (!hidden) bmp else null
  val shown = remember(currentBmp, blurRadius) {
    if (currentBmp != null && blurRadius > 0) keylineBlurredThumb(currentBmp, blurRadius) else currentBmp
  }

  Box(Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).testTag("kl-starred-thumb-$id"),
    contentAlignment = Alignment.Center) {
    if (shown != null && ci != null) {
      Image(shown, if (KeylineStarredDisplay.isVideo(ci)) "Video" else "Photo",
        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      if (KeylineStarredDisplay.isVideo(ci)) {
        Icon(painterResource(MR.images.ic_play_arrow_filled), null,
          modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(20.dp),
          tint = Color.White)
      }
    } else {
      val icon = when {
        ci?.isViewOnceLocked() == true -> MR.images.ic_lock
        ci != null && KeylineStarredDisplay.isPhoto(ci) -> MR.images.ic_photo_library
        ci != null && KeylineStarredDisplay.isVideo(ci) -> MR.images.ic_videocam
        ci?.content?.msgContent is MsgContent.MCVoice -> MR.images.ic_mic
        ci?.content?.msgContent is MsgContent.MCFile -> MR.images.ic_draft_filled
        else -> MR.images.ic_chat_bubble
      }
      Icon(painterResource(icon), null, Modifier.size(28.dp), tint = MaterialTheme.colors.secondary)
    }
  }
}
