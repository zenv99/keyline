package chat.simplex.common

import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import kotlinx.datetime.Clock

/**
 * Pending one-time invitations (ChatInfo.ContactConnection, status New, this phone made the link) used to appear on
 * home Chats as "Pending contact / Waiting for them to connect". Opening one showed "You invited a contact, you will
 * be connected when your contact's device is online". 2.2.1 (PR #6) added a one-shot cleanup of pre-upgrade leftovers
 * and an invite session, but:
 *  - the cleanup never touched invites made after the first 2.2.1 start (testing links on 2.2.1–2.2.3 were KEEP);
 *  - it marked itself done and never ran again;
 *  - it never hid remaining rows from home Chats;
 *  - opening My QR still created a pending connection ([KeylineInviteSession.obtain] with create-on-show);
 *  - [KeylineInviteSession.discardUnused] was never wired.
 *
 * 2.2.4: hide every pending contact connection from home Chats (they stay under Profile & QR / More > Link);
 * auto-delete stale unused one-time invites (older than 24 hours) on every chat start, including after a backup
 * restore (startChat runs again); one-time 2.2.4 migration flags that first pass. Mid-handshake (prepared / joined)
 * and address / group-link connections are never auto-deleted. A late accept turns the row into a real contact, which
 * then appears on home Chats as a normal chat.
 */
object KeylinePhantomInvites {
  const val MIN_AGE_MS = 24L * 60 * 60 * 1000

  enum class Verdict { DELETE, WAIT, KEEP }

  /** Unaccepted pending contact connections must not appear on home Chats. Keep them off Contacts / Calls too. */
  fun hideFromHome(info: ChatInfo): Boolean = info is ChatInfo.ContactConnection

  fun visibleOnHome(chats: List<Chat>): List<Chat> = chats.filter { !hideFromHome(it.chatInfo) }

  /** Chats tab badge: unread on rows that appear on home Chats. Pending invites are excluded. */
  fun unreadHomeBadge(chats: List<Chat>): Int = visibleOnHome(chats).sumOf { it.chatStats.unreadCount }

  /**
   * Unused one-time invite this phone created, still New, unnamed, and at least 24 hours old. No upgrade-time cutoff:
   * leftovers from 2.2.1+ testing are included. Address, group-link, named, and in-progress (prepared / joined) rows
   * are left alone.
   */
  fun isStaleOneTime(info: ChatInfo, nowMs: Long): Boolean {
    val c = (info as? ChatInfo.ContactConnection)?.contactConnection ?: return false
    if (c.viaContactUri || c.groupLinkId != null) return false
    if (c.pccConnStatus !is ConnStatus.New) return false
    if (c.localAlias.isNotBlank()) return false
    return nowMs - c.createdAt.toEpochMilliseconds() >= MIN_AGE_MS
  }

  /**
   * 2.2.1 rule (kept so the original tests still describe why that pass missed later leftovers): same as
   * [isStaleOneTime] but only for invites created before [upgradeAtMs].
   */
  fun verdict(info: ChatInfo, nowMs: Long, upgradeAtMs: Long): Verdict {
    val c = (info as? ChatInfo.ContactConnection)?.contactConnection ?: return Verdict.KEEP
    if (c.viaContactUri || c.groupLinkId != null) return Verdict.KEEP
    if (c.pccConnStatus !is ConnStatus.New) return Verdict.KEEP
    if (c.localAlias.isNotBlank()) return Verdict.KEEP
    val created = c.createdAt.toEpochMilliseconds()
    if (created >= upgradeAtMs) return Verdict.KEEP
    return if (nowMs - created >= MIN_AGE_MS) Verdict.DELETE else Verdict.WAIT
  }

  /** The rows to delete now, and how many pre-upgrade invites are still under 24 hours old (checked again later). */
  data class Plan<T>(val delete: List<T>, val waiting: Int) { val done get() = waiting == 0 }

  fun <T> plan(items: List<T>, nowMs: Long, upgradeAtMs: Long, info: (T) -> ChatInfo): Plan<T> {
    val v = items.map { it to verdict(info(it), nowMs, upgradeAtMs) }
    return Plan(v.filter { it.second == Verdict.DELETE }.map { it.first }, v.count { it.second == Verdict.WAIT })
  }

  fun <T> stale(items: List<T>, nowMs: Long, info: (T) -> ChatInfo): List<T> =
    items.filter { isStaleOneTime(info(it), nowMs) }

  /** Runs after the chat list is loaded. Deletes with the upstream API (apiDeleteChat for a contact connection). */
  suspend fun runOnce(chats: List<Chat>, nowMs: Long = Clock.System.now().toEpochMilliseconds(),
                      delete: suspend (Chat) -> Unit = { deletePendingInCore(it) }): Int {
    if (appPrefs.keylinePhantomInviteCleanupDone.get()) return 0
    var since = appPrefs.keylinePhantomInviteCleanupSince.get()
    if (since == 0L) { since = nowMs; appPrefs.keylinePhantomInviteCleanupSince.set(since) }
    val p = plan(chats, nowMs, since) { it.chatInfo }
    var deleted = 0
    for (chat in p.delete) {
      runCatching { delete(chat) }.onSuccess { deleted++ }.onFailure { Log.e(TAG, "phantom invite cleanup: ${it.message}") }
    }
    if (p.done) appPrefs.keylinePhantomInviteCleanupDone.set(true)
    Log.d(TAG, "phantom invite cleanup: deleted=$deleted waiting=${p.waiting}")
    return deleted
  }

  /** Every chat start (and after a backup restore, which goes through startChat): delete stale unused one-time invites. */
  suspend fun sweep(chats: List<Chat>, nowMs: Long = Clock.System.now().toEpochMilliseconds(),
                    delete: suspend (Chat) -> Unit = { deletePendingInCore(it) }): Int {
    var deleted = 0
    for (chat in stale(chats, nowMs) { it.chatInfo }) {
      runCatching { delete(chat) }.onSuccess { deleted++ }.onFailure { Log.e(TAG, "stale invite sweep: ${it.message}") }
    }
    if (deleted > 0) Log.d(TAG, "stale invite sweep: deleted=$deleted")
    return deleted
  }

  /**
   * First 2.2.4 start records the upgrade pass, then [sweep] runs on this and every later start so invites that later
   * cross 24 hours are still removed.
   */
  suspend fun migrateAndSweep(chats: List<Chat>, nowMs: Long = Clock.System.now().toEpochMilliseconds(),
                              delete: suspend (Chat) -> Unit = { deletePendingInCore(it) }): Int {
    val first = !appPrefs.keylinePhantomInviteCleanup224Done.get()
    if (first) appPrefs.keylinePhantomInviteCleanup224Done.set(true)
    if (!appPrefs.keylinePhantomInviteCleanupDone.get()) runOnce(chats, nowMs, delete)
    val n = sweep(chats, nowMs, delete)
    if (first) Log.d(TAG, "2.2.4 phantom invite migration: deleted=$n")
    return n
  }

  /** Core delete for a pending connection: drops the relay queue; already-gone is success; no raw error alert. */
  private suspend fun deletePendingInCore(chat: Chat) {
    val c = (chat.chatInfo as? ChatInfo.ContactConnection)?.contactConnection
    if (c != null) {
      val o = ChatController.deletePendingContactConnection(chat.remoteHostId, c.apiId, chat.id)
      if (!KeylinePendingDelete.listShouldRefresh(o)) {
        Log.e(TAG, "phantom/stale invite delete: $o")
      }
    } else {
      ChatController.deleteChat(chat)
    }
  }
}
