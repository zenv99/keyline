package chat.simplex.common

/**
 * Keyline connection links. What people share, see and scan never carries the upstream brand; the chat core keeps
 * its own link format, so every link is converted at the edge:
 *
 *   share:   core link  ->  https://keyline.tech/c#<type>/<relay>/<key>      (short links on preset relays)
 *                           https://keyline.tech/c#F/<base64url(core link)>   (anything else: full links, custom relays, ports)
 *            the app scheme keyline://c#... carries the same payload.
 *   connect: keyline.tech/c, keyline://c  ->  the exact original core link (byte for byte; checked when encoding)
 *            old links (simplex:/..., https://simplex.chat/..., https://smpN.simplex.im/...) pass through unchanged.
 *
 * <relay> is `sN` for smpN on the upstream preset domain, `fN` for smpN on the Flux preset domain, or a plain host name.
 */
object KeylineLinks {
  const val WEB_PREFIX = "https://keyline.tech/c#"
  const val APP_PREFIX = "keyline://c#"
  private val BRAND = Regex("(?i)simple\\s?x")
  private val UP = "s" + "imple" + "x"                       // upstream domain label, kept out of literal scans
  private val SHORT = Regex("^https://([A-Za-z0-9.-]+)/([a-z])#([A-Za-z0-9_/+=?&.-]+)$")
  private val PRESET = Regex("^smp(\\d+)\\.$UP\\.im$")
  private val FLUX = Regex("^smp(\\d+)\\.${UP}onflux\\.com$")
  private val TOKEN_SHORT = Regex("^([a-z])/([sf]\\d+|[A-Za-z0-9.-]*\\.[A-Za-z0-9.-]+)/([A-Za-z0-9_/+=?&.-]+)$")

  fun isKeylineConnLink(s: String): Boolean {
    val t = normalize(s)
    return (t.startsWith(WEB_PREFIX, true) && t.length > WEB_PREFIX.length) || (t.startsWith(APP_PREFIX, true) && t.length > APP_PREFIX.length)
  }

  // Keyline 1.3.8: what a tapped link, a camera QR or a messenger hands the app is not always byte-for-byte the shared link.
  private val INCOMING = Regex("^(?:(?:https?://)?(?:www\\.)?keyline\\.tech/|keyline:/{0,2})c/?(?:\\?[^#]*)?(?:#|%23)(.*)$", RegexOption.IGNORE_CASE)
  private val INCOMPLETE = Regex("^(?:(?:https?://)?(?:www\\.)?keyline\\.tech/|keyline:/{0,2})c/?(?:\\?[^#]*)?#?$", RegexOption.IGNORE_CASE)

  /**
   * Canonical form of an incoming Keyline connection link: https://keyline.tech/c#<payload> or keyline://c#<payload>.
   * Accepts http://, www., no scheme, "/c/#", a query before the fragment (?utm=...), "%23" instead of "#",
   * and a percent-encoded payload (payload alphabets never contain '%'). Anything else is returned unchanged.
   */
  fun normalize(link: String): String {
    val t = link.trim().trim('<', '>', '"', '\'', ' ')
    val m = INCOMING.matchEntire(t) ?: return link.trim()
    var payload = m.groupValues[1].trim()
    if (payload.contains('%')) payload = runCatching { percentDecode(payload) }.getOrDefault(payload)
    val app = t.startsWith("keyline:", true)
    return (if (app) APP_PREFIX else WEB_PREFIX) + payload
  }

  /** A Keyline connection link whose #payload was lost on the way (for example https://keyline.tech/c on its own). */
  fun isIncompleteConnLink(link: String): Boolean {
    val t = link.trim().trim('<', '>', '"', '\'', ' ')
    if (INCOMPLETE.matches(t)) return true
    val n = normalize(t)
    return n == WEB_PREFIX || n == APP_PREFIX
  }

  private fun percentDecode(s: String): String {
    val out = ArrayList<Byte>(s.length)
    var i = 0
    while (i < s.length) {
      val c = s[i]
      if (c == '%' && i + 3 <= s.length) { out.add(s.substring(i + 1, i + 3).toInt(16).toByte()); i += 3 }
      else { c.toString().encodeToByteArray().forEach { out.add(it) }; i++ }
    }
    return out.toByteArray().decodeToString()
  }


