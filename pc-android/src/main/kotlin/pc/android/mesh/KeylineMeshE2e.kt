package pc.android.mesh

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import pc.identity.Crypto
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64

/**
 * Extra KeyLine end-to-end encryption layer over Meshtastic one-to-one messages (wire format KLM1).
 *
 * Reuses only established, audited primitives already bundled in pc-identity (Bouncy Castle):
 * - X25519 (RFC 7748) static-static + per-message ephemeral-static Diffie-Hellman
 * - HKDF-SHA256 (RFC 5869) directional key derivation bound to both static public keys and msgSeq
 * - ChaCha20-Poly1305 (RFC 8439) AEAD with 128-bit authentication tag per fragment
 *
 * Separate from SimpleX internet ratchet state so lossy/out-of-order LoRa traffic can never
 * desynchronize internet chats. Every encoded fragment fits strictly within Meshtastic
 * DATA_PAYLOAD_LEN (233 bytes) on PortNum.PRIVATE_APP (256).
 */
object KeylineMeshE2e {
    val MAGIC: ByteArray = "KLM1".toByteArray(Charsets.US_ASCII)
    const val HEADER_LEN: Int = 50 // 4 magic + 8 senderKeyTag + 4 msgSeq + 1 fragIdx + 1 fragCnt + 32 ephPub
    const val AEAD_TAG_LEN: Int = 16
    const val MAX_FRAGMENTS: Int = 8
    const val MAX_FRAG_PLAINTEXT_BYTES: Int = MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES - HEADER_LEN - AEAD_TAG_LEN // 167
    const val MAX_E2E_PLAINTEXT_BYTES: Int = MAX_FRAG_PLAINTEXT_BYTES * MAX_FRAGMENTS // 1336
    const val KEY_CARD_PREFIX: String = "klmesh1:"
    private const val KEY_CARD_VERSION: Byte = 0x01

    private val KEY_ID_DOMAIN = "kl-mesh-keyid-v1".toByteArray(Charsets.US_ASCII)
    private val FP_DOMAIN = "kl-mesh-fp-v1".toByteArray(Charsets.US_ASCII)
    private val HKDF_INFO_PREFIX = "kl-mesh-e2e-v1".toByteArray(Charsets.US_ASCII)

