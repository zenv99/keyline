package pc.android.phonelink

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Phone Link unlock code, checked offline on the phone (owner, Dec 16, 2026 10:28 AM: option 2, unlock codes).
 * Ed25519 (RFC 8032) from Bouncy Castle, the library the app already uses. No crypto of our own, no server, no account.
 *
 * Code:    Crockford base32 of (payload || sig), shown in groups of 4, e.g. "7K2M-9QXA-...". Dashes, spaces and case are ignored.
 * Payload: version(1)=1 | plan(1) | expiresAt(4, Unix seconds) | nonce(6, random)   = 12 bytes
 * sig:     Ed25519 over "keyline-phonelink-code-v1\u0000" || payload, by the Archon Phone Link signing key.
 *          The domain string differs from the Plus key and the old KL-LINK key, so none of them can be read as another.
 * 12 + 64 = 76 bytes = 122 base32 characters (152 with dashes). The code holds no device ID, phone number, JMP data or email.
 */
object PhoneLinkLicense {
    const val VERSION: Byte = 1
    const val PAYLOAD_LEN = 12
    const val SIG_LEN = 64
    private val DOMAIN = "keyline-phonelink-code-v1\u0000".toByteArray(Charsets.US_ASCII)

    /** Codes are time-limited: monthly 35 days, yearly 370 days from issue. Renewal = enter the new code. */
    enum class Plan(val code: Byte, val days: Int) {
        ONE_YEAR(1, 370), MONTHLY(2, 35);
        val maxSeconds: Long get() = days * 86_400L
        companion object { fun of(code: Byte) = entries.firstOrNull { it.code == code } }
    }
    /** End time the signer puts in a code issued at [issuedAtSec]. */
    fun endsAtFor(plan: Plan, issuedAtSec: Long): Long = issuedAtSec + plan.maxSeconds
    /** Clock slack when checking a code's length against its plan. */
    const val SKEW_SECONDS = 86_400L

    data class License(val plan: Plan, val endsAt: Long, val purchaseId: ByteArray) {
        fun activeAt(nowSec: Long) = nowSec < endsAt
        /** "2027-12-01" (UTC date). */
        val endDate: String get() = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(endsAt))
        /** Short code ID, e.g. "PL-3F9A-1C77-0B2E". Derived from the random nonce only. */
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

    /** TEST public key (Dec 16, 2026). Kept for tests only; the app does not trust it. */
    const val TEST_PUBLIC_KEY_HEX = "27d3338ceee6b2589d3bb8649aa6a46dcbde4ca834c720d1cac1df3cced8e237"
    /** Real Archon Phone Link signing key (public half, Ed25519, made Dec 16, 2026). The private half never leaves the signing box. */
    const val REAL_PUBLIC_KEY_HEX = "9b5e8e99040faff833cfe14991cb44d2fe1754eb248a80624dd39a4ad3eb8a89"
    const val USING_TEST_KEY = false
    val PUBLIC_KEY: ByteArray get() = hex(if (USING_TEST_KEY) TEST_PUBLIC_KEY_HEX else REAL_PUBLIC_KEY_HEX)
    const val REASON_PLUS_KEY = "keyline plus key"

    fun verify(code: String, nowSec: Long, publicKey: ByteArray = PUBLIC_KEY): Result {
        if (code.filterNot { it.isWhitespace() }.startsWith("KL-PLUS-", ignoreCase = true)) return Result.Invalid(REASON_PLUS_KEY)
        val raw = base32Decode(code) ?: return Result.Invalid("damaged code")
        if (raw.size != PAYLOAD_LEN + SIG_LEN) return Result.Invalid("damaged code")
        val payload = raw.copyOfRange(0, PAYLOAD_LEN); val sig = raw.copyOfRange(PAYLOAD_LEN, raw.size)
        val ok = try {
            Ed25519Signer().apply { init(false, Ed25519PublicKeyParameters(publicKey, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }.verifySignature(sig)
        } catch (e: Exception) { false }
        if (!ok) return Result.Invalid("signature check failed")
        val b = ByteBuffer.wrap(payload)
        if (b.get() != VERSION) return Result.Invalid("unsupported code version")
        val plan = Plan.of(b.get()) ?: return Result.Invalid("unknown plan")
        val end = b.int.toLong() and 0xFFFFFFFFL; if (end <= 0) return Result.Invalid("bad end date")
        val id = ByteArray(6).also { b.get(it) }
        if (end - nowSec > plan.maxSeconds + SKEW_SECONDS) return Result.Invalid("code runs longer than its plan")
        val lic = License(plan, end, id)
        return if (lic.activeAt(nowSec)) Result.Valid(lic) else Result.Expired(lic)
    }

    /** Minting: only for the Worker that issues codes after payment, and tests. Needs the signing private seed. */
    fun mint(seed: ByteArray, plan: Plan, endsAt: Long, random: SecureRandom = SecureRandom()): String {
        require(seed.size == 32 && endsAt in 1..0xFFFFFFFFL)
        val nonce = ByteArray(6).also(random::nextBytes)
        val payload = ByteBuffer.allocate(PAYLOAD_LEN).put(VERSION).put(plan.code).putInt(endsAt.toInt()).put(nonce).array()
        val s = Ed25519Signer().apply { init(true, Ed25519PrivateKeyParameters(seed, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }
        return group(base32Encode(payload + s.generateSignature()))
    }

    // ---- Crockford base32 (no I, L, O, U; decoding accepts lower case and O->0, I/L->1) ----
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun base32Encode(data: ByteArray): String {
        val sb = StringBuilder(); var buf = 0; var bits = 0
        for (x in data) {
            buf = (buf shl 8) or (x.toInt() and 0xFF); bits += 8
            while (bits >= 5) { bits -= 5; sb.append(ALPHABET[(buf shr bits) and 31]) }
        }
        if (bits > 0) sb.append(ALPHABET[(buf shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun base32Decode(text: String): ByteArray? {
        val out = ArrayList<Byte>(); var buf = 0; var bits = 0
        for (c0 in text) {
            if (c0.isWhitespace() || c0 == '-') continue
            val c = when (val u = c0.uppercaseChar()) { 'O' -> '0'; 'I', 'L' -> '1'; else -> u }
            val v = ALPHABET.indexOf(c); if (v < 0) return null
            buf = (buf shl 5) or v; bits += 5
            if (bits >= 8) { bits -= 8; out.add(((buf shr bits) and 0xFF).toByte()) }
        }
        // leftover bits must be zero padding
        if (bits >= 5 || (buf and ((1 shl bits) - 1)) != 0) return null
        return out.toByteArray()
    }

    private fun group(s: String) = s.chunked(4).joinToString("-")
}
