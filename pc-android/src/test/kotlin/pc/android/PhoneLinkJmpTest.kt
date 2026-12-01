package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.PhoneLinkLicense.Plan
import pc.android.phonelink.PhoneLinkLicense.Result
import pc.license.PremiumLicense
import java.io.File

/** Test master key only (NOT the real licensing key; that private key never leaves keys-local/). */
private val plSeed = ByteArray(32) { (it * 7 + 3).toByte() }
private val plPub = PremiumLicense.publicKeyOf(plSeed)
private const val PL_NOW = 1_796_112_000L // 2026-12-01
private const val YEAR = 365 * 86_400L

class PhoneLinkLicenseTest {
    @Test fun valid_key_verifies_offline_with_end_date_and_purchase_id() {
        val k = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + YEAR)
        val r = PhoneLinkLicense.verify("\n $k \n", PL_NOW, plPub)
        assertTrue(r is Result.Valid)
        val lic = (r as Result.Valid).license
        assertEquals(Plan.ONE_YEAR, lic.plan); assertEquals("2027-12-01", lic.endDate)
        assertTrue(lic.purchaseIdLabel.matches(Regex("^PL-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$")))
    }
    @Test fun wrong_master_tamper_and_expiry_are_rejected() {
        val k = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + YEAR)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(ByteArray(32) { 1 }, Plan.ONE_YEAR, PL_NOW + YEAR), PL_NOW, plPub) is Result.Invalid)
        val chars = k.toCharArray(); val i = PhoneLinkLicense.PREFIX.length + 5; chars[i] = if (chars[i] == 'A') 'B' else 'A'
        assertTrue(PhoneLinkLicense.verify(String(chars), PL_NOW, plPub) is Result.Invalid)
        assertTrue(PhoneLinkLicense.verify(k, PL_NOW + YEAR, plPub) is Result.Expired)
        assertTrue(PhoneLinkLicense.verify("KL-LINK-hello", PL_NOW, plPub) is Result.Invalid)
    }
    @Test fun plus_and_phone_link_keys_never_cross() {
        // Same master key, different signed domain: a Plus key can't unlock Phone Link and the other way round.
        val plus = PremiumLicense.mint(plSeed, PremiumLicense.Tier.FOUNDER, 0)
        assertTrue(PhoneLinkLicense.verify(plus, PL_NOW, plPub) is Result.Invalid)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.PREFIX + plus.removePrefix(PremiumLicense.PREFIX), PL_NOW, plPub) is Result.Invalid)
        val link = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + YEAR)
        assertTrue(PremiumLicense.verify(PremiumLicense.PREFIX + link.removePrefix(PhoneLinkLicense.PREFIX), PL_NOW, plPub) is PremiumLicense.Result.Invalid)
    }
    @Test fun keys_are_time_limited_monthly_35_days_yearly_one_year_plus_grace() {
        val day = 86_400L
        assertEquals(35 * day, Plan.MONTHLY.maxSeconds); assertEquals((365 + 14) * day, Plan.ONE_YEAR.maxSeconds)
        assertEquals(PL_NOW + 35 * day, PhoneLinkLicense.endsAtFor(Plan.MONTHLY, PL_NOW))
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 35 * day), PL_NOW, plPub) is Result.Valid)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 35 * day), PL_NOW + 35 * day, plPub) is Result.Expired)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 40 * day), PL_NOW, plPub) is Result.Invalid)   // too long for monthly
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 379 * day), PL_NOW, plPub) is Result.Valid)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 381 * day), PL_NOW, plPub) is Result.Invalid)
    }
    @Test fun built_in_key_is_the_existing_licensing_master_key() {
        assertEquals(PremiumLicense.MASTER_PUBLIC_KEY_HEX, PhoneLinkLicense.MASTER_PUBLIC_KEY.joinToString("") { "%02x".format(it) })
    }
}

