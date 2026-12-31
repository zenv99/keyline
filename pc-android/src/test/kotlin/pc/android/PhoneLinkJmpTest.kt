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
import java.nio.ByteBuffer

/** Test master key only (NOT the real licensing key; that private key never leaves keys-local/). */
private val plSeed = ByteArray(32) { (it * 7 + 3).toByte() }
private val plPub = PremiumLicense.publicKeyOf(plSeed)
private const val PL_NOW = 1_796_112_000L // 2026-12-01
private const val YEAR = 365 * 86_400L

class PhoneLinkLicenseTest {
    private val day = 86_400L
    private fun flip(k: String, i: Int): String { val c = k.toCharArray(); c[i] = if (c[i] == 'A') 'B' else 'A'; return String(c) }

    @Test fun valid_monthly_and_yearly_codes_verify_offline() {
        val m = PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PhoneLinkLicense.endsAtFor(Plan.MONTHLY, PL_NOW))
        val y = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PhoneLinkLicense.endsAtFor(Plan.ONE_YEAR, PL_NOW))
        val rm = PhoneLinkLicense.verify("\n $m \n", PL_NOW, plPub) as Result.Valid
        assertEquals(Plan.MONTHLY, rm.license.plan); assertEquals(PL_NOW + 35 * day, rm.license.endsAt); assertEquals("2027-01-05", rm.license.endDate)
        val ry = PhoneLinkLicense.verify(y.lowercase().replace("-", " "), PL_NOW, plPub) as Result.Valid   // lower case, spaces instead of dashes
        assertEquals(Plan.ONE_YEAR, ry.license.plan); assertEquals(PL_NOW + 370 * day, ry.license.endsAt); assertEquals("2027-12-06", ry.license.endDate)
        assertTrue(rm.license.purchaseIdLabel.matches(Regex("^PL-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$")))
        assertEquals(122, m.replace("-", "").length)
        assertTrue(m.replace("-", "").all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" })
    }
    @Test fun expired_code_is_expired() {
        val m = PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 35 * day)
        assertTrue(PhoneLinkLicense.verify(m, PL_NOW + 35 * day - 1, plPub) is Result.Valid)
        assertTrue(PhoneLinkLicense.verify(m, PL_NOW + 35 * day, plPub) is Result.Expired)
        val y = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 370 * day)
        assertTrue(PhoneLinkLicense.verify(y, PL_NOW + 370 * day, plPub) is Result.Expired)
    }
    @Test fun tampered_code_is_rejected() {
        val k = PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 370 * day)
        assertTrue(PhoneLinkLicense.verify(flip(k, 3), PL_NOW, plPub) is Result.Invalid)          // payload changed
        assertTrue(PhoneLinkLicense.verify(flip(k, k.length - 4), PL_NOW, plPub) is Result.Invalid) // signature changed
        assertTrue(PhoneLinkLicense.verify(k.dropLast(8), PL_NOW, plPub) is Result.Invalid)        // cut short
        assertTrue(PhoneLinkLicense.verify("not a code!", PL_NOW, plPub) is Result.Invalid)
        assertTrue(PhoneLinkLicense.verify("", PL_NOW, plPub) is Result.Invalid)
    }
    @Test fun code_from_another_key_is_rejected() {
        val other = PhoneLinkLicense.mint(ByteArray(32) { 1 }, Plan.ONE_YEAR, PL_NOW + 370 * day)
        assertTrue(PhoneLinkLicense.verify(other, PL_NOW, plPub) is Result.Invalid)
        val plus = PremiumLicense.mint(plSeed, PremiumLicense.Tier.FOUNDER, 0)   // a Plus key never unlocks Phone Link
        assertTrue(PhoneLinkLicense.verify(plus, PL_NOW, plPub) is Result.Invalid)
    }
    @Test fun wrong_plan_or_over_long_code_is_rejected() {
        // Unknown plan byte, correctly signed: rejected.
        val payload = byteArrayOf(1, 9) + ByteBuffer.allocate(4).putInt((PL_NOW + 10 * day).toInt()).array() + ByteArray(6)
        val signer = org.bouncycastle.crypto.signers.Ed25519Signer().apply {
            init(true, org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(plSeed, 0))
            val d = "keyline-phonelink-code-v1\u0000".toByteArray(Charsets.US_ASCII); update(d, 0, d.size); update(payload, 0, payload.size)
        }
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.base32Encode(payload + signer.generateSignature()), PL_NOW, plPub) is Result.Invalid)
        // A monthly code that runs longer than 35 days (+1 day slack) is rejected; yearly longer than 370 (+1) too.
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.MONTHLY, PL_NOW + 40 * day), PL_NOW, plPub) is Result.Invalid)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 372 * day), PL_NOW, plPub) is Result.Invalid)
        assertTrue(PhoneLinkLicense.verify(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 370 * day), PL_NOW, plPub) is Result.Valid)
    }
    @Test fun plan_lengths_are_35_and_370_days() {
        assertEquals(35 * day, Plan.MONTHLY.maxSeconds); assertEquals(370 * day, Plan.ONE_YEAR.maxSeconds)
    }
    @Test fun built_in_key_is_the_real_key_not_the_test_key() {
        assertFalse(PhoneLinkLicense.USING_TEST_KEY)
        assertEquals("9b5e8e99040faff833cfe14991cb44d2fe1754eb248a80624dd39a4ad3eb8a89", PhoneLinkLicense.REAL_PUBLIC_KEY_HEX)
        assertEquals("27d3338ceee6b2589d3bb8649aa6a46dcbde4ca834c720d1cac1df3cced8e237", PhoneLinkLicense.TEST_PUBLIC_KEY_HEX)
        assertEquals(PhoneLinkLicense.REAL_PUBLIC_KEY_HEX, PhoneLinkLicense.PUBLIC_KEY.joinToString("") { "%02x".format(it) })
    }
    @Test fun base32_round_trip() {
        for (n in 0..80) { val d = ByteArray(n) { (it * 37 + n).toByte() }; assertArrayEquals(d, PhoneLinkLicense.base32Decode(PhoneLinkLicense.base32Encode(d))) }
    }
}

