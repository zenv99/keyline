package pc.android.phonelink

import pc.android.phonelink.jmp.CommandStep
import pc.android.phonelink.jmp.DataForm
import pc.android.phonelink.jmp.FieldType
import pc.android.phonelink.jmp.FormField
import pc.identity.SeedWrapper
import java.io.File
import java.util.Base64

/*
 * "Get a number" flow (owner, Dec 17, 2026: "jmp ease in our ui is imperative"). One main button per screen:
 *   1 Pick (free, no paywall)  2 Costs  3 Pay KeyLine (skipped if unlocked)  4 JMP's sign-up questions, one at a time
 *   5 Pay JMP (JMP's own page in a Custom Tab)  6 Done.
 * Progress is saved (Keystore-wrapped, noBackupFilesDir) so reopening the app resumes at the same step.
 * Pure Kotlin here (unit tested); the screens are in GetNumberScreens.kt.
 */

enum class GetNumberStep { PICK, COSTS, PAY_KEYLINE, JMP_SETUP, PAY_JMP, DONE }

/** What the user picked and how far they got. No card data, no JMP password (that stays in JmpVault). */
data class GetNumberProgress(
    val step: GetNumberStep = GetNumberStep.PICK,
    val e164: String = "",
    val pretty: String = "",
    val place: String = "",
    val extra: String = "",
    /** PhoneLinkLicense.Plan name the user chose on Pay KeyLine (2.2.31: yearly $17.99 / Save 25% recommended default). */
    val plan: String = PhoneLinkLicense.Plan.ONE_YEAR.name,
    /** Picker position: country ISO, region code, area code (so Back and resume land in the same list). */
    val country: String = "US",
    val region: String = "",
    val areaCode: String = "",
    /** JMP's own payment page (from JMP's sign-up step), so "Pay JMP" can open it again after a restart. */
    val jmpPayUrl: String = "",
    /** The user opened JMP's payment page at least once. */
    val jmpPayOpened: Boolean = false,
    /** 2.2.29: JMP's own live deposit amount ("$20.00") once JMP's activate step said it. Empty = not seen yet. */
    val jmpDeposit: String = "",
    /** Adding a number linked to the existing JMP balance. Separate from the original line. */
    val extraLine: Boolean = false,
    val extraParentId: String = "",
    val extraLineId: String = "",
) {
    val hasNumber: Boolean get() = e164.length >= 11 && e164.startsWith("+")

    fun encode(): String = listOf("GN1", step.name, b64(e164), b64(pretty), b64(place), b64(extra), plan, country, region, areaCode,
        b64(jmpPayUrl), if (jmpPayOpened) "1" else "0", b64(jmpDeposit)).let { base ->
        (if (extraLine) base + listOf("1", b64(extraParentId), b64(extraLineId)) else base).joinToString("|")
    }

    companion object {
        private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
        private fun un64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

        /** Unknown or damaged = null (the flow starts at Pick; nothing else is touched). */
        fun decode(s: String?): GetNumberProgress? {
            val p = s?.split('|') ?: return null
            // 12 parts = saved by 2.2.28 or older (no live deposit); 13 parts = 2.2.29.
            if ((p.size != 12 && p.size != 13 && p.size != 16) || p[0] != "GN1") return null
            return runCatching {
                GetNumberProgress(GetNumberStep.valueOf(p[1]), un64(p[2]), un64(p[3]), un64(p[4]), un64(p[5]),
                    PhoneLinkLicense.Plan.valueOf(p[6]).name, p[7], p[8], p[9], un64(p[10]), p[11] == "1",
                    if (p.size >= 13) un64(p[12]) else "",
                    extraLine = p.size == 16 && p[13] == "1",
                    extraParentId = if (p.size == 16) un64(p[14]) else "",
                    extraLineId = if (p.size == 16) un64(p[15]) else "")
            }.getOrNull()
        }
    }
}