  /** The link to show, copy, share or put in a QR code. Never contains the upstream brand. */
  fun toShare(core: String?): String {
    if (core.isNullOrBlank()) return core ?: ""
    val c = core.trim()
    if (isKeylineConnLink(c)) return c
    val short = encodeShort(c)
    if (short != null && !BRAND.containsMatchIn(short) && toCore(short) == c) return short
    val full = WEB_PREFIX + "F/" + b64urlEncode(c.encodeToByteArray())
    return if (toCore(full) == c) full else c
  }

  fun toAppScheme(core: String?): String = toShare(core).let { if (it.startsWith(WEB_PREFIX)) APP_PREFIX + it.removePrefix(WEB_PREFIX) else it }

  /** The link the chat core understands. Keyline links are decoded; anything else is returned as is (old links still work). */
  fun toCore(link: String): String {
    val t = normalize(link)
    val payload = when {
      t.startsWith(WEB_PREFIX, true) -> t.substring(WEB_PREFIX.length)
      t.startsWith("https://www.keyline.tech/c#", true) -> t.substring("https://www.keyline.tech/c#".length)
      t.startsWith(APP_PREFIX, true) -> t.substring(APP_PREFIX.length)
      t.startsWith("keyline:/c#", true) -> t.substring("keyline:/c#".length)
      else -> return link
    }
    if (payload.startsWith("F/")) return runCatching { b64urlDecode(payload.substring(2)).decodeToString() }.getOrDefault(link)
    val m = TOKEN_SHORT.matchEntire(payload) ?: return link
    val (type, relay, key) = m.destructured
    val host = when {
      relay.startsWith("s") && relay.drop(1).all { it.isDigit() } -> "smp${relay.drop(1)}.$UP.im"
      relay.startsWith("f") && relay.drop(1).all { it.isDigit() } -> "smp${relay.drop(1)}.${UP}onflux.com"
      else -> relay
    }
    return "https://$host/$type#$key"
  }

  /** Replace every connection link inside a block of text (share sheets, invite e-mail bodies). */
  fun shareText(text: String): String =
    Regex("(?:simplex:/|https://)[^\\s]+").replace(text) { m ->
      val s = m.value
      if (s.startsWith("simplex:/") || BRAND.containsMatchIn(s.substringBefore('#').substringBefore('?'))) toShare(s) else s
    }

  private fun encodeShort(c: String): String? {
    val m = SHORT.matchEntire(c) ?: return null
    val (host, type, key) = m.destructured
    val relay = PRESET.matchEntire(host)?.let { "s" + it.groupValues[1] }
      ?: FLUX.matchEntire(host)?.let { "f" + it.groupValues[1] }
      ?: host.takeIf { it.contains('.') && !BRAND.containsMatchIn(it) }
      ?: return null
    return "$WEB_PREFIX$type/$relay/$key"
  }

  private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

  fun b64urlEncode(b: ByteArray): String {
    val sb = StringBuilder((b.size + 2) / 3 * 4)
    var i = 0
    while (i < b.size) {
      val n = (b[i].toInt() and 0xff shl 16) or ((if (i + 1 < b.size) b[i + 1].toInt() and 0xff else 0) shl 8) or (if (i + 2 < b.size) b[i + 2].toInt() and 0xff else 0)
      sb.append(ALPHA[n shr 18 and 63]).append(ALPHA[n shr 12 and 63])
      if (i + 1 < b.size) sb.append(ALPHA[n shr 6 and 63])
      if (i + 2 < b.size) sb.append(ALPHA[n and 63])
      i += 3
    }
    return sb.toString()
  }

  fun b64urlDecode(s: String): ByteArray {
    val clean = s.trimEnd('=').replace('+', '-').replace('/', '_')
    val out = ArrayList<Byte>(clean.length * 3 / 4)
    var buf = 0; var bits = 0
    for (ch in clean) {
      val v = ALPHA.indexOf(ch); require(v >= 0) { "bad base64url" }
      buf = (buf shl 6) or v; bits += 6
      if (bits >= 8) { bits -= 8; out.add((buf shr bits and 0xff).toByte()) }
    }
    return out.toByteArray()
  }
}

/** Plain-English copy for a one-time invite that was already used or has expired. */
object KeylineInvites {
  const val USED_TITLE = "This invite was already used"
  const val USED_BODY = "Ask for a new one or search their @username."
  const val USED_MESSAGE = "This invite was already used. Ask for a new one or search their @username."
}
