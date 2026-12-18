package chat.simplex.common.views.chat

import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.AlertManager
import chat.simplex.common.views.helpers.withBGApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * KeyLine view-once media (existing timed-message protocol, no new crypto).
 *
 * Send picker: nothing selected = normal send; "View once" = visible until the
 * fullscreen viewer is closed, then delete on this phone; "5 seconds" = deleted 5s after
 * the recipient opens it (timer starts only on that tap, not when the chat opens).
 *
 * View once is sent with a 12-hour fallback TTL ([FALLBACK_TTL_SECONDS]) that starts
 * on open. If the viewer is never closed (process killed, crash), the protocol still
 * deletes the media 12 hours after it was opened.
 *
 * "5 seconds" is also sent with a long fallback TTL ([FIVE_WIRE_TTL_SECONDS]), not a
 * 5-second wire TTL: the core starts the sender's timer at send time, and a 5-second
 * wire TTL can delete the file during the first upload. The 5-second clock is enforced
 * in the client after the recipient opens the item.
 *
 * FLAG_SECURE applies to both View once and 5 seconds. Locked placeholders never
 * draw the thumbnail, on the sender or the receiver, so Recents cannot show the content.
 * Normal gallery items must not set FLAG_SECURE (PC-109).
 */
enum class MediaSendOption(val ttl: Int?, val label: String) {
  VIEW_ONCE(KeylineViewOnce.FALLBACK_TTL_SECONDS, "View once"),
  FIVE(KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, "5 seconds");

  companion object {
    fun fromTtl(ttl: Int?): MediaSendOption? = entries.firstOrNull { it.ttl == ttl }
      ?: if (ttl == KeylineViewOnce.FIVE_SECONDS) FIVE else null
  }
}

fun isProtectedMediaTtl(ttl: Int?): Boolean =
  ttl == KeylineViewOnce.FIVE_SECONDS ||
    ttl == KeylineViewOnce.FIVE_WIRE_TTL_SECONDS ||
    ttl == KeylineViewOnce.FALLBACK_TTL_SECONDS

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

fun ChatItem.isFiveSecondViewOnce(): Boolean {
  val timed = meta.itemTimed ?: return false
  if (timed.ttl != KeylineViewOnce.FIVE_SECONDS && timed.ttl != KeylineViewOnce.FIVE_WIRE_TTL_SECONDS) return false
  val mc = content.msgContent ?: return false
  return mc is MsgContent.MCImage || mc is MsgContent.MCVideo
}

/** Received, not yet opened: skip auto-read, allow a single open. */
fun ChatItem.isPendingViewOnceMedia(): Boolean {
  if (!isProtectedTimedMedia()) return false
  if (meta.itemTimed?.deleteAt != null) return false
  return isRcvNew
}

/** Hide the thumbnail everywhere (chat, list, profile, notifications). */
fun ChatItem.isViewOnceLocked(): Boolean = isProtectedTimedMedia()

fun ChatItem.isViewOnceOpenedState(): Boolean {
  if (!isViewOnceLocked() || isPendingViewOnceMedia()) return false
  // 2.2.21: on the sender side, SndRcvd is only the delivery receipt, so it never means "opened".
  // SimpleX has no read receipt; the sender learns of an open only from a KeyLine seen signal, when those are on.
  return when (chatDir) {
    is CIDirection.DirectRcv, is CIDirection.GroupRcv -> true
    else -> KeylineSeen.isSeen(meta.itemSharedMsgId)
  }
}

/** 2.2.21: short status on the locked placeholder. Sender before the recipient opens: "View once · Sent" / "5 seconds · Sent". */
fun ChatItem.viewOnceLabel(): String {
  val kind = if (isFiveSecondViewOnce()) "5 seconds" else "View once"
  val sent = when (chatDir) { is CIDirection.DirectSnd, is CIDirection.GroupSnd -> true; else -> false }
  return when {
    isViewOnceOpenedState() -> "Opened"
    sent && !isPendingViewOnceMedia() -> "$kind · Sent"
    else -> kind
  }
}

private fun ChatItem.isReceived(): Boolean = when (chatDir) {
  is CIDirection.DirectRcv, is CIDirection.GroupRcv -> true
  else -> false
}

object KeylineViewOnce {
  const val FIVE_SECONDS = 5
  /** Fallback if the viewer is never closed: 12 hours after open. */
  const val FALLBACK_TTL_SECONDS = 43200
  /**
   * Wire TTL for the "5 seconds" option. Distinct from [FALLBACK_TTL_SECONDS] so
   * the client can tell the two options apart, and long enough that the core's
   * sender-side timer (which starts at send) cannot delete the file mid-upload.
   */
  const val FIVE_WIRE_TTL_SECONDS = 43205

