package pc.android.home

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One place that decides when a one-time invitation (SimpleX apiAddContact -> a "pending contact" row on the home
 * list) may be created. Phantom "you invited a contact" rows came from every caller making its own: the profile sheet
 * made one on open (even on the Scan / Settings tabs), again on each re-entry after the invite had been copied, and the
 * More > Contacts "Invite link" chip made a fresh one on every tap.
 *
 * Rules (shared by the profile sheet, the Invite-link chip and the More > Link sheet):
 *  - Single flight: concurrent requests wait for the one in progress, so two callers can never create two invites.
 *  - A pending invite that was only shown (QR on screen) is reused by every later display request.
 *  - A pending invite that was handed out (copied / shared) is reused only for another hand-out within [reuseHandOutMs]
 *    (double tap on the chip). Later hand-outs get a fresh link, because a one-time link must not go to two people.
 *  - A new invite is made only when there is none, the last one was used or deleted, or it was handed out.
 *  - [discardUnused] deletes the current invite if it was never handed out and is still pending (upstream NewChatView's
 *    "keep or delete unused invitation"); a handed-out invite is never touched.
 *
 * [C] is the app's pending-connection handle; the session never looks inside it.
 */
class KeylineInviteSession<C : Any>(
    private val create: suspend () -> C?,
    private val stillPending: (C) -> Boolean,
    private val delete: suspend (C) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val reuseHandOutMs: Long = REUSE_HAND_OUT_MS,
) {
    private val lock = Mutex()
    private var current: C? = null
    private var handedOut = false
    private var handedOutAt = 0L

    /** The invite to show (handOut = false) or to copy / share (handOut = true); null if it could not be created. */
    suspend fun obtain(handOut: Boolean): C? = lock.withLock {
        val cur = current
        if (cur != null && stillPending(cur)) {
            val reuse = if (!handedOut) true else handOut && now() - handedOutAt <= reuseHandOutMs
            if (reuse) {
                if (handOut && !handedOut) { handedOut = true; handedOutAt = now() }
                else if (handOut) handedOutAt = now()
                return@withLock cur
            }
        }
        val made = create() ?: return@withLock null
        current = made; handedOut = handOut; handedOutAt = if (handOut) now() else 0L
        made
    }

    /** Deletes the current invite when it was shown but never handed out. Returns true if something was deleted. */
    suspend fun discardUnused(): Boolean = lock.withLock {
        val cur = current ?: return@withLock false
        if (handedOut || !stillPending(cur)) return@withLock false
        delete(cur)
        current = null
        true
    }

    companion object { const val REUSE_HAND_OUT_MS = 10_000L }
}
