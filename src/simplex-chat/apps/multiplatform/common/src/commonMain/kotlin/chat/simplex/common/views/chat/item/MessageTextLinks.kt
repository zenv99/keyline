package chat.simplex.common.views.chat.item

import chat.simplex.common.model.Format
import chat.simplex.common.model.FormattedText

/**
 * Detect web links in message text for styling, tap-to-open and the long-press
 * Open link / Copy link actions.
 *
 * The Haskell core already marks http(s) URLs and some bare domains (name +
 * 2–8 letter TLD, optional 3–8 letter subdomain, no path) as [Format.Uri].
 * It does not mark bare domains with a path, for example
 * `archonaerospace.com/software`, because it treats `com/software` as the TLD.
 * This helper fills that gap on the client, and also recovers links when
 * [formattedText] is missing, without changing already-formatted segments.
 *
 * Detection is conservative: schemed http(s) URLs, plus bare host/path forms
 * whose last label is a known TLD. Version numbers (`2.2.6`) and common file
 * names (`photo.jpg`, `notes.txt`) are not treated as links. Emails are left
 * to [Format.Email]. Opening always uses a full http(s) URL.
 */
object MessageTextLinks {
  data class Span(val start: Int, val end: Int, val raw: String, val href: String)

  /** Common ICANN and widely used TLDs; file extensions such as jpg, txt, apk, pdf are omitted. */
  private val TLDS = setOf(
    "com", "org", "net", "edu", "gov", "mil", "int", "io", "co", "us", "uk", "de", "fr", "ru", "jp", "cn", "in",
    "au", "ca", "br", "it", "nl", "es", "se", "no", "fi", "pl", "ch", "at", "be", "dk", "ie", "nz", "za", "mx",
    "ar", "cl", "id", "my", "ph", "sg", "th", "vn", "kr", "tw", "hk", "ae", "sa", "tr", "il", "eg", "ng", "ke",
    "tz", "tech", "app", "dev", "ai", "xyz", "me", "tv", "cc", "info", "biz", "name", "pro", "mobi", "asia",
    "online", "site", "store", "shop", "blog", "cloud", "digital", "news", "wiki", "studio", "design", "space",
    "world", "life", "today", "club", "page", "web", "zone", "fyi", "to", "fm", "gg", "ly", "is", "im", "so",
    "rs", "nu", "vc", "cx", "ws", "pw", "one", "fun", "live", "chat", "inc", "llc", "off", "box", "rip", "tel"
  )

  private val TLD_ALT = TLDS.joinToString("|")
  private val SCHEMED = Regex("""https?://[^\s<>\[\]"'()]+""", RegexOption.IGNORE_CASE)
  private val BARE = Regex(
    """(?<![@\w./-])(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+(?:$TLD_ALT)(?![A-Za-z0-9-])(?::[0-9]{2,5})?(?:/[^\s<>\[\]"'()]*)?""",
    RegexOption.IGNORE_CASE
  )

  fun href(raw: String): String {
    val s = raw.trim()
    return if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) s else "https://$s"
  }

  fun find(text: String): List<Span> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<Span>()
    val taken = BooleanArray(text.length)
    fun accept(m: MatchResult) {
      val raw = trimTrailingPunct(m.value)
      if (raw.isEmpty()) return
      val start = m.range.first
      val end = start + raw.length
      if (start >= end || end > text.length) return
      if ((start until end).any { taken[it] }) return
      if (looksLikeEmail(text, start, end)) return
      out += Span(start, end, raw, href(raw))
      for (i in start until end) taken[i] = true
    }
    SCHEMED.findAll(text).forEach(::accept)
    BARE.findAll(text).forEach(::accept)
    return out.sortedBy { it.start }
  }

  /**
   * Returns formatted segments with any missed web links marked as [Format.Uri].
   * Null when there is still no formatting after enrichment (plain text, no links).
   */
  fun enrich(text: CharSequence, formatted: List<FormattedText>?): List<FormattedText>? {
    if (text.isEmpty()) return formatted
    if (formatted.isNullOrEmpty()) {
      val parts = splitPlain(text.toString())
      return if (parts.any { it.format is Format.Uri }) parts else formatted
    }
    val out = ArrayList<FormattedText>(formatted.size)
    var changed = false
    for (ft in formatted) {
      if (ft.format == null) {
        val parts = splitPlain(ft.text)
        if (parts.size != 1 || parts[0].format != null) changed = true
        out += parts
      } else {
        out += ft
      }
    }
    return if (changed) out else formatted
  }

  /** Full http(s) URLs in a message, in order, for the Open link / Copy link menu. */
  fun hrefs(text: CharSequence, formatted: List<FormattedText>?): List<String> {
    val seen = LinkedHashSet<String>()
    val enriched = enrich(text, formatted)
    if (enriched != null) {
      for (ft in enriched) {
        val h = hrefOf(ft) ?: continue
        seen += h
      }
    } else {
      for (s in find(text.toString())) seen += s.href
    }
    return seen.toList()
  }

  /** Link the long-press menu should Open / Copy, or null when the message has no web link. */
  fun menuHref(text: CharSequence, formatted: List<FormattedText>?, longPressed: String?): String? {
    val all = hrefs(text, formatted)
    if (all.isEmpty()) return null
    val pressed = longPressed?.let { href(it) }
    return if (pressed != null && all.any { it.equals(pressed, ignoreCase = true) }) pressed else all.first()
  }

  private fun hrefOf(ft: FormattedText): String? =
    when (val f = ft.format) {
      is Format.Uri -> href(ft.text)
      is Format.HyperLink -> if (f.isEmail) null else href(f.linkUri)
      else -> null
    }

  private fun splitPlain(text: String): List<FormattedText> {
    val hits = find(text)
    if (hits.isEmpty()) return listOf(FormattedText(text))
    val out = ArrayList<FormattedText>(hits.size * 2 + 1)
    var at = 0
    for (h in hits) {
      if (h.start > at) out += FormattedText(text.substring(at, h.start))
      out += FormattedText(h.raw, Format.Uri())
      at = h.end
    }
    if (at < text.length) out += FormattedText(text.substring(at))
    return out
  }

  private fun looksLikeEmail(text: String, start: Int, end: Int): Boolean {
    if (start > 0 && text[start - 1] == '@') return true
    val tokenStart = text.lastIndexOf(' ', start).let { if (it < 0) 0 else it + 1 }
    return text.substring(tokenStart, end).contains('@')
  }

  private fun trimTrailingPunct(s: String): String {
    var t = s
    while (t.isNotEmpty()) {
      val c = t.last()
      when {
        c == ')' && t.count { it == ')' } > t.count { it == '(' } -> t = t.dropLast(1)
        c == ']' && t.count { it == ']' } > t.count { it == '[' } -> t = t.dropLast(1)
        c in ".,;:!?\"'" -> t = t.dropLast(1)
        else -> break
      }
    }
    return t
  }
}
