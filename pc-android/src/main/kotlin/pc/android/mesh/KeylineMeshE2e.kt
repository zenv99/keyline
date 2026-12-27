package pc.android.mesh

import org.bouncycastle.crypto.hpke.HPKE
import pc.identity.CanonicalWriter
import pc.identity.Crypto
import pc.identity.IdentityKeyPair
import pc.identity.PublicIdentity
import java.security.MessageDigest
import java.util.Base64

/**
 * Extra KeyLine end-to-end encryption layer over Meshtastic one-to-one messages (wire format KLH1).
 *
 * Uses the standardized RFC 9180 HPKE (Hybrid Public Key Encryption) implementation from
 * Bouncy Castle (`org.bouncycastle.crypto.hpke.HPKE` in `org.bouncycastle:bcprov-jdk18on:1.87`),
 * already bundled in KeyLine with no custom cryptographic construction:
 * - Mode: `HPKE.mode_auth` (RFC 9180 §5.1.3 sender-authenticated HPKE: `setupAuthS` / `setupAuthR`)
 * - KEM:  `HPKE.kem_X25519_SHA256` (DHKEM(X25519, HKDF-SHA256))
 * - KDF:  `HPKE.kdf_HKDF_SHA256`
 * - AEAD: `HPKE.aead_CHACHA20_POLY1305` (128-bit Poly1305 tag)
 *
 * Key cards (`klmesh1:...`) optionally carry an RFC 8032 Ed25519 signature (via `pc.identity`)
 * binding the mesh HPKE X25519 public key to the sender's verified KeyLine Ed25519 identity.
 *
 * Separate from SimpleX internet ratchet state so lossy/out-of-order LoRa traffic can never
 * desynchronize internet chats. Every encoded fragment fits strictly within Meshtastic
 * DATA_PAYLOAD_LEN (233 bytes) on PortNum.PRIVATE_APP (256).
 */
object KeylineMeshE2e {
    val MAGIC: ByteArray = "KLH1".toByteArray(Charsets.US_ASCII)
    const val HEADER_LEN: Int = 50 // 4 magic + 8 senderKeyTag + 4 msgSeq + 1 fragIdx + 1 fragCnt + 32 HPKE enc
    const val AEAD_TAG_LEN: Int = 16
    const val MAX_FRAGMENTS: Int = 8
    const val MAX_FRAG_PLAINTEXT_BYTES: Int = MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES - HEADER_LEN - AEAD_TAG_LEN // 167
    const val MAX_E2E_PLAINTEXT_BYTES: Int = MAX_FRAG_PLAINTEXT_BYTES * MAX_FRAGMENTS // 1336
    const val KEY_CARD_PREFIX: String = "klmesh1:"

    private const val KEY_CARD_VERSION_UNBOUND: Byte = 0x01
    private const val KEY_CARD_VERSION_BOUND: Byte = 0x02

    private val KEY_ID_DOMAIN = "kl-mesh-hpke-keyid-v1".toByteArray(Charsets.US_ASCII)
    private val FP_DOMAIN = "kl-mesh-fp-v1".toByteArray(Charsets.US_ASCII)
    private val HPKE_INFO = "keyline-mesh-hpke-v1".toByteArray(Charsets.US_ASCII)
    private const val IDENTITY_BIND_DOMAIN = "kl-mesh-hpke-bind-v1"

    private fun newHpke(): HPKE = HPKE(
        HPKE.mode_auth,
        HPKE.kem_X25519_SHA256,
        HPKE.kdf_HKDF_SHA256,
        HPKE.aead_CHACHA20_POLY1305,
    )