  private val deleteOnClose = ConcurrentHashMap.newKeySet<Pair<String, Long>>()
  private val fiveSecondScheduled = ConcurrentHashMap.newKeySet<Pair<String, Long>>()
  private val senderWiped = ConcurrentHashMap.newKeySet<Pair<String, Long>>()

  fun shouldSecureViewer(item: ChatItem?): Boolean = item?.isProtectedTimedMedia() == true

  fun shouldSecureViewer(ttl: Int?): Boolean = isProtectedMediaTtl(ttl)

  /**
   * What a tap on the locked View-once / 5-second placeholder should do.
   * The placeholder used to only call [markOpened], so the receiver saw the
   * item arrive but could not open it, and a second tap was disabled.
   */
  enum class TapAction {
    OPEN_VIEWER,
    START_RECEIVE,
    WAIT_FOR_FILE,
    SHOW_WAIT_NOTICE,
    FILE_ERROR,
    PROHIBITED,
    IGNORE
  }

  fun decideTap(file: CIFile?): TapAction {
    if (file == null) return TapAction.IGNORE
    if (file.fileProhibited != null &&
      (file.fileStatus is CIFileStatus.RcvInvitation || file.fileStatus is CIFileStatus.RcvAborted)
    ) return TapAction.PROHIBITED
    return when (file.fileStatus) {
      is CIFileStatus.RcvInvitation, is CIFileStatus.RcvAborted -> TapAction.START_RECEIVE
      is CIFileStatus.RcvAccepted -> TapAction.WAIT_FOR_FILE
      is CIFileStatus.RcvTransfer -> TapAction.WAIT_FOR_FILE
      is CIFileStatus.RcvComplete,
      is CIFileStatus.SndStored,
      is CIFileStatus.SndTransfer,
      is CIFileStatus.SndComplete -> TapAction.OPEN_VIEWER
      is CIFileStatus.RcvError,
      is CIFileStatus.RcvWarning,
      is CIFileStatus.SndError,
      is CIFileStatus.SndWarning -> TapAction.FILE_ERROR
      else -> if (file.loaded) TapAction.OPEN_VIEWER else TapAction.IGNORE
    }
  }

  /**
   * Apply [decideTap]. [openViewer] must show the fullscreen viewer and only
   * then call [markOpened]. Receive/wait paths must not mark the item opened,
   * so the 5-second timer does not start before the file can be seen.
   */
  fun applyTap(
    file: CIFile?,
    alreadyOpened: Boolean,
    openViewer: () -> Unit,
    startReceive: (Long) -> Unit,
    waitForFile: (Long) -> Unit,
    showWaitNotice: (CIFile) -> Unit,
    showError: (CIFile) -> Unit,
    showProhibited: (CIFile) -> Unit,
  ) {
    if (alreadyOpened) return
    when (decideTap(file)) {
      TapAction.OPEN_VIEWER -> openViewer()
      TapAction.START_RECEIVE -> startReceive(file!!.fileId)
      TapAction.WAIT_FOR_FILE -> waitForFile(file!!.fileId)
      TapAction.SHOW_WAIT_NOTICE -> {
        waitForFile(file!!.fileId)
        showWaitNotice(file)
      }
      TapAction.FILE_ERROR -> showError(file!!)
      TapAction.PROHIBITED -> showProhibited(file!!)
      TapAction.IGNORE -> {}
    }
  }


  // 2.2.22: view-once media over 1 MB (every video) waits for a tap, then downloads. While it downloads the locked card
  // shows "Downloading…" (with % when known) instead of looking dead.
  const val DOWNLOADING = "Downloading…"

  /** True while a received view-once file is accepted or transferring. */
  fun isDownloading(file: CIFile?): Boolean =
    file?.fileStatus is CIFileStatus.RcvAccepted || file?.fileStatus is CIFileStatus.RcvTransfer

  /** 0..100 while transferring with a known total, else null (accepted, not started: spinner only). */
  fun downloadPercent(file: CIFile?): Int? {
    val st = file?.fileStatus as? CIFileStatus.RcvTransfer ?: return null
    if (st.rcvTotal <= 0) return null
    return ((st.rcvProgress * 100) / st.rcvTotal).toInt().coerceIn(0, 100)
  }

  /** "Downloading…" or "Downloading… 42%"; null when the file is not on its way. */
  fun downloadLabel(file: CIFile?): String? {
    if (!isDownloading(file)) return null
    val pct = downloadPercent(file)
    return if (pct == null) DOWNLOADING else "$DOWNLOADING $pct%"
  }

  /** 2.2.22: what the recipient's locked card says: the download state while the file arrives, else [base]. */
  fun cardLabel(file: CIFile?, base: String, opened: Boolean): String =
    if (opened) base else downloadLabel(file) ?: base

  fun readableIds(items: List<ChatItem>): List<Long> =
    items.filter { it.isRcvNew && !it.isPendingViewOnceMedia() }.map { it.id }

