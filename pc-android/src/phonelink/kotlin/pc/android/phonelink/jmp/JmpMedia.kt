package pc.android.phonelink.jmp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 2.2.41: Phone Link (JMP) media, voicemail, delivery receipts, XEP-0363 HTTP upload, and group-text safety.
 *
 * Security & privacy invariants:
 * - Never logs URLs, phone numbers, filenames, or message bodies.
 * - HTTPS only for all uploads and downloads (including redirects).
 * - With Tor on (JmpNet.viaTor), every HTTP socket goes through SocksByNameFactory with unresolved hostnames
 *   (no local DNS lookup, no direct fallback).
 * - Auto-download only from trusted hosts (jmp.chat, cheogram.com, soprani.ca, user XMPP server / upload host).
 *   Other hosts require explicit user tap after a connection-visibility warning.
 * - Hard size caps, real magic-byte MIME sniffing, bounded image decoding, and EXIF/GPS stripping on outgoing photos.
 * - Files are stored in app-private noBackupFilesDir/jmp-media.
 */
data class JmpMedia(
    val kind: Kind,
    val url: String? = null,
    val mime: String? = null,
    val localPath: String? = null,
    val sizeBytes: Long = 0L,
    val durationMs: Long = 0L,
    val transcript: String? = null,
    val name: String? = null,
    val captionSent: Boolean = false,
) {
    enum class Kind { IMAGE, AUDIO, VOICEMAIL, FILE }

    val hasLocalFile: Boolean get() = !localPath.isNullOrEmpty() && File(localPath).exists()
}

/** Versioned wire/vault encoding for JmpMedia (used in T2 vault lines; T1 lines remain 100% readable). */
object JmpMediaCodec {
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    fun encode(m: JmpMedia): String {
        val parts = ArrayList<String>(8)
        parts += "k=" + m.kind.name
        m.url?.let { parts += "u=" + b64(it) }
        m.mime?.let { parts += "m=" + b64(it) }
        m.localPath?.let { parts += "p=" + b64(it) }
        if (m.sizeBytes > 0L) parts += "s=" + m.sizeBytes
        if (m.durationMs > 0L) parts += "d=" + m.durationMs
        m.transcript?.let { parts += "t=" + b64(it) }
        m.name?.let { parts += "n=" + b64(it) }
        if (m.captionSent) parts += "c=1"
        return parts.joinToString(";")
    }

    fun decode(s: String): JmpMedia? {
        if (s.isEmpty()) return null
        val map = HashMap<String, String>()
        for (part in s.split(';')) {
            val eq = part.indexOf('='); if (eq <= 0) continue
            map[part.substring(0, eq)] = part.substring(eq + 1)
        }
        val kind = runCatching { JmpMedia.Kind.valueOf(map["k"] ?: return null) }.getOrNull() ?: return null
        return runCatching {
            JmpMedia(
                kind = kind,
                url = map["u"]?.let { un64(it) },
                mime = map["m"]?.let { un64(it) },
                localPath = map["p"]?.let { un64(it) },
                sizeBytes = map["s"]?.toLongOrNull() ?: 0L,
                durationMs = map["d"]?.toLongOrNull() ?: 0L,
                transcript = map["t"]?.let { un64(it) },
                name = map["n"]?.let { un64(it) },
                captionSent = map["c"] == "1",
            )
        }.getOrNull()
    }
}

/** XEP-0066 (OOB), XEP-0184 (Delivery Receipts), XEP-0385 (SIMS), XEP-0033 (Group addressing), and JMP Voicemail. */
object JmpOob {
    const val NS_OOB = "jabber:x:oob"
    const val NS_RECEIPTS = "urn:xmpp:receipts"
    const val NS_SIMS = "urn:xmpp:sims:1"
    const val NS_REF = "urn:xmpp:reference:0"
    const val NS_ADDRESS = "http://jabber.org/protocol/address"
    const val SUBJECT_VOICEMAIL = "New Voicemail"
    const val SUBJECT_TRANSCRIPT = "Voicemail Transcription"

