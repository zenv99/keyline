package pc.android

/**
 * Customer-facing feature flags.
 *
 * [SELLS_TELECOM] is always false in customer builds: Keyline is affiliate-only for phone
 * numbers and eSIMs (25 Nov 2026). Withdrawn first-party plan tables live in
 * docs/internal/legacy-plans.md and the test-only legacy-telecom source set.
 *
 * [PLUS_ENABLED] is always false in customer builds: Keyline is free. The Plus voucher UI
 * (PlusUnlockScreen, Settings row, deep-link unlock) is kept in src/plus and is compiled
 * only into tests, not the customer APK. Flip this flag and add `src/plus/kotlin` to the
 * main source set to bring it back. Any leftover entitlement check should treat a disabled
 * flag as unlocked for everyone.
 */
object KeylineFeatures {
    const val SELLS_TELECOM = false
    const val PLUS_ENABLED = false

    /**
     * Keyline 2.0 (Legal 27 Nov 2026): every "Get a number" entry point is hidden until Legal clears it:
     * the home "+" menu item, the Numbers tab, GetANumberScreen and the "need a number" sheet button. The code stays.
     * Always false in customer builds.
     */
    const val GET_A_NUMBER = false

    /** Tests only: render the hidden Get a number code (GetANumberScreen) in screen tests. Never set in app code. */
    @Volatile var getANumberForTests = false
    fun getANumber(): Boolean = GET_A_NUMBER || getANumberForTests

    /** When Plus is dropped, previously gated features are available to everyone. */
    fun entitled(hasPlusLicense: Boolean): Boolean = !PLUS_ENABLED || hasPlusLicense
}
