package pc.license

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * Keyline Plus keys, verified fully offline (no server, no account, no payment SDK).
 *
 * Token:   KL-PLUS-<base64url(payload || sig)>
 * Payload (big-endian, 23..55 bytes):
 *   version(1)=1 | tier(1) | expiry(8, Unix seconds; 0 = lifetime) | nonce(12, random) | idLen(1) | keyId(idLen, 0..32)
 * keyId is a short public label for the key, lowercase [a-z0-9-] (e.g. "founder-01" or "sample-01"); it is signed,
 * shown in Settings, and lets keys be listed / matched to buyers without storing anything about the buyer in the key.
 * sig:     Ed25519 (RFC 8032, Bouncy Castle) over  "keyline-plus-v1\u0000" || payload, by the licensing MASTER key.
 * The app only holds [MASTER_PUBLIC_KEY_HEX]; the private key stays in keys-local/ on the minting machine.
 *
 * Keys are bearer tokens: anyone holding one can unlock Plus on any device (no device binding, no revocation in v1).
 */
object PremiumLicense {
    const val PREFIX = "KL-PLUS-"
    const val VERSION: Byte = 1
    const val FIXED_LEN = 23
    const val MAX_ID = 32
    private val ID_RE = Regex("^[a-z0-9-]{0,32}$")
    fun validKeyId(id: String) = ID_RE.matches(id)
    const val SIG_LEN = 64
    private val DOMAIN = "keyline-plus-v1\u0000".toByteArray(Charsets.US_ASCII)

        /** Licensing master public key (keys-local/license-master.pub, rotated 25 Nov 2026). */
    const val MASTER_PUBLIC_KEY_HEX = "e7ffb17d502dff717943218d002b96aafda4ca58dc18c1d691fc2f14e63c4dbc"

    /** Retired pre-Nov 25 2026 licensing master public keys (v2 and v1), used only to show a clear message. */
    val RETIRED_PUBLIC_KEYS_HEX = listOf(
        "f6b0c7ca2861dd04584b18bae3d80fb09529bc3e0ddd6ceefc161531fd1d40f2",
        "eb9774cc5cc6d920d32232c7aa513f674913153d6222e03f34d499a27b71304b",
        "80ddf71d1777d5569330e4c896086842c39145632dd049c10df1d4e69ad04a1a",
    )

    const val REASON_RETIRED_KEY = "retired key"
    const val REASON_PHONELINK_CODE = "my number code"
    private val PHONELINK_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** True when [token] has the shape of a My Number / Phone Link unlock code (122 Crockford base32 chars). */
    fun looksLikePhoneLinkCode(token: String): Boolean {
        val clean = token.filterNot { it.isWhitespace() || it == '-' }.uppercase()
        if (clean.length != 122) return false
        return clean.all { c ->
            val mapped = when (c) { 'O' -> '0'; 'I', 'L' -> '1'; else -> c }
            mapped in PHONELINK_ALPHABET
        }
    }

    enum class Tier(val code: Byte, val label: String) {
        FREE(0, "Free"), PLUS(1, "Plus"), FOUNDER(2, "Founder");
        companion object { fun of(code: Byte) = entries.firstOrNull { it.code == code } }
    }

    data class License(val tier: Tier, val expiresAt: Long, val nonce: ByteArray, val keyId: String = "") {
        val lifetime get() = expiresAt == 0L
        fun activeAt(nowSec: Long) = lifetime || nowSec < expiresAt
        /** One plain sentence for Settings, e.g. "Founder (Lifetime)". */
        fun status(nowSec: Long): String = "${tier.label} (" + when {
            lifetime -> "Lifetime"
            activeAt(nowSec) -> "until ${date(expiresAt)}"
            else -> "expired ${date(expiresAt)}"
        } + ")"
        /** Status plus the key ID, e.g. "Founder (Lifetime) · key founder-01". */
        fun statusWithId(nowSec: Long) = status(nowSec) + (if (keyId.isNotEmpty()) " · key $keyId" else "")
        override fun equals(other: Any?) = other is License && other.tier == tier && other.expiresAt == expiresAt && other.nonce.contentEquals(nonce) && other.keyId == keyId
        override fun hashCode() = (tier.hashCode() * 31 + expiresAt.hashCode()) * 31 + nonce.contentHashCode()
    }

