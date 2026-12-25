package pc.android.phonelink.jmp

/**
 * 2.2.38: why JMP refused a text, in plain words.
 *
 * What JMP's server sends (read from sgx-jmp, sgx_jmp.rb and lib/trust_level.rb):
 *  - A new line ("Cellar" trust level) may not text any "+" number until it has received one text from a person. JMP answers with an
 *    error message of type "wait", condition "policy-violation", text "Please contact support: <JMP FAQ link>". The same error
 *    text is used for the daily limit (Basement 40 a day, Paragon 700) and for a flood of identical bodies, so the words alone
 *    cannot tell a new line from a limit. A line that never received a text from a phone is treated as the new-line case.
 *  - An expired account: condition "forbidden", text "Your account is expired, please top up".
 * JMP's own welcome and activation text says the same about new lines: "you won't be able to call out or send a text until you
 * receive at least one text from a person at your new number, or port in a number from outside."
 * Texts to the JMP gateway itself (not a "+" number) are never refused for this, so support can always be texted.
 */
object JmpSendFail {
    enum class Kind { NEW_NUMBER, LIMIT, EXPIRED, UPLOAD_UNSUPPORTED, MEDIA_TOO_LARGE, UPLOAD_FAILED, OTHER }
    data class Reason(val kind: Kind, val jmpText: String?)

    const val POLICY = "policy-violation"
    private val URL = Regex("https?://\\S+")

    /** JMP's words with links removed, one short line, or null. */
    fun clean(text: String?): String? {
        val t = text?.replace(URL, "")?.replace(Regex("\\s+"), " ")?.trim()?.trimEnd(':', ' ')
        return t?.takeIf { it.isNotEmpty() }?.take(160)
    }

    /** Short plain fallback for a standard XMPP error condition when the server sent no text. */
    private fun plainCondition(condition: String?): String? = when (condition?.lowercase()) {
        "not-acceptable" -> "Message format wasn't accepted."
        "item-not-found", "recipient-unavailable" -> "Number couldn't be reached."
        "service-unavailable", "remote-server-not-found", "remote-server-timeout" -> "Server couldn't deliver this right now."
        "resource-constraint" -> "Server is busy. Try again."
        "forbidden" -> "Sending was refused."
        "bad-request" -> "Message couldn't be sent."
        "internal-server-error" -> "Server error. Try again."
        else -> null
    }

    /** null when there is no useful reason to show. [personTextSeen]: this line has received a text from a phone number. */
    fun classify(condition: String?, text: String?, personTextSeen: Boolean): Reason? {
        val words = clean(text)
        val low = (text ?: "").lowercase()
        return when {
            "expired" in low || "top up" in low -> Reason(Kind.EXPIRED, words)
            condition == POLICY -> Reason(if (personTextSeen) Kind.LIMIT else Kind.NEW_NUMBER, words)
            words != null -> Reason(Kind.OTHER, words)
            else -> plainCondition(condition)?.let { Reason(Kind.OTHER, it) }
        }
    }
}
