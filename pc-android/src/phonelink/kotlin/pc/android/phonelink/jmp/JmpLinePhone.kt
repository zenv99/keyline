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
 *  4. Else JMP has NOT confirmed the line has no number (never probed, offline, or no clear answer): the line is not
 *     treated as numberless. It stays visible and its SMS and calls are allowed (HOSS B2).
 *  Only a line JMP confirmed has no number, or a new account from in-app sign-up before a number is claimed (saved mark
 *  "P"), is numberless: hidden from the active lines, and its SMS and PSTN calls are refused.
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
        // 2.2.32 HOSS B2: only a confirmed-numberless ("P") line is blocked; unprobed / unknown lines are not.
        else -> mark != JmpMultiVault.MARK_PENDING
    }

    /** True only when JMP (or in-app sign-up) confirmed this line has no phone number. */
    fun confirmedNoNumber(line: JmpLine, mark: String?, texts: List<JmpText>): Boolean =
        mark == JmpMultiVault.MARK_PENDING && !hasPhoneNumber(line, mark, texts)

    /** Mark for a brand-new account made by in-app sign-up (no phone number until one is claimed). */
    fun signupMark(): String = JmpMultiVault.MARK_PENDING

    /**
     * 2.2.32 HOSS B2: lines setup "Sign out" may remove: only confirmed-numberless ("P") lines, and only after the user
     * confirmed. [textsOf] gives a line's saved texts (an inbound phone text proves a number).
     */
    fun linesRemovableBySetupSignOut(lines: List<JmpLine>, marks: Map<String, String>, confirmed: Boolean, textsOf: (String) -> List<JmpText>): List<JmpLine> =
        if (!confirmed) emptyList() else lines.filter { confirmedNoNumber(it, marks[it.id], textsOf(it.id)) }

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
    /** US/Canada without "+": 10 digits, or 11 starting with 1. Not part of a longer digit run. */
    private val NANP_IN_TEXT = Regex("(?<![0-9+])(1?[2-9][0-9]{2}[2-9][0-9]{6})(?![0-9])")

    /** 2.2.32 HOSS: formatting characters removed before looking for a number. */
    private fun cleanNumberText(s: String): String = s.filterNot { it == ' ' || it == '-' || it == '(' || it == ')' || it == '.' || it == '\u00a0' }

    /** Phone number written in [raw] (with or without "+", any common formatting), as E.164, else null. */
    fun numberInText(raw: String): String? {
        val c = cleanNumberText(raw)
        NUM_IN_TEXT.find(c)?.let { m -> validNumber(m.value)?.let { return it } }
        NANP_IN_TEXT.find(c)?.let { m -> validNumber(m.groupValues[1])?.let { return it } }
        return null
    }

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
        (labelled + parts).forEach { p -> numberInText(p)?.let { return it } }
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

    /** True when the "info" answer shows a JMP customer account (balance, plan, status...), so a number exists. */
    fun infoShowsCustomer(step: CommandStep): Boolean {
        if (step.status != CmdStatus.COMPLETED) return false
        val text = buildString {
            step.form?.let { f ->
                f.title?.let { append(it).append(' ') }
                (f.fields + f.reported + f.items.flatten()).forEach { fl -> append(fl.name ?: "").append(' ').append(fl.label ?: "").append(' ') }
            }
        }.lowercase()
        return listOf("balance", "plan", "credit", "customer", "expire", "paid", "status").any { it in text }
    }

    /**
     * Asks JMP whether [client]'s account has a phone number: first the "info" command, then the command list.
     * Never throws. [Found.Unknown] means JMP could not be asked (offline, timeout) or gave no clear answer, so nothing
     * changes. [Found.NoNumber] only when JMP's command list clearly offers registration and no customer commands.
     */
    suspend fun discover(client: JmpClient): Found {
        if (client.status.value != JmpClient.Status.ONLINE) return Found.Unknown
        val info = runCatching { client.command(INFO) }.getOrNull()
        if (info != null) {
            numberFromInfo(info)?.let { return Found.Number(it) }
            if (infoShowsCustomer(info)) return Found.HasNumber
        }
        val list = runCatching { client.commandList() }.getOrNull() ?: return Found.Unknown
        return fromCommandList(list)
    }
}
