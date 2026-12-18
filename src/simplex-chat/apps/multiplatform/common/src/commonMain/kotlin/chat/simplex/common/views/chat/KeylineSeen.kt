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
 * KeyLine 2.2.10 seen receipts (green ticks). 2.2.11: private handshake instead of a profile mark.
 *
 * Upstream SimpleX has delivery receipts only. A KeyLine "seen" signal is one ordinary E2E chat message whose
 * content is the core's catch-all MCUnknown type `keyline.seen` (no new crypto, no core change):
 *   { "type": "keyline.seen", "text": "", "v": 1, "ids": ["<itemSharedMsgId>", ...] }
 * KeyLine hides these items (never shown or notified) and deletes them locally.
 *
 * 2.2.10 advertised support with an invisible [MARK] in the profile bio, which every contact received.
 * 2.2.11 never adds it and strips it from our bio. Instead it sends one private "hello" (the same `keyline.seen`
 * message with no ids and "hi": 1) over the normal E2E chat, only to contacts marked Trusted. A 2.2.10 app treats it as
 * an empty seen signal: hidden, deleted, no effect. Any seen message we receive (hello or ticks) proves the contact
 * runs KeyLine 2.2.11+; contacts still on 2.2.10 are recognised by their own old mark.
 * Sending rule: (contact is Trusted || global setting on) && contact is known to run KeyLine. Direct chats only.
 * Nothing is sent to a contact who is not Trusted, except seen ticks when "Seen ticks for everyone" is on.
 */
object KeylineSeen {
  const val TYPE = "keyline.seen"
  /** 2.2.10 zero-width capability mark (never added by 2.2.11; read on 2.2.10 contacts, stripped from our own bio). */
  const val MARK = "\u2063\u200B\u200C\u200D\u2063"
  private const val MAX_IDS_PER_SIGNAL = 100
  private const val MAX_STORED = 5000

  // ---- pure helpers (unit-tested) ----
  fun hasMark(bio: String?): Boolean = bio?.contains(MARK) == true
  /** Test fixture / 2.2.10 format only. 2.2.11 never writes the mark. */
  fun withMark(bio: String?): String = if (hasMark(bio)) bio!! else (bio ?: "") + MARK
  fun stripMark(bio: String?): String? = bio?.replace(MARK, "")
  /** What to store in our bio: [typed] with any old mark removed. Empty -> null, so no blank bio line. */
  fun bioWithoutMark(typed: String?): String? = (stripMark(typed) ?: "").trim().ifEmpty { null }
  /** Our own bio: unchanged when it has no mark, otherwise the bio without it (true = must save). */
  fun bioChange(current: String?): Pair<String?, Boolean> =
    if (!hasMark(current)) current to false else bioWithoutMark(current) to true
  /** Contact runs KeyLine with seen support: it sent us a seen message (2.2.11+), or still carries the 2.2.10 mark. */
  fun peerCapable(knownPeer: Boolean, peerHasOldMark: Boolean): Boolean = knownPeer || peerHasOldMark
  fun shouldSend(trusted: Boolean, everyone: Boolean, peerCapable: Boolean): Boolean = (trusted || everyone) && peerCapable
  /** The hello goes once, only to a Trusted contact. */
  fun shouldHello(trusted: Boolean, helloAlreadySent: Boolean): Boolean = trusted && !helloAlreadySent

  fun encode(ids: List<String>, hello: Boolean = false): JsonObject = buildJsonObject {
    put("type", TYPE)
    put("text", "")
    put("v", 1)
    putJsonArray("ids") { ids.forEach { add(it) } }
    if (hello) put("hi", 1)
  }

  fun content(ids: List<String>): MsgContent.MCUnknown = MsgContent.MCUnknown(TYPE, "", encode(ids))
  fun helloContent(): MsgContent.MCUnknown = MsgContent.MCUnknown(TYPE, "", encode(emptyList(), hello = true))
  fun isHello(mc: MsgContent?): Boolean =
    isSignalContent(mc) && (((mc as MsgContent.MCUnknown).json as? JsonObject)?.get("hi") as? JsonPrimitive)?.let { !it.isString && it.intOrNull == 1 } == true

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

