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
    private val BARE_JID = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun isShareLineLink(raw: String): Boolean =
        raw.trim().startsWith(SCHEME_PREFIX, ignoreCase = true)

    fun encode(line: JmpLine): String =
        encode(SharedLineInvite(line.account.bareJid, line.account.password, line.number, line.label))

    fun encode(invite: SharedLineInvite): String {
        val payload = listOf(invite.bareJid, invite.password, invite.number, invite.label)
            .joinToString("\n") { it.replace("\n", " ").replace("\r", "") }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray(Charsets.UTF_8))
        return SCHEME_PREFIX + VERSION_PREFIX + b64
    }

    fun decode(raw: String): SharedLineInvite? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return null
        val fragment = when {
            trimmed.startsWith(SCHEME_PREFIX, ignoreCase = true) -> trimmed.substring(SCHEME_PREFIX.length)
            trimmed.startsWith(VERSION_PREFIX) -> trimmed
            else -> return null
        }
        if (!fragment.startsWith(VERSION_PREFIX)) return null
        val b64 = fragment.substring(VERSION_PREFIX.length).trim()
        if (b64.isEmpty()) return null
        val decoded = runCatching { String(Base64.getUrlDecoder().decode(b64), Charsets.UTF_8) }.getOrNull() ?: return null
        val parts = decoded.split("\n")
        if (parts.size < 2) return null
        val jid = parts[0].trim()
        val pass = parts[1].trim()
        val num = parts.getOrNull(2)?.trim().orEmpty().take(32)
        val lbl = parts.getOrNull(3)?.trim().orEmpty().take(48)
        if (!BARE_JID.matches(jid) || jid.length > 256 || pass.isEmpty() || pass.length > 256) return null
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