    fun buildOobXml(url: String): String = "<x xmlns='$NS_OOB'><url>" + esc(url) + "</url></x>"
    fun buildReceiptRequestXml(): String = "<request xmlns='$NS_RECEIPTS'/>"

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"", "&quot;")

    data class ParsedIncoming(
        val body: String,
        val media: JmpMedia?,
        val isTranscriptOnly: Boolean = false,
    )

    /**
     * Classifies an incoming stanza body, OOB/SIMS media, and JMP voicemail subject.
     * Confirmed from sgx-jmp/web.rb:
     *  - Audio voicemail: subject="New Voicemail", <x xmlns='jabber:x:oob'><url>https://jmp.chat/media/...</url></x>, no body.
     *  - Transcript: subject="Voicemail Transcription", body=<text>.
     * Confirmed from wiki.soprani.ca/SGX:
     *  - MMS attachments use jabber:x:oob; body may equal the URL or end with it.
     */
    fun parseIncoming(
        body: String?,
        oobUrl: String?,
        oobDesc: String?,
        subject: String?,
        mimeHint: String? = null,
        sizeHint: Long = 0L,
        nameHint: String? = null,
    ): ParsedIncoming? {
        val subj = subject?.trim()
        val rawBody = body?.trim() ?: ""
        val url = oobUrl?.trim()?.takeIf { it.isNotEmpty() }

        if (subj.equals(SUBJECT_TRANSCRIPT, ignoreCase = true) && rawBody.isNotEmpty() && url == null) {
            return ParsedIncoming(body = rawBody, media = null, isTranscriptOnly = true)
        }

        if (url != null) {
            val isVoicemail = subj.equals(SUBJECT_VOICEMAIL, ignoreCase = true)
            val kind = when {
                isVoicemail -> JmpMedia.Kind.VOICEMAIL
                else -> classifyKind(mimeHint, url, nameHint)
            }
            val cleanBody = when {
                rawBody == url -> ""
                rawBody.endsWith(url) -> rawBody.removeSuffix(url).trim()
                else -> rawBody
            }
            val caption = cleanBody.ifBlank { oobDesc?.trim().orEmpty() }
            return ParsedIncoming(
                body = caption,
                media = JmpMedia(
                    kind = kind,
                    url = url,
                    mime = mimeHint,
                    sizeBytes = sizeHint.coerceAtLeast(0L),
                    name = nameHint,
                ),
            )
        }

        if (rawBody.isNotEmpty()) {
            return ParsedIncoming(body = rawBody, media = null)
        }
        return null
    }

    fun classifyKind(mime: String?, url: String?, name: String? = null): JmpMedia.Kind {
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        if (m != null) {
            if (m.startsWith("image/")) return JmpMedia.Kind.IMAGE
            if (m.startsWith("audio/")) return JmpMedia.Kind.AUDIO
        }
        val path = runCatching { URI(url ?: "").path?.lowercase() }.getOrNull() ?: (name ?: "").lowercase()
        val ext = path.substringAfterLast('.', "").ifEmpty { (name ?: "").lowercase().substringAfterLast('.', "") }
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif" -> JmpMedia.Kind.IMAGE
            "m4a", "mp3", "ogg", "oga", "opus", "wav", "amr", "3gp", "aac", "flac" -> JmpMedia.Kind.AUDIO
            else -> JmpMedia.Kind.FILE
        }
    }

    data class ExtractedMedia(val url: String, val desc: String? = null, val mime: String? = null, val size: Long = 0L, val name: String? = null)

    fun extractFromXmlElements(elements: List<String>): ExtractedMedia? {
        var oobUrl: String? = null
        var oobDesc: String? = null
        var simsUrl: String? = null
        var simsMime: String? = null
        var simsSize = 0L
        var simsName: String? = null

        for (xml in elements) {
            val el = runCatching { JmpXml.parse(xml) }.getOrNull() ?: continue
            val ns = el.namespaceURI
            if (ns == NS_OOB) {
                val u = childText(el, "url")?.trim()
                if (!u.isNullOrEmpty()) {
                    oobUrl = u
                    oobDesc = childText(el, "desc")?.trim()?.takeIf { it.isNotEmpty() }
                }
            } else if (ns == NS_REF || ns == NS_SIMS) {
                val sims = if (ns == NS_SIMS) el else findDescendant(el, "media-sharing", NS_SIMS)
                if (sims != null) {
                    val fileEl = findDescendant(sims, "file", null)
                    if (fileEl != null) {
                        simsMime = childText(fileEl, "media-type")?.trim()
                        simsSize = childText(fileEl, "size")?.trim()?.toLongOrNull() ?: 0L
                        simsName = childText(fileEl, "name")?.trim()
                    }
                    val sources = findDescendant(sims, "sources", null)
                    val ref = sources?.let { findDescendant(it, "reference", NS_REF) }
                    val uri = ref?.getAttribute("uri")?.trim()
                    if (!uri.isNullOrEmpty()) simsUrl = uri
                }
            }
        }
        val url = oobUrl ?: simsUrl ?: return null
        return ExtractedMedia(url = url, desc = oobDesc, mime = simsMime, size = simsSize, name = simsName)
    }

    fun extractReceiptId(elements: List<String>): String? {
        for (xml in elements) {
            val el = runCatching { JmpXml.parse(xml) }.getOrNull() ?: continue
            if (el.namespaceURI == NS_RECEIPTS && (el.localName ?: el.nodeName) == "received") {
                val id = el.getAttribute("id").trim()
                if (id.isNotEmpty()) return id
            }
        }
        return null
    }

    fun extractGroupAddresses(elements: List<String>): List<String> {
        for (xml in elements) {
            val el = runCatching { JmpXml.parse(xml) }.getOrNull() ?: continue
            if (el.namespaceURI == NS_ADDRESS && (el.localName ?: el.nodeName) == "addresses") {
                val jids = ArrayList<String>()
                val kids = el.childNodes
                for (i in 0 until kids.length) {
                    val k = kids.item(i)
                    if (k.nodeType == Node.ELEMENT_NODE && ((k.localName ?: k.nodeName) == "address")) {
                        val jid = (k as Element).getAttribute("jid").trim()
                        if (jid.isNotEmpty()) jids += jid.lowercase()
                    }
                }
                if (jids.size >= 2) return jids.distinct().sorted()
            }
        }
        return emptyList()
    }

    private fun childText(el: Element, local: String): String? {
        val n = el.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c.nodeType == Node.ELEMENT_NODE && ((c.localName ?: c.nodeName.substringAfter(':')) == local)) {
                return c.textContent
            }
        }
        return null
    }

    private fun findDescendant(el: Element, local: String, ns: String?): Element? {
        val n = el.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c.nodeType == Node.ELEMENT_NODE) {
                val ce = c as Element
                val nameOk = (ce.localName ?: ce.nodeName.substringAfter(':')) == local
                val nsOk = ns == null || ce.namespaceURI == ns
                if (nameOk && nsOk) return ce
                findDescendant(ce, local, ns)?.let { return it }
            }
        }
        return null
    }
}

