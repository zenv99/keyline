package pc.android.home

import kotlin.random.Random

/**
 * Keyline 2.0 first launch (vc419, 27 Nov 2026: "skip 1 and open on the main page ... no signup needed").
 * The welcome screen is skipped: a local profile is created with a neutral random name through the same call the
 * "Create my account" path used (upstream createProfileOnboarding -> apiCreateActiveUser; no new crypto), then the same
 * setup runs without its screen (Instant mode, notification prompt, battery prompt, recommended relays) and home opens.
 */
object KeylineFirstRun {
    /** Neutral, no brand, no personal data, e.g. "User 4821". Contacts see it only after connecting; it can be changed in Profile. */
    fun neutralDisplayName(rnd: Random = Random.Default): String = "User ${1000 + rnd.nextInt(9000)}"

    /** Only a real first launch: no profile at all, no transfer from another phone in progress, and no earlier failure. */
    fun shouldAutoCreate(hasAnyUser: Boolean, transferInProgress: Boolean, failed: Boolean): Boolean =
        !hasAnyUser && !transferInProgress && !failed

    /** The setup screen is skipped only for a profile this first-run path created; upgrades and half-done setups see it as before. */
    fun shouldAutoSetup(autoCreatedProfile: Boolean): Boolean = autoCreatedProfile
}
