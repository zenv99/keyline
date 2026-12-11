package chat.simplex.common.views.chat

/** KeyLine 2.2.12: launcher count for the message notifications. Pure so it is unit-tested. */
object KeylineNtfSummary {
  /** Message notifications that stay on screen: every active id except the group summary (id 0) and the ones being cancelled. */
  fun messagesLeft(activeIds: Collection<Int>, cancelling: Set<Int>): Int = activeIds.count { it != 0 && it !in cancelling }
}