/** XEP-0363 HTTP File Upload discovery and slot parsing. */
object JmpHttpUpload {
    const val NS_UPLOAD = "urn:xmpp:http:upload:0"
    const val NS_DISCO_ITEMS = "http://jabber.org/protocol/disco#items"
    const val NS_DISCO_INFO = "http://jabber.org/protocol/disco#info"

    const val DISCO_ITEMS_REQUEST = "<query xmlns='$NS_DISCO_ITEMS'/>"
    const val DISCO_INFO_REQUEST = "<query xmlns='$NS_DISCO_INFO'/>"

    private val SAFE_SLOT_HEADERS = setOf("authorization", "cookie", "expires")

    data class UploadService(val jid: String, val maxFileSize: Long?)
    data class UploadSlot(val putUrl: String, val getUrl: String, val headers: Map<String, String>)

    fun parseDiscoItems(xml: String): List<String> {
        val root = runCatching { JmpXml.parse(xml) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>()
        val n = root.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c.nodeType == Node.ELEMENT_NODE && ((c.localName ?: c.nodeName) == "item")) {
                val jid = (c as Element).getAttribute("jid").trim()
                if (jid.isNotEmpty()) out += jid
            }
        }
        return out
    }

    fun parseUploadInfo(serviceJid: String, discoInfoXml: String): UploadService? {
        val root = runCatching { JmpXml.parse(discoInfoXml) }.getOrNull() ?: return null
        var hasUpload = false
        var maxSize: Long? = null
        val n = root.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c.nodeType != Node.ELEMENT_NODE) continue
            val el = c as Element
            val local = el.localName ?: el.nodeName.substringAfter(':')
            if (local == "feature" && el.getAttribute("var") == NS_UPLOAD) {
                hasUpload = true
            } else if (local == "x" && el.namespaceURI == JmpXml.NS_DATA) {
                val fields = el.childNodes
                for (j in 0 until fields.length) {
                    val f = fields.item(j)
                    if (f.nodeType == Node.ELEMENT_NODE && ((f.localName ?: f.nodeName) == "field")) {
                        val fe = f as Element
                        if (fe.getAttribute("var") == "max-file-size") {
                            val vals = fe.childNodes
                            for (k in 0 until vals.length) {
                                val v = vals.item(k)
                                if (v.nodeType == Node.ELEMENT_NODE && ((v.localName ?: v.nodeName) == "value")) {
                                    maxSize = v.textContent?.trim()?.toLongOrNull()
                                }
                            }
                        }
                    }
                }
            }
        }
        return if (hasUpload) UploadService(serviceJid, maxSize) else null
    }

    fun buildSlotRequest(filename: String, size: Long, contentType: String): String {
        val cleanedName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "file.bin" }
        val ext = JmpFiles.extension(cleanedName)
        val safeName = if (cleanedName.length > 64 && ext.isNotEmpty())
            cleanedName.substringBeforeLast('.').take(64 - ext.length - 1) + cleanedName.substring(cleanedName.lastIndexOf('.'))
        else cleanedName.take(64)
        val safeType = contentType.replace(Regex("[^A-Za-z0-9/+.; =-]"), "").ifBlank { "application/octet-stream" }
        return "<request xmlns='$NS_UPLOAD' filename='" + safeName + "' size='" + size + "' content-type='" + safeType + "'/>"
    }

    /** Parses a XEP-0363 <slot>. Refuses non-HTTPS URLs and strips disallowed headers per XEP-0363. */
    fun parseSlot(xml: String): UploadSlot? {
        val root = runCatching { JmpXml.parse(xml) }.getOrNull() ?: return null
        if (root.namespaceURI != NS_UPLOAD || (root.localName ?: root.nodeName) != "slot") return null
        var putUrl: String? = null
        var getUrl: String? = null
        val headers = LinkedHashMap<String, String>()
        val n = root.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c.nodeType != Node.ELEMENT_NODE) continue
            val el = c as Element
            when (el.localName ?: el.nodeName.substringAfter(':')) {
                "put" -> {
                    putUrl = el.getAttribute("url").trim()
                    val hk = el.childNodes
                    for (j in 0 until hk.length) {
                        val h = hk.item(j)
                        if (h.nodeType == Node.ELEMENT_NODE && ((h.localName ?: h.nodeName) == "header")) {
                            val he = h as Element
                            val hName = he.getAttribute("name").trim()
                            val hVal = he.textContent?.replace(Regex("[\\r\\n]"), "")?.trim() ?: ""
                            if (hName.lowercase() in SAFE_SLOT_HEADERS && hVal.isNotEmpty()) {
                                headers[hName] = hVal
                            }
                        }
                    }
                }
                "get" -> getUrl = el.getAttribute("url").trim()
            }
        }
        val put = putUrl?.takeIf { JmpMediaPolicy.isHttpsUrl(it) } ?: return null
        val get = getUrl?.takeIf { JmpMediaPolicy.isHttpsUrl(it) } ?: return null
        return UploadSlot(put, get, headers)
    }
}

