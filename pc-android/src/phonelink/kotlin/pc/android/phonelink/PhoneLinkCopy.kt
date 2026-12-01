package pc.android.phonelink

/**
 * Phone Link (JMP) copy. "A" = 14.1-approved (STRINGS-FOR-14.1-JMP.md v2, Dec 1, 2026), used verbatim.
 * "NEW" = added in feat/phone-link-jmp, waiting on 14.1. Banned anywhere: "your number", "own", "lifetime",
 * anything implying 911 works or that the line works for bank or verification codes.
 */
object PhoneLinkCopy {
    // ---- Prices and links (test mode until Owner's go) ----
    const val PRICE = "$17.99"   // yearly; Owner 6:40 PM (was $9.99)
    /** Stripe sandbox Payment Link (TEST mode, no real money): plink_1UhmxVDWcPAzsZef5I2p0myB, price_1UhmxQDWcPAzsZefSP276Krs. */
    // Debug/test builds only. A release build never uses it: see PhoneLinkPayment.
    // Owner 6:40 PM: yearly is $17.99, one payment. TEST price price_1UhoV1DWcPAzsZefoF9aYyzr, Payment Link plink_1UhoV8DWcPAzsZefLvWAKfkR.
    // The old $9.99 TEST link (plink_1UhmxVDWcPAzsZef5I2p0myB) is left unused and is no longer in the app.
    const val PAY_URL_TEST = "https://buy.stripe.com/test_3cI14nbSF8T09Az5F4grS0f"
    // Owner 6:45 PM: monthly $2.00, Stripe TEST recurring price price_1UhoZSDWcPAzsZefnwm7NTxk, Payment Link plink_1UhoZWDWcPAzsZef67np5sGk.
    // Old $1.99 TEST link (plink_1UhoQXDWcPAzsZefv1sqahv1) is left unused.
    const val PAY_URL_TEST_MONTHLY = "https://buy.stripe.com/test_dRm6oHe0N6KS9Az8RggrS0g"
    const val PRICE_MONTH = "$2.00"
    const val MONTH_CENTS = 200
    /** "Save 25%": 1 - 17.99 / (12 x 2.00 = 24.00) = 25.0%, computed from the two real prices. */
    val SAVE_YEARLY_PERCENT: Int get() = Math.round((1.0 - PHONE_LINK_CENTS.toDouble() / (12 * MONTH_CENTS)) * 100).toInt()
    val SAVE_YEARLY: String get() = "Save $SAVE_YEARLY_PERCENT%"      // new for 14.1 (Owner 6:40 PM: "Save 25%")
    const val MONTHLY_TITLE = "Phone Link · $2.00/mo"                       // new for 14.1
    const val PLAN_1M = "1 month · $2.00 · Renews monthly until you cancel. Each payment gives a new key."   // new for 14.1
    const val NEW_RENEW = "To renew, enter the new key."                      // new for 14.1
    const val ROW_PHONE_LINK_PRICE_MONTH = "$2.00/mo"                        // new for 14.1
    const val JMP_URL = "https://jmp.chat/"                       // A (C): plain link, no code or tracking
    const val TEXTNOW_HELP_URL = "https://help.textnow.com/hc/en-us/articles/360046008413-Getting-in-touch-with-TextNow-Support"
    const val GOOGLE_VOICE_SETTINGS_URL = "https://voice.google.com/settings"

    // ---- A. Required disclosure (A) ----
    const val DISCLOSE_JMP = "Phone service is provided and billed separately by JMP (currently $4.99/month), under JMP's terms."
    const val NO_PHONE_SERVICE = "KeyLine doesn't sell phone service."
    const val NOT_AFFILIATED = "Not affiliated with JMP."
    const val PERSONAL_USE = "Personal use only. JMP doesn't allow automated, marketing or business use."
    const val EMERGENCY = "Not for emergency calls. JMP doesn't provide 911 or other emergency services. Use your phone's regular dialer."
    const val CODES = "Some services don't accept internet phone lines for codes."   // A (F)

    // ---- C. Set up Phone Link (A) ----
    const val SETUP_TITLE = "Set up Phone Link"
    const val SETUP_INTRO = "Call and text regular phones from KeyLine, using a phone line you get from JMP."
    const val STEP1_TITLE = "Get Phone Link"
    const val STEP1_SUB = "KeyLine software upgrade · from $2.00/month"   // changed for 14.1 (Owner 6:35/6:40/6:45 PM prices)
    const val STEP2_TITLE = "Sign up with JMP"
    const val STEP2_SUB = "Opens jmp.chat in your browser. You pick a line and pay JMP directly, under JMP's terms."
    const val STEP3_TITLE = "Connect it to KeyLine"
    const val STEP3_SUB = "Sign in with your JMP account details. They're stored only on this phone and sent only to your Jabber server to sign in."
    const val GO_JMP = "Go to jmp.chat"
    const val SOFTWARE_NOTE = "Phone Link is KeyLine software. KeyLine gets nothing from JMP."

