package pc.android.phonelink.jmp

/**
 * 2.2.28: carries the number the user already picked in KeyLine through Cheogram's + JMP's register command, so the
 * user never sees the provider choice, JMP's "Search Telephone Numbers" form (with its "Action" list) or JMP's number
 * list again.
 *
 * Real sequence (cheogram ConfigureDirectMessageRoute.hs @1c8346d, sgx-jmp @f11a4a2):
 *  1. Cheogram: title "Register", list-single var "gateway-jid" ("Choose a phone number provider"), options jmp.chat /
 *     vonage.sgx.soprani.ca / twilio.sgx.soprani.ca, hidden "http://jabber.org/protocol/commands#actions" = next.
 *  2. sgx-jmp forms/tn_search.rb: title "Search Telephone Numbers", text-single var "q", list-single
 *     var "http://jabber.org/protocol/commands#actions" label "Action" (next = Search, feelinglucky, data_only).
 *     If q is exactly "+1" + 10 digits, sgx-jmp takes that number directly (lib/tel_selections.rb:136) and reserves it.
 *  3. Otherwise sgx-jmp forms/tn_list.rb: list-single var "tel" with "+1XXXXXXXXXX" option values.
 *  4. If the number can't be reserved, sgx-jmp shows tn_search again with "The JMP number X is no longer available."
 *  5. After reserving: a Fair Usage note (next only), then forms/registration/activate.rb (activation_method ...).
 *  6. After JMP completes, Cheogram asks "allow_jid_discovery" (boolean) before "Registration complete."
 *
 * Strategy: search the picked number's 7-digit prefix and select it from JMP's list (keeps JMP's own number type and
 * premium price). If it is not in that list (only 10 shown), go back (prev) and ask for the exact "+1XXXXXXXXXX".
 */
object JmpChosenRegister {
    const val ACTIONS_VAR = "http://jabber.org/protocol/commands#actions"
    private const val MAX_AUTO_STEPS = 10

    private fun last10(s: String) = s.filter { it.isDigit() }.takeLast(10)
    private fun visible(f: FormField) = f.name != null && f.type != FieldType.HIDDEN && f.type != FieldType.FIXED && f.name != ACTIONS_VAR

    /** JMP's search form (tn_search.rb): a "q" text field and no "tel" list. The "Action" list-single is ignored. */
    fun isSearchForm(form: DataForm?): Boolean = form != null &&
        form.fields.any { it.name == "q" && it.type == FieldType.TEXT_SINGLE } &&
        form.fields.none { it.name == "tel" }

    /** JMP's number list (tn_list.rb). */
    fun numberList(form: DataForm?): FormField? = form?.fields?.firstOrNull { it.name == "tel" && it.type == FieldType.LIST_SINGLE }

    /** Cheogram's discoverability opt-in after registration. */
    fun isDiscoveryOptIn(form: DataForm?): Boolean = form?.fields?.any { it.name == "allow_jid_discovery" } == true

    private fun hasLink(step: CommandStep) = step.links.isNotEmpty() ||
        step.notes.any { Regex("""https://\S+""").containsMatchIn(it.text) }

    /** A step with nothing to fill in and no link (e.g. JMP's Fair Usage note). */
    fun isNoteOnly(step: CommandStep): Boolean = !step.done && step.form?.fields.orEmpty().none { visible(it) } && !hasLink(step)

    /** True for any intermediate Cheogram / JMP step that must never be shown once a number was picked. */
    fun isIntermediate(step: CommandStep): Boolean = !step.done && (
        isSearchForm(step.form) || numberList(step.form) != null || JmpPrefill.providerChoice(step.form) != null ||
            isDiscoveryOptIn(step.form) || form0HasGateway(step.form))

    private fun form0HasGateway(form: DataForm?) = form?.fields?.any { it.name == "gateway-jid" } == true

    private fun nextOf(step: CommandStep): CmdAction? = step.primary?.takeIf { it == CmdAction.NEXT || it == CmdAction.COMPLETE }

    private fun base(step: CommandStep) = LinkedHashMap<String, List<String>>().apply { step.form?.initialValues()?.let { putAll(it) } }

    sealed class Result {
        /** Reached a step the user answers (payment choice), or the command finished. */
        data class Show(val step: CommandStep) : Result()
        /** The picked number is not available any more. [step] is the open session, if any. */
        data class Taken(val step: CommandStep?) : Result()
        /**
         * 2.2.28 B1: JMP is working on another number [held] (e.g. one saved for this JMP account for 30 days after a
         * payment was started), not the picked one. [registered] = that other number is already active on the account.
         */
        data class Mismatch(val step: CommandStep, val held: String, val registered: Boolean) : Result()
    }

