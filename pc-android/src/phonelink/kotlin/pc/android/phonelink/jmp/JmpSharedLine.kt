package pc.android.phonelink.jmp

import android.content.Context
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * KeyLine 2.2.31: persistent per-device XMPP resource ("keyline-<8-hex>").
 * Using a unique resource per phone lets two or more KeyLine devices stay connected to the SAME JMP
 * account simultaneously (Shared / Team Line) without the XMPP server kicking the first phone offline
 * with a stream conflict error.
 */
object JmpDeviceResource {
    private const val FILE = "resource-id"
    private const val PREFIX = "keyline-"
    private val VALID = Regex("^keyline-[0-9a-f]{8}$")
    @Volatile private var cached: String? = null

    fun forContext(ctx: Context?): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val dir = ctx?.applicationContext?.let { File(it.noBackupFilesDir, "jmp") }
            val id = loadOrCreate(dir)
            cached = id
            return id
        }
    }

    internal fun loadOrCreate(dir: File?, random: SecureRandom = SecureRandom()): String {
        val file = dir?.let { File(it, FILE) }
        val existing = file?.takeIf { it.exists() }?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrNull() }
        if (existing != null && VALID.matches(existing)) return existing
        val generated = generate(random)
        if (file != null) runCatching {
            file.parentFile?.mkdirs()
            file.writeText(generated, Charsets.UTF_8)
        }
        return generated
    }

    internal fun generate(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(4)
        random.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return PREFIX + hex
    }

    internal fun resetCacheForTest() { cached = null }

    /**
     * 2.2.33: after a stream error "conflict" (another connection with the same resource took over, or a stale session
     * with this resource is still held by the server), pick a new random resource for this phone and save it.
     */
    fun rotate(ctx: Context?): String = synchronized(this) {
        val dir = ctx?.applicationContext?.let { File(it.noBackupFilesDir, "jmp") }
        val file = dir?.let { File(it, FILE) }
        val generated = generate()
        if (file != null) runCatching {
            file.parentFile?.mkdirs()
            file.writeText(generated, Charsets.UTF_8)
        }
        cached = generated
        generated
    }
}

/**
 * KeyLine 2.2.31: Shared Phone Link line invite (business / team line).
 * Encodes a line's XMPP credentials + display number into a compact link/code that a teammate
 * can paste or tap inside KeyLine so both phones ring and send/receive texts on the same number.
 * Credentials are NEVER logged.
 */
data class SharedLineInvite(
    val bareJid: String,
    val password: String,
    val number: String = "",
    val label: String = "",
) {
    fun toAccount(): JmpAccount = JmpAccount(bareJid, password)
}

object JmpSharedLine {
    const val SCHEME_PREFIX = "keyline://share-line#"
    private const val VERSION_PREFIX = "v1."
    private const val CHECK = "k"
    private val BARE_JID = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val B64URL = Regex("^[A-Za-z0-9_-]+$")
    private val CHECK_TAIL = Regex("(?:k|[^0-9A-Za-z])[0-9a-f]{8}$")

    fun isShareLineLink(raw: String): Boolean =
        raw.trim().startsWith(SCHEME_PREFIX, ignoreCase = true)

    fun encode(line: JmpLine): String =
        encode(SharedLineInvite(line.account.bareJid, line.account.password, line.number, line.label))