  fun hasPending(items: List<ChatItem>): Boolean = items.any { it.isPendingViewOnceMedia() }

  fun markOpened(chat: Chat, item: ChatItem) {
    if (!item.isPendingViewOnceMedia()) return
    if (item.isReceived() && chat.id.startsWith("@")) KeylineSeen.onViewOnceOpened(chat.remoteHostId, chat.id, item.meta.itemSharedMsgId)
    if (item.isViewOnceUntilClose() && item.isReceived()) {
      deleteOnClose.add(chat.id to item.id)
    }
    if (item.isFiveSecondViewOnce() && item.isReceived()) {
      scheduleFiveSecondDelete(chat, item)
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
    deleteItemsForMe(chat, ids)
  }

  /**
   * When the recipient opens a sent View-once / 5-second item, the sender must not
   * keep a re-viewable file. The bubble stays as an "Opened" placeholder.
   */
  fun onSentItemUpdated(chatId: String, item: ChatItem) {
    if (!item.isProtectedTimedMedia()) return
    when (item.chatDir) {
      is CIDirection.DirectSnd, is CIDirection.GroupSnd -> {}
      else -> return
    }
    // Sender deleteAt is set at send time for the long fallback TTL — that is not "opened".
    // 2.2.21: SndRcvd is the delivery receipt, not an open. Never wipe on delivery; wipe only once the recipient
    // has opened it, which the sender only knows from a KeyLine seen signal (sent when the recipient opens it).
    if (!KeylineSeen.isSeen(item.meta.itemSharedMsgId)) return
    val key = chatId to item.id
    if (!senderWiped.add(key)) return
    wipeLoadedFile(item)
    if (item.isFiveSecondViewOnce()) {
      val chat = chatModel.getChat(chatId) ?: return
      scheduleFiveSecondDelete(chat, item)
    }
  }

  /**
   * Enable disappearing messages on this contact, then confirm the feature is on
   * for both sides so a per-message TTL is not silently dropped by the core.
   */
  suspend fun ensureTimedMessagesAllowed(chat: Chat): Boolean {
    if (chat.chatInfo.featureEnabled(ChatFeature.TimedMessages)) return true
    val contact = (chat.chatInfo as? ChatInfo.Direct)?.contact ?: return chat.chatInfo.featureEnabled(ChatFeature.TimedMessages)
    chatModel.controller.allowFeatureToContact(chat.remoteHostId, contact, ChatFeature.TimedMessages)
    repeat(8) {
      val enabled = chatModel.getChat(chat.id)?.chatInfo?.featureEnabled(ChatFeature.TimedMessages) == true
      if (enabled) return true
      delay(250)
    }
    return chatModel.getChat(chat.id)?.chatInfo?.featureEnabled(ChatFeature.TimedMessages) == true
  }

  fun showTimedMessagesUnavailable() {
    AlertManager.shared.showAlertMsg(
      title = "Couldn't send as View once",
      text = "Disappearing messages are not available with this contact yet. Try again in a moment."
    )
  }

  private fun scheduleFiveSecondDelete(chat: Chat, item: ChatItem) {
    val key = chat.id to item.id
    if (!fiveSecondScheduled.add(key)) return
    withBGApi {
      delay(FIVE_SECONDS * 1000L)
      fiveSecondScheduled.remove(key)
      deleteItemsForMe(chat, listOf(item.id))
    }
  }

  private fun deleteItemsForMe(chat: Chat, ids: List<Long>) {
    if (ids.isEmpty()) return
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
        Log.e(TAG, "KeylineViewOnce.deleteItemsForMe: apiDeleteChatItems failed")
        return@withBGApi
      }
      withContext(Dispatchers.Main) {
        for (di in deleted) {
          wipeLoadedFile(di.deletedChatItem.chatItem)
          val toChatItem = di.toChatItem?.chatItem
          if (toChatItem != null) chatModel.chatsContext.upsertChatItem(rh, info, toChatItem)
          else chatModel.chatsContext.removeChatItem(rh, info, di.deletedChatItem.chatItem)
        }
        deleted.lastOrNull()?.deletedChatItem?.chatInfo?.let { chatModel.chatsContext.updateChatInfo(rh, it) }
      }
    }
  }

  private fun wipeLoadedFile(item: ChatItem) {
    try {
      val path = getLoadedFilePath(item.file) ?: return
      File(path).delete()
    } catch (_: Exception) {}
  }

  fun resetForTest() {
    deleteOnClose.clear()
    fiveSecondScheduled.clear()
    senderWiped.clear()
  }

  fun queuedDeleteOnCloseForTest(chatId: String, itemId: Long) {
    deleteOnClose.add(chatId to itemId)
  }

  fun queuedDeleteCountForTest(): Int = deleteOnClose.size
}