    private val SELECTED = Regex("""You've selected\s+(\(?\d{3}\)?[ .-]?\d{3}[ .-]?\d{4})(?:\s+\+\$[\d.,]+)?\s+as your JMP number""")
    private val ACTIVATED = Regex("""activated as\s+(\(?\d{3}\)?[ .-]?\d{3}[ .-]?\d{4})(?:\s+\+\$[\d.,]+)?""")
    private val REGISTERED = Regex("""already registered with JMP number\s+(\+?\d[\d ().-]{8,}\d)(?:\s+\+\$[\d.,]+)?""")

    /** The number JMP says it selected / activated / already has, as 10 digits, or null. [registered] tells which. */
    fun reportedNumber(step: CommandStep): Pair<String, Boolean>? {
        val texts = step.form?.instructions.orEmpty() + step.notes.map { it.text } +
            step.form?.fields.orEmpty().filter { it.type == FieldType.FIXED }.flatMap { it.values }
        for (t in texts) {
            REGISTERED.find(t)?.let { return last10(it.groupValues[1]) to true }
            (SELECTED.find(t) ?: ACTIVATED.find(t))?.let { return last10(it.groupValues[1]) to false }
        }
        return null
    }

    /** B1: true when [step] reports a JMP number different from the picked [e164]. */
    fun mismatch(step: CommandStep, e164: String): Pair<String, Boolean>? {
        val want = last10(e164)
        if (want.length != 10) return null
        val r = reportedNumber(step) ?: return null
        return if (r.first.length == 10 && r.first != want) r else null
    }

    /** "(305) 555-0142" from 10 digits. */
    fun pretty10(d: String): String = if (d.length == 10) "(" + d.take(3) + ") " + d.substring(3, 6) + "-" + d.substring(6) else d

    private class Track { var prefix = false; var exact = false; var chose = false }

    /**
     * Drives [first] (the reply to the user's own request) forward until a step the user must answer.
     * [run] sends one command step: (prev, action, values) -> next step.
     */
    suspend fun drive(
        first: CommandStep,
        e164: String,
        run: suspend (CommandStep, CmdAction, Map<String, List<String>>) -> CommandStep,
    ): Result {
        val want = last10(e164)
        var s = first
        if (want.length != 10) return Result.Show(s)
        mismatch(s, e164)?.let { return Result.Mismatch(s, it.first, it.second) }
        val t = Track()
        var steps = 0
        while (steps++ < MAX_AUTO_STEPS) {
            mismatch(s, e164)?.let { return Result.Mismatch(s, it.first, it.second) }
            if (s.done) return if (s.notes.any { it.type == "error" } && gone(s)) Result.Taken(null) else Result.Show(s)
            val next = nextOf(s)
            val form = s.form
            val provider = JmpPrefill.providerChoice(form)
            val list = numberList(form)
            when {
                provider != null && next != null -> s = run(s, next, mapOf(provider.first to listOf(provider.second)))
                form0HasGateway(form) -> return Result.Taken(s)   // provider choice without JMP: never show it
                isDiscoveryOptIn(form) && next != null ->
                    s = run(s, next, base(s).apply { put("allow_jid_discovery", listOf("false")) })
                isSearchForm(form) && next != null -> {
                    if (gone(s)) return Result.Taken(s)
                    when {
                        t.chose -> return Result.Taken(s)          // back at search after choosing: not reserved
                        !t.prefix -> {
                            t.prefix = true
                            s = run(s, next, base(s).apply { put("q", listOf(want.take(7))); put(ACTIONS_VAR, listOf("next")) })
                        }
                        !t.exact -> {
                            t.exact = true
                            s = run(s, next, base(s).apply { put("q", listOf("+1" + want)); put(ACTIONS_VAR, listOf("next")) })
                        }
                        else -> return Result.Taken(s)
                    }
                }
                list != null && next != null -> {
                    val match = list.options.firstOrNull { last10(it.value) == want || last10(it.label) == want }
                    when {
                        match != null -> { t.chose = true; s = run(s, next, base(s).apply { put("tel", listOf(match.value)) }) }
                        !t.exact && CmdAction.PREV in s.actions -> s = run(s, CmdAction.PREV, emptyMap())
                        else -> return Result.Taken(s)
                    }
                }
                isNoteOnly(s) && CmdAction.NEXT in s.actions && s.notes.none { it.type == "error" } -> s = run(s, CmdAction.NEXT, emptyMap())
                else -> return if (isIntermediate(s)) Result.Taken(s) else Result.Show(s)
            }
        }
        mismatch(s, e164)?.let { return Result.Mismatch(s, it.first, it.second) }
        return if (isIntermediate(s)) Result.Taken(s) else Result.Show(s)
    }

    /** JMP says the number is gone (reserve failed) . "No numbers found" is NOT gone: the exact lookup is tried next. */
    private fun gone(s: CommandStep): Boolean {
        val texts = (s.form?.instructions.orEmpty() + s.notes.map { it.text }).map { it.lowercase() }
        return texts.any { "no longer available" in it }
    }
}