/** Security policy for Phone Link media: HTTPS only, trusted-host checks, size caps, magic-byte MIME sniffing. */
object JmpMediaPolicy {
    const val MAX_DOWNLOAD_BYTES = 10L * 1024L * 1024L   // 10 MB hard cap
    const val MAX_MMS_IMAGE_BYTES = 550 * 1024           // 550 KB (safe for US/CA carrier MMS)
    const val MAX_MMS_AUDIO_BYTES = 550 * 1024           // 550 KB (~2 min 32 kbps AAC)
    const val MAX_IMAGE_DIM = 1600
    const val MAX_AUDIO_DURATION_MS = 120_000L

    private val TRUSTED_BASE_DOMAINS = listOf("jmp.chat", "cheogram.com", "soprani.ca")

    fun isHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        return u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrBlank() && u.userInfo == null
    }

    fun isTrustedHost(url: String?, ownDomain: String?, uploadHost: String? = null): Boolean {
        if (!isHttpsUrl(url)) return false
        val host = runCatching { URI(url!!.trim()).host?.lowercase() }.getOrNull() ?: return false
        if (TRUSTED_BASE_DOMAINS.any { host == it || host.endsWith("." + it) }) return true
        val own = ownDomain?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (own != null && (host == own || host.endsWith("." + own))) return true
        val up = uploadHost?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (up != null && host == up) return true
        return false
    }

    fun sniffMime(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return "image/jpeg"
        if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return "image/png"
        if (bytes.size >= 6 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()) return "image/gif"
        if (bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()) {
            val tag = String(bytes, 8, 4, Charsets.US_ASCII)
            if (tag == "WEBP") return "image/webp"
            if (tag == "WAVE") return "audio/wav"
        }
        if (bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() && bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()) return "audio/ogg"
        if (bytes.size >= 8 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()) return "audio/mp4"
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) return "audio/mpeg"
        if (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0) return "audio/mpeg"
        if (bytes.size >= 5 && bytes[0] == '#'.code.toByte() && bytes[1] == '!'.code.toByte() && bytes[2] == 'A'.code.toByte() && bytes[3] == 'M'.code.toByte() && bytes[4] == 'R'.code.toByte()) return "audio/amr"
        return null
    }

    fun isSafeDisplayMime(mime: String?): Boolean {
        val m = mime?.lowercase()?.substringBefore(';')?.trim() ?: return false
        return m.startsWith("image/") || m.startsWith("audio/")
    }
}