/** Where to reopen the flow. [unlocked] = a valid KeyLine unlock code is on this phone. */
object GetNumberResume {
    fun step(p: GetNumberProgress?, unlocked: Boolean): GetNumberStep {
        if (p == null) return GetNumberStep.PICK
        if (!p.hasNumber) return GetNumberStep.PICK
        return when (p.step) {
            GetNumberStep.PICK -> GetNumberStep.PICK
            GetNumberStep.COSTS -> GetNumberStep.COSTS
            GetNumberStep.PAY_KEYLINE -> if (!unlocked) GetNumberStep.PAY_KEYLINE
                else if (p.extraLine && p.extraLineId.isEmpty()) GetNumberStep.COSTS
                else GetNumberStep.JMP_SETUP
            // JMP's steps need the unlock. A code that ran out sends the user back to Pay KeyLine, never past it.
            GetNumberStep.JMP_SETUP -> if (unlocked) GetNumberStep.JMP_SETUP else GetNumberStep.PAY_KEYLINE
            GetNumberStep.PAY_JMP -> if (!unlocked) GetNumberStep.PAY_KEYLINE else if (p.jmpPayUrl.isNotBlank()) GetNumberStep.PAY_JMP else GetNumberStep.JMP_SETUP
            GetNumberStep.DONE -> GetNumberStep.DONE
        }
    }

    /** Keep the number the user picked and confirm it as an additional line. */
    fun addPicked(p: GetNumberProgress, parentId: String): GetNumberProgress =
        p.copy(step = GetNumberStep.COSTS, jmpPayUrl = "", jmpPayOpened = false, jmpDeposit = "",
            extraLine = true, extraParentId = parentId)

    /** After Costs: skip Pay KeyLine when already unlocked. */
    fun afterCosts(unlocked: Boolean) = if (unlocked) GetNumberStep.JMP_SETUP else GetNumberStep.PAY_KEYLINE
}

/** Saved progress: one small Keystore-wrapped file next to the unlock code (out of backups and device transfer). */
class GetNumberProgressStore(
    private val dir: File,
    private val wrapper: SeedWrapper,
    asyncWrites: Boolean = false,
    executor: java.util.concurrent.ExecutorService? = null,
) {
    private val store = pc.android.phonelink.jmp.VaultFileStore(dir, wrapper, asyncWrites, executor)
    fun load(): GetNumberProgress? = store.read(FILE)?.let { GetNumberProgress.decode(String(it, Charsets.UTF_8)) }
    fun save(p: GetNumberProgress) {
        store.writeAsync(FILE, p.encode().toByteArray(Charsets.UTF_8), guardUnreadable = true)
    }
    fun clear() { store.deleteAsync(FILE) }
    fun flush(timeoutMs: Long = 10_000L) = store.flush(timeoutMs)
    companion object { const val FILE = "getnumber.v1" }
}

/**
 * Return-to-app link after paying KeyLine (no code to type). Accepted forms:
 *   https://unlock.keyline.tech/open#c=CODE   (Android App Link; assetlinks.json on unlock.keyline.tech)
 *   keyline://unlock#c=CODE  or  keyline://unlock?c=CODE   (from the unlock page's "Open KeyLine" button)
 * The code sits in the #fragment on https so it never goes to a server. The code is checked offline with the built-in
 * Ed25519 public key (PhoneLinkStore.unlock); a link only carries it, it can't unlock anything by itself.
 */
object PhoneLinkUnlockLink {
    const val HOST = "unlock.keyline.tech"
    const val PATH = "/open"
    private val CODE_CHARS = Regex("^[0-9A-Za-z-]{100,200}$")

    /** True for any unlock link, even a damaged one (so it isn't treated as a chat link). */
    fun isUnlockLink(raw: String): Boolean {
        val s = raw.trim()
        return s.startsWith("https://$HOST$PATH", ignoreCase = true) || s.startsWith("keyline://unlock", ignoreCase = true)
    }

    /** The code in the link, or null. Only checks its shape; the signature is checked by PhoneLinkStore. */
    fun code(raw: String): String? {
        val s = raw.trim()
        if (!isUnlockLink(s)) return null
        val tail = s.substringAfter('#', "").ifEmpty { s.substringAfter('?', "") }
        val v = tail.split('&').firstNotNullOfOrNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 && it[0] == "c" }?.get(1) } ?: return null
        val c = java.net.URLDecoder.decode(v, "UTF-8").trim()
        return c.takeIf { CODE_CHARS.matches(it) }
    }
}