    data class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
        init { require(privateKey.size == 32 && publicKey.size == 32) { "X25519 keys must be 32 bytes" } }
    }

    data class ParsedKeyCard(val publicKey: ByteArray, val nodeNum: Long?)

    sealed class DecryptFragmentResult {
        data class Ok(val msgSeq: Long, val fragIndex: Int, val fragCount: Int, val chunk: ByteArray) : DecryptFragmentResult()
        data object NotKlm1 : DecryptFragmentResult()
        data object KeyMismatch : DecryptFragmentResult()
        data object AuthFailed : DecryptFragmentResult()
    }

    fun generateKeyPair(rng: SecureRandom = Crypto.rng): KeyPair {
        val priv = ByteArray(32)
        X25519.generatePrivateKey(rng, priv)
        val pub = ByteArray(32)
        X25519.generatePublicKey(priv, 0, pub, 0)
        return KeyPair(priv, pub)
    }

    fun keyTag(pubKey: ByteArray): ByteArray {
        require(pubKey.size == 32)
        return Crypto.sha256(KEY_ID_DOMAIN, pubKey).copyOfRange(0, 8)
    }

    /** 60-digit symmetric safety code (same layout as KeyLine SafetyCode) for out-of-band verification. */
    fun safetyCodeForPair(pubA: ByteArray, pubB: ByteArray): String {
        require(pubA.size == 32 && pubB.size == 32)
        val fpA = fingerprint30(pubA)
        val fpB = fingerprint30(pubB)
        return listOf(fpA, fpB).sorted().joinToString("")
    }

    fun formatSafetyCode(code60: String): String =
        code60.chunked(5).chunked(4).joinToString("\n") { it.joinToString(" ") }

    private fun fingerprint30(pub: ByteArray): String {
        val h = Crypto.sha256(FP_DOMAIN, pub)
        return (0 until 6).joinToString("") { c ->
            var v = 0L
            for (i in 0 until 5) v = (v shl 8) or (h[c * 5 + i].toLong() and 0xFFL)
            (v % 100000L).toString().padStart(5, '0')
        }
    }

    /** Encodes a compact QR / shareable text key card: klmesh1:<base64url(ver || pub32 [|| nodeNum4])>. */
    fun encodeKeyCard(pubKey: ByteArray, nodeNum: Long? = null): String {
        require(pubKey.size == 32)
        val raw = if (nodeNum != null && nodeNum != 0L) {
            ByteArray(37).also {
                it[0] = KEY_CARD_VERSION
                pubKey.copyInto(it, 1)
                writeU32BE(it, 33, nodeNum)
            }
        } else {
            ByteArray(33).also {
                it[0] = KEY_CARD_VERSION
                pubKey.copyInto(it, 1)
            }
        }
        return KEY_CARD_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    fun parseKeyCard(input: String): ParsedKeyCard? {
        val trimmed = input.trim()
        if (!trimmed.startsWith(KEY_CARD_PREFIX)) return null
        val raw = try {
            Base64.getUrlDecoder().decode(trimmed.removePrefix(KEY_CARD_PREFIX))
        } catch (_: Exception) {
            return null
        }
        if (raw.size != 33 && raw.size != 37) return null
        if (raw[0] != KEY_CARD_VERSION) return null
        val pub = raw.copyOfRange(1, 33)
        if (pub.all { it == 0.toByte() }) return null
        val nodeNum = if (raw.size == 37) readU32BE(raw, 33).takeIf { it != 0L } else null
        return ParsedKeyCard(pub, nodeNum)
    }

    fun isKlm1Payload(bytes: ByteArray): Boolean =
        bytes.size >= HEADER_LEN + AEAD_TAG_LEN &&
            bytes[0] == MAGIC[0] && bytes[1] == MAGIC[1] && bytes[2] == MAGIC[2] && bytes[3] == MAGIC[3]

    /**
     * Encrypts and fragments a UTF-8 plaintext into 1..8 KLM1 packets, each strictly <= 233 bytes.
     */
    fun encryptMessage(
        myPrivKey: ByteArray,
        myPubKey: ByteArray,
        peerPubKey: ByteArray,
        msgSeq: Long,
        plaintextUtf8: ByteArray,
        rng: SecureRandom = Crypto.rng,
    ): List<ByteArray> {
        require(myPrivKey.size == 32 && myPubKey.size == 32 && peerPubKey.size == 32) { "Invalid key length" }
        require(msgSeq in 1L..0xFFFFFFFFL) { "Invalid message sequence" }
        require(plaintextUtf8.isNotEmpty() && plaintextUtf8.size <= MAX_E2E_PLAINTEXT_BYTES) {
            "Message size ${plaintextUtf8.size} exceeds limit $MAX_E2E_PLAINTEXT_BYTES"
        }

        val dhStatic = ByteArray(32)
        X25519.calculateAgreement(myPrivKey, 0, peerPubKey, 0, dhStatic, 0)
        if (dhStatic.all { it == 0.toByte() }) throw IllegalArgumentException("Low-order peer public key")

        val ephPriv = ByteArray(32)
        val ephPub = ByteArray(32)
        X25519.generatePrivateKey(rng, ephPriv)
        X25519.generatePublicKey(ephPriv, 0, ephPub, 0)
        val dhEph = ByteArray(32)
        X25519.calculateAgreement(ephPriv, 0, peerPubKey, 0, dhEph, 0)
        ephPriv.fill(0)
        if (dhEph.all { it == 0.toByte() }) {
            dhStatic.fill(0)
            throw IllegalArgumentException("Low-order ephemeral agreement")
        }

        val msgKey = deriveMessageKey(dhStatic, dhEph, senderPub = myPubKey, receiverPub = peerPubKey, msgSeq = msgSeq)
        dhStatic.fill(0)
        dhEph.fill(0)

        try {
            val fragCount = (plaintextUtf8.size + MAX_FRAG_PLAINTEXT_BYTES - 1) / MAX_FRAG_PLAINTEXT_BYTES
            require(fragCount in 1..MAX_FRAGMENTS)
            val senderTag = keyTag(myPubKey)
            val out = ArrayList<ByteArray>(fragCount)
            for (fragIdx in 0 until fragCount) {
                val start = fragIdx * MAX_FRAG_PLAINTEXT_BYTES
                val end = (start + MAX_FRAG_PLAINTEXT_BYTES).coerceAtMost(plaintextUtf8.size)
                val chunk = plaintextUtf8.copyOfRange(start, end)
                val header = buildHeader(senderTag, msgSeq, fragIdx, fragCount, ephPub)
                val nonce = buildNonce(msgSeq, fragIdx, fragCount)
                val aad = buildAad(header, senderPub = myPubKey, receiverPub = peerPubKey)
                val cipher = ChaCha20Poly1305()
                cipher.init(true, AEADParameters(KeyParameter(msgKey), 128, nonce, aad))
                val ct = ByteArray(cipher.getOutputSize(chunk.size))
                val n = cipher.processBytes(chunk, 0, chunk.size, ct, 0)
                cipher.doFinal(ct, n)
                val packet = ByteArray(header.size + ct.size)
                header.copyInto(packet, 0)
                ct.copyInto(packet, header.size)
                check(packet.size <= MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES)
                out.add(packet)
            }
            return out
        } finally {
            msgKey.fill(0)
        }
    }

    /** Authenticates and decrypts a single KLM1 fragment from a pinned peer. */
    fun decryptFragment(
        myPrivKey: ByteArray,
        myPubKey: ByteArray,
        peerPubKey: ByteArray,
        fragmentBytes: ByteArray,
    ): DecryptFragmentResult {
        if (!isKlm1Payload(fragmentBytes)) return DecryptFragmentResult.NotKlm1
        val senderTag = fragmentBytes.copyOfRange(4, 12)
        val expectedTag = keyTag(peerPubKey)
        if (!MessageDigest.isEqual(senderTag, expectedTag)) return DecryptFragmentResult.KeyMismatch

        val msgSeq = readU32BE(fragmentBytes, 12)
        val fragIdx = fragmentBytes[16].toInt() and 0xFF
        val fragCount = fragmentBytes[17].toInt() and 0xFF
        if (msgSeq == 0L || fragCount !in 1..MAX_FRAGMENTS || fragIdx >= fragCount) {
            return DecryptFragmentResult.AuthFailed
        }
        val ephPub = fragmentBytes.copyOfRange(18, 50)
        val header = fragmentBytes.copyOfRange(0, HEADER_LEN)
        val ct = fragmentBytes.copyOfRange(HEADER_LEN, fragmentBytes.size)

        val dhStatic = ByteArray(32)
        val dhEph = ByteArray(32)
        X25519.calculateAgreement(myPrivKey, 0, peerPubKey, 0, dhStatic, 0)
        X25519.calculateAgreement(myPrivKey, 0, ephPub, 0, dhEph, 0)
        if (dhStatic.all { it == 0.toByte() } || dhEph.all { it == 0.toByte() }) {
            dhStatic.fill(0)
            dhEph.fill(0)
            return DecryptFragmentResult.AuthFailed
        }
        val msgKey = deriveMessageKey(dhStatic, dhEph, senderPub = peerPubKey, receiverPub = myPubKey, msgSeq = msgSeq)
        dhStatic.fill(0)
        dhEph.fill(0)

        return try {
            val nonce = buildNonce(msgSeq, fragIdx, fragCount)
            val aad = buildAad(header, senderPub = peerPubKey, receiverPub = myPubKey)
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(msgKey), 128, nonce, aad))
            val pt = ByteArray(cipher.getOutputSize(ct.size))
            val n = cipher.processBytes(ct, 0, ct.size, pt, 0)
            val total = n + cipher.doFinal(pt, n)
            DecryptFragmentResult.Ok(msgSeq, fragIdx, fragCount, pt.copyOf(total))
        } catch (_: Exception) {
            DecryptFragmentResult.AuthFailed
        } finally {
            msgKey.fill(0)
        }
    }

    private fun deriveMessageKey(
        dhStatic: ByteArray,
        dhEph: ByteArray,
        senderPub: ByteArray,
        receiverPub: ByteArray,
        msgSeq: Long,
    ): ByteArray {
        val ikm = dhStatic + dhEph
        val salt = if (Arrays.compareUnsigned(senderPub, receiverPub) <= 0) senderPub + receiverPub else receiverPub + senderPub
        val seqBytes = ByteArray(4).also { writeU32BE(it, 0, msgSeq) }
        val info = HKDF_INFO_PREFIX + senderPub + receiverPub + seqBytes
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(ikm, salt, info))
        val key = ByteArray(32)
        hkdf.generateBytes(key, 0, 32)
        ikm.fill(0)
        return key
    }

    private fun buildHeader(senderTag: ByteArray, msgSeq: Long, fragIdx: Int, fragCount: Int, ephPub: ByteArray): ByteArray {
        val h = ByteArray(HEADER_LEN)
        MAGIC.copyInto(h, 0)
        senderTag.copyInto(h, 4)
        writeU32BE(h, 12, msgSeq)
        h[16] = fragIdx.toByte()
        h[17] = fragCount.toByte()
        ephPub.copyInto(h, 18)
        return h
    }

    private fun buildNonce(msgSeq: Long, fragIdx: Int, fragCount: Int): ByteArray {
        val n = ByteArray(12)
        writeU32BE(n, 4, msgSeq)
        n[8] = fragIdx.toByte()
        n[9] = fragCount.toByte()
        return n
    }

    private fun buildAad(header: ByteArray, senderPub: ByteArray, receiverPub: ByteArray): ByteArray =
        header + senderPub + receiverPub

    private fun writeU32BE(dst: ByteArray, offset: Int, v: Long) {
        dst[offset] = ((v ushr 24) and 0xFFL).toByte()
        dst[offset + 1] = ((v ushr 16) and 0xFFL).toByte()
        dst[offset + 2] = ((v ushr 8) and 0xFFL).toByte()
        dst[offset + 3] = (v and 0xFFL).toByte()
    }

    private fun readU32BE(src: ByteArray, offset: Int): Long =
        ((src[offset].toLong() and 0xFFL) shl 24) or
            ((src[offset + 1].toLong() and 0xFFL) shl 16) or
            ((src[offset + 2].toLong() and 0xFFL) shl 8) or
            (src[offset + 3].toLong() and 0xFFL)
}

