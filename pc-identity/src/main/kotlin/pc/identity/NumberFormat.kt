package pc.identity

/**
 * Number formats (spec §3).
 *  - Full number: Bech32m, hrp "pc", data = [version 0x01] || Ed25519 pubkey (33 bytes) -> "pc1..." (62 chars).
 *    This is the authoritative identity.
 *  - Short dialable hint: 15 digits from Argon2id(pubkey) + 1 Damm check digit, shown "+0 XXXX XXXX XXXX XXXX".
 *    A lookup hint only: it never establishes trust (the safety code / full key does).
 */
object NumberFormat {
    const val HRP = "pc"
    const val VERSION = 1
    // Argon2id parameters for the hint (fixed by spec v1; changing them changes every hint).
    const val HINT_MEM_KIB = 64 * 1024
    const val HINT_ITERATIONS = 3
    const val HINT_PARALLELISM = 1
    val HINT_SALT = "pc-number-hint-v1".toByteArray(Charsets.US_ASCII)
    private const val HINT_MOD = 1_000_000_000_000_000L // 10^15

    fun fullNumber(id: PublicIdentity): String {
        val payload = byteArrayOf(VERSION.toByte()) + id.bytes
        return Bech32m.encode(HRP, Bech32m.convertBits(IntArray(payload.size) { payload[it].toInt() and 0xFF }, 8, 5, true))
    }

    fun parseFullNumber(s: String): PublicIdentity {
        val (hrp, data5) = Bech32m.decode(s.trim())
        if (hrp != HRP) throw MalformedException("not a pc number")
        val bytes = Bech32m.convertBits(data5, 5, 8, false)
        if (bytes.size != 33) throw MalformedException("wrong length")
        if (bytes[0] != VERSION) throw MalformedException("unsupported number version ${bytes[0]}")
        return PublicIdentity(ByteArray(32) { bytes[it + 1].toByte() })
    }

    /** 16 digits (15 + Damm check). Costs one Argon2id evaluation (~64 MiB). */
    fun shortHint(id: PublicIdentity): String {
        val h = Crypto.argon2id(id.bytes, HINT_SALT, HINT_MEM_KIB, HINT_ITERATIONS, HINT_PARALLELISM, 8)
        var v = 0L; for (b in h) v = (v shl 8) or (b.toLong() and 0xFF)
        val body = java.lang.Long.remainderUnsigned(v, HINT_MOD).toString().padStart(15, '0')
        return body + Damm.checkDigit(body)
    }

    fun displayHint(hint16: String): String { require(hint16.length == 16); return "+0 " + hint16.chunked(4).joinToString(" ") }

    /** Accepts "+0 1234 5678 9012 3456", "0123456789012345 6" etc. Returns the 16 digits or throws. */
    fun parseHint(input: String): String {
        var s = input.filter { !it.isWhitespace() && it != '-' }
        if (s.startsWith("+0")) s = s.substring(2)
        if (s.length != 16 || !s.all { it in '0'..'9' }) throw MalformedException("hint must be 16 digits")
        if (!Damm.isValid(s)) throw MalformedException("hint check digit wrong (typo?)")
        return s
    }

    /** Format-only parse (16 digits, Damm valid), for hint schemes other than v1 in tests. Same rules as parseHint. */
    fun parseHintLoose(input: String): String {
        var s = input.filter { !it.isWhitespace() && it != '-' }
        if (s.startsWith("+0")) s = s.substring(2)
        if (s.isEmpty() || !s.all { it in '0'..'9' } || !Damm.isValid(s)) throw MalformedException("bad hint")
        return s
    }

    fun matchesHint(id: PublicIdentity, hint: String): Boolean = shortHint(id) == parseHint(hint)
}
