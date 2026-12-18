package pc.android

import pc.identity.SeedWrapper
import pc.license.PremiumLicense
import java.io.File

/**
 * Keyline Plus entitlement on this device. The pasted KL-PLUS key is verified offline against the built-in master
 * public key, then stored Keystore-wrapped (AES-256-GCM, StrongBox if present) in noBackupFilesDir, so it never leaves
 * the phone in backups and can't be read by other apps. Every read re-verifies the signature and expiry, so editing
 * the file can never grant Plus.
 */
class PlusLicenseStore(private val dir: File, private val wrapper: SeedWrapper, private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
                       private val masterPublicKey: ByteArray? = null /* tests only; null = built-in master key */) {
    private fun verify(t: String) = if (masterPublicKey == null) PremiumLicense.verify(t, clock()) else PremiumLicense.verify(t, clock(), masterPublicKey)
    private val file get() = File(dir, "plus.v1")

    /** Verifies and, if valid, saves. Returns the verification result either way (nothing is saved unless Valid). */
    fun unlock(pasted: String): PremiumLicense.Result {
        val r = verify(pasted)
        if (r is PremiumLicense.Result.Valid) {
            dir.mkdirs(); val tmp = File(dir, "plus.v1.tmp")
            tmp.writeBytes(wrapper.wrap(pasted.filterNot { it.isWhitespace() }.toByteArray(Charsets.US_ASCII))); check(tmp.renameTo(file))
        }
        return r
    }

    /** Current entitlement (Valid or Expired), or null if none / unreadable / no longer verifies. */
    fun current(): PremiumLicense.Result? {
        if (!file.exists()) return null
        val token = runCatching { String(wrapper.unwrap(file.readBytes()), Charsets.US_ASCII) }.getOrNull() ?: return null
        return verify(token).takeIf { it !is PremiumLicense.Result.Invalid }
    }

    /** Raw license check. Customer features should use KeylineFeatures.entitled(isPlus). */
    val isPlus: Boolean get() = current() is PremiumLicense.Result.Valid

    /** One line for Settings: "Keyline Plus · Founder (Lifetime)", "... (until 2027-11-24)", "... (expired ...)" or null. */
    fun status(): String? = when (val r = current()) {
        is PremiumLicense.Result.Valid -> r.license.status(clock()); is PremiumLicense.Result.Expired -> r.license.status(clock()); else -> null }

    /** Signed key ID of the stored key (e.g. "founder-01"), or null. */
    fun keyId(): String? = when (val r = current()) {
        is PremiumLicense.Result.Valid -> r.license.keyId; is PremiumLicense.Result.Expired -> r.license.keyId; else -> null }?.takeIf { it.isNotEmpty() }

    fun remove() { file.delete() }

    companion object {
        fun message(r: PremiumLicense.Result, now: Long): String = when (r) {
            is PremiumLicense.Result.Valid -> "Unlocked: " + r.license.status(now)
            is PremiumLicense.Result.Expired -> "This key has expired (${r.license.status(now).substringAfter("(").removeSuffix(")")})."
            is PremiumLicense.Result.Invalid -> when (r.reason) {
                PremiumLicense.REASON_RETIRED_KEY -> "This is an older retired key (before Nov 25). Use your newer key."
                PremiumLicense.REASON_PHONELINK_CODE -> "That's a My Number code. Enter it in My Number, not KeyLine Plus."
                else -> "That key isn't valid: ${r.reason}."
            }
        }
    }
}