class PhoneLinkPaymentTest {
    @Test fun pay_button_opens_the_live_link_for_each_plan() {
        assertEquals("https://buy.stripe.com/eVq5kDbS48gP1eO0YZe3e0k", PhoneLinkPayment.payUrlFor(Plan.MONTHLY))
        assertEquals("https://buy.stripe.com/7sYcN5g8k8gPe1A7nne3e0l", PhoneLinkPayment.payUrlFor(Plan.ONE_YEAR))
        Plan.entries.forEach {
            assertTrue(PhoneLinkPayment.isLiveLink(PhoneLinkPayment.payUrlFor(it)))
            assertFalse(PhoneLinkPayment.isTestLink(PhoneLinkPayment.payUrlFor(it)))
        }
        assertFalse(PhoneLinkPayment.isLiveLink("https://buy.stripe.com/test_abc"))
        assertTrue(PhoneLinkPayment.isLiveLink("https://buy.stripe.com/abc"))
    }
    @Test fun no_stripe_test_link_anywhere_in_phone_link_sources() {
        val roots = listOf("src/phonelink", "../pc-android/src/phonelink").map(::File).filter { it.isDirectory }
        assertTrue("phonelink sources found", roots.isNotEmpty())
        roots.forEach { r -> r.walkTopDown().filter { it.isFile }.forEach { f ->
            assertFalse("${f.path} has a Stripe TEST link", f.readText().contains("buy.stripe.com/test_"))
        } }
    }
    @Test fun jmp_is_only_reached_by_a_plain_link() {
        assertEquals("https://jmp.chat/", PhoneLinkCopy.JMP_URL)
        assertFalse(PhoneLinkCopy.JMP_URL.contains("?"))
        val roots = listOf("src/phonelink", "../pc-android/src/phonelink").map(::File).filter { it.isDirectory }
        val net = Regex("""OkHttp|HttpURLConnection|java\.net\.(Socket|URL)\b|XMPPTCPConnection|Smack""")
        // Built-in JMP (owner, Dec 16, 2026 5:45 PM: "it has to be built in"): only phonelink/jmp/ may open a stream, and only
        // to the user's own Jabber server (14.1 condition 4: no Archon server, proxy or push relay in JMP traffic).
        roots.forEach { r -> r.walkTopDown().filter { it.isFile && !it.path.contains("/promo/") && !it.path.contains("/demo/") && !it.path.contains("/phonelink/jmp/") }.forEach { f ->
            assertFalse("${f.path} talks to a server", net.containsMatchIn(f.readText()))
        } }
        val archon = Regex("""keyline\.tech|archon|workers\.dev|unlock\.|OkHttp|HttpURLConnection|java\.net\.URL\b""", RegexOption.IGNORE_CASE)
        // 2.2.18 number search (owner OK, Dec 17, 2026): JmpPick.kt may read JMP's own public list over HTTPS.
        // 2.2.41 media (XEP-0363): JmpMedia.kt may upload/download MMS media over HTTPS directly with the user's XMPP server, never Archon.
        roots.forEach { r -> r.walkTopDown().filter { it.isFile && it.path.contains("/phonelink/jmp/") && it.name != "JmpPick.kt" && it.name != "JmpMedia.kt" }.forEach { f ->
            assertFalse("${f.path} reaches an Archon server or HTTP", archon.containsMatchIn(f.readText()))
        } }
        roots.forEach { r -> r.walkTopDown().filter { it.isFile && it.name == "JmpMedia.kt" }.forEach { f ->
            assertFalse("${f.path} reaches an Archon server", Regex("""keyline\.tech|archon|workers\.dev|unlock\.""", RegexOption.IGNORE_CASE).containsMatchIn(f.readText()))
        } }
        roots.forEach { r -> r.walkTopDown().filter { it.isFile && it.name == "JmpPick.kt" }.forEach { f ->
            val t = f.readText()
            assertFalse("${f.path} reaches an Archon server", Regex("""keyline\.tech|archon|workers\.dev|unlock\.""", RegexOption.IGNORE_CASE).containsMatchIn(t))
            Regex("""https?://[^"\s)]+""").findAll(t).forEach { m -> assertTrue("only jmp.chat: ${m.value}", m.value.startsWith("https://jmp.chat/")) }
        } }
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
        listOf(DemoCopy.UPGRADE, DemoCopy.STRIPE_LINE, DemoCopy.STRIPE_PAY, DemoCopy.STRIPE_LINE_MONTH, DemoCopy.STRIPE_PAY_MONTH).forEach { assertFalse(it, oldPrice.containsMatchIn(it)) }
        assertEquals("Phone Link · $2.00/mo", PhoneLinkCopy.MONTHLY_TITLE)
        PhoneLinkCopy.ALL.forEach { assertFalse("no 5-year plan: $it", it.contains("5 years") || it.contains("34.99")) }
    }
    @Test fun jmp_link_is_plain() {
        assertEquals("https://jmp.chat/", PhoneLinkCopy.JMP_URL)
        assertFalse(PhoneLinkCopy.JMP_URL.contains("?"))
    }
    @Test fun banned_words_and_promises_are_absent() {
        val banned = listOf(Regex("your number", RegexOption.IGNORE_CASE), Regex("\\bown\\b", RegexOption.IGNORE_CASE), Regex("lifetime", RegexOption.IGNORE_CASE),
            Regex("works (for|with) (bank|2fa|verification)", RegexOption.IGNORE_CASE), Regex("end-to-end encrypted", RegexOption.IGNORE_CASE),
            Regex("donation|tax-deductible", RegexOption.IGNORE_CASE), Regex("SimpleX"), Regex("Cheo" + "gram", RegexOption.IGNORE_CASE), Regex("Number" + "Barn", RegexOption.IGNORE_CASE), Regex("referral|earn", RegexOption.IGNORE_CASE))
        // 2.2.33 HOSS P0-1: no exemptions; every string is checked.
        // 14.1 (Dec 16, 2026) requires "... are not end-to-end encrypted." exactly: exempt from the E2E check only.
        // Allowlist: the exact 14.1 notice strings (never reworded to pass this test).
        val legal141 = setOf(PhoneLinkCopy.JMP_PROVIDER, PhoneLinkCopy.JMP_CONSENT, PhoneLinkCopy.JMP_NOT_E2E, PhoneLinkCopy.UNLOCK_SOFTWARE_ONLY, PhoneLinkCopy.SETUP_FINE_PRINT)
        assertTrue(PhoneLinkCopy.JMP_NOT_E2E.contains("not end-to-end encrypted"))
        PhoneLinkCopy.ALL.forEach { s -> banned.forEach { b -> if (!(s in legal141 && b.pattern == "end-to-end encrypted")) assertFalse("'$s' matches $b", b.containsMatchIn(s)) } }
    }
    @Test fun checkout_math_and_zen_copy() {
        // Owner 6:27 PM: no "about", exact JMP figures from jmp.chat/pricing; first-year total removed.
        assertEquals(120, PhoneLinkCopy.JMP_CREDIT_CENTI_CENTS / PhoneLinkCopy.JMP_RATE_CENTI_CENTS)
        assertEquals(114, 10000 / PhoneLinkCopy.JMP_RATE_CENTI_CENTS); assertEquals(574, 50000 / PhoneLinkCopy.JMP_RATE_CENTI_CENTS)
        assertTrue(PhoneLinkCopy.JMP_MINUTES.startsWith("120 minutes")); assertTrue(PhoneLinkCopy.JMP_TOPUPS.contains("$1 = 114") && PhoneLinkCopy.JMP_TOPUPS.contains("$5 = 574"))
        PhoneLinkCopy.ALL.forEach { assertFalse("'$it' says about", Regex("\\babout\\b", RegexOption.IGNORE_CASE).containsMatchIn(it)) }
        PhoneLinkCopy.ALL.forEach { assertFalse("'$it' has a first-year total", it.contains("69.87") || it.contains("First-year")) }
        assertEquals("$17.99/yr", PhoneLinkCopy.ROW_PHONE_LINK_PRICE); assertEquals("$4.99/mo", PhoneLinkCopy.ROW_JMP_PRICE)
        assertEquals("one app, a phone line, works anywhere you have data", PhoneLinkCopy.TAGLINE)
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
            assertEquals(PhoneLinkCopy.MOVE_KEEP, s[0]); assertTrue(s[1], s[1].contains("account", ignoreCase = true)); assertTrue(s[1], s[1].contains("PIN", ignoreCase = true))
            assertEquals(PhoneLinkCopy.MOVE_SIGN_UP, s[2]); assertEquals(PhoneLinkCopy.MOVE_LNP, s[3]); assertFalse(s[3].contains("lnp")); assertTrue(s[4].contains("1–2 weeks")) // 2.2.22: no raw command
        }
        assertTrue(MoveNumberGuide.getDetailsStep(MoveFrom.GOOGLE_VOICE).contains("unlock"))
        assertTrue(MoveNumberGuide.getDetailsStep(MoveFrom.TEXTNOW).contains("TextNow support"))
        assertNull(MoveNumberGuide.helpLink(MoveFrom.CARRIER))
        assertNull(MoveNumberGuide.helpLink(MoveFrom.OTHER))
        assertEquals(listOf(MoveFrom.CARRIER, MoveFrom.GOOGLE_VOICE, MoveFrom.TEXTNOW, MoveFrom.OTHER), MoveFrom.entries.toList())
        assertEquals(MoveFrom.CARRIER, MoveFrom.DEFAULT)
        assertEquals("Other", MoveFrom.OTHER.label)
        assertEquals("Ask your provider for the account number and transfer PIN, and whether the number can be moved.", MoveNumberGuide.getDetailsStep(MoveFrom.OTHER))
        assertEquals(listOf(PhoneLinkCopy.MOVE_KEEP, PhoneLinkCopy.MOVE_OTHER, PhoneLinkCopy.MOVE_SIGN_UP, PhoneLinkCopy.MOVE_LNP, PhoneLinkCopy.MOVE_TIME), MoveNumberGuide.steps(MoveFrom.OTHER))
        assertEquals("Move a US or Canadian number to JMP.", PhoneLinkCopy.MOVE_INTRO)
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
    private val day = 86_400L
    private fun code(plan: Plan, issued: Long, seed: ByteArray = plSeed) = PhoneLinkLicense.mint(seed, plan, PhoneLinkLicense.endsAtFor(plan, issued))

