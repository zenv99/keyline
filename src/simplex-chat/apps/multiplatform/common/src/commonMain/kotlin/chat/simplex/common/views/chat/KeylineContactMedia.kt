package chat.simplex.common.views.chat

import chat.simplex.common.model.*
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import chat.simplex.common.platform.chatModel

/**
 * 2.2.6: the contact screen's "Media, links and docs" list comes from the chat database, not from memory.
 *
 * Before 2.2.6 the list was built from `chat.chatItems` of the chat-list entry. The chat list only ever
 * holds ONE preview item per chat (the core's /_get chats returns the last item, and ChatModel.addChatItem
 * replaces it with each new message). So after any app restart, and an update always restarts the app,
 * the list showed at most the last message, and nothing once that message wasn't a photo or video.
 * The files and the messages were never deleted: they stay in app_files and in the database.
 */
data class KeylineContactMediaSets(
  val media: List<ChatItem>,
  val links: List<ChatItem>,
  val docs: List<ChatItem>,
)

object KeylineContactMedia {
  /** Most recent items read per content type. The thumbnail row shows 24; the full screen shows all of these. */
  const val PAGE = 500

  /** Newest first, one entry per chat item id. */
  fun merge(vararg lists: List<ChatItem>): List<ChatItem> =
    lists.asList().flatten().distinctBy { it.id }.sortedByDescending { it.meta.itemTs }

  /**
   * Builds the three lists from what the database returns ([fetch] per content tag, null = all items)
   * plus anything already in memory ([inMemory]: the chat-list preview and the open chat's loaded items).
   */
  suspend fun collect(
    inMemory: List<ChatItem>,
    fetch: suspend (MsgContentTag?) -> List<ChatItem>,
  ): KeylineContactMediaSets {
    val images = fetch(MsgContentTag.Image)
    val videos = fetch(MsgContentTag.Video)
    val files = fetch(MsgContentTag.File)
    val linkPreviews = fetch(MsgContentTag.Link)
    val recent = fetch(null)
    return KeylineContactMediaSets(
      media = merge(images, videos, recent, inMemory).filter { it.isKeylineMedia() },
      links = merge(linkPreviews, recent, inMemory).filter { it.isKeylineLink() },
      docs = merge(files, recent, inMemory).filter { it.isKeylineDoc() },
    )
  }

  /** In-memory lists only (first frame, before the database answers). */
  fun fromMemory(inMemory: List<ChatItem>): KeylineContactMediaSets {
    val all = merge(inMemory)
    return KeylineContactMediaSets(
      media = all.filter { it.isKeylineMedia() },
      links = all.filter { it.isKeylineLink() },
      docs = all.filter { it.isKeylineDoc() },
    )
  }

  /** Items already in memory for this chat: the chat-list preview, plus the open chat's loaded page. */
  fun inMemory(chat: Chat): List<ChatItem> {
    val listPreview = (chatModel.getChat(chat.id) ?: chat).chatItems
    val open = if (chatModel.chatId.value == chat.id) chatModel.chatsContext.chatItems.value.toList() else emptyList()
    return listPreview + open
  }

  /** Reads one content type for this chat from the database. Quiet: no alert on failure (the in-memory list stays). */
  suspend fun fetchFromDb(chat: Chat, tag: MsgContentTag?): List<ChatItem> =
    fetchAllPages(PAGE) { pg -> fetchPage(chat, tag, pg) }

  /**
   * 2.2.50: reads every item of one content type, not only the [page] most recent. Starts with the newest page and
   * keeps reading older pages until a short page comes back, so the media count and total size include all media.
   */
  suspend fun fetchAllPages(page: Int, fetch: suspend (ChatPagination) -> List<ChatItem>): List<ChatItem> {
    val all = LinkedHashMap<Long, ChatItem>()
    var current = fetch(ChatPagination.Last(page))
    current.forEach { all[it.id] = it }
    var rounds = 0
    while (current.size >= page && rounds < 2000) {
      val oldest = current.minByOrNull { it.id } ?: break
      val older = fetch(ChatPagination.Before(oldest.id, page))
      val before = all.size
      older.forEach { all[it.id] = it }
      if (older.size < page || all.size == before) break
      current = older
      rounds++
    }
    return all.values.toList()
  }

  /** One page of this chat's items from the database (any pagination). Quiet: no alert on failure. */
  suspend fun fetchPage(chat: Chat, tag: MsgContentTag?, pagination: ChatPagination): List<ChatItem> {
    val info = chat.chatInfo
    if (info !is ChatInfo.Direct && info !is ChatInfo.Group) return emptyList()
    if (chatModel.chatRunning.value != true) return emptyList() // core not started: keep the in-memory list, reload when it runs
    return try {
      val r = chatModel.controller.sendCmd(
        chat.remoteHostId,
        CC.ApiGetChat(info.chatType, info.apiId, null, tag, pagination),
        log = false
      )
      if (r is API.Result && r.res is CR.ApiChat) r.res.chat.chatItems else emptyList()
    } catch (e: Throwable) {
      Log.e(TAG, "KeylineContactMedia.fetchPage: ${e.message}")
      emptyList()
    }
  }

  /** Tests and renders only: stands in for the chat database (there is no chat core under Robolectric). */
  var dbFetchForTest: (suspend (Chat, MsgContentTag?) -> List<ChatItem>)? = null

  /** Profile- and host-scoped key, so two profiles' "@1" never share a cached list. */
  fun cacheKey(chat: Chat): String = "${chat.remoteHostId}/${chatModel.currentUser.value?.userId}/${chat.id}"

  private val lastLoaded = java.util.concurrent.ConcurrentHashMap<String, KeylineContactMediaSets>()

  /** The last database list for this chat in this session (shown at once on reopen, then refreshed). */
  fun cached(chat: Chat): KeylineContactMediaSets? = lastLoaded[cacheKey(chat)]

  suspend fun load(chat: Chat): KeylineContactMediaSets =
    collect(inMemory(chat)) { tag -> dbFetchForTest?.invoke(chat, tag) ?: fetchFromDb(chat, tag) }
      .also { lastLoaded[cacheKey(chat)] = it }
}