    data class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
        init { require(privateKey.size == 32 && publicKey.size == 32) { "HPKE X25519 keys must be 32 bytes" } }
    }

    data class ParsedKeyCard(
        val publicKey: ByteArray,
        val nodeNum: Long?,
        val keylineIdentityPub: ByteArray? = null,
    )

    sealed class DecryptFragmentResult {
        data class Ok(val msgSeq: Long, val fragIndex: Int, val fragCount: Int, val chunk: ByteArray) : DecryptFragmentResult()
        data object NotHpke : DecryptFragmentResult()
        data object KeyMismatch : DecryptFragmentResult()
        data object AuthFailed : DecryptFragmentResult()
    }

    fun generateKeyPair(): KeyPair {
        val hpke = newHpke()
        val kp = hpke.generatePrivateKey()
        return KeyPair(
            privateKey = hpke.serializePrivateKey(kp.private),
            publicKey = hpke.serializePublicKey(kp.public),
        )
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

    private fun identityBindingStatement(hpkePub: ByteArray, identityPub: ByteArray): ByteArray =
        CanonicalWriter(IDENTITY_BIND_DOMAIN).bytes(hpkePub).bytes(identityPub).toByteArray()

    /**
     * Encodes a compact QR / shareable text key card:
     * - Without [identity]: v1 `klmesh1:<b64url(0x01 || hpkePub32 [|| nodeNum4])>`
     * - With [identity]:    v2 `klmesh1:<b64url(0x02 || hpkePub32 || hasNode1 [|| nodeNum4] || ed25519Pub32 || ed25519Sig64)>`
     *   binding the HPKE public key to the sender's KeyLine Ed25519 identity.
     */
    fun encodeKeyCard(
        pubKey: ByteArray,
        nodeNum: Long? = null,
        identity: IdentityKeyPair? = null,
    ): String {
        require(pubKey.size == 32)
        val validNode = nodeNum?.takeIf { it != 0L }
        val raw = if (identity == null) {
            val base = byteArrayOf(KEY_CARD_VERSION_UNBOUND) + pubKey
            if (validNode != null) {
                base + ByteArray(4).also { writeU32BE(it, 0, validNode) }
            } else base
        } else {
            val idPub = identity.publicKey.bytes
            val sig = identity.sign(identityBindingStatement(pubKey, idPub))
            val nodeBytes = if (validNode != null) {
                byteArrayOf(1) + ByteArray(4).also { writeU32BE(it, 0, validNode) }
            } else {
                byteArrayOf(0)
            }
            byteArrayOf(KEY_CARD_VERSION_BOUND) + pubKey + nodeBytes + idPub + sig
        }
        return KEY_CARD_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    /**
     * Parses a `klmesh1:...` key card. For v2 identity-bound cards, cryptographically verifies the
     * Ed25519 signature over `(hpkePub, keylineIdentityPub)` and returns null if invalid.
     */
    fun parseKeyCard(text: String): ParsedKeyCard? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(KEY_CARD_PREFIX)) return null
        val raw = try {
            Base64.getUrlDecoder().decode(trimmed.removePrefix(KEY_CARD_PREFIX))
        } catch (_: Exception) {
            return null
        }
        if (raw.isEmpty()) return null
        return when (raw[0]) {
            KEY_CARD_VERSION_UNBOUND -> {
                if (raw.size != 33 && raw.size != 37) return null
                val pub = raw.copyOfRange(1, 33)
                val nodeNum = if (raw.size == 37) readU32BE(raw, 33) else null
                ParsedKeyCard(publicKey = pub, nodeNum = nodeNum, keylineIdentityPub = null)
            }
            KEY_CARD_VERSION_BOUND -> {
                if (raw.size < 1 + 32 + 1 + 32 + 64) return null
                val pub = raw.copyOfRange(1, 33)
                val hasNode = raw[33].toInt()
                if (hasNode != 0 && hasNode != 1) return null
                val expectedSize = 1 + 32 + 1 + (if (hasNode == 1) 4 else 0) + 32 + 64
                if (raw.size != expectedSize) return null
                var off = 34
                val nodeNum = if (hasNode == 1) readU32BE(raw, off).also { off += 4 } else null
                val idPub = raw.copyOfRange(off, off + 32); off += 32
                val sig = raw.copyOfRange(off, off + 64)
                val verified = runCatching {
                    PublicIdentity(idPub).verify(identityBindingStatement(pub, idPub), sig)
                }.getOrDefault(false)
                if (!verified) return null
                ParsedKeyCard(publicKey = pub, nodeNum = nodeNum, keylineIdentityPub = idPub)
            }
            else -> null
        }
    }

    fun isHpkePayload(payload: ByteArray): Boolean =
        payload.size >= HEADER_LEN + AEAD_TAG_LEN &&
            payload[0] == MAGIC[0] && payload[1] == MAGIC[1] &&
            payload[2] == MAGIC[2] && payload[3] == MAGIC[3]

    /**
     * Encrypts [plaintextUtf8] into 1..[MAX_FRAGMENTS] KLH1 fragments using RFC 9180 HPKE
     * `mode_auth` (DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20-Poly1305).
     * Each fragment is independently authenticated with a fresh HPKE encapsulation and fits
     * strictly within Meshtastic's 233-byte payload limit.
     */
    fun encryptMessage(
        myPrivKey: ByteArray,
        myPubKey: ByteArray,
        peerPubKey: ByteArray,
        msgSeq: Long,
        plaintextUtf8: ByteArray,
    ): List<ByteArray> {
        require(myPrivKey.size == 32 && myPubKey.size == 32 && peerPubKey.size == 32)
        require(msgSeq > 0L && msgSeq <= 0xFFFFFFFFL) { "msgSeq out of uint32 range" }
        require(plaintextUtf8.isNotEmpty() && plaintextUtf8.size <= MAX_E2E_PLAINTEXT_BYTES) {
            "Plaintext must be 1..$MAX_E2E_PLAINTEXT_BYTES bytes"
        }

        val hpke = newHpke()
        val skS = hpke.deserializePrivateKey(myPrivKey, myPubKey)
        val pkR = hpke.deserializePublicKey(peerPubKey)

        val fragCount = (plaintextUtf8.size + MAX_FRAG_PLAINTEXT_BYTES - 1) / MAX_FRAG_PLAINTEXT_BYTES
        require(fragCount in 1..MAX_FRAGMENTS)
        val senderTag = keyTag(myPubKey)

        val out = ArrayList<ByteArray>(fragCount)
        for (i in 0 until fragCount) {
            val start = i * MAX_FRAG_PLAINTEXT_BYTES
            val end = minOf(plaintextUtf8.size, start + MAX_FRAG_PLAINTEXT_BYTES)
            val chunk = plaintextUtf8.copyOfRange(start, end)

            val ctx = hpke.setupAuthS(pkR, HPKE_INFO, skS)
            val enc = ctx.encapsulation
            check(enc.size == 32) { "Unexpected HPKE X25519 encapsulation length: ${enc.size}" }

            val header = buildHeader(senderTag, msgSeq, i, fragCount, enc)
            val aad = buildAad(header, myPubKey, peerPubKey)
            val ct = ctx.seal(aad, chunk)

            val packet = ByteArray(HEADER_LEN + ct.size)
            header.copyInto(packet, 0)
            ct.copyInto(packet, HEADER_LEN)
            check(packet.size <= MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES) {
                "KLH1 fragment exceeded Meshtastic 233-byte limit: ${packet.size}"
            }
            out += packet
        }
        return out
    }

    /**
     * Authenticates and decrypts a single KLH1 fragment using RFC 9180 HPKE `mode_auth`.
     * Returns [DecryptFragmentResult.KeyMismatch] if the sender key tag does not match the pinned
     * peer key, and [DecryptFragmentResult.AuthFailed] on any tampering or invalid header.
     */
    fun decryptFragment(
        myPrivKey: ByteArray,
        myPubKey: ByteArray,
        expectedPeerPubKey: ByteArray,
        payload: ByteArray,
    ): DecryptFragmentResult {
        if (!isHpkePayload(payload)) return DecryptFragmentResult.NotHpke
        require(myPrivKey.size == 32 && myPubKey.size == 32 && expectedPeerPubKey.size == 32)

        val senderTag = payload.copyOfRange(4, 12)
        val expectedTag = keyTag(expectedPeerPubKey)
        if (!MessageDigest.isEqual(senderTag, expectedTag)) {
            return DecryptFragmentResult.KeyMismatch
        }

        val msgSeq = readU32BE(payload, 12)
        val fragIdx = payload[16].toInt() and 0xFF
        val fragCount = payload[17].toInt() and 0xFF
        if (msgSeq <= 0L || fragCount !in 1..MAX_FRAGMENTS || fragIdx !in 0 until fragCount) {
            return DecryptFragmentResult.AuthFailed
        }

        val enc = payload.copyOfRange(18, 50)
        val header = payload.copyOfRange(0, HEADER_LEN)
        val ct = payload.copyOfRange(HEADER_LEN, payload.size)
        val aad = buildAad(header, expectedPeerPubKey, myPubKey)

        return try {
            val hpke = newHpke()
            val skR = hpke.deserializePrivateKey(myPrivKey, myPubKey)
            val pkS = hpke.deserializePublicKey(expectedPeerPubKey)
            val ctx = hpke.setupAuthR(enc, skR, HPKE_INFO, pkS)
            val plain = ctx.open(aad, ct)
            DecryptFragmentResult.Ok(msgSeq, fragIdx, fragCount, plain)
        } catch (_: Exception) {
            DecryptFragmentResult.AuthFailed
        }
    }

    private fun buildHeader(senderTag: ByteArray, msgSeq: Long, fragIdx: Int, fragCount: Int, enc: ByteArray): ByteArray {
        val h = ByteArray(HEADER_LEN)
        MAGIC.copyInto(h, 0)
        senderTag.copyInto(h, 4)
        writeU32BE(h, 12, msgSeq)
        h[16] = fragIdx.toByte()
        h[17] = fragCount.toByte()
        enc.copyInto(h, 18)
        return h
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

/** Bounded in-memory reassembler for authenticated multi-fragment KLH1 messages. */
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
