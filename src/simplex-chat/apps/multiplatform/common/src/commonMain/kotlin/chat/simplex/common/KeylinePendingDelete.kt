package chat.simplex.common

/**
 * Deleting a pending one-time or address-request invite (ChatInfo.ContactConnection).
 *
 * Must go through the core `apiDeleteChat` path so the agent drops its relay queue — never hide the
 * row only. If the connection is already gone in the core, treat that as success and refresh the list.
 * Relay/network failures follow upstream's "can't reach the server" idea, but with a plain message
 * instead of a raw `responseType: details` error.
 */
object KeylinePendingDelete {
  const val CONFIRM_TITLE = "Delete this invite?"
  const val CONFIRM_BODY = "They won't be able to use this link. KeyLine doesn't notify them."
  const val CONFIRM_BUTTON = "Delete"

  const val NETWORK_TITLE = "Can't reach the relay"
  const val NETWORK_BODY = "Try again when you're online. The invite is still on this phone."
  const val FAILED_TITLE = "Couldn't delete this invite"
  const val FAILED_BODY = "Try again in a moment."

  enum class Outcome { DELETED, ALREADY_GONE, NETWORK, FAILED }

  /** True when the invite should disappear from the Profile/QR list and chat list. */
  fun listShouldRefresh(outcome: Outcome): Boolean =
    outcome == Outcome.DELETED || outcome == Outcome.ALREADY_GONE

  fun userTitle(outcome: Outcome): String? = when (outcome) {
    Outcome.NETWORK -> NETWORK_TITLE
    Outcome.FAILED -> FAILED_TITLE
    else -> null
  }

  fun userBody(outcome: Outcome): String? = when (outcome) {
    Outcome.NETWORK -> NETWORK_BODY
    Outcome.FAILED -> FAILED_BODY
    else -> null
  }

  fun classify(responseType: String?, details: String?): Outcome {
    val blob = "${responseType.orEmpty()} ${details.orEmpty()}".lowercase()
    if (blob.contains("contactconnectiondeleted")) return Outcome.DELETED
    if (blob.contains("pendingconnectionnotfound") ||
        (blob.contains("notfound") && (blob.contains("connection") || blob.contains("chat") || blob.contains("store")))) {
      return Outcome.ALREADY_GONE
    }
    if (blob.contains("timeout") || blob.contains("network") || blob.contains("broker") ||
        blob.contains("offline") || blob.contains("connection_error") || blob.contains("connection error")) {
      return Outcome.NETWORK
    }
    return Outcome.FAILED
  }

  /** Chat id for a pending contact connection is ":<pccConnId>". */
  fun apiIdFromChatId(chatId: String): Long? = chatId.removePrefix(":").toLongOrNull()
}
