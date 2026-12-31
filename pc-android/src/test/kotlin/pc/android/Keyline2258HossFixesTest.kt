package pc.android

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.phonelink.JmpBalanceCopy
import pc.android.phonelink.JmpBalanceNotifier
import pc.android.phonelink.jmp.*
import java.io.File
import java.math.BigDecimal

/** HOSS 2.2.58 conditions: strict money parsing, unknown auto top-up, per-line renewal, one notification per account. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2258HossFixesTest {
    private fun f(name: String?, label: String?, value: String) = FormField(name, FieldType.FIXED, label, values = listOf(value))
    private fun info(balance: String? = "$12.3400", renewal: String? = "$4.9900 / month", date: String? = "2027-01-15", auto: String? = "No", autoPresent: Boolean = true): CommandStep {
        val fields = mutableListOf(f("account_status", "Account Status", "Active"))
        if (balance != null) fields += f("balance", "Balance", balance)
        if (renewal != null) fields += f("renewal", "Renewal", renewal)
        if (date != null) fields += f("expires_at", "Next renewal", date)
        if (autoPresent) fields += if (auto == "No") f(null, "Auto Top-up", "No") else FormField("auto_top_up_amount", FieldType.FIXED, "Auto Top-up", values = listOfNotNull(auto))
        return CommandStep("info", "s", CmdStatus.COMPLETED, DataForm("result", "Account Info", emptyList(), fields), emptyList(), emptySet(), null, emptyList())
    }

    // 1. Malformed balance text is unknown, never a guessed number.
    @Test fun malformedBalanceIsUnknown() {
        for (bad in listOf("$1,234.0000", "Error 503", "$12garbage", "12 USD", "$", "abc", "1e3", "$12.3.4", "--$1")) {
            assertNull(bad, JmpBalance.money(bad))
            assertNull(bad, JmpBalance.parse(info(balance = bad)))
        }
        assertNull(JmpBalance.parse(info(balance = "")))
    }

    @Test fun cleanBalanceFormatsStillParse() {
        assertEquals(0, BigDecimal("1234.00").compareTo(JmpBalance.money("$1234.0000")))
        assertEquals(0, BigDecimal("12.34").compareTo(JmpBalance.money("$12.3400")))
        assertEquals(0, BigDecimal("-1.50").compareTo(JmpBalance.money("$-1.5000")))
        assertEquals(0, BigDecimal("-1.50").compareTo(JmpBalance.money("-$1.50")))
        assertEquals(0, BigDecimal("4.99").compareTo(JmpBalance.money("$4.9900 / month")))
    }

    // 2. Empty or unrecognized auto top-up is unknown and does not hide the warning.
    @Test fun unrecognizedAutoTopUpIsUnknownAndKeepsWarning() = kotlinx.coroutines.runBlocking {
        for (bad in listOf(null, "", "   ", "maybe", "Error", "$0.0000")) {
            val i = JmpBalance.parse(info(balance = "$1.0000", auto = bad))!!
            assertNull("auto=" + bad, i.autoTopUp)
            val s = JmpBalanceCheck.refresh({ info(balance = "$1.0000", auto = bad) })
            assertTrue("warning kept for auto=" + bad, s.low)
        }
        assertEquals(true, JmpBalance.parse(info(auto = "$20.0000"))!!.autoTopUp)
        assertEquals(false, JmpBalance.parse(info(auto = "No"))!!.autoTopUp)
        assertNull(JmpBalance.parse(info(autoPresent = false))!!.autoTopUp)
        assertFalse(JmpBalanceCheck.refresh({ info(balance = "$1.0000", auto = "$20.0000") }).low)
    }

    // 3. Renewal stays per line; no total made from lines that merely show the same balance.
    @Test fun renewalIsPerLineAndNeverMerged() = kotlinx.coroutines.runBlocking {
        val a = JmpBalanceCheck.refresh({ info(balance = "$6.0000", renewal = "$4.9900 / month", date = "2027-01-15") }, "a@example.invalid")
        val b = JmpBalanceCheck.refresh({ info(balance = "$6.0000", renewal = "$2.4500 / month", date = "2027-02-01") }, "b@example.invalid")
        assertEquals(0, BigDecimal("4.99").compareTo(a.renewalTotal))
        assertEquals(0, BigDecimal("2.45").compareTo(b.renewalTotal))
        assertEquals("2027-01-15", a.info!!.renewalDate)
        assertEquals("2027-02-01", b.info!!.renewalDate)
        assertEquals("Renews Jan 15 · $4.99", JmpBalanceCopy.renews(a, 2027))
        assertEquals("Renews Feb 1 · $2.45", JmpBalanceCopy.renews(b, 2027))
        // $6 covers this line's $4.99, so it is not low, even though $4.99 + $2.45 would be more than $6.
        assertFalse(a.low)
        val ra = JmpBalanceCheck.lineRenewal("line-a", a.info)
        val rb = JmpBalanceCheck.lineRenewal("line-b", b.info)
        assertNotEquals(ra.date, rb.date)
        assertNotEquals(ra.price, rb.price)
    }

    // 4. One notification per account per period, even when switching lines with different dates.
    @Test fun oneNotificationPerAccountPerPeriod() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(JmpBalanceNotifier.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        fun low(account: String, date: String) = kotlinx.coroutines.runBlocking {
            JmpBalanceCheck.refresh({ info(balance = "$1.0000", date = date) }, account)
        }
        fun posted() = nm.activeNotifications.count { it.id == JmpBalanceNotifier.NOTIF_ID }
        nm.cancelAll()
        JmpBalanceNotifier.onRefreshed(ctx, low("a@example.invalid", "2027-01-15"))
        assertEquals(1, posted())
        nm.cancelAll()
        // Switch to another account with a different date: its own first warning.
        JmpBalanceNotifier.onRefreshed(ctx, low("b@example.invalid", "2027-02-01"))
        assertEquals(1, posted())
        nm.cancelAll()
        // Back to the first account: no repeat.
        JmpBalanceNotifier.onRefreshed(ctx, low("a@example.invalid", "2027-01-15"))
        assertEquals(0, posted())
        JmpBalanceNotifier.onRefreshed(ctx, low("b@example.invalid", "2027-02-01"))
        assertEquals(0, posted())
        // Same date on a third account is still its own warning.
        JmpBalanceNotifier.onRefreshed(ctx, low("c@example.invalid", "2027-01-15"))
        assertEquals(1, posted())
        nm.cancelAll()
        // Next period for the first account: one new warning.
        JmpBalanceNotifier.onRefreshed(ctx, low("a@example.invalid", "2027-02-15"))
        assertEquals(1, posted())
    }

    @Test fun balanceCardShowsOnlyThisLinesRenewal() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory }
        val card = File(root, "pc-android/src/phonelink/kotlin/pc/android/phonelink/JmpBalanceCard.kt").readText()
        assertFalse(card.contains("s.renewalTotal"))
        val entry = File(root, "pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkEntry.kt").readText()
        assertFalse("other lines are not added", entry.contains("others"))
    }
}
