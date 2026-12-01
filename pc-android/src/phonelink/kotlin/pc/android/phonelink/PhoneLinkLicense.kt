package pc.android.phonelink

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import pc.license.PremiumLicense
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * Phone Link unlock key, checked offline on the phone (same pattern as the Plus key and the Secure Keyboard key:
 * Ed25519 from Bouncy Castle, no crypto of our own, no licence server, no periodic check).
 *
 * Token:   KL-LINK-<base64url(payload || sig)>
 * Payload: version(1)=1 | plan(1) | endsAt(8, Unix seconds) | purchaseId(12, random)   = 22 bytes
 * sig:     Ed25519 over "keyline-phonelink-v1\u0000" || payload, by the licensing master key (keys-local/license-master.key).
 *          The domain string keeps a Phone Link key from ever being read as a Plus key and the other way round.
 * The key holds no device ID, phone number, JMP data or email (14.1 ANSWER-14.1-BACKUPS-LICENCE §c).
 */
object PhoneLinkLicense {
    const val PREFIX = "KL-LINK-"
    const val VERSION: Byte = 1
    const val PAYLOAD_LEN = 22
    const val SIG_LEN = 64
    private val DOMAIN = "keyline-phonelink-v1\u0000".toByteArray(Charsets.US_ASCII)

    /**
     * Owner 6:35 PM: keys are time-limited. Monthly keys run 35 days; yearly keys 1 year plus [graceDays].
     * Renewal = enter the new key. A key whose end date is further away than its plan allows is rejected.
     */
    enum class Plan(val code: Byte, val days: Int, val graceDays: Int) {
        ONE_YEAR(1, 365, 14), MONTHLY(2, 35, 0);
        val maxSeconds: Long get() = (days + graceDays) * 86_400L
        companion object { fun of(code: Byte) = entries.firstOrNull { it.code == code } }
    }
    /** End date the purchase-time signer puts in a key bought at [purchasedAtSec]. */
    fun endsAtFor(plan: Plan, purchasedAtSec: Long): Long = purchasedAtSec + plan.maxSeconds
    /** Clock slack when checking a key's length against its plan. */
    const val SKEW_SECONDS = 86_400L

    data class License(val plan: Plan, val endsAt: Long, val purchaseId: ByteArray) {
        fun activeAt(nowSec: Long) = nowSec < endsAt
        /** "2027-12-01" (UTC date). */
        val endDate: String get() = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(endsAt))
        /** Short purchase ID for refunds, e.g. "PL-3F9A-1C77-0B2E". Derived from the random ID only. */
        val purchaseIdLabel: String get() = "PL-" + purchaseId.copyOfRange(0, 6).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("-")
        override fun equals(other: Any?) = other is License && other.plan == plan && other.endsAt == endsAt && other.purchaseId.contentEquals(purchaseId)
        override fun hashCode() = (plan.hashCode() * 31 + endsAt.hashCode()) * 31 + purchaseId.contentHashCode()
    }

    sealed class Result {
        data class Valid(val license: License) : Result()
        data class Expired(val license: License) : Result()
        data class Invalid(val reason: String) : Result()
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** Built-in public key: the existing licensing master key (keys-local/license-master.pub). */
    val MASTER_PUBLIC_KEY: ByteArray get() = hex(PremiumLicense.MASTER_PUBLIC_KEY_HEX)

    fun verify(token: String, nowSec: Long, masterPublicKey: ByteArray = MASTER_PUBLIC_KEY): Result {
        val t = token.filterNot { it.isWhitespace() }
        if (!t.startsWith(PREFIX)) return Result.Invalid("not a Phone Link key")
        val raw = try { Base64.getUrlDecoder().decode(t.removePrefix(PREFIX)) } catch (e: IllegalArgumentException) { return Result.Invalid("damaged key") }
        if (raw.size != PAYLOAD_LEN + SIG_LEN) return Result.Invalid("damaged key")
        val payload = raw.copyOfRange(0, PAYLOAD_LEN); val sig = raw.copyOfRange(PAYLOAD_LEN, raw.size)
        val ok = try {
            Ed25519Signer().apply { init(false, Ed25519PublicKeyParameters(masterPublicKey, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }.verifySignature(sig)
        } catch (e: Exception) { false }
        if (!ok) return Result.Invalid("signature check failed")
        val b = ByteBuffer.wrap(payload)
        if (b.get() != VERSION) return Result.Invalid("unsupported key version")
        val plan = Plan.of(b.get()) ?: return Result.Invalid("unknown plan")
        val end = b.long; if (end <= 0) return Result.Invalid("bad end date")
        val id = ByteArray(12).also { b.get(it) }
        if (end - nowSec > plan.maxSeconds + SKEW_SECONDS) return Result.Invalid("key runs longer than its plan")
        val lic = License(plan, end, id)
        return if (lic.activeAt(nowSec)) Result.Valid(lic) else Result.Expired(lic)
    }

    /** Minting: only for the purchase-time signer (not built yet) and tests. Needs the master private seed. */
    fun mint(masterSeed: ByteArray, plan: Plan, endsAt: Long, random: SecureRandom = SecureRandom()): String {
        require(masterSeed.size == 32 && endsAt > 0)
        val id = ByteArray(12).also(random::nextBytes)
        val payload = ByteBuffer.allocate(PAYLOAD_LEN).put(VERSION).put(plan.code).putLong(endsAt).put(id).array()
        val s = Ed25519Signer().apply { init(true, Ed25519PrivateKeyParameters(masterSeed, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload + s.generateSignature())
    }
}
