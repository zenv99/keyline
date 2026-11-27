package pc.identity

/** Optional manual verification (Settings only). The badge never requires it: it relies on TOFU + key-change detection. */
enum class VerifyMethod(val label: String) { QR_IN_PERSON("Scanned QR in person") }

/**
 * Trust-on-first-use. The first key seen for a contact is pinned; any later different key is a key change.
 *  - unsigned change -> KEY_CHANGED: loud, blocking warning; the call can't show Secure until the user accepts the new key.
 *  - change carried by a valid KeyMove signed by the pinned key -> KEY_ROTATED: warning, still not Secure until accepted.
 */
object Tofu {
    enum class Observation { FIRST_USE, SAME_KEY, KEY_CHANGED, KEY_ROTATED }
    fun observe(pinned: ContactTrust?, seen: PublicIdentity, move: KeyMove? = null, now: Long): Observation = when {
        pinned == null -> Observation.FIRST_USE
        pinned.key == seen -> Observation.SAME_KEY
        move != null && move.old == pinned.key && move.new == seen && move.verify(now) == Verdict.VALID -> Observation.KEY_ROTATED
        else -> Observation.KEY_CHANGED
    }
}
