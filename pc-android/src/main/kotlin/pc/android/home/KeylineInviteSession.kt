package pc.android.home

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One place that decides when a one-time invitation (SimpleX apiAddContact -> a pending contact connection) may be
 * created. Those rows used to appear on home Chats as "you invited a contact". 2.2.4 hides them from home and, here,
 * never creates a pending connection just to show the My QR tab: a new invite is made only when the user taps Create,
 * Copy, or Share ([createIfNeeded]).
 *
 * Rules (shared by the profile sheet, the Invite-link chip and the More > Link sheet):
 *  - Single flight: concurrent requests wait for the one in progress, so two callers can never create two invites.
 *  - A pending invite already created is reused by every later display request (QR on screen), and is never replaced
 *    just because the sheet reopened.
 *  - A pending invite that was handed out (copied / shared) is reused only for another hand-out within [reuseHandOutMs]
 *    (double tap on the chip). Later hand-outs get a fresh link, because a one-time link must not go to two people.
 *  - [discardUnused] deletes the current invite if it was never handed out and is still pending; a handed-out invite
 *    is never touched.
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

    /**
     * The invite to show ([handOut] = false) or to copy / share ([handOut] = true).
     * [createIfNeeded] defaults to [handOut]: looking at My QR never creates a connection; Copy, Share, and the
     * "Create a one-time invite" button pass true.
     * Returns null if there is nothing to reuse and nothing was created.
     */
    suspend fun obtain(handOut: Boolean, createIfNeeded: Boolean = handOut): C? = lock.withLock {
        val cur = current
        val pending = cur != null && stillPending(cur)
        if (pending) {
            if (!handOut) return@withLock cur
            val reuse = !handedOut || now() - handedOutAt <= reuseHandOutMs
            if (reuse) {
                if (!handedOut) { handedOut = true; handedOutAt = now() }
                else handedOutAt = now()
                return@withLock cur
            }
            // Handed out and the reuse window expired: a later copy needs a fresh one-time link.
        }
        if (!createIfNeeded) return@withLock if (pending) cur else null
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