    // ---- D. Checkout (A) ----
    const val CHECKOUT_TITLE = "Phone Link upgrade"
    const val CHECKOUT_SUB = "KeyLine software only. No phone service included."
    const val PLAN_1Y = "1 year · $17.99 · One payment · doesn't renew automatically."
    const val PAY_1Y = "Pay $17.99 for 1 year of Phone Link"
    const val TERMS_LINE = "By paying, you agree to the KeyLine Terms, including the Phone Link terms. Refunds: within 14 days if unused, and for unused time if we stop offering Phone Link."
    const val THANKS = "Thank you for supporting KeyLine."
    fun receipt(date: String, id: String) =
        "Phone Link unlocked until $date. Purchase ID $id. Keep this ID for refunds. KeyLine software only. Phone service is provided and billed separately by JMP. Archon Aerospace Inc · privacy@keyline.tech"
    fun activeUntil(date: String) = "Phone Link: active until $date"   // A (H1a)

    // ---- NEW (for 14.1) ----
    const val NEW_HAVE_KEY = "Already paid? Enter your key"
    const val NEW_KEY_LABEL = "Phone Link key"
    const val NEW_UNLOCK = "Unlock"
    const val NEW_KEY_BAD = "That key isn't valid."
    const val NEW_KEY_ENDED = "This key has ended."
    const val NEW_TEST_MODE = "Test mode: no real charge."            // test builds only, never in a release
    const val NEW_COMING_SOON = "Coming soon"
    const val NEW_MOVE_BUTTON = "Move my number"
    const val NEW_AD_FREE = "No Featured banner while Phone Link is active."   // new for 14.1 (5:47 PM banner; paid = ad-free)

    const val MOVE_TITLE = "Move my number"
    // 14.1 final wording (Dec 1, 2026). JMP's FAQ: "We support most regions in Canada and the US"
    // (https://jmp.chat/faq#existing, read Dec 1, 2026). No port-in fee is listed on
    // https://jmp.chat/faq or https://jmp.chat/pricing/USD (read Dec 1, 2026), so "JMP may charge to move it." is not added.
    const val MOVE_INTRO = "Bring a number you already have to JMP. JMP accepts most US and Canadian numbers, not numbers from other countries."
    const val MOVE_WHERE = "Where is it now?"
    const val MOVE_KEEP = "Keep the old line active until the move is done. Don't cancel it."
    // TextNow: "to port out, contact our live chat support ... to receive your account information"
    // (https://www.textnow.com/blog/textnow-101-porting, "Can I port my number out of TextNow?", read Dec 1, 2026).
    const val MOVE_TEXTNOW = "Ask TextNow support for the account number and transfer PIN, and whether the number can be moved."
    // Path, fee and PIN from https://support.google.com/voice/answer/1065667 ("Port your Google Voice number out to another carrier",
    // read Dec 1, 2026): Settings > "Account" > Unlock; "it costs $3 USD" (no charge if the number was ported in); account number =
    // the 10-digit Google Voice number; PIN = "the PIN you use to access your Google Voice voicemail".
    const val MOVE_GOOGLE_VOICE = "On a computer, open Google Voice › Settings › Account and click Unlock (Google currently charges $3). Account number: the Google Voice number. PIN: the voicemail PIN."
    /** Shared by all three sources, shown right under the "Keep the old line active" step (14.1, Dec 1, 2026). */
    const val MOVE_AFTER = "After the move, the number works with JMP, not with the old service."
    const val MOVE_CARRIER = "Get the account number and transfer PIN from the carrier's app, website or support."
    const val MOVE_OTHER = "Ask your provider for the account number and transfer PIN, and whether the number can be moved."   // new for 14.1 (Owner 6:24 PM, "Other")
    const val FROM_OTHER = "Other"   // new for 14.1
    const val MOVE_SIGN_UP = "Sign up with JMP."
    // JMP FAQ: "submit your port request using the lnp command in your account settings" (https://jmp.chat/faq#existing), and the
    // account settings are the cheogram.com bot: "cheogram.com ... can be used to view and change a number of settings for your JMP
    // account" (https://jmp.chat/faq#bot). jmp.chat home: port in "after signing up with a temporary number". Read Dec 1, 2026.
    const val MOVE_LNP = "In the JMP account, send lnp to cheogram.com. Enter the number, account number and PIN."
    // "The process normally takes 1-2 weeks, depending on the number being ported in." https://jmp.chat/faq#existing (Dec 1, 2026)
    const val MOVE_TIME = "JMP says a move usually takes 1–2 weeks."
    const val MOVE_BANKS = "Banks may stop sending codes to it. Check with them first."
    // TODO(14.1): once JMP sign-in (step 3) exists, this must change to
    // "KeyLine stores the account number and PIN only on this phone and sends them only to JMP."
    const val MOVE_PRIVATE = "KeyLine never sees the account number or PIN."
    const val OPEN_TEXTNOW_HELP = "Open TextNow help"
    const val OPEN_GOOGLE_VOICE = "Open Google Voice"