class PhoneLinkReleaseGateTest {
    private val live = "https://buy.stripe.com/abc123"
    @Test fun release_builds_never_get_the_test_link_or_the_test_mode_note() {
        assertNull(PhoneLinkPayment.payUrl(release = true))
        assertNull(PhoneLinkPayment.payUrl(release = true, liveUrl = PhoneLinkCopy.PAY_URL_TEST, signInBuilt = true))
        assertFalse(PhoneLinkPayment.showTestModeNote(true, PhoneLinkCopy.PAY_URL_TEST))
        assertFalse(PhoneLinkPayment.showTestModeNote(true, null))
        assertEquals(PhoneLinkCopy.PAY_URL_TEST, PhoneLinkPayment.payUrl(release = false))
        assertTrue(PhoneLinkPayment.showTestModeNote(false, PhoneLinkCopy.PAY_URL_TEST))
    }
    @Test fun no_live_sales_while_step_3_says_coming_soon() {
        assertFalse(PhoneLinkPayment.SIGN_IN_BUILT)
        assertNull(PhoneLinkPayment.LIVE_PAY_URL)
        assertNull(PhoneLinkPayment.payUrl(release = true, liveUrl = live, signInBuilt = false))
        assertEquals(live, PhoneLinkPayment.payUrl(release = true, liveUrl = live, signInBuilt = true))
        assertNull(PhoneLinkPayment.LIVE_PAY_URL_MONTHLY)
        Plan.entries.forEach { assertNull(PhoneLinkPayment.payUrlFor(it, release = true)); assertNull(PhoneLinkPayment.payUrlFor(it, release = true, signInBuilt = true)) }
    }
}

