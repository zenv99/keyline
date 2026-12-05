package chat.simplex.common.views.call

import chat.simplex.common.platform.Log

/**
 * KeyLine 2.2.10: call-connect timeline in logcat (tag KLCallTime), to measure where connect time goes on real phones.
 * Each phone logs ms since its own first event of the call (caller: tap; callee: invitation received).
 * Event names only: no names, numbers, addresses or keys. Warning level so it shows without developer tools.
 */
object KlCallTime {
  const val TAG = "KLCallTime"
  @Volatile private var t0 = 0L

  fun start(event: String) {
    t0 = System.nanoTime()
    Log.w(TAG, "0 ms $event")
  }

  fun mark(event: String) {
    val s = t0
    if (s == 0L) start(event) else Log.w(TAG, "${(System.nanoTime() - s) / 1_000_000} ms $event")
  }
}