    // ---- Checkout v4: Owner's copy (Dec 1, 2026, 5:40 PM), used as given ----
    // Note for 14.1: TAGLINE and GET_NUMBER_JMP contain "your number", which 14.1's earlier rule I banned. Owner's call; flagged, not changed.
    const val TAGLINE = "one app, your number, works anywhere you have data"
    const val SOFTWARE_TITLE = "Phone Link · $17.99/yr"
    // "A year of updates" became "Updates while active" (Owner 6:35 PM monthly plan; flagged to Owner/14.1).
    val FEATURES = listOf("Phone Link 3-step link", "Move my number guides", "Offline unlock key", "Updates while active")
    const val NO_MINUTES = "Minutes and texts: none included in Phone Link"
    const val INTL_TITLE = "Itemized (international)"
    // Owner 6:42 PM "What it costs" table. Sources (read Dec 1, 2026):
    //  Phone Link prices: Owner 6:35 PM / 6:40 PM ($2.00/mo, Owner 6:45 PM; $17.99/yr; 1 - 17.99/24.00 = 25% saved; $2.00 + $4.99 = $6.99/mo).
    //  JMP $4.99/mo, unlimited SMS/MMS "including international messages", "$1.0440 of calling credit": https://jmp.chat/pricing
    //  US/Canada (+1) rate "$0.0087" per minute: https://jmp.chat/pricing  -> 1.0440/0.0087 = 120 min; $1 -> 114 min; $5 -> 574 min.
    //  120 minutes US/Canada per calendar month: https://jmp.chat/faq ("calling credit equivalent to 120 minutes").
    //  No 911: https://jmp.chat/ ("does not provide 911, 112, 999 or other emergency services").
    internal fun money(cents: Int) = "$" + (cents / 100) + "." + (cents % 100).toString().padStart(2, '0')
    const val COSTS_TITLE = "What it costs"   // new for 14.1
    val COST_ROWS: List<Pair<String, String>> get() = listOf(   // new for 14.1
        "Phone Link" to "$2.00/mo (or $17.99/yr, save $SAVE_YEARLY_PERCENT%)",
        "JMP number" to "$4.99/mo, paid to JMP",
        "Total with JMP" to "${money(MONTH_CENTS + JMP_MONTH_CENTS)}/mo",
        "Minutes included" to "120/mo US/Canada",
        "Extra minutes" to "$0.0087/min",
        "Top-ups" to "$1 = 114 min, $5 = 574 min",
        "Texts and picture messages" to "Unlimited, including international",
        "911" to "Not available",
    )
    const val ROW_PHONE_LINK = "Phone Link"
    const val ROW_PHONE_LINK_PRICE = "$17.99/yr"
    const val ROW_JMP = "Number provider fee (JMP.chat), paid directly to JMP and not collected or kept by Archon"
    // JMP figures, all from https://jmp.chat/faq (read Dec 1, 2026, 5:45 PM):
    //  "JMP is $4.99 USD / month ... for unlimited incoming and outgoing text and picture messages, and calling credit equivalent to
    //   120 minutes of voice to the USA or Canada per calendar month."
    //  "$1USD would be about 115 minutes of calling within the US & Canada, or $5USD would be about 574 minutes" (overage allowance).
    // Owner 6:27 PM: no "about"; exact figures from JMP's rate card, https://jmp.chat/pricing (read Dec 1, 2026, 6:30 PM):
    //  "$4.99 / month ... includes $1.0440 of calling credit per calendar month"; Canada/USA prefix +1: "$0.0087" per minute.
    //  $1.0440 / $0.0087 = 120 minutes exactly. $1 / $0.0087 = 114.9 -> 114 full minutes. $5 / $0.0087 = 574.7 -> 574 full minutes.
    //  JMP's billing increment (per minute vs per second) is not stated: the 114 / 574 whole-minute figures are UNCONFIRMED.
    //  No 911: https://jmp.chat/ "it does not provide 911, 112, 999 or other emergency services".
    //  Rollover: not stated on jmp.chat (UNCONFIRMED), so ROLLOVER stays hidden.
    const val ROW_JMP_PRICE = "$4.99/mo"
    // https://jmp.chat/pricing: "includes unlimited in/out SMS and MMS, including international messages" (Dec 1, 2026)
    const val JMP_TEXTS = "Unlimited texts and picture messages, including international"
    const val JMP_MINUTES = "120 minutes US/Canada per month"
    const val JMP_TOPUPS = "Top-ups: $1 = 114 minutes, $5 = 574 minutes"
    const val JMP_RATE = "US/Canada calls: $0.0087/min"   // new for 14.1 (QA: split so the rate never wraps mid-word)
    const val ROLLOVER = "Unused minutes don't roll over"
    const val SHOW_ROLLOVER = false   // hidden until JMP confirms
    const val NO_911 = "No 911"
    const val CODES_MAY_FAIL = "Some verification codes may fail"
    const val GET_PHONE_LINK = "Get Phone Link"
    const val GET_NUMBER_JMP = "Get your number at JMP.chat"
    const val FOOTER = "Phone Link is software by KeyLine. Phone service is provided and billed by JMP.chat."

