package chat.simplex.common.views.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.PcBranding
import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.withBGApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * KeyLine 2.2.10 seen receipts (green ticks).
 *
 * Upstream SimpleX has delivery receipts only. A KeyLine "seen" signal is one ordinary E2E chat message whose
 * content is the core's catch-all MCUnknown type `keyline.seen` (no new crypto, no core change):
 *   { "type": "keyline.seen", "text": "", "v": 1, "ids": ["<itemSharedMsgId>", ...] }
 * KeyLine hides these items (never shown or notified) and deletes them locally.
 *
 * Interop: a stock SimpleX or older KeyLine app would show an unknown-format bubble, so we only ever send it to a
 * contact whose profile bio carries the invisible capability [MARK] (added only by KeyLine 2.2.10+). We add our
 * own mark while any contact is Trusted or "Seen ticks for everyone" is on.
 * Sending rule: (contact is Trusted || global setting on) && contact has the mark. Direct chats only.
 */
object KeylineSeen {
  const val TYPE = "keyline.seen"
  /** Zero-width capability mark: invisible separator + ZWSP + ZWNJ + ZWJ + invisible separator. No letters or digits. */
  const val MARK = "\u2063\u200B\u200C\u200D\u2063"
  private const val MAX_IDS_PER_SIGNAL = 100
  private const val MAX_STORED = 5000

  // ---- pure helpers (unit-tested) ----
  fun hasMark(bio: String?): Boolean = bio?.contains(MARK) == true
  fun withMark(bio: String?): String = if (hasMark(bio)) bio!! else (bio ?: "") + MARK
  fun stripMark(bio: String?): String? = bio?.replace(MARK, "")
  fun shouldSend(trusted: Boolean, everyone: Boolean, peerHasMark: Boolean): Boolean = (trusted || everyone) && peerHasMark
  fun wantMark(anyTrusted: Boolean, everyone: Boolean): Boolean = anyTrusted || everyone
  /** What to store in our bio: [typed] (mark removed) plus the mark only while [want]. Empty -> null, so no blank bio line. */
  fun bioFor(typed: String?, want: Boolean): String? {
    val clean = (stripMark(typed) ?: "").trim()
    val out = if (want) withMark(clean) else clean
    return out.ifEmpty { null }
  }
  /** Null = nothing to change; otherwise the new bio (possibly null = empty) that makes the mark match [want]. */
  fun bioChange(current: String?, want: Boolean): Pair<String?, Boolean> =
    if (want == hasMark(current)) current to false else bioFor(current, want) to true

  fun encode(ids: List<String>): JsonObject = buildJsonObject {
    put("type", TYPE)
    put("text", "")
    put("v", 1)
    putJsonArray("ids") { ids.forEach { add(it) } }
  }

  fun content(ids: List<String>): MsgContent.MCUnknown = MsgContent.MCUnknown(TYPE, "", encode(ids))

  fun isSignalContent(mc: MsgContent?): Boolean = mc is MsgContent.MCUnknown && mc.type == TYPE