/** Group-text thread helpers (read-only safety so group messages are never dropped or mixed into a 1-on-1 thread). */
object JmpGroupThread {
    const val PREFIX = "group:"
    fun isGroup(thread: String): Boolean = thread.startsWith(PREFIX)
    fun forRoom(roomJid: String): String = PREFIX + roomJid.substringBefore('/').lowercase()
    fun forParticipants(jids: List<String>): String = PREFIX + jids.map { it.substringBefore('/').lowercase() }.distinct().sorted().joinToString(",")
    fun displayTitle(thread: String): String = "Group text"
}

/** Safe HTTPS link extractor for text bubbles (https:// only; hold-to-copy remains intact). */
object JmpLinks {
    private val HTTPS_RE = Regex("https://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+")
    private val TRAILING_PUNCT = setOf('.', ',', ')', ']', '}', ';', ':', '!', '?')

    /** 2.2.55: a tappable piece of a text: a web link (https, http or www.) or a phone number. */
    data class LinkSpan(val range: IntRange, val target: String, val phone: Boolean)

    private val WEB_RE = Regex(
        """(?<![A-Za-z0-9@._-])(?:https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+|www\.[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]*)?)""",
        RegexOption.IGNORE_CASE,
    )
    // Phone numbers: optional +, then 7 to 15 digits with spaces, dots, dashes or brackets between them.
    private val PHONE_RE = Regex("""(?<![A-Za-z0-9+./-])\+?\(?\d(?:[ \-.()]{0,2}\d){6,14}(?![A-Za-z0-9]|[./-]\d)""")

    /** The address to open for a tapped web link, or null when it is not a web link. www. links open as https. */
    fun webTarget(shown: String): String? {
        val s = shown.trim()
        val low = s.lowercase()
        return when {
            low.startsWith("https://") || low.startsWith("http://") -> s
            low.startsWith("www.") -> "https://" + s
            else -> null
        }
    }

    fun findLinks(text: String): List<LinkSpan> {
        val out = ArrayList<LinkSpan>()
        for (m in WEB_RE.findAll(text)) {
            var end = m.range.last
            while (end > m.range.first && text[end] in TRAILING_PUNCT) end--
            val shown = text.substring(m.range.first, end + 1)
            val target = webTarget(shown) ?: continue
            if (target.lowercase().startsWith("https://") && !shown.lowercase().startsWith("www.") && !JmpMediaPolicy.isHttpsUrl(target)) continue
            out += LinkSpan(m.range.first..end, target, false)
        }
        for (m in PHONE_RE.findAll(text)) {
            val r = m.range
            if (out.any { it.range.first <= r.last && r.first <= it.range.last }) continue
            val digits = m.value.count { it.isDigit() }
            if (digits < 7 || digits > 15) continue
            // Dates and times like 2026-12-31 or 12.5 are not phone numbers: need a +, brackets, or 10+ digits.
            if (!m.value.startsWith("+") && !m.value.contains('(') && digits < 10) continue
            out += LinkSpan(r, m.value, true)
        }
        return out.sortedBy { it.range.first }
    }

