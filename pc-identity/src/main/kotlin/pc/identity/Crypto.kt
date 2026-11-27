package pc.identity

import fr.acinq.secp256k1.Secp256k1
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/** Thin wrappers over audited libraries. Nothing here implements a primitive. */
object Crypto {
    val rng: SecureRandom = SecureRandom()
    fun random(n: Int) = ByteArray(n).also { rng.nextBytes(it) }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val d = SHA256Digest(); parts.forEach { d.update(it, 0, it.size) }
        return ByteArray(32).also { d.doFinal(it, 0) }
    }

    // ---- Ed25519 (Bouncy Castle, RFC 8032 pure Ed25519) ----
    fun ed25519PublicFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == 32); return Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }
    fun ed25519Sign(seed: ByteArray, msg: ByteArray): ByteArray {
        val s = Ed25519Signer(); s.init(true, Ed25519PrivateKeyParameters(seed, 0)); s.update(msg, 0, msg.size); return s.generateSignature()
    }
    fun ed25519Verify(pub: ByteArray, msg: ByteArray, sig: ByteArray): Boolean = try {
        if (pub.size != 32 || sig.size != 64) false else {
            val v = Ed25519Signer(); v.init(false, Ed25519PublicKeyParameters(pub, 0)); v.update(msg, 0, msg.size); v.verifySignature(sig)
        }
    } catch (e: Exception) { false }

    // ---- secp256k1 BIP-340 Schnorr (libsecp256k1 via ACINQ secp256k1-kmp) ----
    fun secpXOnlyPublic(priv: ByteArray): ByteArray {
        require(priv.size == 32 && Secp256k1.secKeyVerify(priv)) { "invalid secp256k1 secret key" }
        return Secp256k1.pubkeyCreate(priv).copyOfRange(1, 33) // uncompressed 65 bytes -> x coordinate
    }
    fun schnorrSign(priv: ByteArray, msg32: ByteArray, aux: ByteArray? = random(32)): ByteArray {
        require(msg32.size == 32); return Secp256k1.signSchnorr(msg32, priv, aux)
    }
    fun schnorrVerify(xOnlyPub: ByteArray, msg32: ByteArray, sig: ByteArray): Boolean = try {
        xOnlyPub.size == 32 && msg32.size == 32 && sig.size == 64 && Secp256k1.verifySchnorr(sig, msg32, xOnlyPub)
    } catch (e: Exception) { false }
    fun newSecpKey(): ByteArray { while (true) { val k = random(32); if (Secp256k1.secKeyVerify(k)) return k } }

    // ---- Argon2id (Bouncy Castle, RFC 9106) ----
    fun argon2id(password: ByteArray, salt: ByteArray, memKiB: Int, iterations: Int, parallelism: Int, outLen: Int): ByteArray {
        val p = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt).withMemoryAsKB(memKiB).withIterations(iterations).withParallelism(parallelism).build()
        val g = Argon2BytesGenerator(); g.init(p)
        return ByteArray(outLen).also { g.generateBytes(password, it) }
    }
}
