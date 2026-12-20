package chat.simplex.common

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * KeyLine 2.2.17: always-on delivery log (service, relays, notifications). A small ring buffer, also kept in a file so it
 * survives the app being killed. Never holds message text, names, links or keys: callers pass event names and short ids,
 * and [redact] strips anything that looks like a key, link, address or long id before it is stored.
 */
object KeylineDeliveryLog {
  const val MAX_LINES = 400
  private val lines = ArrayDeque<String>()
  private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "kl-delivery-log").apply { isDaemon = true } }
  @Volatile private var file: File? = null
  private var lastKey: String? = null
  private var repeats = 0
  private var sinceTrim = 0

  @Volatile var serviceRunning = false
  @Volatile var lastMessageAt = 0L
  @Volatile var lastAlertAt = 0L
  @Volatile var lastAlertError: String? = null
  @Volatile var lastIdleWakeAt = 0L

  private val LONG_TOKEN = Regex("[A-Za-z0-9+/=_%-]{20,}")
  private val LINK = Regex("(?i)\\b[a-z][a-z0-9+.-]{1,15}:/{1,2}\\S+")
  private val EMAIL = Regex("[^\\s@]+@[^\\s@]+")
  private val DIGITS = Regex("\\d{7,}")

  fun redact(s: String): String = s.replace(LINK, "<link>").replace(EMAIL, "<addr>").replace(LONG_TOKEN, "<id>").replace(DIGITS, "<n>").take(200)

  /** Short, stable id for a chat (not reversible to the contact). */
  fun chatRef(chatId: String): String = "c" + (chatId.hashCode() and 0xffff).toString(16)

  private val RELAY_HOST = Regex("\\b((?:smp|xftp)[a-z0-9-]*\\.[a-z0-9-]+\\.[a-z]{2,10}|[a-z0-9-]+\\.onion)\\b", RegexOption.IGNORE_CASE)
  private val HOST_FIELD = Regex("\"(?:host|server|hostname|smpServer|xftpServer)\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)

  /** 2.2.23: safe hostname-only extraction for relay drop/error events (never logs PII, keys, or messages). */
  fun extractSafeRelayHost(rawJson: String): String? {
    HOST_FIELD.find(rawJson)?.groupValues?.getOrNull(1)?.let { raw ->
      val afterAt = raw.substringAfterLast('@')
      val host = afterAt.substringBefore(',').substringBefore(':').substringBefore('/').trim()
      if (host.isNotEmpty() && host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return host.take(64)
    }
    return RELAY_HOST.find(rawJson)?.groupValues?.getOrNull(1)?.take(64)
  }

  /** Called once at app start with the app's files dir; loads the saved tail. */
  fun init(dir: File) {
    val f = File(dir, "keyline_delivery_log.txt")
    file = f
    io.execute {
      runCatching {
        if (f.exists()) {
          val saved = f.readLines().takeLast(MAX_LINES)
          synchronized(this) { val now = lines.toList(); lines.clear(); lines.addAll(saved); lines.addAll(now); while (lines.size > MAX_LINES) lines.removeFirst() }
        }
      }
    }
  }

  @Synchronized fun log(tag: String, text: String) {
    val clean = redact(text)
    val key = "$tag $clean"
    if (key == lastKey) { repeats++; return }
    if (repeats > 0) add(stamp() + " (x" + (repeats + 1) + ")")
    repeats = 0
    lastKey = key
    add(stamp() + " " + key)
  }

  private fun stamp(): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())

  private fun add(line: String) {
    lines.addLast(line)
    while (lines.size > MAX_LINES) lines.removeFirst()
    val f = file ?: return
    val trim = ++sinceTrim >= 100
    if (trim) sinceTrim = 0
    val snapshot = if (trim) lines.toList() else null
    io.execute {
      runCatching { if (snapshot != null) f.writeText(snapshot.joinToString("\n", postfix = "\n")) else f.appendText(line + "\n") }
    }
  }

  @Synchronized fun snapshot(): List<String> = lines.toList()

  fun export(header: List<String>): String = (listOf("KeyLine delivery log (no message text, names or keys)") + header + listOf("") + snapshot()).joinToString("\n")
}
