package pc.voice

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64

/**
 * Private call wire format (M5). Audited primitives only (Bouncy Castle): X25519, HKDF-SHA256, ChaCha20-Poly1305.
 * NOT new crypto, but our composition of them still needs the external review planned for M10.
 *
 * 1. The callee hosts a fresh onion service per call and sends [OnionOffer] (address, port, 32-byte psk, 16-byte tag)
 *    inside the SimpleX call offer, i.e. through SimpleX's end-to-end encrypted, authenticated session.
 * 2. Caller connects through Tor and sends  "PCV1" || tag || eC (X25519 ephemeral).  Callee answers  eS.
 * 3. Both derive  k = HKDF(ikm = X25519(e,e'), salt = psk, info = "pc-voice-v1" || tag || eC || eS)  -> 2 x 32-byte keys
 *    (caller->callee, callee->caller). psk authenticates (only the two SimpleX endpoints know it); the ephemeral DH gives
 *    forward secrecy even if the offer is later exposed. The onion service itself also authenticates the callee.
 * 4. Frames:  u16 len || ChaCha20-Poly1305(key_dir, nonce = 0^4 || u64 seq, aad = u64 seq, plaintext)
 *    plaintext = u32 senderMs || u8 type || payload. seq starts at 0 and must increase by exactly 1 (no replay, no reorder: TCP).
 *    Frame 0 in each direction is CONFIRM ("pc-voice-ok"); a failed open = ENCRYPTION_FAILED, the stream is dropped.
 */
data class OnionOffer(val onion: String, val port: Int, val psk: ByteArray, val tag: ByteArray) {
    init { require(onion.matches(Regex("[a-z2-7]{56}\\.onion"))); require(port in 1..65535 && psk.size == 32 && tag.size == 16) }
    fun toText() = "$PREFIX${onion}:$port:${b64(psk)}:${b64(tag)}"
    companion object {
        const val PREFIX = "pc-onion-v1:"
        fun isOffer(t: String) = t.startsWith(PREFIX)
        fun parse(t: String): OnionOffer? = runCatching {
            val p = t.removePrefix(PREFIX).split(':'); require(t.startsWith(PREFIX) && p.size == 4)
            OnionOffer(p[0], p[1].toInt(), unb64(p[2]), unb64(p[3]))
        }.getOrNull()
        fun create(onion: String, port: Int, rng: SecureRandom = SecureRandom()) =
            OnionOffer(onion, port, ByteArray(32).also(rng::nextBytes), ByteArray(16).also(rng::nextBytes))
        private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        private fun unb64(s: String) = Base64.getUrlDecoder().decode(s)
    }
    override fun equals(other: Any?) = other is OnionOffer && onion == other.onion && port == other.port && psk.contentEquals(other.psk) && tag.contentEquals(other.tag)
    override fun hashCode() = onion.hashCode()
}

class VoiceCryptoException(msg: String) : IOException(msg)

object FrameType { const val CONFIRM = 0; const val AUDIO = 1; const val PING = 2; const val PONG = 3; const val BYE = 4 }
class Frame(val seq: Long, val senderMs: Int, val type: Int, val payload: ByteArray)

/** One direction of the encrypted frame stream. Not thread-safe per direction (one writer, one reader). */
class FrameCipher(private val key: ByteArray) {
    var seq = 0L; private set
    private fun nonce(s: Long) = ByteArray(12).also { for (i in 0 until 8) it[4 + i] = (s ushr (56 - 8 * i)).toByte() }
    private fun aad(s: Long) = nonce(s).copyOfRange(4, 12)
    fun seal(senderMs: Int, type: Int, payload: ByteArray): ByteArray {
        val pt = ByteArray(5 + payload.size); for (i in 0 until 4) pt[i] = (senderMs ushr (24 - 8 * i)).toByte(); pt[4] = type.toByte(); payload.copyInto(pt, 5)
        val c = ChaCha20Poly1305(); c.init(true, AEADParameters(KeyParameter(key), 128, nonce(seq), aad(seq)))
        val out = ByteArray(c.getOutputSize(pt.size)); val n = c.processBytes(pt, 0, pt.size, out, 0); c.doFinal(out, n); seq++; return out
    }
    fun open(ct: ByteArray): Frame {
        val c = ChaCha20Poly1305(); c.init(false, AEADParameters(KeyParameter(key), 128, nonce(seq), aad(seq)))
        val out = ByteArray(c.getOutputSize(ct.size))
        try { val n = c.processBytes(ct, 0, ct.size, out, 0); c.doFinal(out, n) } catch (e: Exception) { throw VoiceCryptoException("frame $seq failed authentication") }
        if (out.size < 5) throw VoiceCryptoException("short frame")
        val ms = ((out[0].toInt() and 0xFF) shl 24) or ((out[1].toInt() and 0xFF) shl 16) or ((out[2].toInt() and 0xFF) shl 8) or (out[3].toInt() and 0xFF)
        return Frame(seq++, ms, out[4].toInt() and 0xFF, out.copyOfRange(5, out.size))
    }
}