    fun findHttpsRanges(text: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (m in HTTPS_RE.findAll(text)) {
            var end = m.range.last
            while (end > m.range.first && text[end] in TRAILING_PUNCT) end--
            val candidate = text.substring(m.range.first, end + 1)
            if (JmpMediaPolicy.isHttpsUrl(candidate)) {
                out += (m.range.first..end)
            }
        }
        return out
    }
}

/**
 * HTTPS upload & download client for Phone Link media.
 * Enforces HTTPS-only (including redirects) and routes every byte + DNS lookup through Tor SOCKS5 when JmpNet.viaTor is true.
 * Never logs URLs or message content.
 */
open class JmpMediaHttp(
    private val baseBuilder: (() -> OkHttpClient.Builder)? = null,
) {
    class HttpStatusException(val code: Int, msg: String) : IOException(msg)
    class SizeLimitException(msg: String) : IOException(msg)
    class UnsafeMediaException(msg: String) : IOException(msg)

    fun clientFor(net: JmpNet): OkHttpClient {
        val b = (baseBuilder?.invoke() ?: OkHttpClient.Builder())
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
        if (net.viaTor) {
            val host = net.socksHost ?: throw IllegalStateException("Tor SOCKS host missing")
            val port = net.socksPort
            b.proxy(Proxy.NO_PROXY)
                .socketFactory(SmackJmpTransport.SocksByNameFactory(host, port))
                .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, byteArrayOf(0, 0, 0, 0))) })
        }
        return b.build()
    }

    open fun upload(slot: JmpHttpUpload.UploadSlot, file: File, contentType: String, net: JmpNet) {
        if (!JmpMediaPolicy.isHttpsUrl(slot.putUrl)) throw UnsafeMediaException("HTTPS required")
        val reqBuilder = Request.Builder()
            .url(slot.putUrl)
            .put(file.asRequestBody(contentType.toMediaType()))
        for ((k, v) in slot.headers) reqBuilder.header(k, v)
        val client = clientFor(net)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code !in 200..299) {
                throw HttpStatusException(resp.code, "HTTP " + resp.code)
            }
        }
    }

    data class Downloaded(val file: File, val mime: String, val sizeBytes: Long)

    open fun download(url: String, destFile: File, maxBytes: Long = JmpMediaPolicy.MAX_DOWNLOAD_BYTES, net: JmpNet): Downloaded =
        downloadContent(url, destFile, maxBytes, net, anyFile = false)

    open fun downloadFile(url: String, destFile: File, maxBytes: Long = JmpMediaPolicy.MAX_DOWNLOAD_BYTES, net: JmpNet): Downloaded =
        downloadContent(url, destFile, maxBytes, net, anyFile = true)

    private fun downloadContent(url: String, destFile: File, maxBytes: Long, net: JmpNet, anyFile: Boolean): Downloaded {
        if (!JmpMediaPolicy.isHttpsUrl(url)) throw UnsafeMediaException("HTTPS required")
        val client = clientFor(net)
        var currentUrl = url
        var redirects = 0
        while (true) {
            if (!JmpMediaPolicy.isHttpsUrl(currentUrl)) throw UnsafeMediaException("HTTPS required")
            val req = Request.Builder().url(currentUrl).get().build()
            client.newCall(req).execute().use { resp ->
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    val loc = resp.header("Location") ?: throw HttpStatusException(resp.code, "bad redirect")
                    val resolved = runCatching { URI(currentUrl).resolve(loc).toString() }.getOrNull() ?: throw UnsafeMediaException("bad redirect")
                    if (!JmpMediaPolicy.isHttpsUrl(resolved)) throw UnsafeMediaException("non-HTTPS redirect refused")
                    if (++redirects > 3) throw IOException("too many redirects")
                    currentUrl = resolved
                    return@use
                }
                if (resp.code !in 200..299) throw HttpStatusException(resp.code, "HTTP " + resp.code)
                val cl = resp.body?.contentLength() ?: -1L
                if (cl > maxBytes) throw SizeLimitException("too large")
                val body = resp.body ?: throw IOException("empty response")
                destFile.parentFile?.mkdirs()
                val tmp = File(destFile.parentFile, destFile.name + ".tmp")
                var total = 0L
                val head = ByteArrayOutputStream(32)
                try {
                    body.byteStream().use { input ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > maxBytes) throw SizeLimitException("too large")
                                if (head.size() < 32) head.write(buf, 0, minOf(n, 32 - head.size()))
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    val sniffed = if (anyFile) (JmpFiles.normalizeMime(resp.header("Content-Type")) ?: JmpFiles.OCTET)
                        else JmpMediaPolicy.sniffMime(head.toByteArray())
                    if (sniffed == null || (!anyFile && !JmpMediaPolicy.isSafeDisplayMime(sniffed))) {
                        tmp.delete()
                        throw UnsafeMediaException("unsupported file type")
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!tmp.renameTo(destFile)) {
                        tmp.copyTo(destFile, overwrite = true)
                        tmp.delete()
                    }
                    return Downloaded(destFile, sniffed, total)
                } catch (e: Throwable) {
                    tmp.delete()
                    throw e
                }
            }
        }
    }
}