  fun decode(mc: MsgContent?): List<String> {
    if (!isSignalContent(mc)) return emptyList()
    val json = (mc as MsgContent.MCUnknown).json as? JsonObject ?: return emptyList()
    val arr = json["ids"] as? JsonArray ?: return emptyList()
    return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> s.isNotEmpty() && s.length <= 64 } }
      .take(MAX_IDS_PER_SIGNAL)
  }

  fun isSignal(ci: ChatItem): Boolean = PcBranding.KEYLINE && isSignalContent(ci.content.msgContent)

  // ---- seen-id store (ids of OUR sent messages the other person has seen) ----
  private val lock = Any()
  private val seen = ConcurrentHashMap.newKeySet<String>()
  private val order = ArrayDeque<String>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set
  /** Received ids we already signalled, so a re-open does not resend. In memory only. */
  private val sentSignals = ConcurrentHashMap.newKeySet<String>()

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_seen_ids.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file; seen.clear(); order.clear(); sentSignals.clear(); loaded = false; revision++
    }
  }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) f.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { if (seen.add(it)) order.addLast(it) }
      loaded = true
    }
  }

  fun isSeen(sharedMsgId: String?): Boolean {
    revision // Compose: recompose ticks when a signal arrives
    if (sharedMsgId == null) return false
    ensureLoaded()
    return seen.contains(sharedMsgId)
  }

  fun markSeen(ids: Collection<String>) {
    if (ids.isEmpty()) return
    ensureLoaded()
    synchronized(lock) {
      var changed = false
      ids.forEach { if (seen.add(it)) { order.addLast(it); changed = true } }
      while (order.size > MAX_STORED) seen.remove(order.removeFirst())
      if (!changed) return
      try {
        val f = file(); f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(order.joinToString("\n"))
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
      } catch (e: Exception) { Log.e(TAG, "KeylineSeen.persist: ${e.message}") }
      revision++
    }
  }

  /** Green double tick for a sent item the contact has seen (delivered or not, since delivery receipts can be off). */
  fun seenTick(status: CIStatus, sharedMsgId: String?): Boolean {
    if (!PcBranding.KEYLINE) return false
    val sentOk = status is CIStatus.SndSent || (status is CIStatus.SndRcvd && status.msgRcptStatus == MsgReceiptStatus.Ok)
    return sentOk && isSeen(sharedMsgId)
  }

  // ---- production hooks ----

  /** Incoming signal (from processReceivedMsg). Never added to the chat, never notified; deleted locally. */
  fun onSignalItem(rh: Long?, cInfo: ChatInfo, ci: ChatItem) {
    if (ci.chatDir is CIDirection.DirectRcv && cInfo is ChatInfo.Direct) markSeen(decode(ci.content.msgContent))
    withBGApi {
      try {
        chatModel.controller.apiDeleteChatItems(rh, cInfo.chatType, cInfo.apiId, null, listOf(ci.id), CIDeleteMode.cidmInternal)
      } catch (e: Exception) { Log.e(TAG, "KeylineSeen.delete: ${e.message}") }
    }
  }

  /** Received direct-chat items were just marked read on screen (ChatModel.markChatItemsRead). */
  fun onRead(rh: Long?, chatId: String, sharedIds: List<String>) {
    if (!PcBranding.KEYLINE || !chatId.startsWith("@")) return
    val ids = sharedIds.filter { it.isNotEmpty() && !sentSignals.contains(it) }
    if (ids.isEmpty()) return
    val contact = (chatModel.getChat(chatId)?.chatInfo as? ChatInfo.Direct)?.contact ?: return
    val everyone = chatModel.controller.appPrefs.keylineSeenReceiptsAll.get()
    val trusted = KeylineTrusted.isTrusted(chatId)
    syncMark(rh)
    if (!shouldSend(trusted, everyone, hasMark(contact.profile.shortDescr))) return
    if (!contact.ready || !contact.active) return
    sentSignals.addAll(ids)
    withBGApi {
      ids.chunked(MAX_IDS_PER_SIGNAL).forEach { chunk ->
        try {
          val sent = chatModel.controller.apiSendMessages(
            rh, ChatType.Direct, contact.contactId, scope = null,
            composedMessages = listOf(ComposedMessage(fileSource = null, quotedItemId = null, msgContent = content(chunk), mentions = emptyMap()))
          )
          val itemIds = sent?.map { it.chatItem.id }.orEmpty()
          // The message is already queued for delivery; remove our local copy so it never shows.
          if (itemIds.isNotEmpty()) chatModel.controller.apiDeleteChatItems(rh, ChatType.Direct, contact.contactId, null, itemIds, CIDeleteMode.cidmInternal)
        } catch (e: Exception) { Log.e(TAG, "KeylineSeen.send: ${e.message}") }
      }
    }
  }

  @Volatile private var markInFlight = false
  /** Make the invisible capability mark in our bio match what we need: present while any contact is Trusted or "Seen ticks for everyone" is on, otherwise removed. */
  fun syncMark(rh: Long?) {
    val user = chatModel.currentUser.value ?: return
    val want = wantMark(KeylineTrusted.anyTrusted(), chatModel.controller.appPrefs.keylineSeenReceiptsAll.get())
    val (bio, changed) = bioChange(user.profile.shortDescr, want)
    if (!changed || markInFlight) return
    markInFlight = true
    withBGApi {
      try {
        val p = user.profile.toProfile()
        val updated = chatModel.controller.apiUpdateProfile(rh ?: user.remoteHostId, p.copy(shortDescr = bio))
        if (updated != null) withContext(Dispatchers.Main) { chatModel.updateCurrentUser(rh ?: user.remoteHostId, updated.first) }
      } catch (e: Exception) { Log.e(TAG, "KeylineSeen.ensureMark: ${e.message}") }
      finally { markInFlight = false }
    }
  }
}
