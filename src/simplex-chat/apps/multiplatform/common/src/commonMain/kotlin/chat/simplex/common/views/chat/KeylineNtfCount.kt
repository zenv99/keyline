package chat.simplex.common.views.chat

import java.util.concurrent.ConcurrentHashMap

/**
 * KeyLine 2.2.14: how many messages one chat's notification stands for ("2 new messages"). Pure and thread-safe, so it is unit-tested.
 * Android applies a notify() a moment later, so a notification posted a few ms ago may not be in the active list yet: [RECENT_MS]
 * covers that. A notification the user swiped away is not active and not recent, so the count starts again at 1.
 */
class KeylineNtfCount {
  private class Entry(val count: Int, val at: Long)
  private val entries = ConcurrentHashMap<Pair<Long, String>, Entry>()

  /** The count for the notification being posted now. [activeShown] = the system lists the previous one as active. */
  fun next(userId: Long, chatId: String, activeShown: Boolean, nowMs: Long): Int =
    entries.compute(userId to chatId) { _, old ->
      val stillThere = old != null && (activeShown || nowMs - old.at < RECENT_MS)
      Entry(if (stillThere) old!!.count + 1 else 1, nowMs)
    }!!.count

  fun reset(chatId: String) { entries.keys.removeAll { it.second == chatId } }
  fun resetAll() { entries.clear() }
  fun resetUser(userId: Long) { entries.keys.removeAll { it.first == userId } }
  fun current(userId: Long, chatId: String): Int = entries[userId to chatId]?.count ?: 0

  /** 2.2.14 wording; the first message stays "New message". */
  companion object {
    const val RECENT_MS = 3_000L
    fun text(count: Int): String = if (count > 1) "$count new messages" else "New message"
  }
}