    /** Prices in cents for the checks. JMP's fee is shown, never collected: it is paid on JMP's page. (First-year total removed, Owner 6:27 PM.) */
    const val PHONE_LINK_CENTS = 1799
    const val JMP_MONTH_CENTS = 499
    /** JMP US/Canada rate in hundredths of a cent ($0.0087/min) and monthly credit ($1.0440), for the minute checks. */
    const val JMP_RATE_CENTI_CENTS = 87
    const val JMP_CREDIT_CENTI_CENTS = 10440

    /** Every new string, for the 14.1 list and the copy test. */
    val NEW_STRINGS: List<String> = listOf(
        MONTHLY_TITLE, PLAN_1M, SAVE_YEARLY, NEW_RENEW, ROW_PHONE_LINK_PRICE_MONTH, COSTS_TITLE,
        NEW_HAVE_KEY, NEW_KEY_LABEL, NEW_UNLOCK, NEW_KEY_BAD, NEW_KEY_ENDED, NEW_TEST_MODE, NEW_COMING_SOON, NEW_MOVE_BUTTON, NEW_AD_FREE,
        MOVE_INTRO, MOVE_WHERE, MOVE_KEEP, MOVE_AFTER, MOVE_TEXTNOW, MOVE_GOOGLE_VOICE, MOVE_CARRIER, MOVE_OTHER, MOVE_SIGN_UP, MOVE_LNP, MOVE_TIME,
        MOVE_BANKS, MOVE_PRIVATE, OPEN_TEXTNOW_HELP, OPEN_GOOGLE_VOICE, "TextNow", "Google Voice", "Mobile carrier", FROM_OTHER,
        TAGLINE, SOFTWARE_TITLE, NO_MINUTES, INTL_TITLE, ROW_PHONE_LINK, ROW_PHONE_LINK_PRICE, ROW_JMP, ROW_JMP_PRICE, JMP_TEXTS,
        JMP_MINUTES, JMP_TOPUPS, JMP_RATE, ROLLOVER, NO_911, CODES_MAY_FAIL, GET_PHONE_LINK, GET_NUMBER_JMP, FOOTER,
    ) + FEATURES + COST_ROWS.flatMap { listOf(it.first, it.second) }

    /** All customer-visible Phone Link strings (approved + new). */
    val ALL: List<String> get() = listOf(
        DISCLOSE_JMP, NO_PHONE_SERVICE, NOT_AFFILIATED, PERSONAL_USE, EMERGENCY, CODES, SETUP_TITLE, SETUP_INTRO, STEP1_TITLE, STEP1_SUB,
        STEP2_TITLE, STEP2_SUB, STEP3_TITLE, STEP3_SUB, GO_JMP, SOFTWARE_NOTE, CHECKOUT_TITLE, CHECKOUT_SUB, PLAN_1Y, PAY_1Y, TERMS_LINE,
        THANKS, receipt("2027-12-01", "PL-0000-0000-0000"), activeUntil("2027-12-01"), MOVE_TITLE,
    ) + NEW_STRINGS
}