  /** 2.2.11: contacts (chat ids "@<id>") that sent us a seen message, so they run KeyLine 2.2.11+. */
  val peers = KlIdSet("keyline_seen_peers.v1")
  /** 2.2.11: Trusted contacts we already sent the hello to. */
  val helloSent = KlIdSet("keyline_seen_hello.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file; seen.clear(); order.clear(); sentSignals.clear(); loaded = false; revision++
    }
    peers.resetForTest(File(file.parentFile, file.name + ".peers"))
    helloSent.resetForTest(File(file.parentFile, file.name + ".hello"))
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
    if (ci.chatDir is CIDirection.DirectRcv && cInfo is ChatInfo.Direct) {
      peers.add(cInfo.id) // 2.2.11: any seen message (hello or ticks) = KeyLine 2.2.11+
      markSeen(decode(ci.content.msgContent))
      maybeHello(rh, cInfo.contact) // they're on KeyLine: if we trust them, say hello back (no unknown bubble possible)
      pqNudge(rh, cInfo.contact) // 2.2.11: Trusted but not quantum-resistant yet: keep the ratchet moving with an empty signal
    }
    withBGApi {
      try {
        chatModel.controller.apiDeleteChatItems(rh, cInfo.chatType, cInfo.apiId, null, listOf(ci.id), CIDeleteMode.cidmInternal)
      } catch (e: Exception) { Log.e(TAG, "KeylineSeen.delete: ${e.message}") }
    }
  }

  /** Received direct-chat items were just marked read on screen (ChatModel.markChatItemsRead). */
  /**
   * 2.2.21: the recipient opened a View-once / 5-second item. Tell the sender with the same hidden seen signal, so the
   * sender's copy can show "Opened" and be wiped. Only to a contact known to run KeyLine; direct chats only.
   */
  fun onViewOnceOpened(rh: Long?, chatId: String, sharedMsgId: String?) {
    if (!PcBranding.KEYLINE || !chatId.startsWith("@") || sharedMsgId.isNullOrEmpty() || sentSignals.contains(sharedMsgId)) return
    val contact = (chatModel.getChat(chatId)?.chatInfo as? ChatInfo.Direct)?.contact ?: return
    if (!peerCapable(peers.contains(chatId), hasMark(contact.profile.shortDescr))) return
    if (!contact.ready || !contact.active) return
    sentSignals.add(sharedMsgId)
    withBGApi { sendHidden(rh, contact, content(listOf(sharedMsgId))) }
  }

  fun onRead(rh: Long?, chatId: String, sharedIds: List<String>) {
    if (!PcBranding.KEYLINE || !chatId.startsWith("@")) return
    val ids = sharedIds.filter { it.isNotEmpty() && !sentSignals.contains(it) }
    if (ids.isEmpty()) return
    val contact = (chatModel.getChat(chatId)?.chatInfo as? ChatInfo.Direct)?.contact ?: return
    val everyone = chatModel.controller.appPrefs.keylineSeenReceiptsAll.get()
    val trusted = KeylineTrusted.isTrusted(chatId)
    stripOwnMark(rh)
    if (!shouldSend(trusted, everyone, peerCapable(peers.contains(chatId), hasMark(contact.profile.shortDescr)))) return
    if (trusted && KeylinePq.blocked(contact.contactId, contact)) return // 2.2.11: no ticks to a Trusted contact until quantum-resistant
    if (!contact.ready || !contact.active) return
    sentSignals.addAll(ids)
    withBGApi { ids.chunked(MAX_IDS_PER_SIGNAL).forEach { chunk -> sendHidden(rh, contact, content(chunk)) } }
  }

  /** Send one hidden signal over the normal E2E chat and remove our local copy so it never shows. */
  private suspend fun sendHidden(rh: Long?, contact: Contact, mc: MsgContent): Boolean = try {
    val sent = chatModel.controller.apiSendMessages(
      rh, ChatType.Direct, contact.contactId, scope = null,
      composedMessages = listOf(ComposedMessage(fileSource = null, quotedItemId = null, msgContent = mc, mentions = emptyMap()))
    )
    val itemIds = sent?.map { it.chatItem.id }.orEmpty()
    if (itemIds.isNotEmpty()) chatModel.controller.apiDeleteChatItems(rh, ChatType.Direct, contact.contactId, null, itemIds, CIDeleteMode.cidmInternal)
    sent != null
  } catch (e: Exception) { Log.e(TAG, "KeylineSeen.send: ${e.message}"); false }

  /** 2.2.11: one private hello to a Trusted contact (never to anyone else). */
  fun maybeHello(rh: Long?, contact: Contact) {
    if (!PcBranding.KEYLINE) return
    val chatId = "@${contact.contactId}"
    if (!shouldHello(KeylineTrusted.isTrusted(chatId), helloSent.contains(chatId))) return
    if (!contact.ready || !contact.active) return
    if (!helloSent.add(chatId)) return // claim it first, so two triggers never send twice
    withBGApi { if (!sendHidden(rh, contact, helloContent())) helloSent.remove(chatId) }
  }

  private val nudges = ConcurrentHashMap<String, Int>()
  const val MAX_PQ_NUDGES = 6
  /** Pure: send one more empty signal to reach quantum protection? Bounded per app run. */
  fun shouldNudge(trusted: Boolean, pqBlocked: Boolean, peerCapable: Boolean, sentThisRun: Int): Boolean =
    trusted && pqBlocked && peerCapable && sentThisRun < MAX_PQ_NUDGES

  /**
   * 2.2.11: the core marks quantum protection on only after messages have gone both ways on the PQ ratchet. While a
   * Trusted contact is not there yet, user content is refused, so KeyLine sends the empty hidden signal (no text, no ids)
   * to move the ratchet forward. Only to a Trusted contact known to run KeyLine; at most [MAX_PQ_NUDGES] per run.
   */
  fun pqNudge(rh: Long?, contact: Contact) {
    if (!PcBranding.KEYLINE) return
    val chatId = "@${contact.contactId}"
    val trusted = KeylineTrusted.isTrusted(chatId)
    val capable = peerCapable(peers.contains(chatId), hasMark(contact.profile.shortDescr))
    if (!shouldNudge(trusted, KeylinePq.blocked(contact.contactId, contact), capable, nudges[chatId] ?: 0)) return
    if (!contact.ready || !contact.active) return
    nudges.merge(chatId, 1, Int::plus)
    withBGApi { sendHidden(rh, contact, helloContent()) }
  }

  /** Chat start, Trusted switched on, settings: strip the old mark and say hello to Trusted contacts that haven't had it. */
  fun syncTrusted(rh: Long?) {
    if (!PcBranding.KEYLINE) return
    stripOwnMark(rh)
    chatModel.chats.value.filter { it.remoteHostId == rh }.forEach { chat ->
      val ct = (chat.chatInfo as? ChatInfo.Direct)?.contact ?: return@forEach
      if (KeylineTrusted.isTrusted(chat.id)) maybeHello(rh, ct)
    }
  }

  /** Contact deleted: forget everything we kept about them. */
  fun forgetContact(chatId: String) {
    peers.remove(chatId); helloSent.remove(chatId)
  }

  @Volatile private var markInFlight = false
  /** 2.2.11 migration: the old invisible capability mark leaves our bio for good (first launch, and any later sign of it). */
  fun stripOwnMark(rh: Long?) {
    val user = chatModel.currentUser.value ?: return
    val (bio, changed) = bioChange(user.profile.shortDescr)
    if (!changed || markInFlight) return
    markInFlight = true
    withBGApi {
      try {
        val p = user.profile.toProfile()
        val updated = chatModel.controller.apiUpdateProfile(rh ?: user.remoteHostId, p.copy(shortDescr = bio))
        if (updated != null) withContext(Dispatchers.Main) { chatModel.updateCurrentUser(rh ?: user.remoteHostId, updated.first) }
      } catch (e: Exception) { Log.e(TAG, "KeylineSeen.stripOwnMark: ${e.message}") }
      finally { markInFlight = false }
    }
  }
}

/** Small persisted set of chat ids (one per line, atomic rewrite). */
class KlIdSet(private val fileName: String) {
  private val lock = Any()
  private val ids = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var loaded = false
  @Volatile private var override: File? = null
  private fun file(): File = override ?: File(appFilesDir, fileName)

  fun resetForTest(f: File) = synchronized(lock) { override = f; ids.clear(); loaded = false }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) f.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { ids.add(it) }
      loaded = true
    }
  }

  fun contains(id: String): Boolean { ensureLoaded(); return ids.contains(id) }
  fun add(id: String): Boolean { ensureLoaded(); return synchronized(lock) { ids.add(id).also { if (it) persist() } } }
  fun remove(id: String): Boolean { ensureLoaded(); return synchronized(lock) { ids.remove(id).also { if (it) persist() } } }

  private fun persist() {
    try {
      val f = file(); f.parentFile?.mkdirs()
      val tmp = File(f.parentFile, f.name + ".tmp")
      tmp.writeText(ids.sorted().joinToString("\n"))
      if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
    } catch (e: Exception) { Log.e(TAG, "KlIdSet.persist: ${e.message}") }
  }
}
