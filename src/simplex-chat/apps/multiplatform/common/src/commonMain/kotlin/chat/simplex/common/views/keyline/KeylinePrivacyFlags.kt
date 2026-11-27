package chat.simplex.common.views.keyline

/**
 * Discoverability of the Keyline "Panic wipe PIN" labeling (Settings rows,
 * Privacy list row, and the always-visible lock-screen section).
 *
 * Off for the 1.0.5 release: the wipe (DB, keystore key, files, empty profile)
 * has not been proven on a real Android runtime on this box (no /dev/kvm for
 * this user, no x86_64 libsimplex.so, production pcTest APK is not debuggable
 * so adb run-as cannot inspect it). Do not flip this on until that proof exists.
 *
 * When off, upstream SimpleX self-destruct stays in its original place inside
 * Keyline Lock (passcode mode), with its original strings, untouched.
 *
 * [testOverride] is for unit/screenshot tests only. Production never sets it.
 */
object KeylinePrivacyFlags {
  const val SHOW_PANIC_WIPE_PIN = false

  @Volatile
  var testOverride: Boolean? = null

  fun enabled(): Boolean = testOverride ?: SHOW_PANIC_WIPE_PIN
}