/**
 * JMP's sign-up questions, one at a time, in plain words. Only fields KeyLine knows are shown this way; if JMP adds a
 * field KeyLine doesn't know (or a type it can't show one at a time), the whole step falls back to JMP's plain form.
 */
object JmpGuide {
    /** Field names seen in JMP's register (sgx-jmp forms/registration, read Dec 17, 2026). */
    private val KNOWN = setOf("q", "tel", "activation_method", "plan_name", "code", "jid")
    private val ONE_AT_A_TIME = setOf(FieldType.LIST_SINGLE, FieldType.TEXT_SINGLE, FieldType.TEXT_PRIVATE, FieldType.BOOLEAN)

    /** Fields the user answers (not fixed / hidden, and not already filled with the picked number). */
    fun questions(form: DataForm?, filled: Map<String, List<String>>, pickedE164: String?): List<FormField> = form?.fields.orEmpty().filter { f ->
        if (f.type == FieldType.FIXED || f.type == FieldType.HIDDEN || f.name == null) return@filter false
        val v = filled[f.name].orEmpty().filter { it.isNotBlank() }
        // The number list / search with the picked number already chosen: nothing to ask.
        !((f.name == "tel" || f.name == "q") && v.isNotEmpty() && !pickedE164.isNullOrBlank())
    }

    /** True when every question is a field KeyLine knows and can ask one at a time. */
    fun guided(form: DataForm?, filled: Map<String, List<String>>, pickedE164: String?): Boolean =
        questions(form, filled, pickedE164).all { it.name in KNOWN && it.type in ONE_AT_A_TIME && (it.type != FieldType.LIST_SINGLE || it.options.isNotEmpty()) }

    /**
     * 2.2.38: the code KeyLine's owner gets credit for. JMP's "Optional referral code" step (field "code", not required) starts with it
     * only when there is no other code. It is visible and editable, never submitted hidden. Same shape as JMP's reusable codes.
     */
    const val OWNER_CODE = "BRWZXGIQ"
    private val REUSABLE_SHAPE = Regex("^B[A-Z2-7]{7}$")
    fun isReusableCode(s: String?): Boolean = s != null && REUSABLE_SHAPE.matches(s)

    /**
     * Puts [OWNER_CODE] in the optional "code" field when it is empty and the user has not removed it. Any code already there
     * (a friend's code, an extra-line code, or one the user typed) is never changed. The required "Your referral code" step of
     * JMP's pay-with-a-code path is never touched: a reusable code does not work there.
     */
    fun applyOwnerCode(form: DataForm?, values: MutableMap<String, List<String>>, removed: Boolean, friendCode: String? = null) {
        val f = form?.fields?.firstOrNull { it.name == "code" } ?: return
        if (f.required || f.type != FieldType.TEXT_SINGLE || removed) return
        if (values["code"].orEmpty().any { it.isNotBlank() }) return
        // 2.2.39: a friend's code from an invite link replaces KeyLine's own code. Visible and removable the same way.
        values["code"] = listOf(friendCode?.takeIf { isReusableCode(it) } ?: OWNER_CODE)
    }

    /** Plain-words question for a known field; JMP's own label otherwise. */
    fun question(f: FormField): String = when (f.name) {
        "activation_method" -> PhoneLinkCopy.GN_Q_PAY_HOW
        "plan_name" -> PhoneLinkCopy.GN_Q_CURRENCY
        "code" -> PhoneLinkCopy.GN_Q_CODE
        "tel" -> PhoneLinkCopy.GN_Q_NUMBER
        else -> f.title
    }

    /** 2.2.52: JMP's extra-line code shape ("p" + a reusable-code shape), from the existing line's "subaccount" answer. */
    private val EXTRA_LINE_SHAPE = Regex("^pB[A-Z2-7]{7}$")
    fun isExtraLineCode(s: String?): Boolean = s != null && EXTRA_LINE_SHAPE.matches(s)