class SessionKeys(val send: FrameCipher, val recv: FrameCipher)

object VoiceHandshake {
    private val MAGIC = "PCV1".toByteArray()
    private val CONFIRM = "pc-voice-ok".toByteArray()
    const val MAX_FRAME = 1500

    private fun derive(shared: ByteArray, psk: ByteArray, tag: ByteArray, eC: ByteArray, eS: ByteArray): Pair<ByteArray, ByteArray> {
        if (shared.all { it == 0.toByte() }) throw VoiceCryptoException("low-order X25519 point")
        val g = HKDFBytesGenerator(SHA256Digest()); g.init(HKDFParameters(shared, psk, "pc-voice-v1".toByteArray() + tag + eC + eS))
        val k = ByteArray(64); g.generateBytes(k, 0, 64); return k.copyOfRange(0, 32) to k.copyOfRange(32, 64)
    }

    /** Caller side, after the Tor stream to the offer's onion is open. */
    fun caller(offer: OnionOffer, inp: DataInputStream, out: DataOutputStream, rng: SecureRandom = SecureRandom()): SessionKeys {
        val sk = ByteArray(32); X25519.generatePrivateKey(rng, sk); val eC = ByteArray(32); X25519.generatePublicKey(sk, 0, eC, 0)
        out.write(MAGIC); out.write(offer.tag); out.write(eC); out.flush()
        val eS = ByteArray(32); inp.readFully(eS)
        val sh = ByteArray(32); X25519.calculateAgreement(sk, 0, eS, 0, sh, 0); sk.fill(0)
        val (c2s, s2c) = derive(sh, offer.psk, offer.tag, eC, eS); sh.fill(0)
        return confirm(SessionKeys(FrameCipher(c2s), FrameCipher(s2c)), inp, out)
    }

    /** Callee side, on the socket accepted from the onion service. */
    fun callee(offer: OnionOffer, inp: DataInputStream, out: DataOutputStream, rng: SecureRandom = SecureRandom()): SessionKeys {
        val m = ByteArray(4); inp.readFully(m); if (!m.contentEquals(MAGIC)) throw VoiceCryptoException("bad magic")
        val tag = ByteArray(16); inp.readFully(tag); if (!java.security.MessageDigest.isEqual(tag, offer.tag)) throw VoiceCryptoException("wrong call tag")
        val eC = ByteArray(32); inp.readFully(eC)
        val sk = ByteArray(32); X25519.generatePrivateKey(rng, sk); val eS = ByteArray(32); X25519.generatePublicKey(sk, 0, eS, 0)
        out.write(eS); out.flush()
        val sh = ByteArray(32); X25519.calculateAgreement(sk, 0, eC, 0, sh, 0); sk.fill(0)
        val (c2s, s2c) = derive(sh, offer.psk, offer.tag, eC, eS); sh.fill(0)
        return confirm(SessionKeys(FrameCipher(s2c), FrameCipher(c2s)), inp, out)
    }

    private fun confirm(k: SessionKeys, inp: DataInputStream, out: DataOutputStream): SessionKeys {
        writeFrame(out, k.send.seal(0, FrameType.CONFIRM, CONFIRM)); out.flush()
        val f = k.recv.open(readFrame(inp))
        if (f.type != FrameType.CONFIRM || !f.payload.contentEquals(CONFIRM)) throw VoiceCryptoException("bad confirm")
        return k
    }

    fun writeFrame(out: DataOutputStream, ct: ByteArray) { require(ct.size <= MAX_FRAME); out.writeShort(ct.size); out.write(ct) }
    fun readFrame(inp: DataInputStream): ByteArray { val n = inp.readUnsignedShort(); if (n > MAX_FRAME || n < 16) throw VoiceCryptoException("bad length $n"); return ByteArray(n).also { inp.readFully(it) } }
}
