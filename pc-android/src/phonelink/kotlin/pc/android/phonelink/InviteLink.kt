package pc.android.phonelink

import java.io.File

/**
 * 2.2.39: invite link that carries a friend's referral code: https://keyline.tech/invite#CODE (or keyline://invite#CODE,
 * which the /invite page's "Open KeyLine" button uses). The code is after #, so a browser never sends it to the web server.
 * The link is untrusted: exact scheme, host and path, no query, and a code with the exact shape of JMP's reusable codes
 * (the same rule as JmpGuide.OWNER_CODE). Anything else is ignored. The code is never logged.
 */
object InviteLink {
    const val WEB = "https://keyline.tech/invite"
    const val APP = "keyline://invite"
    private const val MAX_LEN = 64

    /** True for any link that points at /invite, even a damaged one, so it is never treated as a chat link. */
    fun isInviteLink(raw: String): Boolean {
        if (raw.length > 4096) return false
        val s = raw.trim().lowercase()
        return listOf(WEB, "$WEB/", APP, "$APP/").any { p -> s == p || s.startsWith("$p#") || s.startsWith("$p?") }
    }

    /** The friend's code, or null when the link is not exactly an invite link with a valid code. */
    fun code(raw: String): String? {
        if (raw.length > MAX_LEN) return null
        val s = raw.trim()
        val base = listOf(WEB, APP).firstOrNull { s.startsWith(it) } ?: return null
        var rest = s.substring(base.length)
        if (rest.startsWith("/")) rest = rest.substring(1)
        if (!rest.startsWith("#")) return null
        val c = rest.substring(1)
        return c.takeIf { JmpGuide.isReusableCode(it) }
    }

    /** The invite link for [code]. */
    fun link(code: String): String = "$WEB#$code"
}

/**
 * 2.2.39: the friend's referral code from an invite link, kept in its own small file in noBackupFilesDir/phonelink until the
 * phone number sign-up uses it. Plain text: it is a public code a friend shares, not a secret, and it is never logged.
 * Removing the code on the sign-up screen is remembered, so it does not come back after a restart.
 */
class InviteCodeStore(private val dir: File) {
    private val file get() = File(dir, FILE)
    private fun read(): List<String> = runCatching { if (file.isFile && file.length() < 64) file.readText().split('\n') else emptyList() }.getOrDefault(emptyList())

    /** The friend's code to prefill, or null (none saved, or the user removed it). */
    fun code(): String? {
        val r = read()
        val c = r.getOrNull(0)?.trim() ?: return null
        if (r.getOrNull(1)?.trim() == "removed") return null
        return c.takeIf { JmpGuide.isReusableCode(it) }
    }

    /** Saves a new friend's code (clears an earlier removal). */
    fun save(code: String) {
        if (!JmpGuide.isReusableCode(code)) return
        runCatching { dir.mkdirs(); file.writeText(code + "\n") }
    }

    /** The user removed the prefilled code: keep it removed. */
    fun markRemoved() {
        val c = read().getOrNull(0)?.trim() ?: return
        runCatching { file.writeText(c + "\nremoved\n") }
    }

    companion object { const val FILE = "invite-code" }
}
