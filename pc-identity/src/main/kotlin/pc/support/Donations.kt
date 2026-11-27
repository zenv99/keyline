package pc.support

/**
 * Voluntary support (Settings → Support, web/index.html). Not a purchase, not tax-deductible, never required
 * for free Keyline-to-Keyline calling. Addresses are configured here only; an empty address is simply not shown.
 * Both addresses are checksum-validated at runtime (bech32 / Monero Keccak), so a typo is never shown. Never put a placeholder here.
 */
object Donations {
    data class Wallet(val coin: String, val ticker: String, val address: String, val uriScheme: String) {
        /** BIP-21 style payment URI for the QR (no amount: the donor chooses). */
        val uri: String get() = "$uriScheme:$address"
    }

    /*
     * Keyline 2.0 (Legal 27 Nov 2026): the BTC/XMR addresses are not in this shared code any more. They live only in
     * the foss flavor (apps/multiplatform/android/src/foss/.../KeylineSupportAddresses.kt), which calls [configure] at app start.
     * The google (Play) flavor configures nothing, so it has no addresses, no Support row and no Support screen.
     */
    @Volatile private var btcAddress: String = ""
    @Volatile private var xmrAddress: String = ""

    fun configure(btc: String, xmr: String) { btcAddress = btc; xmrAddress = xmr }

    val wallets: List<Wallet> get() = listOf(
        Wallet("Bitcoin", "BTC", btcAddress, "bitcoin"),
        Wallet("Monero", "XMR", xmrAddress, "monero"),
    ).filter { it.address.isNotBlank() && valid(it) }

    /** Settings shows Support only when a flavor configured at least one valid address. */
    val available: Boolean get() = wallets.isNotEmpty()

    const val TITLE = "Support"
    const val DISCLAIMER = "Voluntary support to the developer. Not a purchase, not a donation, not tax-deductible, and never required."

    private val BECH32 = Regex("^bc1[02-9ac-hj-np-z]{11,71}$")
    private val XMR = Regex("^[48][1-9A-HJ-NP-Za-km-z]{94}$")
    fun valid(w: Wallet): Boolean = when (w.ticker) {
        "BTC" -> BECH32.matches(w.address) && bech32Ok(w.address)
        "XMR" -> XMR.matches(w.address) && moneroOk(w.address)
        else -> false
    }

    /** BIP-173 bech32 / BIP-350 bech32m checksum, so a typo'd address is never shown. */
    fun bech32Ok(addr: String): Boolean {
        val s = addr.lowercase(); val pos = s.lastIndexOf('1'); if (pos < 1 || pos + 7 > s.length) return false
        val charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        val data = s.substring(pos + 1).map { charset.indexOf(it).also { i -> if (i < 0) return false } }
        val hrp = s.substring(0, pos)
        val values = hrp.map { it.code shr 5 } + 0 + hrp.map { it.code and 31 } + data
        var chk = 1
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        for (v in values) { val b = chk ushr 25; chk = ((chk and 0x1ffffff) shl 5) xor v; for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor gen[i] }
        return chk == 1 || chk == 0x2bc830a3
    }

    /** Monero standard address: base58 (11-char blocks → 8 bytes, final 7 → 5), last 4 bytes = Keccak-256 of the rest. */
    fun moneroOk(addr: String): Boolean = runCatching {
        val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        val sizes = mapOf(11 to 8, 7 to 5)
        val out = java.io.ByteArrayOutputStream()
        addr.chunked(11).forEach { blk ->
            var n = java.math.BigInteger.ZERO
            blk.forEach { c -> val i = alphabet.indexOf(c); require(i >= 0); n = n.multiply(java.math.BigInteger.valueOf(58)).add(java.math.BigInteger.valueOf(i.toLong())) }
            val size = sizes.getValue(blk.length); val raw = n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            require(raw.size <= size); out.write(ByteArray(size - raw.size)); out.write(raw)
        }
        val b = out.toByteArray(); require(b.size == 69 && (b[0].toInt() == 18 || b[0].toInt() == 42))
        val d = org.bouncycastle.crypto.digests.KeccakDigest(256); d.update(b, 0, 65); val h = ByteArray(32); d.doFinal(h, 0)
        h.copyOf(4).contentEquals(b.copyOfRange(65, 69))
    }.getOrDefault(false)
}