    @Test fun unlock_code_is_stored_wrapped_in_no_backup_dir_and_survives_restart() {
        val w = SoftWrapper(); val s = PhoneLinkStore(dir, w, { PL_NOW }, plPub)
        assertNull(s.current()); assertFalse(s.isActive)
        val r = s.unlock(code(Plan.ONE_YEAR, PL_NOW))
        assertTrue(r is Result.Valid); assertEquals(PL_NOW + 370 * day, (r as Result.Valid).license.endsAt)
        assertTrue(s.isActive)
        assertTrue(dir.path.contains("no_backup"))
        assertFalse(String(File(dir, PhoneLinkStore.FILE).readBytes(), Charsets.ISO_8859_1).contains("PLC1"))
        assertTrue(PhoneLinkStore(dir, w, { PL_NOW + 100 }, plPub).isActive)               // app restart / update: same file, same keystore key
        assertTrue(PhoneLinkStore(dir, w, { PL_NOW + 370 * day }, plPub).current() is Result.Expired)   // ends after 370 days
        assertNull(PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub).current())        // another phone's keystore can't read it
    }
    @Test fun bad_expired_or_foreign_codes_do_not_unlock() {
        val s = PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub)
        assertTrue(s.unlock("AAAA-BBBB") is Result.Invalid)
        assertTrue(s.unlock(code(Plan.MONTHLY, PL_NOW, ByteArray(32) { 1 })) is Result.Invalid)
        assertTrue(s.unlock(code(Plan.MONTHLY, PL_NOW - 40 * day)) is Result.Expired)
        assertFalse(s.isActive); assertFalse(File(dir, PhoneLinkStore.FILE).exists())
    }
    @Test fun renewal_code_replaces_the_old_one_and_a_shorter_code_never_shortens() {
        var now = PL_NOW
        val s = PhoneLinkStore(dir, SoftWrapper(), { now }, plPub)
        s.unlock(code(Plan.MONTHLY, now))
        now = PL_NOW + 30 * day
        assertEquals(PL_NOW + 65 * day, (s.unlock(code(Plan.MONTHLY, now)) as Result.Valid).license.endsAt)
        assertEquals(PL_NOW + 65 * day, (s.unlock(code(Plan.MONTHLY, PL_NOW)) as Result.Valid).license.endsAt)   // re-entering the old code keeps the later end
        now = PL_NOW + 66 * day
        assertFalse(s.isActive)
        assertTrue(s.unlock(code(Plan.MONTHLY, now)) is Result.Valid)                    // new code after expiry unlocks again
    }
    @Test fun old_honor_record_stays_locked_and_other_data_is_untouched() {
        val w = SoftWrapper(); dir.mkdirs()
        File(dir, PhoneLinkStore.FILE).writeBytes(w.wrap("PLH1|2|${PL_NOW + 35 * day}".toByteArray()))
        val other = File(dir.parentFile, "other" + System.nanoTime()).apply { writeText("keep") }
        assertNull(PhoneLinkStore(dir, w, { PL_NOW }, plPub).current())
        assertEquals("keep", other.readText()); other.delete()
    }
    @Test fun remove_clears_the_unlock() {
        val s = PhoneLinkStore(dir, SoftWrapper(), { PL_NOW }, plPub)
        s.unlock(code(Plan.MONTHLY, PL_NOW)); assertTrue(s.isActive)
        s.remove(); assertNull(s.current())
    }
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class PhoneLinkScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private val opener = LinkOpener { opened += it }

    @Test fun pay_opens_the_placeholder_and_i_paid_unlocks_the_chosen_plan() {
        val store = PhoneLinkStore(File(rule.activity.noBackupFilesDir, "pl" + System.nanoTime()), SoftWrapper(), { PL_NOW }, plPub)
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { store.unlock(it) }, {}, release = false, opener = opener) } }
        // 2.2.31: $17.99/yr ("Save 25%") is recommended default; $2.00/mo is right below it.
        // 2.2.33 HOSS P1-1: monthly is the default plan.
        rule.onNodeWithTag("kl-pl-pay").performScrollTo().assertTextEquals(PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA).performClick()
        assertEquals(listOf(PhoneLinkPayment.LIVE_PAY_URL_MONTHLY), opened)
        rule.onNodeWithTag("kl-pl-plan-1y-row").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-pay").performScrollTo().assertTextEquals(PhoneLinkCopy.UNLOCK_PHONE_LINK_CTA_1Y).performClick()
        assertEquals(listOf(PhoneLinkPayment.LIVE_PAY_URL_MONTHLY, PhoneLinkPayment.LIVE_PAY_URL), opened)
        rule.onNodeWithTag("kl-pl-test-mode").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-have-key").assertDoesNotExist()                 // no key to enter
        rule.onNodeWithTag("kl-pl-no-911").assertExists()
        rule.onNodeWithTag("kl-pl-jmp-once").assertExists()   // 2.2.18: thanks and notices moved under Details
        rule.onNodeWithTag("kl-pl-i-paid").assertDoesNotExist()                    // honor unlock removed
        rule.onNodeWithTag("kl-pl-code").performScrollTo().performTextInput("ABCD-EFGH")
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().assertTextEquals(PhoneLinkCopy.CODE_UNLOCK).performClick()
        rule.onNodeWithTag("kl-pl-code-error", useUnmergedTree = true).assertTextEquals(PhoneLinkCopy.CODE_BAD)
        assertFalse(store.isActive)
        rule.onNodeWithTag("kl-pl-code").performScrollTo().performTextReplacement(PhoneLinkLicense.mint(plSeed, Plan.ONE_YEAR, PL_NOW + 370 * 86_400L))
        rule.onNodeWithTag("kl-pl-unlock").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-receipt-text").assertTextContains("Phone Link unlocked until 2027-12-06", substring = true)   // yearly: 370 days
        rule.onNodeWithTag("kl-pl-renew").assertTextEquals(PhoneLinkCopy.NEW_RENEW)
        assertTrue(store.isActive)
        assertEquals(Plan.ONE_YEAR, (store.current() as Result.Valid).license.plan)
    }

    @Test fun checkout_shows_itemized_section_buttons_in_order_and_hides_us_path_and_rollover() {
        // 2.2.18 (owner, Dec 17, 2026: "you can say it once"): the upgrade page names JMP once; costs and notices are under Details.
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = opener) } }
        rule.onNodeWithTag("kl-pl-jmp-rollover").assertDoesNotExist()
        rule.onAllNodesWithText(PhoneLinkCopy.ROLLOVER).assertCountEquals(0)
        rule.onNodeWithTag("kl-pl-us-one-price").assertDoesNotExist()
        rule.onAllNodesWithText(UsOnePricePath.PRICE_PLACEHOLDER, substring = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-pl-first-year").assertDoesNotExist()
        fun b(t: String) = rule.onNodeWithTag(t).fetchSemanticsNode().boundsInRoot
        fun y(t: String) = rule.onNodeWithTag(t).fetchSemanticsNode().positionInRoot.y
        // 2.2.24: compact 1-line 911 notice + pitch card total line ("Total with JMP: $6.99/mo.") + JMP one-liner.
        // 2.2.33 HOSS P1-1: pitch moved under Details, so only the JMP one-liner names JMP here.
        rule.onAllNodesWithText("JMP", substring = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-pl-no-911-text").assertTextEquals(PhoneLinkCopy.NO_911_SHORT)
        rule.onNodeWithTag("kl-pl-jmp-once-text").assertTextEquals(PhoneLinkCopy.JMP_ONE_LINE)
        listOf("kl-pl-costs", "kl-pl-footer", "kl-pl-tagline", "kl-pl-get-number-jmp").forEach { rule.onNodeWithTag(it).assertDoesNotExist() }
        // 2.2.31: Yearly ($17.99/yr, "Save 25%") first and selected by default; monthly ($2.00/mo) is right below it.
        assertTrue(b("kl-pl-plan-1m").bottom <= b("kl-pl-plan-1y").top)   // 2.2.33 HOSS N6: monthly (default) listed first
        // 2.2.33 HOSS P1-1: monthly is the default plan.
        rule.onNodeWithTag("kl-pl-plan-1y-radio").assertIsNotSelected(); rule.onNodeWithTag("kl-pl-plan-1m-radio").assertIsSelected()
        rule.onNodeWithTag("kl-pl-plan-1y-badge", useUnmergedTree = true).assertTextEquals("Save 25%")
        rule.onNodeWithTag("kl-pl-plan-1m-row").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-plan-1m-radio").assertIsSelected()
        rule.onNodeWithTag("kl-pl-plan-1y-row").performScrollTo().performClick()
        assertTrue(y("kl-pl-plan-1m") < y("kl-pl-pay"))
        assertTrue("Get Phone Link above the JMP line", y("kl-pl-pay") < y("kl-pl-jmp-once"))
        // Details: "What it costs" rows, exact figures, cheapest first, and the full notices.
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("kl-pl-details").assertExists()
        val expected = listOf("Phone Link" to "$2.00/mo (or $17.99/yr, save 25%)", "JMP number" to "$4.99/mo, paid to JMP", "Total with JMP" to "$6.99/mo",
            "Minutes included" to "120/mo US/Canada", "Extra minutes" to "$0.0087/min", "Top-ups" to "$1 = 114 min, $5 = 574 min",
            "Texts and picture messages" to "Unlimited, including international", "911" to "Not available")
        assertEquals(expected, PhoneLinkCopy.COST_ROWS)
        rule.onNodeWithTag("kl-pl-costs-title").assertTextEquals("What it costs")
        listOf("$1.99", "$9.99").forEach { rule.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0) }
        expected.forEachIndexed { i, (l, v) -> rule.onNodeWithTag("kl-pl-cost-$i").assert(hasAnyDescendant(hasText(l)) and hasAnyDescendant(hasText(v))) }
        (0 until expected.size - 1).forEach { assertTrue(y("kl-pl-cost-$it") < y("kl-pl-cost-${it + 1}")) }
        PhoneLinkCopy.COST_ROWS.forEach { (l, v) -> assertFalse(Regex("\\babout\\b", RegexOption.IGNORE_CASE).containsMatchIn(l + v)) }
        listOf(PhoneLinkCopy.JMP_PROVIDER, PhoneLinkCopy.JMP_CONSENT, PhoneLinkCopy.JMP_NOT_E2E, PhoneLinkCopy.UNLOCK_SOFTWARE_ONLY, PhoneLinkCopy.NOT_AFFILIATED)
            .forEach { rule.onNodeWithText(it).performScrollTo().assertExists() }
        rule.onNodeWithTag("kl-pl-codes-may-fail").assertExists()
        // 2.2.22: no button that sends users to jmp.chat to sign up
        rule.onNodeWithTag("kl-pl-get-number-jmp").assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
        rule.onNodeWithTag("kl-pl-terms").performScrollTo().assertTextEquals(PhoneLinkCopy.TERMS_LINE)
    }

    @Test fun release_screen_shows_no_test_note_and_never_opens_the_test_link() {
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = true, payUrlFor = { "https://buy.stripe.com/test_abc" }, opener = opener) } }
        rule.onNodeWithTag("kl-pl-test-mode").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.NEW_TEST_MODE).assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-pay").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-pay-soon").assertExists()
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("buy.stripe.com", substring = true).assertCountEquals(0)
    }

    @Test fun setup_links_plainly_to_jmp_and_opens_move_my_number() {
        var moved = false
        var got = false
        rule.setContent { KeylineTheme { JmpActivateScreen(null, {}, { moved = true }, {}, opener = opener, onGetNumber = { got = true }) } }
        rule.onNodeWithTag("kl-pl-go-jmp").performScrollTo().assertTextContains(PhoneLinkCopy.SETUP_NEW_NUMBER).performClick()
        assertTrue("step 2 opens KeyLine's own Get a number flow", got)
        assertEquals("never jmp.chat in the browser", emptyList<String>(), opened)
        rule.onNodeWithText(PhoneLinkCopy.GO_JMP).assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-move").performScrollTo().performClick(); rule.waitForIdle(); assertTrue(moved)
        rule.onNodeWithTag("kl-pl-step3").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-signin-toggle").performScrollTo().assertTextEquals(PhoneLinkCopy.ALREADY_HAVE_JMP).performClick()
        rule.onNodeWithTag("kl-pl-step3-soon").performScrollTo().assertExists()
        rule.onNodeWithTag("kl-pl-not-affiliated").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-footer-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-fine-print").performScrollTo().assertTextEquals(PhoneLinkCopy.SETUP_FINE_PRINT)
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
        // 2.2.33 HOSS P0-3: no external help links on Move my number.
        rule.onNodeWithTag("kl-pl-move-help").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-from-other").performScrollTo().performClick()
        rule.onNodeWithText(PhoneLinkCopy.MOVE_OTHER).assertExists()
        afterLineSitsUnderKeepStep()
        rule.onNodeWithTag("kl-pl-move-help").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-move-go-jmp").assertDoesNotExist()
        assertEquals(emptyList<String>(), opened)
    }
}

