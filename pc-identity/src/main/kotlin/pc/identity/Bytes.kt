package pc.identity

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
internal fun String.unhex(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { i -> substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
internal fun ByteArray.b64url(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
internal fun String.unb64url(): ByteArray = Base64.getUrlDecoder().decode(this)

/** Canonical, length-prefixed big-endian encoding. Every signed object is encoded with this,
 *  so the signed bytes are unambiguous (no JSON/whitespace/field-order ambiguity). */
class CanonicalWriter(domain: String) {
    private val out = ByteArrayOutputStream()
    init { bytes(domain.toByteArray(Charsets.US_ASCII)) }
    fun u8(v: Int) = apply { require(v in 0..255); out.write(v) }
    fun u64(v: Long) = apply { require(v >= 0); out.write(ByteBuffer.allocate(8).putLong(v).array()) }
    fun bytes(b: ByteArray) = apply { require(b.size <= 0xFFFF); out.write(b.size shr 8); out.write(b.size and 0xFF); out.write(b) }
    fun str(s: String) = bytes(s.toByteArray(Charsets.UTF_8))
    fun opt(s: String?) = apply { if (s == null) u8(0) else { u8(1); str(s) } }
    fun strList(l: List<String>) = apply { u8(l.size); l.forEach { str(it) } }
    fun toByteArray(): ByteArray = out.toByteArray()
}

class CanonicalReader(private val b: ByteArray, domain: String) {
    private var p = 0
    init {
        val d = bytes()
        if (!d.contentEquals(domain.toByteArray(Charsets.US_ASCII))) throw MalformedException("wrong domain")
    }
    private fun need(n: Int) { if (p + n > b.size) throw MalformedException("truncated") }
    fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
    fun u64(): Long { need(8); val v = ByteBuffer.wrap(b, p, 8).long; p += 8; if (v < 0) throw MalformedException("u64 overflow"); return v }
    fun bytes(): ByteArray { need(2); val n = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF); p += 2; need(n); return b.copyOfRange(p, p + n).also { p += n } }
    fun str(): String = String(bytes(), Charsets.UTF_8)
    fun opt(): String? = when (u8()) { 0 -> null; 1 -> str(); else -> throw MalformedException("bad option tag") }
    fun strList(): List<String> = List(u8()) { str() }
    fun end() { if (p != b.size) throw MalformedException("trailing bytes") }
}

class MalformedException(msg: String) : Exception(msg)