    /**
     * 2.2.52: puts the extra-line code from the user's existing line in JMP's "code" field (optional or the required
     * pay-with-a-code step), unless the user removed it or typed a different code. It replaces KeyLine's own code or a
     * friend's code, because it links the new line to the existing JMP balance. Visible and editable.
     */
    fun applyExtraLineCode(form: DataForm?, values: MutableMap<String, List<String>>, code: String?, removed: Boolean) {
        if (!isExtraLineCode(code) || removed) return
        val f = form?.fields?.firstOrNull { it.name == "code" && it.type == FieldType.TEXT_SINGLE } ?: return
        val cur = values["code"].orEmpty().firstOrNull { it.isNotBlank() }
        if (cur != null && cur != OWNER_CODE && !isReusableCode(cur) && cur != code) return
        values["code"] = listOf(code!!)
    }

    /** JMP's activation form when it offers activation by code. */
    fun isExtraActivation(form: DataForm?): Boolean {
        val fields = form?.fields.orEmpty()
        return fields.any { it.name == "activation_method" && it.type == FieldType.LIST_SINGLE && it.options.any { o -> o.value == "code" } } &&
            fields.any { it.name == "code" && it.type == FieldType.TEXT_SINGLE }
    }

    /** The activation form, or JMP's follow-up form that asks only for the code. */
    fun isExtraCodeForm(form: DataForm?): Boolean = isExtraActivation(form) ||
        form?.fields.orEmpty().any { it.name == "code" && it.type == FieldType.TEXT_SINGLE && it.required }

    /** Additional lines use the existing account's code, never a new-account deposit. */
    fun extraLineSubmission(form: DataForm?, values: Map<String, List<String>>, code: String): Map<String, List<String>> {
        if (!isExtraCodeForm(form)) return values
        val out = LinkedHashMap(values)
        if (isExtraActivation(form)) out["activation_method"] = listOf("code")
        out["code"] = listOf(code.trim())
        return out
    }

    fun extraLineQuestions(form: DataForm?, filled: Map<String, List<String>>, pickedE164: String?): List<FormField> =
        questions(form, filled, pickedE164).filterNot { isExtraActivation(form) && it.name == "activation_method" }

    /** JMP's payment page for this step (its card page), if any. */
    fun payLink(step: CommandStep?): String? {
        if (step == null || step.done) return null
        fun payish(text: String?, url: String) = hostOf(url).endsWith("jmp.chat") || (text ?: "").contains("pay", ignoreCase = true)
        step.links.firstOrNull { it.url.startsWith("https://") && payish(it.desc, it.url) }?.let { return it.url }
        return step.notes.filter { it.type != "error" }.firstNotNullOfOrNull { n ->
            Regex("""https://\S+""").find(n.text)?.value?.trimEnd('.', ',', ')')?.takeIf { payish(n.text, it) }
        }
    }

    /** 2.2.38: true for JMP's card payment page (its path names credit cards). Bitcoin, Interac and mail have no such page. */
    fun isCardPayUrl(url: String): Boolean = Regex("credit[_-]?card", RegexOption.IGNORE_CASE).containsMatchIn(url)
    /** 2.2.38: the pay-method choice whose value is card. */
    fun isCardOption(value: String): Boolean = Regex("credit[_-]?card|^card\$", RegexOption.IGNORE_CASE).containsMatchIn(value)

    /** Host shown under "Pay JMP" so the user sees whose page opens. */
    fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url