class PhoneLinkCopyTest {
    @Test fun monthly_1_99_headline_and_yearly_9_99_save_58_percent() {
        assertEquals("$17.99", PhoneLinkCopy.PRICE); assertEquals("$2.00", PhoneLinkCopy.PRICE_MONTH); assertEquals(200, PhoneLinkCopy.MONTH_CENTS); assertEquals(25, PhoneLinkCopy.SAVE_YEARLY_PERCENT)
        assertEquals(setOf(Plan.ONE_YEAR, Plan.MONTHLY), Plan.entries.toSet())
        assertTrue(PhoneLinkCopy.PLAN_1Y.contains("doesn't renew automatically"))
        assertTrue(PhoneLinkCopy.PLAN_1M.contains("Renews monthly until you cancel"))
        assertEquals(25, PhoneLinkCopy.SAVE_YEARLY_PERCENT)                      // 1 - 17.99 / 23.88 = 24.7%
        assertEquals("Save 25%", PhoneLinkCopy.SAVE_YEARLY)
        // Owner 6:40 PM: $9.99 appears nowhere on customer screens; the old $9.99 TEST link is gone from the app.
        // Owner 6:45 PM: neither $1.99 nor $9.99 appears anywhere on customer screens.
        val oldPrice = Regex("""\$(1|9)\.99\b""")
        (PhoneLinkCopy.ALL + PhoneLinkCopy.SAVE_YEARLY).forEach { assertFalse("'$it' shows an old price", oldPrice.containsMatchIn(it)) }
        assertFalse(PhoneLinkCopy.PAY_URL_TEST_MONTHLY.contains("test_6oU28r5uhc5c5kj1oOgrS0e"))
        assertFalse(PhoneLinkCopy.PAY_URL_TEST.contains("test_9B6dR9aOBfho7srd7wgrS0d"))
        listOf(DemoCopy.UPGRADE, DemoCopy.STRIPE_LINE, DemoCopy.STRIPE_PAY, DemoCopy.STRIPE_LINE_MONTH, DemoCopy.STRIPE_PAY_MONTH).forEach { assertFalse(it, oldPrice.containsMatchIn(it)) }
        assertEquals("Phone Link · $2.00/mo", PhoneLinkCopy.MONTHLY_TITLE)
        PhoneLinkCopy.ALL.forEach { assertFalse("no 5-year plan: $it", it.contains("5 years") || it.contains("34.99")) }
    }
    @Test fun stripe_link_is_test_mode_and_jmp_link_is_plain() {
        assertTrue(PhoneLinkCopy.PAY_URL_TEST.startsWith("https://buy.stripe.com/test_"))
        assertTrue(PhoneLinkCopy.PAY_URL_TEST_MONTHLY.startsWith("https://buy.stripe.com/test_"))
        assertEquals(PhoneLinkCopy.PAY_URL_TEST_MONTHLY, PhoneLinkPayment.payUrlFor(Plan.MONTHLY, release = false))
        assertEquals(PhoneLinkCopy.PAY_URL_TEST, PhoneLinkPayment.payUrlFor(Plan.ONE_YEAR, release = false))
        assertEquals("https://jmp.chat/", PhoneLinkCopy.JMP_URL)
        assertFalse(PhoneLinkCopy.JMP_URL.contains("?"))
    }
    @Test fun banned_words_and_promises_are_absent() {
        val banned = listOf(Regex("your number", RegexOption.IGNORE_CASE), Regex("\\bown\\b", RegexOption.IGNORE_CASE), Regex("lifetime", RegexOption.IGNORE_CASE),
            Regex("works (for|with) (bank|2fa|verification)", RegexOption.IGNORE_CASE), Regex("end-to-end encrypted", RegexOption.IGNORE_CASE),
            Regex("donation|tax-deductible", RegexOption.IGNORE_CASE), Regex("SimpleX"), Regex("referral|earn", RegexOption.IGNORE_CASE))
        // Owner's 5:40 PM copy uses "your number" in the tagline and the JMP button: exempt by name, flagged to 14.1.
        val zenExempt = setOf(PhoneLinkCopy.TAGLINE, PhoneLinkCopy.GET_NUMBER_JMP)
        PhoneLinkCopy.ALL.filterNot { it in zenExempt }.forEach { s -> banned.forEach { b -> assertFalse("'$s' matches $b", b.containsMatchIn(s)) } }
        zenExempt.forEach { s -> banned.drop(1).forEach { b -> assertFalse("'$s' matches $b", b.containsMatchIn(s)) } }
    }
    @Test fun checkout_math_and_zen_copy() {
        // Owner 6:27 PM: no "about", exact JMP figures from jmp.chat/pricing; first-year total removed.
        assertEquals(120, PhoneLinkCopy.JMP_CREDIT_CENTI_CENTS / PhoneLinkCopy.JMP_RATE_CENTI_CENTS)
        assertEquals(114, 10000 / PhoneLinkCopy.JMP_RATE_CENTI_CENTS); assertEquals(574, 50000 / PhoneLinkCopy.JMP_RATE_CENTI_CENTS)
        assertTrue(PhoneLinkCopy.JMP_MINUTES.startsWith("120 minutes")); assertTrue(PhoneLinkCopy.JMP_TOPUPS.contains("$1 = 114") && PhoneLinkCopy.JMP_TOPUPS.contains("$5 = 574"))
        PhoneLinkCopy.ALL.forEach { assertFalse("'$it' says about", Regex("\\babout\\b", RegexOption.IGNORE_CASE).containsMatchIn(it)) }
        PhoneLinkCopy.ALL.forEach { assertFalse("'$it' has a first-year total", it.contains("69.87") || it.contains("First-year")) }
        assertEquals("$17.99/yr", PhoneLinkCopy.ROW_PHONE_LINK_PRICE); assertEquals("$4.99/mo", PhoneLinkCopy.ROW_JMP_PRICE)
        assertEquals("one app, your number, works anywhere you have data", PhoneLinkCopy.TAGLINE)
        assertEquals("Minutes and texts: none included in Phone Link", PhoneLinkCopy.NO_MINUTES)
        assertEquals("Number provider fee (JMP.chat), paid directly to JMP and not collected or kept by Archon", PhoneLinkCopy.ROW_JMP)
        assertEquals("Phone Link is software by KeyLine. Phone service is provided and billed by JMP.chat.", PhoneLinkCopy.FOOTER)
        assertEquals(4, PhoneLinkCopy.FEATURES.size)
        assertFalse(PhoneLinkCopy.SHOW_ROLLOVER)                                // hidden until JMP confirms
        assertFalse(UsOnePricePath.ENABLED)                                      // US one-price path off by default
        assertEquals("PRICE_PENDING_QUOTE", UsOnePricePath.PRICE_PLACEHOLDER)
    }
    @Test fun never_shows_margin_or_wholesale_cost() {
        val bad = Regex("margin|wholesale|our cost|net to archon|8\\.65|9\\.15|reserve", RegexOption.IGNORE_CASE)
        (PhoneLinkCopy.ALL + UsOnePricePath.TITLE).forEach { assertFalse("'$it'", bad.containsMatchIn(it)) }
    }
    @Test fun codes_warning_says_may_not_never_promises() {
        assertEquals("Some services don't accept internet phone lines for codes.", PhoneLinkCopy.CODES)
        assertTrue(PhoneLinkCopy.MOVE_BANKS.contains("may stop"))
    }
    @Test fun move_guide_keeps_old_line_first_then_details_then_jmp_lnp() {
        MoveFrom.entries.forEach { f ->
            val s = MoveNumberGuide.steps(f)
            assertEquals(PhoneLinkCopy.MOVE_KEEP, s[0]); assertTrue(s[1].contains("account number", ignoreCase = true)); assertTrue(s[1].contains("PIN"))
            assertEquals(PhoneLinkCopy.MOVE_SIGN_UP, s[2]); assertTrue(s[3].contains("lnp")); assertTrue(s[4].contains("1–2 weeks"))
        }
        assertTrue(MoveNumberGuide.getDetailsStep(MoveFrom.GOOGLE_VOICE).contains("Unlock"))
        assertTrue(MoveNumberGuide.getDetailsStep(MoveFrom.TEXTNOW).contains("TextNow support"))
        assertNull(MoveNumberGuide.helpLink(MoveFrom.CARRIER))
        assertNull(MoveNumberGuide.helpLink(MoveFrom.OTHER))
        assertEquals(listOf(MoveFrom.CARRIER, MoveFrom.GOOGLE_VOICE, MoveFrom.TEXTNOW, MoveFrom.OTHER), MoveFrom.entries.toList())
        assertEquals(MoveFrom.CARRIER, MoveFrom.DEFAULT)
        assertEquals("Other", MoveFrom.OTHER.label)
        assertEquals("Ask your provider for the account number and transfer PIN, and whether the number can be moved.", MoveNumberGuide.getDetailsStep(MoveFrom.OTHER))
        assertEquals(listOf(PhoneLinkCopy.MOVE_KEEP, PhoneLinkCopy.MOVE_OTHER, PhoneLinkCopy.MOVE_SIGN_UP, PhoneLinkCopy.MOVE_LNP, PhoneLinkCopy.MOVE_TIME), MoveNumberGuide.steps(MoveFrom.OTHER))
        assertEquals("Bring a number you already have to JMP. JMP accepts most US and Canadian numbers, not numbers from other countries.", PhoneLinkCopy.MOVE_INTRO)
        assertFalse(PhoneLinkCopy.MOVE_GOOGLE_VOICE.contains("Moving it ends"))
        assertEquals("After the move, the number works with JMP, not with the old service.", PhoneLinkCopy.MOVE_AFTER)
    }
    @Test fun new_strings_are_short() {
        PhoneLinkCopy.NEW_STRINGS.forEach { assertTrue("too long (${it.length}): $it", it.length <= 220) }
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class PhoneLinkStoreTest {
    private val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "pl" + System.nanoTime())

    @Test fun key_is_stored_wrapped_in_no_backup_dir_and_survives_restart() {
        val w = SoftWrapper(); val s = PhoneLinkStore(dir, w, { PL_NOW }, plPub)
        assertNull(s.current()); assertFalse(s.isActive)
        assertTrue(s.unlock(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + YEAR)) is Result.Valid)
        assertTrue(s.isActive)
        assertTrue(dir.path.contains("no_backup"))
        assertFalse(String(File(dir, PhoneLinkStore.FILE).readBytes(), Charsets.ISO_8859_1).contains("KL-LINK"))
        assertTrue(PhoneLinkStore(dir, w, { PL_NOW + 100 }, plPub).isActive)          // app restart / update: same file, same keystore key
        assertFalse(PhoneLinkStore(dir, w, { PL_NOW + YEAR + 1 }, plPub).isActive)     // ends after one year
        assertNull(PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub).current())     // another phone's keystore can't read it
    }
    @Test fun renewal_is_entering_the_new_key() {
        val s = PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub)
        assertTrue(s.unlock(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 10 * 86_400L)) is Result.Valid)
        assertTrue(s.unlock(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 35 * 86_400L)) is Result.Valid)
        assertEquals(PL_NOW + 35 * 86_400L, ((s.current() as Result.Valid).license.endsAt))
        assertTrue(s.unlock("KL-LINK-bad") is Result.Invalid)
        assertTrue(s.isActive)                                                    // a bad key never replaces a working one
    }
    @Test fun bad_or_ended_keys_are_never_saved() {
        val s = PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub)
        assertTrue(s.unlock("KL-LINK-nope") is Result.Invalid)
        assertTrue(s.unlock(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW - 1)) is Result.Expired)
        assertFalse(File(dir, PhoneLinkStore.FILE).exists())
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class PhoneLinkScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private val opener = LinkOpener { opened += it }

    @Test fun pay_opens_the_stripe_test_link_and_a_valid_key_shows_the_receipt() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "pl" + System.nanoTime()), SoftWrapper(), { PL_NOW }, plPub)
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { store.unlock(it) }, {}, release = false, opener = opener) } }
        rule.onNodeWithTag("kl-pl-pay").performScrollTo().assertTextEquals(PhoneLinkCopy.GET_PHONE_LINK).performClick()
        assertEquals(listOf(PhoneLinkCopy.PAY_URL_TEST_MONTHLY), opened)                // monthly is the default
        rule.onNodeWithTag("kl-pl-plan-1y-row").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-pay").performScrollTo().performClick()
        assertEquals(listOf(PhoneLinkCopy.PAY_URL_TEST_MONTHLY, PhoneLinkCopy.PAY_URL_TEST), opened)
        rule.onNodeWithTag("kl-pl-test-mode").assertExists()
        rule.onNodeWithText(PhoneLinkCopy.THANKS).assertExists()
        rule.onNodeWithText(PhoneLinkCopy.NOT_AFFILIATED).assertExists()
        rule.onNodeWithTag("kl-pl-have-key").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-key").performTextInput("KL-LINK-bad")
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick()
        rule.onNodeWithText(PhoneLinkCopy.NEW_KEY_BAD).assertExists()
        rule.onNodeWithTag("kl-pl-key").performTextClearance()
        rule.onNodeWithTag("kl-pl-key").performTextInput(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + YEAR))
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-receipt-text").assertTextContains("Phone Link unlocked until 2027-12-01", substring = true)
        rule.onNodeWithTag("kl-pl-renew").assertTextEquals(PhoneLinkCopy.NEW_RENEW)
        rule.onNodeWithTag("kl-pl-have-key").assertExists()                       // renewal: enter the new key
        assertTrue(store.isActive)
    }

    @Test fun checkout_shows_itemized_section_buttons_in_order_and_hides_us_path_and_rollover() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = opener) } }
        listOf("kl-pl-tagline", "kl-pl-costs", "kl-pl-jmp-paid-direct", "kl-pl-codes-may-fail", "kl-pl-footer").forEach { rule.onNodeWithTag(it).assertExists() }
        (0 until 4).forEach { rule.onNodeWithTag("kl-pl-feature-$it").assertExists() }
        rule.onNodeWithTag("kl-pl-jmp-rollover").assertDoesNotExist()
        rule.onAllNodesWithText(PhoneLinkCopy.ROLLOVER).assertCountEquals(0)
        rule.onNodeWithTag("kl-pl-us-one-price").assertDoesNotExist()
        rule.onAllNodesWithText(UsOnePricePath.PRICE_PLACEHOLDER, substring = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-pl-first-year").assertDoesNotExist()
        fun b(t: String) = rule.onNodeWithTag(t).fetchSemanticsNode().boundsInRoot
        // Owner 6:42 PM: "What it costs" rows, exact figures, cheapest first, above the plan choice and the buttons.
        val expected = listOf("Phone Link" to "$2.00/mo (or $17.99/yr, save 25%)", "JMP number" to "$4.99/mo, paid to JMP", "Total with JMP" to "$6.99/mo",
            "Minutes included" to "120/mo US/Canada", "Extra minutes" to "$0.0087/min", "Top-ups" to "$1 = 114 min, $5 = 574 min",
            "Texts and picture messages" to "Unlimited, including international", "911" to "Not available")
        assertEquals(expected, PhoneLinkCopy.COST_ROWS)
        rule.onNodeWithTag("kl-pl-costs-title").assertTextEquals("What it costs")
        listOf("$1.99", "$9.99").forEach { rule.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0) }
        rule.onNodeWithTag("kl-pl-cost-2").assert(hasAnyDescendant(hasText("$6.99/mo")))
        expected.forEachIndexed { i, (l, v) -> rule.onNodeWithTag("kl-pl-cost-$i").assert(hasAnyDescendant(hasText(l)) and hasAnyDescendant(hasText(v))) }
        fun y(t: String) = rule.onNodeWithTag(t).fetchSemanticsNode().positionInRoot.y
        (0 until expected.size - 1).forEach { assertTrue(y("kl-pl-cost-$it") < y("kl-pl-cost-${it + 1}")) }
        assertTrue(y("kl-pl-cost-7") < y("kl-pl-plan-1m"))
        PhoneLinkCopy.COST_ROWS.forEach { (l, v) -> assertFalse(Regex("\\babout\\b", RegexOption.IGNORE_CASE).containsMatchIn(l + v)) }
        // Monthly first and selected by default; yearly is a choice with "Save 25%".
        assertTrue(b("kl-pl-plan-1m").bottom <= b("kl-pl-plan-1y").top)
        rule.onNodeWithTag("kl-pl-plan-1m-radio").assertIsSelected(); rule.onNodeWithTag("kl-pl-plan-1y-radio").assertIsNotSelected()
        rule.onNodeWithTag("kl-pl-plan-1y-badge", useUnmergedTree = true).assertTextEquals("Save 25%")
        rule.onNodeWithTag("kl-pl-plan-1y-row").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-plan-1y-radio").assertIsSelected()
        rule.onNodeWithTag("kl-pl-plan-1m-row").performScrollTo().performClick()
        assertTrue(y("kl-pl-cost-7") < y("kl-pl-pay"))
        val pay = rule.onNodeWithTag("kl-pl-pay").fetchSemanticsNode().boundsInRoot
        val jmp = rule.onNodeWithTag("kl-pl-get-number-jmp").fetchSemanticsNode().boundsInRoot
        assertTrue("Get Phone Link comes first", pay.bottom <= jmp.top)
        rule.onNodeWithTag("kl-pl-get-number-jmp").performScrollTo().assertTextEquals(PhoneLinkCopy.GET_NUMBER_JMP).performClick()
        assertEquals(listOf("https://jmp.chat/"), opened)
        rule.onNodeWithTag("kl-pl-footer").performScrollTo().assertTextEquals(PhoneLinkCopy.FOOTER)
    }

    @Test fun release_screen_shows_no_test_note_and_never_opens_the_test_link() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { PhoneLinkLicense.Result.Invalid("x") }, {}, release = true, payUrlFor = { PhoneLinkCopy.PAY_URL_TEST }, opener = opener) } }
        rule.onNodeWithTag("kl-pl-test-mode").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.NEW_TEST_MODE).assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-pay").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-pay-soon").assertExists()
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("buy.stripe.com", substring = true).assertCountEquals(0)
    }

    @Test fun setup_links_plainly_to_jmp_and_opens_move_my_number() {
        var moved = false
        rule.setContent { KeylineTheme { JmpActivateScreen(null, {}, { moved = true }, {}, opener = opener) } }
        rule.onNodeWithTag("kl-pl-go-jmp").performScrollTo().performClick()
        assertEquals(listOf("https://jmp.chat/"), opened)
        rule.onNodeWithTag("kl-pl-move").performScrollTo().performClick(); rule.waitForIdle(); assertTrue(moved)
        rule.onNodeWithTag("kl-pl-step3-soon").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-pl-not-affiliated").performScrollTo().assertTextEquals(PhoneLinkCopy.NOT_AFFILIATED)
        rule.onNodeWithTag("kl-pl-codes").assertTextEquals(PhoneLinkCopy.CODES)
    }

    @Test fun move_screen_has_no_input_fields_and_switches_by_source() {
        rule.setContent { KeylineTheme { MoveNumberScreen({}, opener = opener) } }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)  // KeyLine never collects the account number or PIN
        // Owner 6:24 PM: order Mobile carrier, Google Voice, TextNow, Other; Mobile carrier selected by default.
        val order = listOf("carrier", "google_voice", "textnow", "other")
        val b = order.map { rule.onNodeWithTag("kl-pl-from-$it").fetchSemanticsNode().boundsInRoot }
        b.zipWithNext().forEach { (x, y) -> assertTrue("chip order", y.top > x.top + 1 || (kotlin.math.abs(y.top - x.top) <= 1 && y.left > x.left)) }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        b.forEach { assertTrue("chip not clipped", it.right <= root.right) }
        rule.onNodeWithTag("kl-pl-from-carrier").assertIsSelected()
        order.drop(1).forEach { rule.onNodeWithTag("kl-pl-from-$it").assertIsNotSelected() }
        rule.onNodeWithText(PhoneLinkCopy.MOVE_CARRIER).assertExists()
        rule.onNodeWithTag("kl-pl-move-help").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-from-textnow").performClick()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_TEXTNOW).assertExists()
        fun afterLineSitsUnderKeepStep() {
            rule.onNodeWithTag("kl-pl-move-after").assertTextEquals(PhoneLinkCopy.MOVE_AFTER)
            val keep = rule.onNodeWithText(PhoneLinkCopy.MOVE_KEEP).fetchSemanticsNode().boundsInRoot
            val after = rule.onNodeWithTag("kl-pl-move-after").fetchSemanticsNode().boundsInRoot
            val details = rule.onNodeWithTag("kl-pl-move-step2").fetchSemanticsNode().boundsInRoot
            assertTrue(after.top >= keep.bottom && after.bottom <= details.top)
        }
        afterLineSitsUnderKeepStep()
        rule.onNodeWithTag("kl-pl-from-google_voice").performClick()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_GOOGLE_VOICE).assertExists()
        afterLineSitsUnderKeepStep()
        rule.onNodeWithTag("kl-pl-move-help").performClick()
        rule.onNodeWithTag("kl-pl-from-other").performScrollTo().performClick()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_OTHER).assertExists()
        afterLineSitsUnderKeepStep()
        rule.onNodeWithTag("kl-pl-move-help").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-move-go-jmp").performScrollTo().performClick()
        assertEquals(listOf(PhoneLinkCopy.GOOGLE_VOICE_SETTINGS_URL, PhoneLinkCopy.JMP_URL), opened)
    }
}

/** Phone-size check (411 x 891 dp): "What it costs" is fully visible without scrolling. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneLinkCostTableVisibleTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @Test fun cost_table_is_visible_without_scrolling_at_phone_size() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = LinkOpener { }) } }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val t = rule.onNodeWithTag("kl-pl-costs").fetchSemanticsNode().boundsInRoot
        assertTrue("table bottom ${t.bottom} within screen ${root.bottom}", t.top >= 0f && t.bottom <= root.bottom)
        rule.onNodeWithTag("kl-pl-costs").assertIsDisplayed()
    }
}
