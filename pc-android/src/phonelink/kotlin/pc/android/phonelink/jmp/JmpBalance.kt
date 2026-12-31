package pc.android.phonelink.jmp

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * KeyLine 2.2.58: JMP balance readout and low-balance check, from JMP's "info" command (Account Info).
 *
 * sgx-jmp f11a4a2, forms/customer_info_partial.rb and forms/plan_info.rb. The result form has these fields:
 *  - var "account_status": Active / Expired / Pending / Transitional
 *  - var "balance": "$%.4f" (a child line shows the parent's shared balance, jmp-schemas deploy/parent_customer_id.sql)
 *  - var "remaining_included_calling_credit": '"Free" Calls Remaining', in dollars, not minutes
 *  - var "renewal": "$%.4f / month" (this line's monthly price)
 *  - var "currency"
 *  - var "expires_at": "Next renewal" (or "Expired at") as YYYY-MM-DD
 *  - "Auto Top-up": var "auto_top_up_amount" with the amount when on; label only, value "No", when off
 * With no plan (PlanInfo::NoPlan) only the status, number and balance are sent.
 */
data class JmpBalanceInfo(
    /** Balance in dollars, or null when JMP's answer had no balance. */
    val balance: BigDecimal?,
    /** This line's monthly price ("Renewal"), or null. */
    val renewalPrice: BigDecimal?,
    /** "Next renewal" / "Expired at" date as JMP printed it (YYYY-MM-DD), or null. */
    val renewalDate: String?,
    /** True when the date field is labelled "Expired at". */
    val expired: Boolean,
    /** Account Status text, or null. */
    val status: String?,
    /** True = auto top-up on, false = "No", null = JMP did not say. */
    val autoTopUp: Boolean?,
    /** Included calling credit left this month, in dollars (not minutes), or null. */
    val includedCreditLeft: BigDecimal?,
    val currency: String?,
)

object JmpBalance {
    const val INFO = "info"
    const val TOP_UP = "top up"

    /** JMP's own low-balance mark: balance < 5 (sgx_jmp.rb catchup_notify_low_balance, jmp-schemas notify_low_balance). */
    val BUFFER: BigDecimal = BigDecimal("5")

    private val MONEY = Regex("""-?\$?\s*(-?[0-9]+(?:\.[0-9]+)?)""")

    /** First money amount in [s] ("$12.3400", "$4.9900 / month", "-$1.00"), or null. */
    fun money(s: String?): BigDecimal? {
        val t = s?.trim() ?: return null
        val m = Regex("""(-)?\s*\$?\s*(-)?\s*([0-9]+(?:\.[0-9]+)?)""").find(t) ?: return null
        val neg = m.groupValues[1] == "-" || m.groupValues[2] == "-"
        val v = m.groupValues[3].toBigDecimalOrNull() ?: return null
        return if (neg) v.negate() else v
    }

    private fun CommandStep.allFields(): List<FormField> =
        form?.let { it.fields + it.reported + it.items.flatten() } ?: emptyList()

    private fun List<FormField>.byVar(name: String): FormField? = firstOrNull { it.name == name }

    private fun List<FormField>.byLabel(label: String): FormField? = firstOrNull { it.label?.trim().equals(label, true) }

    private fun FormField?.value(): String? = this?.values?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Reads JMP's "info" answer. Null when the command did not complete, had an error note, or had no balance field
     * (for example a Jabber ID with no JMP account: forms/no_customer_info.rb).
     */
    fun parse(step: CommandStep): JmpBalanceInfo? {
        if (step.status != CmdStatus.COMPLETED) return null
        if (step.notes.any { it.type == "error" }) return null
        val f = step.allFields()
        val balance = money(f.byVar("balance").value()) ?: return null
        val dateField = f.byVar("expires_at")
        val auto = f.byVar("auto_top_up_amount") ?: f.byLabel("Auto Top-up")
        val autoTopUp = when {
            auto == null -> null
            auto.value().equals("No", true) -> false
            else -> money(auto.value())?.let { it.signum() > 0 } ?: true
        }
        return JmpBalanceInfo(
            balance = balance,
            renewalPrice = money(f.byVar("renewal").value()),
            renewalDate = dateField.value()?.takeIf { Regex("""\d{4}-\d{2}-\d{2}.*""").matches(it) }?.take(10),
            expired = dateField?.label?.trim().equals("Expired at", true) ||
                f.byVar("account_status").value().equals("Expired", true),
            status = f.byVar("account_status").value(),
            autoTopUp = autoTopUp,
            includedCreditLeft = money(f.byVar("remaining_included_calling_credit").value()),
            currency = f.byVar("currency").value(),
        )
    }

    /** "$12.34", "-$1.50". */
    fun format(v: BigDecimal): String {
        val s = v.abs().setScale(2, RoundingMode.HALF_UP).toPlainString()
        return (if (v.signum() < 0) "-$" else "$") + s
    }

    /** "Jan 15" (adds the year when it is not [thisYear]). */
    fun shortDate(iso: String, thisYear: Int): String {
        val p = iso.split('-')
        if (p.size != 3) return iso
        val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val m = p[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return iso
        val d = p[2].toIntOrNull() ?: return iso
        val y = p[0].toIntOrNull() ?: return iso
        return months[m - 1] + " " + d + if (y != thisYear) ", " + y else ""
    }
}

/** What the Balance card shows after a refresh. */
data class JmpBalanceState(
    val info: JmpBalanceInfo?,
    /** Sum of the monthly prices of the lines on this balance that could be read. */
    val renewalTotal: BigDecimal?,
    /** True when every line on this phone was read, so [renewalTotal] is the full sum. */
    val renewalComplete: Boolean,
    val low: Boolean,
) {
    companion object { val UNKNOWN = JmpBalanceState(null, null, false, false) }
}

object JmpBalanceCheck {
    /**
     * Low when the balance is under what the next renewal needs (sum of line prices), or under JMP's $5 mark when
     * that sum is not known or not complete. Never low when auto top-up is on. Unknown balance is not low.
     */
    fun isLow(balance: BigDecimal?, renewalTotal: BigDecimal?, renewalComplete: Boolean, autoTopUp: Boolean?): Boolean {
        if (balance == null || autoTopUp == true) return false
        val need = if (renewalComplete && renewalTotal != null && renewalTotal.signum() > 0) renewalTotal else
            maxOf(renewalTotal ?: BigDecimal.ZERO, JmpBalance.BUFFER)
        return balance < need
    }

    /**
     * Reads the active line's "info", then the other lines on this phone, and adds up their monthly prices.
     * [others] are the other lines' info readers. Never throws.
     */
    suspend fun refresh(active: suspend () -> CommandStep, others: List<suspend () -> CommandStep> = emptyList()): JmpBalanceState {
        val info = runCatching { JmpBalance.parse(active()) }.getOrNull() ?: return JmpBalanceState.UNKNOWN
        var total = info.renewalPrice
        var complete = info.renewalPrice != null
        for (o in others) {
            val i = runCatching { JmpBalance.parse(o()) }.getOrNull()
            if (i == null) { complete = false; continue }
            // Only lines on the same balance count: child lines show the parent's shared balance.
            if (i.balance?.compareTo(info.balance) != 0) continue
            val p = i.renewalPrice
            if (p == null) complete = false else total = (total ?: BigDecimal.ZERO) + p
        }
        val low = isLow(info.balance, total, complete, info.autoTopUp)
        return JmpBalanceState(info, total, complete, low)
    }

    /** Key for "one notification per renewal period": the renewal date, or "nodate". */
    fun periodKey(info: JmpBalanceInfo?): String = info?.renewalDate ?: "nodate"

    /** True when a low balance was found and this renewal period has not been notified yet. */
    fun shouldNotify(state: JmpBalanceState, lastNotifiedPeriod: String?): Boolean =
        state.low && periodKey(state.info) != lastNotifiedPeriod
}