    sealed class Result {
        data class Valid(val license: License) : Result()
        data class Expired(val license: License) : Result()
        data class Invalid(val reason: String) : Result()
    }

    private fun date(sec: Long) = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(sec))
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** Verifies a pasted key. Whitespace / line breaks (from chat apps) are ignored; anything else must match exactly. */
    private fun verifySig(pub: ByteArray, payload: ByteArray, sig: ByteArray): Boolean = try {
        Ed25519Signer().apply { init(false, Ed25519PublicKeyParameters(pub, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }.verifySignature(sig)
    } catch (_: Exception) { false }

    fun verify(
        token: String,
        nowSec: Long,
        masterPublicKey: ByteArray = hex(MASTER_PUBLIC_KEY_HEX),
        retiredPublicKeys: List<ByteArray> = RETIRED_PUBLIC_KEYS_HEX.map(::hex),
    ): Result {
        val uncommented = token.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.joinToString("")
        val t = uncommented.filterNot { it.isWhitespace() }
        if (!t.startsWith(PREFIX)) {
            return if (looksLikePhoneLinkCode(token)) Result.Invalid(REASON_PHONELINK_CODE) else Result.Invalid("not a valid license token")
        }
        val raw = try { Base64.getUrlDecoder().decode(t.removePrefix(PREFIX)) } catch (e: IllegalArgumentException) { return Result.Invalid("damaged key") }
        if (raw.size < FIXED_LEN + SIG_LEN || raw.size > FIXED_LEN + MAX_ID + SIG_LEN) return Result.Invalid("damaged key")
        val plen = raw.size - SIG_LEN
        if (raw[FIXED_LEN - 1].toInt() and 0xff != plen - FIXED_LEN) return Result.Invalid("damaged key")
        val payload = raw.copyOfRange(0, plen); val sig = raw.copyOfRange(plen, raw.size)
        if (!verifySig(masterPublicKey, payload, sig)) {
            if (retiredPublicKeys.any { verifySig(it, payload, sig) }) return Result.Invalid(REASON_RETIRED_KEY)
            return Result.Invalid("signature check failed")
        }
        val b = ByteBuffer.wrap(payload)
        if (b.get() != VERSION) return Result.Invalid("unsupported key version")
        val tier = Tier.of(b.get()) ?: return Result.Invalid("unknown tier")
        val exp = b.long; if (exp < 0) return Result.Invalid("bad expiry")
        val nonce = ByteArray(12).also { b.get(it) }
        val id = ByteArray(b.get().toInt() and 0xff).also { b.get(it) }.toString(Charsets.US_ASCII)
        if (!validKeyId(id)) return Result.Invalid("bad key id")
        val lic = License(tier, exp, nonce, id)
        return if (lic.activeAt(nowSec)) Result.Valid(lic) else Result.Expired(lic)
    }

    /** Minting (only used by scripts/mint-key.sh and tests; needs the master private seed). */
    fun mint(masterSeed: ByteArray, tier: Tier, expiresAt: Long, keyId: String = "", random: SecureRandom = SecureRandom()): String {
        require(masterSeed.size == 32 && expiresAt >= 0); require(validKeyId(keyId)) { "key id must be 0-32 chars of a-z 0-9 -" }
        val nonce = ByteArray(12).also(random::nextBytes); val id = keyId.toByteArray(Charsets.US_ASCII)
        val payload = ByteBuffer.allocate(FIXED_LEN + id.size).put(VERSION).put(tier.code).putLong(expiresAt).put(nonce).put(id.size.toByte()).put(id).array()
        val s = Ed25519Signer().apply { init(true, Ed25519PrivateKeyParameters(masterSeed, 0)); update(DOMAIN, 0, DOMAIN.size); update(payload, 0, payload.size) }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload + s.generateSignature())
    }

    fun publicKeyOf(masterSeed: ByteArray): ByteArray = Ed25519PrivateKeyParameters(masterSeed, 0).generatePublicKey().encoded
}