/** Chip order (Owner, 6:24 PM): Mobile carrier (default), Google Voice, TextNow, Other. */
enum class MoveFrom(val label: String) { CARRIER("Mobile carrier"), GOOGLE_VOICE("Google Voice"), TEXTNOW("TextNow"), OTHER(PhoneLinkCopy.FROM_OTHER);
    companion object { val DEFAULT = CARRIER } }

/** The guided steps for moving a number into JMP. No form: KeyLine never collects the account number or PIN. */
object MoveNumberGuide {
    fun getDetailsStep(from: MoveFrom): String = when (from) {
        MoveFrom.TEXTNOW -> PhoneLinkCopy.MOVE_TEXTNOW
        MoveFrom.GOOGLE_VOICE -> PhoneLinkCopy.MOVE_GOOGLE_VOICE
        MoveFrom.CARRIER -> PhoneLinkCopy.MOVE_CARRIER
        MoveFrom.OTHER -> PhoneLinkCopy.MOVE_OTHER
    }
    fun helpLink(from: MoveFrom): Pair<String, String>? = when (from) {
        MoveFrom.TEXTNOW -> PhoneLinkCopy.OPEN_TEXTNOW_HELP to PhoneLinkCopy.TEXTNOW_HELP_URL
        MoveFrom.GOOGLE_VOICE -> PhoneLinkCopy.OPEN_GOOGLE_VOICE to PhoneLinkCopy.GOOGLE_VOICE_SETTINGS_URL
        MoveFrom.CARRIER, MoveFrom.OTHER -> null
    }
    /** Ordered steps: keep the old line, get the details, sign up with JMP, lnp, wait. */
    fun steps(from: MoveFrom): List<String> = listOf(
        PhoneLinkCopy.MOVE_KEEP, getDetailsStep(from), PhoneLinkCopy.MOVE_SIGN_UP, PhoneLinkCopy.MOVE_LNP, PhoneLinkCopy.MOVE_TIME,
    )
}

/**
 * Which Payment Link a build may open.
 * - Debug builds: the Stripe TEST link, with the "Test mode: no real charge." note.
 * - Release builds: never the test link and never the test-mode note. Live sales stay off (no Pay button) until BOTH a live link is set
 *   AND JMP sign-in (step 3) is built. Legal gate (14.1, Dec 1, 2026): no live Phone Link sales while step 3 still says "Coming soon".
 */
object PhoneLinkPayment {
    /** Live Payment Links: unset until Owner's go and the Stripe company switch. */
    val LIVE_PAY_URL: String? = null
    val LIVE_PAY_URL_MONTHLY: String? = null
    /** JMP sign-in (Set up Phone Link, step 3). False = step 3 shows "Coming soon". */
    const val SIGN_IN_BUILT = false

    fun isTestLink(url: String?) = url != null && url.contains("/test_")
    fun isLiveLink(url: String?) = url != null && url.startsWith("https://buy.stripe.com/") && !isTestLink(url)

    /** The link the Pay button opens, or null for no Pay button. */
    fun payUrl(release: Boolean, liveUrl: String? = LIVE_PAY_URL, signInBuilt: Boolean = SIGN_IN_BUILT): String? =
        if (!release) PhoneLinkCopy.PAY_URL_TEST else liveUrl?.takeIf { isLiveLink(it) && signInBuilt }
    /** Same gate per plan: debug opens the plan's TEST link; release needs that plan's live link AND step 3. */
    fun payUrlFor(plan: PhoneLinkLicense.Plan, release: Boolean, signInBuilt: Boolean = SIGN_IN_BUILT): String? = when (plan) {
        PhoneLinkLicense.Plan.MONTHLY -> if (!release) PhoneLinkCopy.PAY_URL_TEST_MONTHLY else LIVE_PAY_URL_MONTHLY?.takeIf { isLiveLink(it) && signInBuilt }
        PhoneLinkLicense.Plan.ONE_YEAR -> payUrl(release, LIVE_PAY_URL, signInBuilt)
    }

    fun showTestModeNote(release: Boolean, url: String?) = !release && isTestLink(url)
}

/**
 * US one-price path (number included in one charge, via Gigs or Reach). OFF by default and never shown until a written quote
 * arrives and Owner says go. The price is a placeholder, not a real price.
 */
object UsOnePricePath {
    const val ENABLED = false
    const val PRICE_PLACEHOLDER = "PRICE_PENDING_QUOTE"
    const val TITLE = "US: one price, number included"
}