/** Standard 64-message sliding-window replay detector (RFC 6479 style). */
object MeshReplayWindow {
    fun isReplay(seq: Long, highestSeq: Long, mask: Long): Boolean {
        if (seq <= 0L) return true
        if (seq > highestSeq) return false
        val diff = highestSeq - seq
        if (diff >= 64L) return true
        return ((mask ushr diff.toInt()) and 1L) != 0L
    }

    /** Call ONLY after AEAD authentication succeeds. */
    fun recordAccepted(seq: Long, highestSeq: Long, mask: Long): Pair<Long, Long> {
        require(seq > 0L)
        if (seq > highestSeq) {
            val shift = seq - highestSeq
            val shifted = if (shift >= 64L) 0L else (mask shl shift.toInt())
            return seq to (shifted or 1L)
        }
        val diff = (highestSeq - seq).toInt()
        return highestSeq to (mask or (1L shl diff))
    }
}

/** Bounded in-memory reassembler for authenticated multi-fragment KLM1 messages. */
internal class MeshFragmentReassembler(private val maxPending: Int = 32) {
    private data class Key(val peerNodeNum: Long, val msgSeq: Long)
    private class Bucket(val fragCount: Int) {
        val chunks = arrayOfNulls<ByteArray>(fragCount)
        var received = 0
    }

    private val pending = LinkedHashMap<Key, Bucket>()

    fun addFragment(peerNodeNum: Long, msgSeq: Long, fragIndex: Int, fragCount: Int, chunk: ByteArray): ByteArray? {
        if (fragCount == 1 && fragIndex == 0) return chunk
        val k = Key(peerNodeNum, msgSeq)
        val bucket = pending[k] ?: Bucket(fragCount).also {
            if (pending.size >= maxPending) {
                val oldest = pending.keys.firstOrNull()
                if (oldest != null) pending.remove(oldest)
            }
            pending[k] = it
        }
        if (bucket.fragCount != fragCount) return null
        if (bucket.chunks[fragIndex] == null) {
            bucket.chunks[fragIndex] = chunk
            bucket.received++
        }
        if (bucket.received < bucket.fragCount) return null
        pending.remove(k)
        val totalSize = bucket.chunks.sumOf { it!!.size }
        val combined = ByteArray(totalSize)
        var pos = 0
        for (c in bucket.chunks) {
            c!!.copyInto(combined, pos)
            pos += c.size
        }
        return combined
    }

    fun clearForPeer(peerNodeNum: Long) {
        pending.keys.removeAll { it.peerNodeNum == peerNodeNum }
    }
}
