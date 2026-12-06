package chat.simplex.common.views.chat

import chat.simplex.common.PcBranding
import chat.simplex.common.model.*
import chat.simplex.common.platform.chatModel

/**
 * KeyLine 2.2.11: Trusted contacts need quantum protection (Zen, 6 Dec 2026).
 *
 * No new crypto: SimpleX's own PQ double ratchet (X448 + sntrup761, simplexmq protocol/pqdr.md). The state is the core's
 * per-connection status (Connection.connPQEnabled = pqSndEnabled && pqRcvEnabled, the same value upstream shows as
 * "Quantum resistant"), never a setting. For a Trusted contact, messages, files, edits, forwards and calls (in and out)
 * are refused unless it is on. Once seen on, a later PQ-off (downgrade) keeps everything refused until it is on again.
 * Non-Trusted contacts and groups are unchanged.
 */
object KeylinePq {
  enum class State { SAFE, NOT_YET, DOWNGRADED }

  const val NOT_YET_LINE = "Not quantum-resistant yet."
  const val DOWNGRADED_LINE = "Not quantum-resistant."

  // ---- pure (unit-tested) ----
  fun state(pqActive: Boolean, wasActive: Boolean): State = when {
    pqActive -> State.SAFE
    wasActive -> State.DOWNGRADED
    else -> State.NOT_YET
  }
  fun blocks(trusted: Boolean, state: State): Boolean = trusted && state != State.SAFE
  fun showLock(trusted: Boolean, state: State): Boolean = trusted && state == State.SAFE
  fun line(trusted: Boolean, state: State): String? = if (!trusted) null else when (state) {
    State.SAFE -> null
    State.NOT_YET -> NOT_YET_LINE
    State.DOWNGRADED -> DOWNGRADED_LINE
  }
  /** Contact unknown to the app (no connection info): refuse for a Trusted contact (fail closed). */
  fun pqActive(contact: Contact?): Boolean = contact?.activeConn?.connPQEnabled == true

  /** Contacts whose connection has been seen with PQ on (chat ids "@<id>"). */
  val everOn = KlIdSet("keyline_pq_on.v1")

  fun stateOf(contact: Contact?): State {
    if (contact == null) return State.NOT_YET
    val id = "@${contact.contactId}"
    val on = pqActive(contact)
    if (on && !everOn.contains(id)) everOn.add(id)
    return state(on, everOn.contains(id))
  }

  // ---- production ----
  private fun currentContact(contactId: Long): Contact? =
    (chatModel.getChat("@$contactId")?.chatInfo as? ChatInfo.Direct)?.contact

  fun trusted(contactId: Long): Boolean = PcBranding.KEYLINE && KeylineTrusted.isTrustedContact(contactId)

  /** The line to show (and refuse with) for this contact, or null when sending is allowed. */
  fun blockLine(contactId: Long, fresher: Contact? = null): String? {
    if (!trusted(contactId)) return null
    val ct = fresher ?: currentContact(contactId)
    return line(true, stateOf(ct))
  }
  fun blocked(contactId: Long, fresher: Contact? = null): Boolean = blockLine(contactId, fresher) != null

  /** Refuse with one short alert. True = refused, nothing sent. */
  fun refuse(contactId: Long, fresher: Contact? = null): Boolean {
    val l = blockLine(contactId, fresher) ?: return false
    chat.simplex.common.views.helpers.AlertManager.shared.showAlertMsg(title = l)
    (fresher ?: currentContact(contactId))?.let { KeylineSeen.pqNudge(chatModel.remoteHostId(), it) } // move the PQ ratchet on
    return true
  }

  fun lockFor(cInfo: ChatInfo): Boolean {
    val ct = (cInfo as? ChatInfo.Direct)?.contact ?: return false
    return trusted(ct.contactId) && showLock(true, stateOf(ct))
  }
  fun lineFor(cInfo: ChatInfo): String? {
    val ct = (cInfo as? ChatInfo.Direct)?.contact ?: return null
    return blockLine(ct.contactId, ct)
  }

  /** Contact deleted. */
  fun forgetContact(chatId: String) { everOn.remove(chatId) }
}