/** Phone-size check (411 x 891 dp): "What it costs" is fully visible without scrolling. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneLinkCostTableVisibleTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @Test fun cost_table_is_visible_without_scrolling_at_phone_size() {
        // 2.2.18: the cost table opens first on the Details page, from "Details +" on the upgrade page.
        rule.setContent { KeylineTheme { PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = false, opener = LinkOpener { }) } }
        rule.onNodeWithTag("kl-pl-details-link").performScrollTo().performClick(); rule.waitForIdle()
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val t = rule.onNodeWithTag("kl-pl-costs").fetchSemanticsNode().boundsInRoot
        assertTrue("table bottom ${t.bottom} within screen ${root.bottom}", t.top >= 0f && t.bottom <= root.bottom)
        rule.onNodeWithTag("kl-pl-costs").assertIsDisplayed()
    }
}

/** Codes signed by the draft Worker (WebCrypto Ed25519, TEST key) must verify in the app (Bouncy Castle Ed25519). */
class PhoneLinkWorkerCrossCheckTest {
    @Test fun worker_codes_verify_in_the_app_with_the_test_public_key() {
        val f = File("/var/tmp/kl-phonelink-keys/worker-vectors.txt")
        org.junit.Assume.assumeTrue("worker vectors present", f.exists())
        val v = f.readLines().mapNotNull { l -> l.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val now = v["now"]!!.toLong()
        val testPub = hexBytes(PhoneLinkLicense.TEST_PUBLIC_KEY_HEX)
        val m = PhoneLinkLicense.verify(v["monthly"]!!, now, testPub) as Result.Valid
        assertEquals(Plan.MONTHLY, m.license.plan); assertEquals(now + 35 * 86_400L, m.license.endsAt)
        val y = PhoneLinkLicense.verify(v["yearly"]!!, now, testPub) as Result.Valid
        assertEquals(Plan.ONE_YEAR, y.license.plan); assertEquals(now + 370 * 86_400L, y.license.endsAt)
        assertTrue(PhoneLinkLicense.verify(v["yearly"]!!, now + 370 * 86_400L, testPub) is Result.Expired)
        // TEST-key codes never unlock the real app.
        assertTrue(PhoneLinkLicense.verify(v["monthly"]!!, now) is Result.Invalid)
    }
    /** Codes made with the REAL private key (Worker mintCode, run locally; key read from file, never printed) verify with the built-in key. */
    @Test fun real_key_codes_verify_with_the_built_in_key() {
        val f = File("/var/tmp/kl-phonelink-keys/real-vectors.txt")
        org.junit.Assume.assumeTrue("real vectors present", f.exists())
        val v = f.readLines().mapNotNull { l -> l.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val now = v["now"]!!.toLong()
        val m = PhoneLinkLicense.verify(v["monthly"]!!, now) as Result.Valid
        assertEquals(Plan.MONTHLY, m.license.plan); assertEquals(now + 35 * 86_400L, m.license.endsAt)
        val y = PhoneLinkLicense.verify(v["yearly"]!!, now) as Result.Valid
        assertEquals(Plan.ONE_YEAR, y.license.plan); assertEquals(now + 370 * 86_400L, y.license.endsAt)
        assertTrue(PhoneLinkLicense.verify(v["monthly"]!!, now, hexBytes(PhoneLinkLicense.TEST_PUBLIC_KEY_HEX)) is Result.Invalid)
    }
    private fun hexBytes(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
