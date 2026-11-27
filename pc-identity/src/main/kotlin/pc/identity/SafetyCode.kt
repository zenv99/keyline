package pc.identity

/** Safety code (spec §4): 60 digits = the two 30-digit fingerprints in sorted order, so both sides see
 *  the same code. Fingerprint = SHA-256("pc-safety-v1" || pubkey), first 30 bytes as six 5-byte chunks,
 *  each mod 100000 -> 5 digits (same layout as Signal's safety numbers). */
object SafetyCode {
    private val DOMAIN = "pc-safety-v1".toByteArray(Charsets.US_ASCII)
    fun fingerprint(id: PublicIdentity): String {
        val h = Crypto.sha256(DOMAIN, id.bytes)
        return (0 until 6).joinToString("") { c ->
            var v = 0L; for (i in 0 until 5) v = (v shl 8) or (h[c * 5 + i].toLong() and 0xFF)
            (v % 100000).toString().padStart(5, '0')
        }
    }
    fun forPair(a: PublicIdentity, b: PublicIdentity): String = listOf(fingerprint(a), fingerprint(b)).sorted().joinToString("")
    fun display(code60: String): String = code60.chunked(5).chunked(4).joinToString("\n") { it.joinToString(" ") }
    /** QR payload for in-person verification: version || both keys sorted. */
    fun qrPayload(a: PublicIdentity, b: PublicIdentity): String {
        val (x, y) = listOf(a.bytes, b.bytes).sortedWith { p, q -> java.util.Arrays.compareUnsigned(p, q) }
        return "pcsafe1:" + (x + y).b64url()
    }
}

/**
 * In-person QR verification (strongest MVP method). Each phone shows SafetyCode.qrPayload(myKey, theirKeyAsISeeIt).
 * The scanner checks that the pair in the QR is exactly {me, the key I have for them}: this catches both a wrong key
 * on my side and a wrong key for me on their side. Only then mark verified (VerifyMethod.QR_IN_PERSON).
 */
object SafetyQr {
    enum class Result { MATCH, MISMATCH, INVALID }
    fun check(scanned: String, me: PublicIdentity, expected: PublicIdentity): Result {
        if (!scanned.startsWith("pcsafe1:")) return Result.INVALID
        val b = try { scanned.removePrefix("pcsafe1:").unb64url() } catch (e: Exception) { return Result.INVALID }
        if (b.size != 2 * me.bytes.size) return Result.INVALID
        if (me == expected) return Result.MISMATCH
        return if (scanned == SafetyCode.qrPayload(me, expected)) Result.MATCH else Result.MISMATCH
    }
}