    /** "$20.00" from JMP's text ("deposit $20.00 to your balance"), or null. Always two decimals. */
    fun depositIn(text: String): String? = Regex("""deposit \$\s?(\d+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        ?.toDoubleOrNull()?.let { money(it) }

    /** JMP's live deposit amount anywhere in one JMP step (notes, form instructions, fixed field text), or null. */
    fun depositIn(step: CommandStep?): String? {
        if (step == null) return null
        val f = step.form
        val texts = step.notes.map { it.text } + f?.instructions.orEmpty() +
            (f?.fields.orEmpty() + f?.reported.orEmpty()).filter { it.type == FieldType.FIXED }.flatMap { listOfNotNull(it.label, it.desc) + it.values }
        return texts.firstNotNullOfOrNull { depositIn(it) }
    }

    /** 20.0 -> "$20.00". */
    fun money(dollars: Double): String = "$" + String.format(java.util.Locale.US, "%.2f", dollars)
}

/** Costs shown together before paying anything. JMP figures are JMP's (jmp.chat/faq, sgx-jmp, and JMP's live activate form). */
object GetNumberCosts {
    const val KEYLINE_MONTHLY = "$2/mo"
    const val KEYLINE_YEARLY = "$17.99/yr"
    const val JMP_MONTHLY = "$4.99/mo"
    /** jmp.chat/faq: each additional line on an existing JMP account. */
    const val JMP_EXTRA_MONTHLY = "$2.45/mo"
    const val JMP_MONTHLY_CENTS = 499
    const val JMP_EXTRA_MONTHLY_CENTS = 245

    /** Extra-line pricing: this phone already has a JMP line and the user is getting a new number (not moving one). */
    fun isExtraLine(hasJmpLine: Boolean, move: Boolean = false): Boolean = hasJmpLine && !move

    /** The one monthly JMP price used by every number-picking screen. */
    fun jmpMonthly(extraLine: Boolean = false): String = if (extraLine) JMP_EXTRA_MONTHLY else JMP_MONTHLY

    fun jmpMonthlyCents(extraLine: Boolean = false): Int = if (extraLine) JMP_EXTRA_MONTHLY_CENTS else JMP_MONTHLY_CENTS
    /**
     * JMP's first deposit. $20 was confirmed live on Dec 21, 2026 (live sign-up: KeyLine showed $15, JMP's page charged $20).
     * JMP's activate form says "deposit $X to your balance" (X = activation amount + any premium-number price), e.g. $20.00,
     * or $70.00 with a +$50.00 premium number. Whenever JMP's live amount is known it wins ([shown]); this is only the figure
     * before JMP has said it.
     */
    const val JMP_DEPOSIT_DOLLARS = 20

    /** Premium-number surcharge in dollars from JMP's list text ("+$50.00"), or 0. */
    fun premium(extra: String): Double = Regex("""(\d+(?:\.\d+)?)""").find(extra.replace(",", ""))?.value?.toDoubleOrNull() ?: 0.0

    /** "$20.00" or, for a premium number with extra "+$50.00", "$70.00". */
    fun deposit(extra: String): String = JmpGuide.money(JMP_DEPOSIT_DOLLARS + premium(extra))

    /** The exact amount to show: JMP's live figure [live] when known, else [deposit]. */
    fun shown(live: String?, extra: String): String = live?.takeIf { it.isNotBlank() } ?: deposit(extra)

    /**
     * Short lines saying what the JMP amount is for. [amount] is the exact figure shown.
     * Standard $20.00: covers 4 months at $4.99/mo, $0.04 stays on the balance.
     */
    fun depositLines(amount: String, extra: String, extraLine: Boolean = false): List<String> {
        val add = premium(extra)
        val lines = mutableListOf(PhoneLinkCopy.GN_COST_DEPOSIT_NOTE)
        val total = amount.removePrefix("$").replace(",", "").toDoubleOrNull()
        // Only split into deposit + premium when the shown amount is exactly that sum.
        if (add > 0.0 && total != null && kotlin.math.abs(total - (JMP_DEPOSIT_DOLLARS + add)) < 0.005) lines += JmpGuide.money(JMP_DEPOSIT_DOLLARS.toDouble()) +
            PhoneLinkCopy.GN_COST_PREMIUM_MID + JmpGuide.money(add) + PhoneLinkCopy.GN_COST_PREMIUM_END
        if (add == 0.0 && total != null && kotlin.math.abs(total - JMP_DEPOSIT_DOLLARS) < 0.005) lines += if (extraLine) {
            val totalCents = JMP_DEPOSIT_DOLLARS * 100
            val cents = jmpMonthlyCents(true)
            "Covers " + (totalCents / cents) + " months at " + jmpMonthly(true) + ". " + JmpGuide.money((totalCents % cents) / 100.0) + " left on balance."
        } else PhoneLinkCopy.GN_COST_COVERS
        return lines
    }
}

