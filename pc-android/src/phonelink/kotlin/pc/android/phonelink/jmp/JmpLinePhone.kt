package pc.android.phonelink.jmp

/**
 * KeyLine 2.2.32 (vc467): tells a real, active JMP phone line apart from a bare Jabber account that has no phone
 * number yet (for example an account made during sign-up before the JMP number was paid for).
 *
 * How a line counts as having a phone number (hasPhoneNumber):
 *  1. Its stored JmpLine.number is a valid phone number. It is stored when KeyLine's Get a number flow finishes,
 *     when a shared-line invite carries the number, or when JMP's "info" command reports it (see discover).
 *  2. Else JMP confirmed a number earlier (saved mark "A"), from its "info" answer or from its command list.
 *  3. Else this line already received a text from a real phone number, which only happens on a line with a number.
 *  Otherwise the line is numberless: hidden from the active lines, and its SMS and PSTN calls are refused.
 */
object JmpLinePhone {
    const val INFO = "info"
    private val E164 = Regex("^\\+[1-9][0-9]{7,14}$")

    /** Valid E.164 for [raw] (accepts what [JmpAddress.normalize] accepts), else null. */
    fun validNumber(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (E164.matches(t)) return t
        return JmpAddress.normalize(t)?.takeIf { E164.matches(it) }
    }

    fun receivedFromPhone(texts: List<JmpText>): Boolean =
        texts.any { !it.out && it.thread != JmpAddress.SERVICE_THREAD && validNumber(it.thread) != null }

    fun hasPhoneNumber(line: JmpLine, mark: String?, texts: List<JmpText>): Boolean = when {
        validNumber(line.number) != null -> true
        mark == JmpMultiVault.MARK_ACTIVE -> true
        receivedFromPhone(texts) -> true
        else -> false
    }

    /** The line's phone number if known (stored or discovered), else "". */
    fun knownNumber(line: JmpLine, discovered: String?): String =
        validNumber(line.number) ?: discovered?.let { validNumber(it) } ?: ""

    /** Result of asking JMP about one line. */
    sealed class Found {
        data class Number(val e164: String) : Found()
        object HasNumber : Found()
        object NoNumber : Found()
        object Unknown : Found()
    }

    private val NUM_IN_TEXT = Regex("\\+[1-9][0-9]{7,14}")

    /** Pulls the account's phone number out of JMP's "info" answer (form fields, labels, notes, title). */
    fun numberFromInfo(step: CommandStep): String? {
        val parts = ArrayList<String>()
        step.form?.let { f ->
            f.title?.let { parts += it }
            f.instructions.forEach { parts += it }
            (f.fields + f.reported + f.items.flatten()).forEach { fl ->
                fl.label?.let { parts += it }
                parts += fl.values
                fl.options.forEach { parts += it.value; parts += it.label }
            }
        }
        step.notes.forEach { parts += it.text }
        val labelled = step.form?.fields?.filter { f ->
            val k = ((f.name ?: "") + " " + (f.label ?: "")).lowercase()
            "phone" in k || "tel" in k || "number" in k
        }.orEmpty().flatMap { it.values }
        (labelled + parts).forEach { p -> NUM_IN_TEXT.find(p.replace(" ", "").replace("-", ""))?.let { return it.value } }
        return null
    }

    /** What JMP's command list says: customer commands (info, configure calls) mean a number exists; only register = none. */
    fun fromCommandList(list: List<Pair<String, String>>): Found {
        val nodes = list.map { it.first.trim().lowercase() }.toSet()
        if (nodes.isEmpty()) return Found.Unknown
        if (INFO in nodes || JmpNodes.CALL_SETTINGS in nodes || JmpNodes.PORT_OUT_PIN in nodes) return Found.HasNumber
        if (nodes.any { it.contains("register") }) return Found.NoNumber
        return Found.Unknown
    }

    /**
     * Asks JMP whether [client]'s account has a phone number: first the "info" command, then the command list.
     * Never throws. [Found.Unknown] means JMP could not be asked (offline, timeout), so nothing changes.
     */
    suspend fun discover(client: JmpClient): Found {
        if (client.status.value != JmpClient.Status.ONLINE) return Found.Unknown
        val info = runCatching { client.command(INFO) }.getOrNull()
        if (info != null) numberFromInfo(info)?.let { return Found.Number(it) }
        val list = runCatching { client.commandList() }.getOrNull() ?: return Found.Unknown
        return fromCommandList(list)
    }
}
