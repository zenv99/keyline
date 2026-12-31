package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.phonelink.jmp.*
import java.math.BigDecimal

/** KeyLine 2.2.58: JMP "info" balance parsing and low-balance logic. Field names from sgx-jmp f11a4a2 forms. */
class Keyline2258BalanceTest {
    private fun f(name: String?, label: String?, value: String) = FormField(name, FieldType.FIXED, label, values = listOf(value))
    private fun info(
        balance: String? = "$12.3400", renewal: String? = "$4.9900 / month", date: String? = "2027-01-15",
        dateLabel: String = "Next renewal", auto: String? = "No", status: String = "Active",
        st: CmdStatus = CmdStatus.COMPLETED, notes: List<CmdNote> = emptyList(),
    ): CommandStep {
        val fields = mutableListOf(f("account_status", "Account Status", status))
        if (balance != null) fields += f("balance", "Balance", balance)
        fields += f("remaining_included_calling_credit", "\"Free\" Calls Remaining", "$0.8700")
        if (renewal != null) fields += f("renewal", "Renewal", renewal)
        fields += f("currency", "Currency", "USD")
        if (date != null) fields += f("expires_at", dateLabel, date)
        if (auto != null) fields += if (auto == "No") f(null, "Auto Top-up", "No") else f("auto_top_up_amount", "Auto Top-up", auto)
        return CommandStep("info", "s", st, DataForm("result", "Account Info", emptyList(), fields), notes, emptySet(), null, emptyList())
    }

    @Test fun parsesBalanceRenewalAndAutoTopUpOff() {
        val i = JmpBalance.parse(info())!!
        assertEquals(BigDecimal("12.3400"), i.balance)
        assertEquals(BigDecimal("4.9900"), i.renewalPrice)
        assertEquals("2027-01-15", i.renewalDate)
        assertEquals(false, i.autoTopUp)
        assertEquals(false, i.expired)
        assertEquals(BigDecimal("0.8700"), i.includedCreditLeft)
        assertEquals("$12.34", JmpBalance.format(i.balance!!))
    }

    @Test fun parsesAutoTopUpOn() {
        assertEquals(true, JmpBalance.parse(info(auto = "20"))!!.autoTopUp)
    }

    @Test fun autoTopUpMissingIsUnknown() {
        assertNull(JmpBalance.parse(info(auto = null))!!.autoTopUp)
    }

    @Test fun expiredLabel() {
        val i = JmpBalance.parse(info(dateLabel = "Expired at", status = "Expired"))!!
        assertTrue(i.expired)
    }

    @Test fun noPlanHasBalanceOnly() {
        val i = JmpBalance.parse(info(renewal = null, date = null, auto = null, status = "Transitional"))!!
        assertEquals(BigDecimal("12.3400"), i.balance)
        assertNull(i.renewalPrice); assertNull(i.renewalDate)
    }

    @Test fun rejectsIncompleteErrorAndNoBalance() {
        assertNull(JmpBalance.parse(info(st = CmdStatus.EXECUTING)))
        assertNull(JmpBalance.parse(info(notes = listOf(CmdNote("error", "nope")))))
        assertNull(JmpBalance.parse(info(balance = null)))
    }

    @Test fun negativeBalance() {
        assertEquals(0, BigDecimal("-1.50").compareTo(JmpBalance.money("-$1.5000")))
        assertEquals("-$1.50", JmpBalance.format(BigDecimal("-1.5")))
    }

    @Test fun lowWhenBelowRenewalSum() {
        assertTrue(JmpBalanceCheck.isLow(BigDecimal("7.00"), BigDecimal("7.44"), true, false))
        assertFalse(JmpBalanceCheck.isLow(BigDecimal("7.44"), BigDecimal("7.44"), true, false))
        assertFalse(JmpBalanceCheck.isLow(BigDecimal("8.00"), BigDecimal("7.44"), true, false))
    }

    @Test fun bufferWhenRenewalUnknownOrIncomplete() {
        assertTrue(JmpBalanceCheck.isLow(BigDecimal("4.99"), null, false, false))
        assertFalse(JmpBalanceCheck.isLow(BigDecimal("5.00"), null, false, false))
        // Incomplete sum of $2.45: the $5 buffer applies.
        assertTrue(JmpBalanceCheck.isLow(BigDecimal("4.00"), BigDecimal("2.45"), false, false))
        // Incomplete but known sum already above $5.
        assertTrue(JmpBalanceCheck.isLow(BigDecimal("6.00"), BigDecimal("7.44"), false, false))
    }

    @Test fun noWarningWhenAutoTopUpOnOrBalanceUnknown() {
        assertFalse(JmpBalanceCheck.isLow(BigDecimal("0.10"), BigDecimal("4.99"), true, true))
        assertFalse(JmpBalanceCheck.isLow(null, BigDecimal("4.99"), true, false))
    }

    @Test fun refreshSumsLinesOnSameBalanceOnly() = kotlinx.coroutines.runBlocking {
        val a = info(balance = "$6.0000", renewal = "$4.9900 / month")
        val child = info(balance = "$6.0000", renewal = "$2.4500 / month")
        val other = info(balance = "$30.0000", renewal = "$4.9900 / month")
        val s = JmpBalanceCheck.refresh({ a }, listOf({ child }, { other }))
        assertEquals(0, BigDecimal("7.44").compareTo(s.renewalTotal))
        assertTrue(s.renewalComplete)
        assertTrue(s.low)
        val s2 = JmpBalanceCheck.refresh({ info(balance = "$6.0000") }, listOf({ throw java.io.IOException("offline") }))
        assertFalse(s2.renewalComplete)
        assertFalse(s2.low)
        assertEquals(JmpBalanceState.UNKNOWN, JmpBalanceCheck.refresh({ throw java.io.IOException("offline") }))
    }

    @Test fun oneNotificationPerRenewalPeriod() {
        val low = JmpBalanceState(JmpBalance.parse(info(balance = "$1.0000")), BigDecimal("4.99"), true, true)
        assertTrue(JmpBalanceCheck.shouldNotify(low, null))
        assertFalse(JmpBalanceCheck.shouldNotify(low, "2027-01-15"))
        assertTrue(JmpBalanceCheck.shouldNotify(low, "2026-12-15"))
        assertFalse(JmpBalanceCheck.shouldNotify(low.copy(low = false), null))
    }

    @Test fun shortDate() {
        assertEquals("Jan 15", JmpBalance.shortDate("2027-01-15", 2027))
        assertEquals("Jan 15, 2028", JmpBalance.shortDate("2028-01-15", 2027))
    }
}
