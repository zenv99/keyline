package chat.simplex.common

import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import kotlinx.datetime.Clock

/**
 * Keyline 2.2.1: one-time cleanup of "phantom" pending invites left by 2.2 and earlier (the profile sheet and the
 * More > Invite link chip made one-time invitations nobody asked for; they show as "Pending contact / Waiting for them
 * to connect" rows). 2.2.1 stops new ones (KeylineInviteSession); this removes the old ones.
 *
 * Safe rule. A row is deleted only if ALL are true:
 *  - it is a pending contact connection (ChatInfo.ContactConnection): never a contact, group, note folder, contact request
 *    or the contact address (the address is not a chat at all);
 *  - this phone made the one-time invitation (status "new", not via a contact address, not a group link);
 *  - nobody has used it (status still "new": no one scanned / opened it and started to connect);
 *  - the user did not give it a name;
 *  - it was made BEFORE this version was first started (invites made by 2.2.1 and later are never touched), and
 *  - it is at least 24 hours old, so a link the user really shared in the last day still works.
 * Pre-upgrade invites younger than 24 hours are checked again at later app starts; the migration is marked done once no
 * such invite is left (same one-time pref-flag pattern as KeylineRelayDefault20Migrated).
 */
object KeylinePhantomInvites {
  const val MIN_AGE_MS = 24L * 60 * 60 * 1000

  enum class Verdict { DELETE, WAIT, KEEP }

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

  /** Runs after the chat list is loaded. Deletes with the upstream API (apiDeleteChat for a contact connection). */
  suspend fun runOnce(chats: List<Chat>, nowMs: Long = Clock.System.now().toEpochMilliseconds(),
                      delete: suspend (Chat) -> Unit = { ChatController.deleteChat(it) }): Int {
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
}