/** Strips EXIF/GPS metadata and shrinks images to fit carrier MMS limits, keeping everything in app-private storage. */
object JmpImagePrep {
    data class Prepared(val file: File, val mime: String, val sizeBytes: Long)

    fun prepareFromUri(
        context: Context,
        uri: Uri,
        destDir: File,
        maxBytes: Int = JmpMediaPolicy.MAX_MMS_IMAGE_BYTES,
        maxDim: Int = JmpMediaPolicy.MAX_IMAGE_DIM,
    ): Prepared? {
        val orientation: Int = runCatching {
            context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream always returns null when inJustDecodeBounds is true. Check the stream, not its bitmap.
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // BitmapFactory cannot read every gallery format on every phone. ImageDecoder can read more of them.
            val decoded = decodeWithImageDecoder(context, uri, maxDim) ?: return null
            return compressStripped(decoded, ExifInterface.ORIENTATION_NORMAL, destDir, maxBytes, maxDim)
        }

        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val fromFactory = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (fromFactory != null) return compressStripped(fromFactory, orientation, destDir, maxBytes, maxDim)
        val decoded = decodeWithImageDecoder(context, uri, maxDim) ?: return null
        return compressStripped(decoded, ExifInterface.ORIENTATION_NORMAL, destDir, maxBytes, maxDim)
    }