    /**
     * Four fields, then a check word (CRC-32 of the four, not secret and not crypto): a code that was cut off, or had a
     * character changed on the way, fails the check instead of joining with a wrong password. Older KeyLine builds read the
     * first four fields and ignore the fifth, so a new code still opens on them.
     */
    fun encode(invite: SharedLineInvite): String {
        val body = listOf(invite.bareJid, invite.password, invite.number, invite.label)
            .joinToString("\n") { it.replace("\n", " ").replace("\r", "") }
        val payload = body + "\n" + CHECK + crcHex(body)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray(Charsets.UTF_8))
        return SCHEME_PREFIX + VERSION_PREFIX + b64
    }

    internal fun crcHex(s: String): String {
        val c = java.util.zip.CRC32(); c.update(s.toByteArray(Charsets.UTF_8))
        return "%08x".format(c.value)
    }

    /**
     * Reads a pasted code. Accepts the code alone, or inside a message ("Join my line: keyline://share-line#v1... thanks"),
     * with spaces or line breaks added by a chat app, or a trailing dot or bracket. A cut-off or changed code is refused.
     */
    fun decode(raw: String): SharedLineInvite? {
        val t = raw.trim()
        if (t.isEmpty() || t.length > 4096) return null
        // 1: the code as one piece of the text (so words after it are left out). 2: with every space, line break and invisible
        // character removed (a chat app or email may have broken the code, even inside "keyline://").
        val squeezed = t.filter { !it.isWhitespace() && Character.getType(it) != Character.FORMAT.toInt() }
        val cands = listOfNotNull(tailFrom(t)?.let { it.takeWhile { c -> !c.isWhitespace() } }, tailFrom(squeezed)).distinct()
        for (cand in cands) decodeOne(cand)?.let { return it }
        return null
    }

    /** Control, format (zero-width and left-to-right / right-to-left marks and overrides) and line or paragraph separator characters. */
    private fun hidden(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }
    /** The number and label are shown to the user: they never carry hidden characters that could reorder or hide what is shown. */
    private fun plain(s: String): String = s.filterNot { hidden(it) }

    private fun tailFrom(s: String): String? {
        val at = s.lowercase().indexOf(SCHEME_PREFIX)
        return when {
            at >= 0 -> s.substring(at)
            s.startsWith(VERSION_PREFIX) -> s
            else -> null
        }
    }

    private fun decodeOne(candidate: String): SharedLineInvite? {
        val c = candidate.trimEnd { !(it.isLetterOrDigit() || it == '_' || it == '-') }
        val fragment = when {
            c.startsWith(SCHEME_PREFIX, ignoreCase = true) -> c.substring(SCHEME_PREFIX.length)
            c.startsWith(VERSION_PREFIX) -> c
            else -> return null
        }
        if (!fragment.startsWith(VERSION_PREFIX)) return null
        val b64 = fragment.substring(VERSION_PREFIX.length)
        if (b64.isEmpty() || !B64URL.matches(b64)) return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(b64) }.getOrNull() ?: return null
        // Strict UTF-8: a code cut inside a character is refused, not turned into a different password.
        val decoded = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return null
        val parts = decoded.split("\n")
        // Every code KeyLine makes has all four fields; fewer means it was cut off.
        if (parts.size < 4 || parts.size > 5) return null
        if (parts.size == 5) {
            val check = parts[4]
            if (!check.startsWith(CHECK) || check.substring(CHECK.length) != crcHex(parts.subList(0, 4).joinToString("\n"))) return null
        } else if (CHECK_TAIL.containsMatchIn(parts[3])) {
            // Four fields whose last one ends in a check word: a line break in a new code was changed on the way. Not an older code.
            return null
        }
        val jid = parts[0].trim()
        val pass = parts[1]   // never trimmed: a space at either end is part of the password
        val num = plain(parts[2]).trim().take(32)
        val lbl = plain(parts[3]).trim().take(48)
        if (!BARE_JID.matches(jid) || jid.length > 256 || pass.isEmpty() || pass.length > 256 || jid.any { hidden(it) } || '/' in jid) return null   // a "/resource" is not a line address: refused, never cut down
        return SharedLineInvite(jid, pass, num, lbl)
    }
}

/**
 * KeyLine 2.2.31 HOSS B1: review + confirmation rules for joining a shared line from an invite code or link.
 * An invite is never joined without an explicit confirmation that shows the JID, XMPP server and number/label.
 */
object JmpSharedLineJoin {
    /** XMPP servers KeyLine / JMP sign-up uses (JmpSignup.DOMAINS). */
    val KNOWN_DOMAINS: List<String> = JmpSignup.DOMAINS

    fun domainOf(bareJid: String): String = bareJid.substringAfter('@', "").trim().lowercase()

    fun isKnownDomain(bareJid: String): Boolean = domainOf(bareJid) in KNOWN_DOMAINS

    fun existingLine(lines: List<JmpLine>, bareJid: String): JmpLine? =
        lines.firstOrNull { it.account.bareJid.equals(bareJid.trim(), ignoreCase = true) }

    /** Join is allowed only after explicit confirmation, plus the extra confirmations the review requires. */
    fun canJoin(invite: SharedLineInvite, replacesExisting: Boolean, confirmed: Boolean, foreignConfirmed: Boolean, replaceConfirmed: Boolean): Boolean =
        confirmed && (isKnownDomain(invite.bareJid) || foreignConfirmed) && (!replacesExisting || replaceConfirmed)
}
