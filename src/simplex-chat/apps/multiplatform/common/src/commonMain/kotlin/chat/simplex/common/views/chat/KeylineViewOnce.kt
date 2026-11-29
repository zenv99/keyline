package chat.simplex.common.views.chat

import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.withBGApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * KeyLine 2.2.4 view-once media (existing timed-message protocol, no new crypto).
 *
 * Send picker: nothing selected = normal send; "View once" = visible until the
 * fullscreen viewer is closed, then delete-for-me; "5 seconds" = deleted 5s after
 * open (TTL starts when the item is marked read on open).
 *
 * View once is sent with a 12-hour fallback TTL ([FALLBACK_TTL_SECONDS]) that starts
 * on open. If the viewer is never closed (process killed, crash), the protocol still
 * deletes the media 12 hours after it was opened. That 12-hour value is not in the
 * default disappearing-message list (30s / 1 min / 5 min / 10 min / 1 hour / 1 day).
 *
 * FLAG_SECURE applies to both View once and 5 seconds. Locked placeholders never
 * draw the thumbnail, so Recents cannot show the content. Normal gallery items must
 * not set FLAG_SECURE (PC-109).
 */
enum class MediaSendOption(val ttl: Int?, val label: String) {
  VIEW_ONCE(43200, "View once"),
  FIVE(5, "5 seconds");

  companion object {
    fun fromTtl(ttl: Int?): MediaSendOption? = entries.firstOrNull { it.ttl == ttl }
  }
}

fun isProtectedMediaTtl(ttl: Int?): Boolean =
  ttl == KeylineViewOnce.FIVE_SECONDS || ttl == KeylineViewOnce.FALLBACK_TTL_SECONDS

fun ChatItem.isProtectedTimedMedia(): Boolean {
  val timed = meta.itemTimed ?: return false
  if (!isProtectedMediaTtl(timed.ttl)) return false
  val mc = content.msgContent ?: return false
  return mc is MsgContent.MCImage || mc is MsgContent.MCVideo
}

fun ChatItem.isViewOnceUntilClose(): Boolean {
  val timed = meta.itemTimed ?: return false
  if (timed.ttl != KeylineViewOnce.FALLBACK_TTL_SECONDS) return false
  val mc = content.msgContent ?: return false
  return mc is MsgContent.MCImage || mc is MsgContent.MCVideo
}

fun ChatItem.isPendingViewOnceMedia(): Boolean {
  if (!isProtectedTimedMedia()) return false
  if (meta.itemTimed?.deleteAt != null) return false
  return isRcvNew
}

private fun ChatItem.isReceived(): Boolean = when (chatDir) {
  is CIDirection.DirectRcv, is CIDirection.GroupRcv -> true
  else -> false
}

object KeylineViewOnce {
  const val FIVE_SECONDS = 5
  /** Fallback if the viewer is never closed: 12 hours after open. */
  const val FALLBACK_TTL_SECONDS = 43200

  private val deleteOnClose = ConcurrentHashMap.newKeySet<Pair<String, Long>>()

  fun shouldSecureViewer(item: ChatItem?): Boolean = item?.isProtectedTimedMedia() == true

  fun shouldSecureViewer(ttl: Int?): Boolean = isProtectedMediaTtl(ttl)

  fun readableIds(items: List<ChatItem>): List<Long> =
    items.filter { it.isRcvNew && !it.isPendingViewOnceMedia() }.map { it.id }

  fun hasPending(items: List<ChatItem>): Boolean = items.any { it.isPendingViewOnceMedia() }

  fun markOpened(chat: Chat, item: ChatItem) {
    if (!item.isPendingViewOnceMedia()) return
    if (item.isViewOnceUntilClose() && item.isReceived()) {
      deleteOnClose.add(chat.id to item.id)
    }
    val rh = chat.remoteHostId
    val info = chat.chatInfo
    val ids = listOf(item.id)
    withBGApi {
      withContext(Dispatchers.Main) {
        chatModel.chatsContext.markChatItemsRead(rh, info.id, ids)
        val updated = chatModel.controller.apiChatItemsRead(rh, info.chatType, info.apiId, info.groupChatScope(), ids)
        if (updated != null) chatModel.chatsContext.updateChatInfo(rh, updated)
        else Log.e(TAG, "KeylineViewOnce.markOpened: apiChatItemsRead failed")
      }
    }
  }

  /** Delete-for-me any received View-once items opened in this viewer session. */
  fun onViewerClosed(chat: Chat?) {
    if (chat == null) return
    val ids = deleteOnClose.mapNotNull { (chatId, itemId) ->
      if (chatId == chat.id) itemId else null
    }
    if (ids.isEmpty()) return
    ids.forEach { deleteOnClose.remove(chat.id to it) }
    val rh = chat.remoteHostId
    val info = chat.chatInfo
    withBGApi {
      val deleted = chatModel.controller.apiDeleteChatItems(
        rh,
        type = info.chatType,
        id = info.apiId,
        scope = info.groupChatScope(),
        itemIds = ids,
        mode = CIDeleteMode.cidmInternal
      )
      if (deleted == null) {
        Log.e(TAG, "KeylineViewOnce.onViewerClosed: apiDeleteChatItems failed")
        return@withBGApi
      }
      withContext(Dispatchers.Main) {
        for (di in deleted) {
          val toChatItem = di.toChatItem?.chatItem
          if (toChatItem != null) chatModel.chatsContext.upsertChatItem(rh, info, toChatItem)
          else chatModel.chatsContext.removeChatItem(rh, info, di.deletedChatItem.chatItem)
        }
        deleted.lastOrNull()?.deletedChatItem?.chatInfo?.let { chatModel.chatsContext.updateChatInfo(rh, it) }
      }
    }
  }

  fun resetForTest() {
    deleteOnClose.clear()
  }

  fun queuedDeleteOnCloseForTest(chatId: String, itemId: Long) {
    deleteOnClose.add(chatId to itemId)
  }

  fun queuedDeleteCountForTest(): Int = deleteOnClose.size
}