    /** Compresses a decoded Bitmap to clean JPEG (all EXIF/GPS/camera metadata stripped) under [maxBytes]. */
    fun compressStripped(
        source: Bitmap,
        orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        destDir: File,
        maxBytes: Int = JmpMediaPolicy.MAX_MMS_IMAGE_BYTES,
        maxDim: Int = JmpMediaPolicy.MAX_IMAGE_DIM,
    ): Prepared? {
        val oriented = rotateIfNeeded(source, orientation)
        var current = scaleDown(oriented, maxDim)
        if (current !== oriented && oriented !== source) oriented.recycle()
        if (oriented !== source) source.recycle()

        // JPEG has no transparency. Put transparent and partly transparent pixels on white, never black.
        if (current.hasAlpha()) {
            val flat = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(flat).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(current, 0f, 0f, null)
            }
            if (flat !== current) current.recycle()
            current = flat
        }
        val baos = ByteArrayOutputStream()
        var quality = 85
        var attempts = 0
        while (attempts < 8) {
            baos.reset()
            current.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            if (baos.size() <= maxBytes) break
            if (quality > 45) {
                quality -= 12
            } else {
                val nextW = (current.width * 0.75f).toInt().coerceAtLeast(320)
                val nextH = (current.height * 0.75f).toInt().coerceAtLeast(320)
                val scaled = Bitmap.createScaledBitmap(current, nextW, nextH, true)
                if (scaled !== current) current.recycle()
                current = scaled
                quality = 70
            }
            attempts++
        }
        val bytes = baos.toByteArray()
        current.recycle()
        if (bytes.size > maxBytes) return null
        destDir.mkdirs()
        val out = File(destDir, "img_" + System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().take(8) + ".jpg")
        out.writeBytes(bytes)
        return Prepared(out, "image/jpeg", out.length())
    }


    /**
     * Fallback when BitmapFactory cannot decode the picture (some HEIC/AVIF gallery photos).
     * ImageDecoder applies EXIF orientation itself, so the caller must not rotate again.
     */
    private fun decodeWithImageDecoder(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        return runCatching {
            val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val w = info.size.width
                val h = info.size.height
                val largest = maxOf(w, h)
                if (largest > maxDim && largest > 0) {
                    val scale = maxDim.toFloat() / largest.toFloat()
                    decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                }
            }
        }.getOrNull()
    }


    /** Re-encodes a stored picture as a clean JPEG under the MMS size limit. Null if it cannot be decoded. */
    fun reencodeJpeg(file: File, destDir: File, maxBytes: Int = JmpMediaPolicy.MAX_MMS_IMAGE_BYTES): Prepared? {
        val bmp = decodeBounded(file, JmpMediaPolicy.MAX_IMAGE_DIM) ?: return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return compressStripped(bmp, orientation, destDir, maxBytes, JmpMediaPolicy.MAX_IMAGE_DIM)
    }

    /** True when [file] starts as a JPEG (SOI marker). */
    fun isJpeg(file: File): Boolean {
        if (!file.isFile || file.length() < 3L) return false
        val head = ByteArray(3)
        file.inputStream().use { if (it.read(head) < 3) return false }
        return head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()
    }

    /**
     * True for a stored picture that is a known image format other than JPEG (PNG, GIF, WebP, BMP, HEIF/AVIF).
     * Only these are re-encoded to JPEG before upload. Anything else is left alone, so the old checks
     * (for example "too large") still decide, and random bytes are never turned into a picture.
     */
    fun isReencodableImage(file: File): Boolean {
        if (!file.isFile || file.length() < 12L || isJpeg(file)) return false
        val h = ByteArray(12)
        file.inputStream().use { if (it.read(h) < 12) return false }
        fun at(i: Int, str: String) = str.indices.all { h[i + it] == str[it].code.toByte() }
        return (h[0] == 0x89.toByte() && at(1, "PNG")) ||
            at(0, "GIF8") ||
            (at(0, "RIFF") && at(8, "WEBP")) ||
            (h[0] == 'B'.code.toByte() && h[1] == 'M'.code.toByte()) ||
            (at(4, "ftyp") && String(h, 8, 4, Charsets.US_ASCII) in setOf("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1", "avif", "avis"))
    }

    fun decodeBounded(file: File, maxDim: Int = 1024): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    internal fun computeSampleSize(w: Int, h: Int, maxDim: Int): Int {
        var s = 1
        while (w / s > maxDim * 2 || h / s > maxDim * 2) s *= 2
        return s
    }

    private fun scaleDown(b: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(b.width, b.height)
        if (largest <= maxDim) return b
        val ratio = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(b, (b.width * ratio).toInt().coerceAtLeast(1), (b.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun rotateIfNeeded(b: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }
}

/**
 * Voice message recorder producing MPEG-4 AAC (.m4a, audio/mp4) — playable natively on both iOS and Android MMS.
 * Caller must only invoke [start] after RECORD_AUDIO permission is granted.
 */
class JmpVoiceRecorder(private val context: Context, private val destDir: File) {
    private var recorder: MediaRecorder? = null
    private var outFile: File? = null
    private var startedAtMs = 0L

    fun start(): File? {
        stopAndDiscard()
        destDir.mkdirs()
        val f = File(destDir, "voice_" + System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().take(8) + ".m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(22050)
            r.setAudioEncodingBitRate(32000)
            r.setMaxDuration(JmpMediaPolicy.MAX_AUDIO_DURATION_MS.toInt())
            r.setMaxFileSize(JmpMediaPolicy.MAX_MMS_AUDIO_BYTES.toLong())
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            outFile = f
            startedAtMs = System.currentTimeMillis()
            f
        } catch (_: Exception) {
            runCatching { r.release() }
            runCatching { f.delete() }
            null
        }
    }

    data class Recorded(val file: File, val durationMs: Long)

    fun stop(): Recorded? {
        val r = recorder ?: return null
        val f = outFile ?: return null
        val dur = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(500L)
        recorder = null
        outFile = null
        return try {
            r.stop()
            r.release()
            if (f.exists() && f.length() > 0L) {
                JmpAudioFormat.markAsAudio(f)
                Recorded(f, dur)
            } else { f.delete(); null }
        } catch (_: Exception) {
            runCatching { r.release() }
            runCatching { f.delete() }
            null
        }
    }

    fun stopAndDiscard() {
        val r = recorder; val f = outFile
        recorder = null; outFile = null
        if (r != null) { runCatching { r.stop() }; runCatching { r.release() } }
        if (f != null) runCatching { f.delete() }
    }
}
