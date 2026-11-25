package pc.identity

/** BIP-350 Bech32m encoding (an encoding with a checksum, not cryptography). Tested with BIP-350 vectors. */
object Bech32m {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val CONST = 0x2bc830a3
    private fun polymod(v: IntArray): Int {
        val g = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (x in v) { val b = chk ushr 25; chk = ((chk and 0x1ffffff) shl 5) xor x; for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor g[i] }
        return chk
    }
    private fun hrpExpand(h: String) = IntArray(h.length) { h[it].code ushr 5 } + intArrayOf(0) + IntArray(h.length) { h[it].code and 31 }

    fun encode(hrp: String, data5: IntArray): String {
        val values = hrpExpand(hrp) + data5
        val pm = polymod(values + IntArray(6)) xor CONST
        val chk = IntArray(6) { (pm ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (data5 + chk).joinToString("") { CHARSET[it].toString() }
    }

    /** Returns (hrp, data without checksum) or throws. Max length 90 like BIP-173/350. */
    fun decode(s: String, maxLen: Int = 90): Pair<String, IntArray> {
        if (s.length > maxLen) throw MalformedException("too long")
        if (s.any { it.code < 33 || it.code > 126 }) throw MalformedException("bad char")
        if (s.lowercase() != s && s.uppercase() != s) throw MalformedException("mixed case")
        val str = s.lowercase(); val pos = str.lastIndexOf('1')
        if (pos < 1 || pos + 7 > str.length) throw MalformedException("bad separator position")
        val hrp = str.substring(0, pos)
        val data = IntArray(str.length - pos - 1) { val c = CHARSET.indexOf(str[pos + 1 + it]); if (c < 0) throw MalformedException("bad data char"); c }
        if (polymod(hrpExpand(hrp) + data) != CONST) throw MalformedException("bad checksum")
        return hrp to data.copyOfRange(0, data.size - 6)
    }

    fun convertBits(data: IntArray, from: Int, to: Int, pad: Boolean): IntArray {
        var acc = 0; var bits = 0; val out = ArrayList<Int>(); val maxv = (1 shl to) - 1
        for (v in data) { if (v < 0 || v ushr from != 0) throw MalformedException("bad value"); acc = (acc shl from) or v; bits += from
            while (bits >= to) { bits -= to; out.add((acc ushr bits) and maxv) } }
        if (pad) { if (bits > 0) out.add((acc shl (to - bits)) and maxv) }
        else if (bits >= from || ((acc shl (to - bits)) and maxv) != 0) throw MalformedException("bad padding")
        return out.toIntArray()
    }
}
