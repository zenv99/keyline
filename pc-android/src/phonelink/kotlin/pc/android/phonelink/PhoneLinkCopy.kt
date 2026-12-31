package pc.android.phonelink

/**
 * Phone Link (JMP) copy. "A" = 14.1-approved (STRINGS-FOR-14.1-JMP.md v2, Dec 1, 2026), used verbatim.
 * "NEW" = added in feat/phone-link-jmp, waiting on 14.1. Banned anywhere: the banned phrases and promises,
 * anything implying 911 works or that the line works for bank or verification codes.
 */
object PhoneLinkCopy {
    // 2.2.52: second line (an extra line on the existing JMP balance).
    const val EXTRA_LINE_NOTE = "Extra number on your JMP account. $2.45/mo. No extra KeyLine fee."
    const val EXTRA_LINE_CODE_FILLED = "Your extra line code is filled in."
    const val EXTRA_LINE_CODE_MISSING = "Couldn't get your JMP code. Try again."
    const val EXTRA_LINE_USE_BALANCE = "Use JMP balance"
    const val EXTRA_LINE_CODE_NONE = "Couldn't get your extra line code. You can continue as usual."
    // ---- Prices and links (test mode until Owner's go) ----
    const val PRICE = "$17.99"   // yearly; Owner 6:40 PM (was $9.99)
    /** Stripe sandbox Payment Link (TEST mode, no real money): plink_1UhmxVDWcPAzsZef5I2p0myB, price_1UhmxQDWcPAzsZefSP276Krs. */
    // Debug/test builds only. A release build never uses it: see PhoneLinkPayment.
    // Owner 6:40 PM: yearly is $17.99, one payment. TEST price price_1UhoV1DWcPAzsZefoF9aYyzr, Payment Link plink_1UhoV8DWcPAzsZefLvWAKfkR.
    // The old $9.99 TEST link (plink_1UhmxVDWcPAzsZef5I2p0myB) is left unused and is no longer in the app.
    // Owner 6:45 PM: monthly $2.00, Stripe TEST recurring price price_1UhoZSDWcPAzsZefnwm7NTxk, Payment Link plink_1UhoZWDWcPAzsZef67np5sGk.
    // Old $1.99 TEST link (plink_1UhoQXDWcPAzsZefv1sqahv1) is left unused.
    const val PRICE_MONTH = "$2.00"
    const val MONTH_CENTS = 200
    /** "Save 25%": 1 - 17.99 / (12 x 2.00 = 24.00) = 25.0%, computed from the two real prices. */
    val SAVE_YEARLY_PERCENT: Int get() = Math.round((1.0 - PHONE_LINK_CENTS.toDouble() / (12 * MONTH_CENTS)) * 100).toInt()
    val SAVE_YEARLY: String get() = "Save $SAVE_YEARLY_PERCENT%"      // new for 14.1 (Owner 6:40 PM: "Save 25%")
    const val MONTHLY_TITLE = "Phone Link · $2.00/mo"                       // new for 14.1
    const val PLAN_1M = "1 month · $2.00 · Renews monthly until you cancel."   // new for 14.1
    const val NEW_RENEW = "To renew, pay again and enter the new code."     // unlock codes (Dec 16, 2026)
    // Unlock codes (owner, Dec 16, 2026 10:28 AM: option 2). Short copy.
    const val CODE_LABEL = "Unlock code"
    const val CODE_UNLOCK = "Unlock"
    const val CODE_BAD = "Code not valid."
    const val CODE_EXPIRED = "Code expired."
    const val CODE_IS_PLUS = "That's a different KeyLine code. Enter your My Number unlock code here."

    fun codeError(r: PhoneLinkLicense.Result): String? = when (r) {
        is PhoneLinkLicense.Result.Valid -> null
        is PhoneLinkLicense.Result.Expired -> CODE_EXPIRED
        is PhoneLinkLicense.Result.Invalid -> if (r.reason == PhoneLinkLicense.REASON_PLUS_KEY) CODE_IS_PLUS else CODE_BAD
    }
    const val PAY_NOTE = "Paid? Enter your code."
    // Short "No 911" notice, shown on every Phone Link screen.
    const val NO_911_NOTICE = "Can't call 911 here — for emergencies, dial 911 using your phone's regular dialer. Neither KeyLine nor JMP supports 911."
    /** 2.2.24: compact 1-line 911 notice; full disclosure remains under Details. */
    const val NO_911_SHORT = "No 911 — use your phone's dialer for emergencies."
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
    /** 2.2.32: title once at least one real phone number is active. */
    const val PHONE_LINK_TITLE = "Phone Link"
    /** 2.2.32: clear action on an active line row. */
    const val TEXTS_AND_CALLS = "Texts & calls"
    /** 2.2.32: shown instead of a fake sent text or call when the line has no phone number yet. */
    const val NEED_NUMBER = "Pick a phone number first."
    const val NO_NUMBER_YET = "No number yet"   // 2.2.39
    const val PICK_NUMBER = "Pick a number"
    /** 2.2.32: line title when JMP confirmed a number but it isn't known yet. */
    const val PHONE_LINE = "Phone line"
    const val LINE_SETTINGS = "Line settings"
    /** 2.2.32 HOSS B2: confirmation before setup "Sign out" removes a pending sign-in. */
    const val SIGN_OUT_PENDING_ASK = "Remove this sign-in from this phone?"
    const val CANCEL = "Cancel"
    const val SETUP_INTRO = "Call and text regular phones."
    // 2.2.52: setup order flipped. Step 1 is now Get a number, Step 2 is Connect Phone Link.
    const val STEP1_TITLE = "Get a number"
    const val SETUP_NEW_NUMBER = "Get a new number"
    const val SETUP_BRING_NUMBER = "Bring a number you have"
    const val SETUP_BRING_NUMBER_SUB = "Move it from another carrier"
    const val STEP1_SUB = "New or moved. " + GetNumberCosts.JMP_MONTHLY + ", paid to JMP."
    const val STEP2_TITLE = "Connect Phone Link"
    const val STEP2_SUB = "Brings the phone number into KeyLine's easy-to-use app. From $2.00/mo."
    /** 2.2.52: short benefits list on Step 2 (Connect Phone Link) and the Phone Link upgrade page. */
    val CONNECT_BENEFITS: List<String> = listOf(
        "All-in-one app: calls, texts, voicemails, and private chats in one clean inbox",
        "Number Lock: protects the phone number from SIM-swap and unauthorized transfers",
        "Multiple lines, one unlock: add extra numbers ($2.45/mo each) with no extra KeyLine fee",
        "Move or pick a number: bring an existing US/Canada number or get a new one",
        "Unlimited international texts + voicemail transcripts",
        "Private on-device backups: contacts and lines stay on your device",
    )
    const val ALREADY_HAVE_JMP = "Already have a JMP account? Sign in"
    const val ACTIVE_NUMBERS = "Phone numbers"
    const val ADD_ANOTHER_NUMBER = "Add a number"
    const val LINE_TAP_HINT = "Tap a number to open texts and calls."
    const val STEP3_TITLE = "Already have a JMP account? Sign in here"
    const val STEP3_SUB = "Only if you already have a JMP account from before. New users can skip this step."
    const val GO_JMP = "Go to jmp.chat"
    const val SOFTWARE_NOTE = "Phone Link is KeyLine software. KeyLine gets nothing from JMP."
    /** 2.2.22 vc458: the one fine-print line at the bottom of Set up Phone Link. */
    const val SETUP_FINE_PRINT = "Calls and texts to regular phones are not end-to-end encrypted. Some services don't accept internet numbers for verification codes. Personal use only. KeyLine is not affiliated with JMP (MBOA Technology Co-operative)."

    // ---- D. Checkout (A) ----
    const val CHECKOUT_TITLE = "Phone Link upgrade"
    const val CHECKOUT_SUB = "KeyLine software only. No phone service included."
    const val PLAN_1Y = "1 year · $17.99 · One payment · doesn't renew automatically."
    const val PAY_1Y = "Pay $17.99 for 1 year of Phone Link"
    const val TERMS_LINE = "By paying, you agree to the KeyLine Terms, including the Phone Link terms. Refunds: within 14 days if unused, and for unused time if we stop offering Phone Link."
    const val THANKS = "Thank you for supporting KeyLine."
    fun unlockedUntil(date: String) = "Phone Link unlocked until $date. KeyLine software only. Phone service is provided and billed separately by JMP."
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
    const val MOVE_INTRO = "Move a US or Canadian number to JMP."
    const val MOVE_WHERE = "Where is it now?"
    const val MOVE_KEEP = "Keep the old line active until the move is done. Don't cancel it."
    // TextNow: "to port out, contact our live chat support ... to receive your account information"
    // (https://www.textnow.com/blog/textnow-101-porting, "Can I port my number out of TextNow?", read Dec 1, 2026).
    const val MOVE_TEXTNOW = "Ask TextNow support for the account number and transfer PIN, and whether the number can be moved."
    // Path, fee and PIN from https://support.google.com/voice/answer/1065667 ("Port your Google Voice number out to another carrier",
    // read Dec 1, 2026): Settings > "Account" > Unlock; "it costs $3 USD" (no charge if the number was ported in); account number =
    // the 10-digit Google Voice number; PIN = "the PIN you use to access your Google Voice voicemail".
    const val MOVE_GOOGLE_VOICE = "Google Voice: unlock it in Settings (Google charges $3). Account = the number, PIN = voicemail PIN."
    /** Shared by all three sources, shown right under the "Keep the old line active" step (14.1, Dec 1, 2026). */
    const val MOVE_AFTER = "After the move, the number works with JMP, not with the old service."
    /** 2.2.35: shown under MOVE_AFTER on Move my number. */
    const val MOVE_REPLACES = "Moving a number replaces the starter number on this line. To keep both, add a second line (\$2.45/mo on JMP)."
    const val MOVE_CARRIER = "Get the account number and transfer PIN from the carrier's app, website or support."
    const val MOVE_OTHER = "Ask your provider for the account number and transfer PIN, and whether the number can be moved."   // new for 14.1 (Owner 6:24 PM, "Other")
    const val FROM_OTHER = "Other"   // new for 14.1
    const val MOVE_SIGN_UP = "Sign up with JMP."
    // JMP FAQ: "submit your port request using the lnp command in your account settings" (https://jmp.chat/faq#existing), and the
    // account settings are the cheogram.com bot: "cheogram.com ... can be used to view and change a number of settings for your JMP
    // account" (https://jmp.chat/faq#bot). jmp.chat home: port in "after signing up with a temporary number". Read Dec 1, 2026.
    const val MOVE_LNP = "Tap Start the move and fill in JMP's form."
    // "The process normally takes 1-2 weeks, depending on the number being ported in." https://jmp.chat/faq#existing (Dec 1, 2026)
    const val MOVE_TIME = "JMP says a move usually takes 1–2 weeks."
    const val MOVE_BANKS = "Banks may stop sending codes to it. Check with them first."
    // TODO(14.1): once JMP sign-in (step 3) exists, this must change to
    // "KeyLine stores the account number and PIN only on this phone and sends them only to JMP."
    const val MOVE_PRIVATE = "The account number and PIN go only to JMP. KeyLine doesn't keep them."
    const val OPEN_TEXTNOW_HELP = "Open TextNow help"
    const val OPEN_GOOGLE_VOICE = "Open Google Voice"

    // ---- Checkout v4: Owner's copy (Dec 1, 2026, 5:40 PM), used as given ----
    // Note for 14.1: TAGLINE and GET_NUMBER_JMP once contained a banned phrase, which 14.1's earlier rule I banned. Owner's call; flagged, not changed.
    const val TAGLINE = "one app, a phone line, works anywhere you have data"
    const val SOFTWARE_TITLE = "Phone Link · $17.99/yr"
    // "A year of updates" became "Updates while active" (Owner 6:35 PM monthly plan; flagged to Owner/14.1).
    val FEATURES = listOf("Phone Link 3-step link", "Move my number guides", "No account needed", "Updates while active")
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
        "JMP number" to GetNumberCosts.jmpMonthly() + ", paid to JMP",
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
    const val ROW_JMP_PRICE = GetNumberCosts.JMP_MONTHLY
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
    /** 2.2.24: Phone Link sales pitch copy. */
    const val UNLOCK_PHONE_LINK_CTA = "Unlock Phone Link · $2.00/mo"
    const val UNLOCK_PHONE_LINK_CTA_1Y = "Unlock Phone Link · $17.99/yr"
    const val PITCH_HEADLINE = "Why pay for a \"free\" number?"
    const val PITCH_SUB = "\"Free\" number apps aren't really free."
    val PITCH_BULLETS: List<String> = listOf(
        "No third-party ads. No ad trackers.",
        "Keeps going while paid. No daily check-ins.",
        "No weekly fee to keep it.",
        "Calls and texts, right inside KeyLine.",
        "No ID needed.",
    )
    const val PITCH_COL_FREE = "'Free' apps"
    const val PITCH_COL_PL = "Phone Link"
    val PITCH_TABLE_ROWS: List<Triple<String, String, String>> = listOf(
        Triple("Ads", "Ad-funded", "No third-party ads"),
        Triple("Keep the number", "Daily use or weekly fee", "While paid"),
        Triple("Weekly fees", "Can apply", "None"),
        Triple("Where", "Separate app", "Inside KeyLine"),
    )
    const val PITCH_TOTAL = "Total with JMP: $6.99/mo."
    const val GET_NUMBER_JMP = "Get a number at JMP.chat"
    const val FOOTER = "Phone Link is software by KeyLine. Phone service is provided and billed by JMP.chat."

    /** Prices in cents for the checks. JMP's fee is shown, never collected: it is paid on JMP's page. (First-year total removed, Owner 6:27 PM.) */
    const val PHONE_LINK_CENTS = 1799
    const val JMP_MONTH_CENTS = GetNumberCosts.JMP_MONTHLY_CENTS
    /** JMP US/Canada rate in hundredths of a cent ($0.0087/min) and monthly credit ($1.0440), for the minute checks. */
    const val JMP_RATE_CENTI_CENTS = 87
    const val JMP_CREDIT_CENTI_CENTS = 10440

    /** Every new string, for the 14.1 list and the copy test. */

    // ---- Built-in JMP (phase 1, Dec 16, 2026). Legal notices from 14.1 (jmp-inapp-forms-check-2026-12-16.md), exact text. ----
    const val JMP_PROVIDER = "Phone service is provided and billed separately by JMP (MBOA Technology Co-operative), under JMP's terms. KeyLine is only the app you use it from."
    const val JMP_CONSENT = "By continuing, you sign up with JMP under JMP's terms and privacy policy."
    const val JMP_NOT_E2E = "Calls and texts to regular phones are not end-to-end encrypted. Neither KeyLine nor JMP can call 911 — for emergencies, use your phone's regular dialer."
    const val UNLOCK_SOFTWARE_ONLY = "This unlock pays for KeyLine software only. Phone service is sold and billed separately by JMP."
    const val JMP_PRIVACY_URL = "https://jmp.chat/privacy"
    const val JMP_BY = "By JMP"
    const val JMP_TERMS_LINK = "JMP's terms"
    const val JMP_PRIVACY_LINK = "JMP's privacy policy"
    const val DETAILS = "Details"
    // ---- 2.2.18 (owner, Dec 17, 2026: "less words. more user friendly!"). Short copy. ----
    const val JMP_ONE_LINE = "Phone service by JMP, billed separately."
    const val DETAILS_LINK = "Details +"
    const val MY_NUMBER = "My Number"
    const val PICK_TITLE = "Pick a number"
    const val PICK_HINT = "Area code, city or digits"
    const val PICK_FROM = "From JMP's number list"
    const val PICK_SEARCHING = "Searching…"
    const val PICK_NONE = "No numbers found. Try another area code."
    const val PICK_ERROR = "Can't reach JMP. Try again."
    const val CONFIRM_TITLE = "Confirm"
    const val CONFIRM_GO = "Continue"
    const val CONFIRM_CHANGE = "Change number"
    const val PICK_GONE = "That number is no longer available. Pick another."
    const val DONE_READY = "Ready to use"
    const val DONE = "Done"
    // Contacts (owner OK, Dec 17, 2026 9:14 AM). On the phone only.
    const val CONTACTS_CHOOSE = "Choose contact"
    const val CONTACTS_SHOW_NAMES = "Show names"
    const val CONTACTS_STAY = "Private on your device only."
    const val CONTACTS_ASK_TITLE = "Show contact names?"
    const val CONTACTS_ASK_BODY = "Private on your device only. We never collect or upload your contacts."
    const val CONTACTS_ALLOW = "Allow"
    const val CONTACTS_NOT_NOW = "Not now"
    const val SIGNIN_JID = "Account ID"
    const val SIGNIN_PW = "Password"
    const val SIGNIN = "Sign in"
    const val SIGNIN_NOTE = "Saved encrypted on this phone."
    const val SIGNIN_BAD_JID = "Enter your account ID like name@server.com."
    const val ST_ONLINE = "Connected"
    const val ST_CONNECTING = "Connecting"
    const val ST_OFFLINE = "Reconnecting…"
    const val ST_BAD_LOGIN = "Sign-in failed. Check the account ID and password."
    const val ST_LOCKED = "Unlock Phone Link first."
    const val TEXTS = "Texts & calls"
    const val JMP_MENU = "Line settings"
    const val SIGN_OUT = "Sign out"
    const val GET_NUMBER = "Get a number"
    const val PORT_IN = "Move a number here"
    const val CALL_SETTINGS = "Call settings"
    const val ALL_COMMANDS = "All JMP commands"
    const val NEW_TEXT = "New text"
    const val NEW_TEXT_HINT = "Phone number"
    const val MSG_HINT = "Text message"
    const val SEND = "Send"
    const val NO_TEXTS = "No texts yet."
    const val BAD_NUMBER = "Enter a valid number."
    const val TEXT_SENDING = "Sending"
    const val TEXT_FAILED = "Not sent. Tap to try again."
    /** 2.2.32 HOSS B1: thread banner (not tappable; the failed message bubble is). */
    const val TEXT_FAILED_BANNER = "Some messages were not sent. Tap a message to try again."
    const val FORM_NEXT = "Next"
    const val FORM_DONE = "Done"
    const val FORM_BACK = "Back"
    const val FORM_CANCEL = "Cancel"
    const val FORM_CLOSE = "Close"
    const val FORM_OPEN_LINK = "Open JMP's page"
    const val FORM_REQUIRED = "Fill in the required fields."
    const val FORM_ERROR = "JMP didn't answer. Try again."
    const val FORM_CONNECTING = "Connecting…"
    const val FORM_OFFLINE = "Can't connect to JMP right now."
    const val FORM_TIMEOUT = "JMP timed out. Try again."
    fun formJmpError(condition: String?): String =
        if (condition.isNullOrBlank()) FORM_ERROR else "JMP couldn't finish. Try again."
    const val FORM_RETRY = "Try again"
    /** 2.2.38: a submit was lost or timed out, so JMP may already have it. Shown before a second send. */
    const val SEND_MAYBE_SENT = "JMP may already have this. Send again only if you're sure."
    const val PORT_NEEDS_LINE = "Get a temporary number first, then move."

    // 2.2.16 in-app sign-up (KeyLine makes the Jabber account; JMP's own forms do the rest).
    const val ONB_SUB = "Pick a number and pay JMP."
    const val ONB_WORKING = "Making your account…"
    const val ONB_SERVER = "Saved encrypted on this phone."
    const val ONB_BRING = "Bring my number"
    const val ONB_BRING_NOTE = "Temporary JMP number first. After 1–2 weeks, the moved number replaces it."
    const val ONB_HAVE_JABBER = "I already have a JMP account"
    const val ONB_TAKEN = "That name was taken. Tap again."
    const val ONB_REFUSED = "Couldn't set up. Try later."
    const val ONB_NEEDS_WEB = "Couldn't set up. Try later."
    const val ONB_RATE_LIMIT = "Busy. Try again later."
    const val ONB_OFFLINE = "No connection. Try again."
    const val ONB_SAVE_FAILED = "Couldn't save. Try again."
    const val ONB_UNKNOWN = "No answer from server. Try again."
    const val ONB_SHARE_LOG = "Share log"
    val ONB_STRINGS: List<String> get() = listOf(ONB_SUB, ONB_WORKING, ONB_SERVER, ONB_BRING, ONB_BRING_NOTE, ONB_HAVE_JABBER,
        ONB_TAKEN, ONB_REFUSED, ONB_NEEDS_WEB, ONB_RATE_LIMIT, ONB_OFFLINE, ONB_SAVE_FAILED, ONB_UNKNOWN, ONB_SHARE_LOG)
    fun onboardError(r: pc.android.phonelink.jmp.JmpSignupReason): String = when (r) {
        pc.android.phonelink.jmp.JmpSignupReason.TAKEN -> ONB_TAKEN
        pc.android.phonelink.jmp.JmpSignupReason.REFUSED -> ONB_REFUSED
        pc.android.phonelink.jmp.JmpSignupReason.NEEDS_WEB -> ONB_NEEDS_WEB
        pc.android.phonelink.jmp.JmpSignupReason.RATE_LIMIT -> ONB_RATE_LIMIT
        pc.android.phonelink.jmp.JmpSignupReason.OFFLINE -> ONB_OFFLINE
        pc.android.phonelink.jmp.JmpSignupReason.SAVE_FAILED -> ONB_SAVE_FAILED
        pc.android.phonelink.jmp.JmpSignupReason.UNKNOWN -> ONB_UNKNOWN
    }
    const val FORM_LOADING = "Loading…"
    const val PAY_ON_JMP = "Payment is on JMP's page, paid to JMP."

    // ---- Get a number, easy flow (owner, Dec 17, 2026: "jmp ease in our ui is imperative"). Short copy. ----
    const val GN_TITLE = "Get a number"
    const val GN_NUMBERS_BY = "Numbers by JMP"
    const val GN_COUNTRY = "Country"
    const val GN_AREA_CODE = "Area code"
    const val GN_SEARCH_HINT = "Area code or city"
    /** 2.2.21 / 2.2.30: live refine over the loaded number list. */
    const val GN_REFINE_HINT = "Filter"
    const val GN_STANDARD_ONLY = "Standard (" + GetNumberCosts.JMP_MONTHLY + ")"
    fun gnStandardOnly(extraLine: Boolean): String = "Standard (" + GetNumberCosts.jmpMonthly(extraLine) + ")"
    const val GN_PREFIX_ALL = "All"
    const val GN_SHOW_MORE = "Show more"
    const val GN_LOAD_MORE = "Load more numbers"
    const val GN_LOADING_MORE = "Loading\u2026"
    const val GN_MORE_ERR = "Couldn't load more."
    const val GN_NO_MORE = "No more numbers for this search."
    const val GN_NONE_HERE = "No matches. Try another search."
    const val GN_COSTS_TITLE = "Cost"
    const val GN_COST_KEYLINE = "KeyLine Phone Link"
    const val GN_COST_KEYLINE_NOTE = "Paid to KeyLine."
    const val GN_COST_JMP = "JMP phone line"
    const val GN_COST_JMP_NOTE = GetNumberCosts.JMP_MONTHLY + ", paid to JMP from the JMP balance."
    fun gnCostJmpNote(extraLine: Boolean): String = GetNumberCosts.jmpMonthly(extraLine) + ", paid to JMP from the JMP balance."
    const val GN_COST_DEPOSIT = "JMP deposit"
    const val GN_COST_DEPOSIT_NOTE = "Prepaid balance paid to JMP. No activation fee."
    const val GN_COST_COVERS = "Covers 4 months at " + GetNumberCosts.JMP_MONTHLY + ". $0.04 left on balance."
    const val GN_COST_PREMIUM_MID = " deposit + "
    const val GN_COST_PREMIUM_END = " premium number."
    /** 2.2.29: the whole JMP deal, short lines (facts from jmp.chat/faq and jmp.chat/pricing). */
    const val GN_DEAL_TITLE = "What JMP includes for " + GetNumberCosts.JMP_MONTHLY
    fun gnDealTitle(extraLine: Boolean): String = "What JMP includes for " + GetNumberCosts.jmpMonthly(extraLine)
    const val GN_DEAL_TEXTS = "• Unlimited SMS & MMS (texts + pictures)"
    const val GN_DEAL_MINUTES = "• ~120 voice minutes/mo, US & Canada"
    const val GN_DEAL_EXTRA = "• Extra minutes: ~$1 per ~115 min, off by default"
    const val GN_DEAL_VOICEMAIL = "• Voicemail: audio + text transcription"
    const val GN_DEAL_SIM = "• No SIM. Optional Number Lock (port-out PIN)."
    const val GN_DEAL_NO911 = "• No 911 or emergency calls"
    const val GN_DEAL_PORT = "• Move a number in later, free"
    const val GN_DEAL_KEYLINE = "KeyLine Phone Link is separate: $2/mo or $17.99/yr."
    // 2.2.33: three short lines (HOSS P1-3)
    const val GN_DEAL_SHORT_TEXTS = "Unlimited texts"
    const val GN_DEAL_SHORT_MINUTES = "~120 min/mo"
    const val GN_DEAL_SHORT_NO911 = "No 911"
    val GN_DEAL_LINES = listOf(GN_DEAL_SHORT_TEXTS, GN_DEAL_SHORT_MINUTES, GN_DEAL_SHORT_NO911)
    /** 2.2.31: Phone Link unlock screen conversion copy & visual preview labels. */
    const val UNLOCK_SOLVED = "Complex setup handled — built right into KeyLine."
    const val UNLOCK_PREVIEW_PICK_TITLE = "Pick a number"
    const val UNLOCK_PREVIEW_PICK_SUB = "Search US & Canada numbers"
    const val UNLOCK_PREVIEW_CALLS_TITLE = "Calls & texts in KeyLine"
    const val UNLOCK_PREVIEW_CALLS_SUB = "No extra app needed"
    const val UNLOCK_PREVIEW_LOCK_TITLE = "Number Lock"
    const val UNLOCK_PREVIEW_LOCK_SUB = "One-tap port-out PIN"
    fun unlockClaimCta(prettyNumber: String, extraLine: Boolean = false): String =
        ("Unlock to claim " + prettyNumber.trim()) + (if (extraLine) " · " + GetNumberCosts.jmpMonthly(true) else "")
    /** 2.2.31: JMP Refer a friend (XEP-0050 "referral codes"). */
    const val REFER_TITLE = "Refer a friend"
    const val REFER_SUB = "KeyLine is free. Get a phone number with my code and we both get a free month of phone service once you pay."
    const val REFER_BUTTON = "Get invite code"
    /** 2.2.33 HOSS: connecting states, timeout card, removal and settings copy. */
    const val CONNECTING_JMP = "Connecting to JMP…"
    const val SETTING_UP = "Setting up…"
    const val CANT_CONNECT_JMP = "Can't connect to JMP right now."
    const val OFFLINE_PHONE = "You're offline. Check your connection."
    const val BACK_TO_NUMBERS = "Back to numbers"
    const val CONNECTING_SHORT = "Connecting…"
    const val CALL_WAIT_CONNECTING = "Connecting… try again in a moment."
    const val CALL_AGAIN = "Call again"
    const val REMOVE_LINE = "Remove from this phone"
    const val REMOVE_LINE_Q = "Remove this line from this phone? Texts stay with JMP."
    const val REMOVE_PENDING = "Remove pending sign-in"
    const val CANCEL_ACCOUNT_Q = "Cancel this JMP account?"
    const val ACCOUNT_ID = "Account ID"
    const val CLOSE = "Close"
    const val SHARE_DOTS = "Share…"
    const val SIGNED_IN = "Signed in"
    const val CODE_NONE = "No code yet. Try again later."
    const val ADD_LINE_NEXT = "Sign in with this code on the other phone."
    /** 2.2.38: the one invite text (Copy invite and Share). Wording lives only here. Says nothing about Phone Link calls or texts being private. */
    /** 2.2.45: Zen-approved referral wording (Dec 27, 2026). No X link; says the app is free and gives the phone number price. */
    fun referShareText(code: String) = "Take back your privacy with KeyLine. The app is completely free.\n\n" +
        "- Private, encrypted chats and calls with other KeyLine users\n" +
        "- No email or phone number needed to sign up\n\n" +
        "If you want, you can get a new phone number or bring your existing one over for \$6.99 a month.\n\n" +
        "- Unlimited texts, including international\n" +
        "- Lock your phone number to help stop hackers from stealing it and your login codes\n\n" +
        "Use my code and we both get a free month of phone service once you pay.\n\n" +
        "Android only for now. Get it here: https://keyline.tech/invite#" + code + "\n" +
        "After you install, tap the link again and my code is filled in: " + code
    const val REMOVED_UNDO = "Removed."
    const val UNDO = "Undo"
    /** 2.2.33: Refer a friend, placed on the active Phone Link screen (not only in line settings). */
    const val REFER_HOME_BUTTON = "Refer a friend · get a free month"
    /** 2.2.38: Setup row for a saved, unfinished number order (a working line opens on Texts, so the order is reached from here). */
    const val ORDER_TITLE = "Order in progress"
    const val ORDER_DONE_TITLE = "Order finished"
    const val ORDER_CONTINUE = "Continue"
    const val ORDER_FINISH = "Finish"
    /** 2.2.33: invite from a Phone Link text thread to free KeyLine calls. Opens the share sheet; never sends a text. */
    const val INVITE_KEYLINE = "Invite to KeyLine"
    const val INVITE_KEYLINE_TEXT = "Chat free on KeyLine: https://keyline.tech"
    /** 2.2.31: JMP Additional line / Subaccount (XEP-0050 "subaccount", $2.45/mo USD). */
    const val ADD_LINE_TITLE = "Add a 2nd line"
    const val ADD_LINE_SUB = "$2.45/mo from your JMP balance."
    const val ADD_LINE_BUTTON = "Add line"
    /** 2.2.31: Shared Phone Link line (business / team line inside KeyLine). */
    const val SHARE_LINE_TITLE = "Share this line"
    const val SHARE_LINE_SUB = "Let a teammate use this line."
    const val SHARE_LINE_WARN = "Full access: anyone with this code can lock you out. Share only with someone you fully trust."
    const val SHARE_LINE_COPY = "Copy share code"
    const val SHARE_LINE_SEND = "Share…"
    const val SHARE_LINE_COPIED = "Share code copied."
    const val STOP_SHARING = "Stop sharing"
    const val STOP_SHARING_Q = "This ends the old code. A phone that is online now may stay on a little while. You can share again with a new code."
    const val STOP_SHARING_Q_UNKNOWN = "If someone else shared this line with you, this will lock them out."
    const val STOP_SHARING_BUSY = "Stopping…"
    const val STOP_SHARING_DONE = "Old code stopped."
    const val STOP_SHARING_OFFLINE = "No connection. Try again."
    const val STOP_SHARING_REFUSED = "This server won't allow it."
    const val STOP_SHARING_UNCHANGED = "Nothing changed. Try again."
    const val STOP_SHARING_PENDING = "Not finished. Keep KeyLine open, then tap Stop sharing again."
    const val JOIN_SHARED_LINE = "Join a shared line"
    const val JOIN_SHARED_HINT = "Paste the code."
    const val JOIN_SHARED_LABEL = "Shared line code"
    const val JOIN_SHARED_BUTTON = "Join line"
    const val JOIN_SHARED_BAD = "That shared line code isn't valid."
    const val JOIN_SHARED_ADDED = "Shared line added."
    const val JOIN_SHARED_REVIEW_TITLE = "Check this shared line"
    const val JOIN_SHARED_REVIEW_JID = "Account"
    const val JOIN_SHARED_REVIEW_SERVER = "Server"
    const val JOIN_SHARED_REVIEW_NUMBER = "Number"
    const val JOIN_SHARED_REVIEW_LABEL = "Label"
    const val JOIN_SHARED_CONFIRM = "Confirm join"
    const val JOIN_SHARED_REPLACE = "Replace saved sign-in"
    const val JOIN_SHARED_CANCEL = "Cancel"
    const val JOIN_SHARED_EXISTS = "This line is already saved on this phone. Its sign-in was not changed."
    const val JOIN_SHARED_NOT_REPLACED = "Not replaced. The saved sign-in was kept."
    const val JOIN_SHARED_NOT_CHECKED = "Couldn't check yet. KeyLine will keep trying."
    const val JOIN_SHARED_SAME = "Already saved. Nothing changed."
    const val JOIN_SHARED_CHECKING = "Checking…"
    fun joinSharedForeign(domain: String) = "Warning: this line uses an unknown server ($domain)."
    fun joinSharedForeignCheck(domain: String) = "I trust the server $domain"
    @Suppress("UNUSED_PARAMETER") fun joinSharedReplace(jid: String) = "Replace the saved sign-in for this line?"
    /** 2.2.30 / 2.2.31: Number Lock (JMP port-out PIN) in Phone Link settings. */
    const val NUMLOCK_TITLE = "Number Lock"
    const val NUMLOCK_SUB_OFF = "Protect against SIM-swap & port-outs with a random PIN."
    const val NUMLOCK_SUB_ON = "Locked. Port-out transfers need your PIN."
    const val NUMLOCK_WORKING = "Setting Number Lock on JMP…"
    const val NUMLOCK_SHOW = "Show"
    const val NUMLOCK_HIDE = "Hide"
    const val NUMLOCK_COPY = "Copy"
    const val NUMLOCK_COPIED = "Copied."
    const val NUMLOCK_ROTATE = "New PIN"
    /** 2.2.30 HOSS N-L2: JMP accepted the PIN but saving it on this phone failed. */
    const val NUMLOCK_SAVE_FAILED = "Locked on JMP, but not saved on this phone. Copy the PIN now."
    const val NUMLOCK_CANNOT_CLEAR = "JMP keeps Number Lock on once set. To port out later, use the PIN above."
    const val GN_CONTINUE = "Continue"
    const val GN_DIRECT = "Or get one straight from JMP"
    const val GN_PAY_KEYLINE_TITLE = "Pay KeyLine"
    const val GN_PAY_KEYLINE_GO_1M = "Pay KeyLine $2"
    const val GN_PAY_KEYLINE_GO_1Y = "Pay KeyLine $17.99"
    const val GN_PAY_KEYLINE_WAIT = "Pay, then tap Open KeyLine."
    const val GN_PAY_KEYLINE_AGAIN = "Open payment again"
    const val GN_HAVE_CODE = "Have a code?"
    const val GN_UNLOCKED = "Unlocked"
    const val GN_SOFTWARE_ONLY = "KeyLine software only."
    const val GN_JMP_WORKING = "Setting up with JMP…"
    const val GN_Q_PAY_HOW = "How will you pay JMP?"
    const val GN_Q_CURRENCY = "Pay JMP in"
    const val GN_Q_CODE = "Referral code?"
    const val GN_Q_NUMBER = "Phone number"
    const val GN_SKIP = "Skip"
    const val GN_YES = "Yes"
    const val GN_NO = "No"
    const val GN_PAY_JMP_TITLE = "Pay JMP"
    const val GN_PAY_JMP_GO = "Pay JMP"
    const val GN_PAY_JMP_PAID = "I've paid"
    const val GN_PAY_JMP_AGAIN = "Open JMP's page again"
    /** 2.2.35: "Other ways to pay" helper on Pay JMP. */
    const val GN_PAY_JMP_OTHER_NOTE = "JMP also takes Bitcoin, Interac e-Transfer (Canada), or mail-in payment."
    const val GN_PAY_JMP_OTHER_BTN = "Other ways to pay"
    /** 2.2.38: shown near the card payment step only (JMP's card page template: "Charges will come from MBOA or Soprani.ca Telecom"). */
    const val CARD_CHARGES_NOTE = "Card charges show as MBOA or Soprani.ca."
    /** 2.2.38: tabs across the top of the Phone Link page. */
    const val TAB_CALLS = "Calls"
    const val TAB_TEXTS = "Texts"
    const val TAB_SETUP = "Setup"
    const val SEARCH_HINT = "Search or enter a number"
    const val FROM_LINE = "From"
    const val NOT_PRIVATE_SHORT = "Calls and texts to regular phones are not private."
    const val RECENT = "Recent"
    const val NO_CALLS = "No calls yet."
    const val CALL_INCOMING_WORD = "Incoming"
    const val CALL_OUTGOING_WORD = "Outgoing"
    const val CALL_MISSED_WORD = "Missed"
    const val TEXT_PREFIX = "Text"
    // 2.2.39 contact lookup on Calls and Texts.
    const val CONTACTS = "Contacts"
    const val SHOW_CONTACTS = "Show contacts"
    const val NO_CONTACTS_SHOWN = "No contacts shown."
    const val NO_MATCHES = "No matches."
    const val NEW_LOOKUP = "Contacts"
    const val TEXT_ACTION = "Text"
    const val CALL_ACTION = "Call"
    const val NUM_EMERGENCY = "No 911 here. Use your phone's dialer."
    const val NUM_SHORT_CODE = "Short codes don't work here."
    const val NUM_EXTENSION = "Extensions don't work here."
    const val NUM_NO_COUNTRY = "Add the country code, like +44."
    val LOOKUP_STRINGS: List<String> = listOf(CONTACTS, SHOW_CONTACTS, NO_CONTACTS_SHOWN, NO_MATCHES, NEW_LOOKUP, TEXT_ACTION, CALL_ACTION,
        NUM_EMERGENCY, NUM_SHORT_CODE, NUM_EXTENSION, NUM_NO_COUNTRY)
    val TABS_STRINGS: List<String> = listOf(CARD_CHARGES_NOTE, TAB_CALLS, TAB_TEXTS, TAB_SETUP, SEARCH_HINT, FROM_LINE, NOT_PRIVATE_SHORT, RECENT, NO_CALLS, CALL_INCOMING_WORD, CALL_OUTGOING_WORD, CALL_MISSED_WORD, TEXT_PREFIX)
    const val GN_PAY_JMP_NOTE = "On JMP's page. KeyLine never sees your card."
    const val GN_TEXT = "Send a text"
    const val GN_CALL = "Call"
    const val GN_OUT_LIMIT = "JMP may hold outgoing texts until someone texts you."
    const val GN_TRY_AGAIN = "Try again"
    const val GN_ERR_OFFLINE = "Can't reach JMP. Try again."
    const val GN_FUP_NOTE = "Continuing agrees to JMP's Fair Usage Policy."
    const val GN_HELD_NOTE = "JMP keeps it up to 30 days. Picking another number will not replace it."
    const val GN_ERR_TAKEN = "That number is no longer available. Pick another."
    const val REG_PICK_GONE = "That number is no longer available. Pick another."
    const val REG_CLEAR_SAVED = "Clear saved details"
    const val REG_NAME_NOTE = "Any name. Use an email that works."
    const val GN_ERR_SETUP = "Setup with JMP didn't finish."
    const val GN_ERR_NOT_PAID = "JMP hasn't seen your payment yet."
    const val GN_ERR_CODE = "That unlock link didn't work. Paste the code instead."
    const val GN_FROM_JMP_NOTE = "Phone service by JMP, billed separately. Not affiliated with JMP."
    const val GN_SAVED_NUMBERS = "Saved"
    const val GN_STAR_ADD = "Save number"
    const val GN_STAR_REMOVE = "Remove saved number"
    const val MOVE_START = "Start the move"
    const val MOVE_SIGNIN_FIRST = "Sign in at step 3 first."

    // JMP calls (2.2.15 phase 2). JMP named on every call screen ("By JMP"), No 911 always shown.
    const val CALL = "Call"
    const val CALL_TITLE = "Phone Link call"
    const val CALL_CALLING = "Calling…"
    const val CALL_RINGING = "Ringing…"
    const val CALL_INCOMING = "Incoming call"
    const val CALL_CONNECTING = "Connecting…"
    const val CALL_ENDED = "Call ended"
    const val CALL_FAILED = "Call failed"
    const val CALL_ANSWER = "Answer"
    const val CALL_DECLINE = "Decline"
    const val CALL_HANG_UP = "Hang up"
    const val CALL_MUTE = "Mute"
    const val CALL_SPEAKER = "Speaker"
    const val CALL_KEYPAD = "Keypad"
    const val CALL_CLOSE = "Close"
    const val CALL_MIC_OFF = "Microphone permission is off. Allow it for KeyLine in Settings to make calls."
    const val CALL_OFFLINE = "Can't connect. Try again."

    // --- 2.2.38 round 2 copy ---
    /** JMP refused a text because this line is new: it must first get one text from a person. */
    const val TEXT_BLOCKED_NEW = "JMP won't send yet. This line must first get one text from a person's normal phone. Then try again."
    const val TEXT_BLOCKED_LIMIT = "JMP stopped this text. Try again later, or text JMP support."
    const val TEXT_BLOCKED_EXPIRED = "JMP says this line has expired. Top up, then try again."
    const val TEXT_BLOCKED_OTHER = "JMP says:"
    const val TEXT_SENT = "Sent"
    const val TEXT_DELIVERED = "Delivered"
    const val MEDIA_PHOTO = "Photo"
    const val MEDIA_VOICE = "Voice message"
    const val MEDIA_FILE = "File"
    const val MEDIA_PLAY = "Play"
    const val MEDIA_SAVED = "Saved."
    const val SAVE_MEDIA = "Save"
    const val SHARE_MEDIA = "Share"
    const val ATTACH_PHOTO = "Add photo"
    const val VOICE_RECORD = "Voice message"
    const val VOICE_STOP = "Stop"
    const val VOICE_SEND = "Send"
    const val VOICE_CANCEL = "Cancel"
    const val VOICE_FAILED = "Couldn't record audio."
    const val VOICE_HOLD_HINT = "Hold to record"
    const val VOICE_SLIDE_CANCEL = "Slide to cancel"
    const val VOICEMAIL_LABEL = "Voicemail"
    const val VOICEMAIL_TRANSCRIPT = "Transcript"
    const val LOAD_MEDIA_PROMPT = "Tap to load (site sees connection)"
    const val TAP_TO_LOAD_TRUSTED = "Tap to load"
    const val LOADING_MEDIA = "Loading..."
    const val GROUP_READ_ONLY = "Group texts can't be replied to yet."
    const val FAIL_UPLOAD_UNSUPPORTED = "Server doesn't support sending media."
    const val FAIL_MEDIA_TOO_LARGE = "File is too large to send."
    const val FAIL_UPLOAD_FAILED = "Upload failed. Tap to try again."

    fun blockedText(r: pc.android.phonelink.jmp.JmpSendFail.Reason): String = when (r.kind) {
        pc.android.phonelink.jmp.JmpSendFail.Kind.NEW_NUMBER -> TEXT_BLOCKED_NEW
        pc.android.phonelink.jmp.JmpSendFail.Kind.LIMIT -> TEXT_BLOCKED_LIMIT
        pc.android.phonelink.jmp.JmpSendFail.Kind.EXPIRED -> TEXT_BLOCKED_EXPIRED
        pc.android.phonelink.jmp.JmpSendFail.Kind.UPLOAD_UNSUPPORTED -> FAIL_UPLOAD_UNSUPPORTED
        pc.android.phonelink.jmp.JmpSendFail.Kind.MEDIA_TOO_LARGE -> FAIL_MEDIA_TOO_LARGE
        pc.android.phonelink.jmp.JmpSendFail.Kind.UPLOAD_FAILED -> r.jmpText ?: FAIL_UPLOAD_FAILED
        pc.android.phonelink.jmp.JmpSendFail.Kind.OTHER -> r.jmpText?.let { "$TEXT_BLOCKED_OTHER $it" } ?: TEXT_FAILED_BANNER
    }
    const val REFER_COPY_INVITE = "Copy invite"
    const val REFER_SHARE = "Share"
    const val REFER_ONE_TIME = "Single-use codes"
    /** A new line has to get one text from a person before JMP lets it text or add a line. */
    const val CODE_NEW_LINE_STEP = "First get one text from a person's normal phone on this line."
    const val GN_CODE_OWNER_NOTE = "KeyLine's owner also gets credit."
    const val GN_CODE_REMOVE = "Remove code"
    const val GN_INVITE_FIRST = "Invite friends first"
    const val GN_INVITE_FIRST_NOTE = "Invite a friend, get a month free after they pay."
    /** 2.2.38 Move a number here: two choices before any JMP form. Nothing goes to JMP until the choice and the form. */
    const val MOVE_KEEP_BOTH = "Keep both"
    const val MOVE_KEEP_BOTH_SUB = "Adds a second line, \$2.45/month."
    const val MOVE_REPLACE = "Replace this number"
    const val MOVE_REPLACE_SUB = "Takes 1–2 weeks."
    const val MOVE_FACT_BOTH_WORK = "Both numbers work during the move."
    const val MOVE_FACT_SWITCH = "At the switch, calls and texts are missed for 15–45 minutes."
    // @@COPY238@@
    val V238_STRINGS: List<String> get() = listOf(TEXT_BLOCKED_NEW, TEXT_BLOCKED_LIMIT, TEXT_BLOCKED_EXPIRED, TEXT_BLOCKED_OTHER, REFER_COPY_INVITE, REFER_SHARE, REFER_ONE_TIME, CODE_NEW_LINE_STEP, MOVE_KEEP_BOTH, MOVE_KEEP_BOTH_SUB, MOVE_REPLACE, MOVE_REPLACE_SUB, MOVE_FACT_BOTH_WORK, MOVE_FACT_SWITCH, GN_CODE_OWNER_NOTE, GN_CODE_REMOVE, GN_INVITE_FIRST, GN_INVITE_FIRST_NOTE
        // @@LIST238@@
    )

    val CALL_STRINGS: List<String> = listOf(CALL, CALL_TITLE, CALL_CALLING, CALL_RINGING, CALL_INCOMING, CALL_CONNECTING, CALL_ENDED, CALL_FAILED,
        CALL_ANSWER, CALL_DECLINE, CALL_HANG_UP, CALL_MUTE, CALL_SPEAKER, CALL_KEYPAD, CALL_CLOSE, CALL_MIC_OFF, CALL_OFFLINE)

    val V241_MEDIA_STRINGS: List<String> get() = listOf(
        TEXT_SENT, TEXT_DELIVERED, MEDIA_PHOTO, MEDIA_VOICE, MEDIA_FILE, MEDIA_PLAY, MEDIA_SAVED,
        SAVE_MEDIA, SHARE_MEDIA, ATTACH_PHOTO, VOICE_RECORD, VOICE_STOP, VOICE_SEND, VOICE_CANCEL,
        VOICE_FAILED, VOICE_HOLD_HINT, VOICE_SLIDE_CANCEL, VOICEMAIL_LABEL, VOICEMAIL_TRANSCRIPT, LOAD_MEDIA_PROMPT, TAP_TO_LOAD_TRUSTED,
        LOADING_MEDIA, GROUP_READ_ONLY, FAIL_UPLOAD_UNSUPPORTED, FAIL_MEDIA_TOO_LARGE, FAIL_UPLOAD_FAILED,
    )

    val NEW_STRINGS: List<String> get() = CALL_STRINGS + ONB_STRINGS + TABS_STRINGS + V238_STRINGS + V241_MEDIA_STRINGS + listOf(
        MONTHLY_TITLE, PLAN_1M, SAVE_YEARLY, NEW_RENEW, ROW_PHONE_LINK_PRICE_MONTH, COSTS_TITLE,
        CODE_LABEL, CODE_UNLOCK, CODE_BAD, CODE_EXPIRED, PAY_NOTE, NO_911_NOTICE, NEW_HAVE_KEY, NEW_KEY_LABEL, NEW_UNLOCK, NEW_KEY_BAD, NEW_KEY_ENDED, NEW_TEST_MODE, NEW_COMING_SOON, NEW_MOVE_BUTTON, NEW_AD_FREE,
        MOVE_INTRO, MOVE_WHERE, MOVE_KEEP, MOVE_AFTER, MOVE_REPLACES, GN_PAY_JMP_OTHER_NOTE, GN_PAY_JMP_OTHER_BTN, MOVE_TEXTNOW, MOVE_GOOGLE_VOICE, MOVE_CARRIER, MOVE_OTHER, MOVE_SIGN_UP, MOVE_LNP, MOVE_TIME,
        MOVE_BANKS, MOVE_PRIVATE, OPEN_TEXTNOW_HELP, OPEN_GOOGLE_VOICE, "TextNow", "Google Voice", "Mobile carrier", FROM_OTHER,
        TAGLINE, SOFTWARE_TITLE, NO_MINUTES, INTL_TITLE, ROW_PHONE_LINK, ROW_PHONE_LINK_PRICE, ROW_JMP, ROW_JMP_PRICE, JMP_TEXTS,
        JMP_MINUTES, JMP_TOPUPS, JMP_RATE, ROLLOVER, NO_911, CODES_MAY_FAIL, GET_PHONE_LINK, GET_NUMBER_JMP, FOOTER,
        JMP_PROVIDER, JMP_CONSENT, JMP_NOT_E2E, UNLOCK_SOFTWARE_ONLY, JMP_BY, JMP_TERMS_LINK, JMP_PRIVACY_LINK, DETAILS, SIGNIN_JID, SIGNIN_PW, SIGNIN,
        SIGNIN_NOTE, SIGNIN_BAD_JID, ST_ONLINE, ST_CONNECTING, ST_OFFLINE, ST_BAD_LOGIN, ST_LOCKED, TEXTS, JMP_MENU, SIGN_OUT, GET_NUMBER, PORT_IN,
        CALL_SETTINGS, ALL_COMMANDS, NEW_TEXT, NEW_TEXT_HINT, MSG_HINT, SEND, NO_TEXTS, BAD_NUMBER, TEXT_SENDING, TEXT_FAILED, FORM_NEXT, FORM_DONE,
        FORM_BACK, FORM_CANCEL, FORM_CLOSE, FORM_OPEN_LINK, FORM_REQUIRED, FORM_ERROR, FORM_CONNECTING, FORM_OFFLINE, FORM_TIMEOUT, FORM_RETRY, SEND_MAYBE_SENT, FORM_LOADING, PAY_ON_JMP, MOVE_START, MOVE_SIGNIN_FIRST,
        NO_911_SHORT, UNLOCK_PHONE_LINK_CTA, UNLOCK_PHONE_LINK_CTA_1Y, PITCH_HEADLINE, PITCH_SUB, PITCH_COL_FREE, PITCH_COL_PL, PITCH_TOTAL,
        PORT_NEEDS_LINE, REG_PICK_GONE, REG_NAME_NOTE,
        UNLOCK_SOLVED, UNLOCK_PREVIEW_PICK_TITLE, UNLOCK_PREVIEW_PICK_SUB, UNLOCK_PREVIEW_CALLS_TITLE, UNLOCK_PREVIEW_CALLS_SUB,
        UNLOCK_PREVIEW_LOCK_TITLE, UNLOCK_PREVIEW_LOCK_SUB,
        REFER_TITLE, REFER_SUB, REFER_BUTTON, REFER_HOME_BUTTON, INVITE_KEYLINE, INVITE_KEYLINE_TEXT, CONNECTING_JMP, SETTING_UP, CANT_CONNECT_JMP, OFFLINE_PHONE, BACK_TO_NUMBERS, CONNECTING_SHORT, CALL_WAIT_CONNECTING, CALL_AGAIN, REMOVE_LINE, REMOVE_LINE_Q, REMOVE_PENDING, CANCEL_ACCOUNT_Q, ADD_LINE_TITLE, ADD_LINE_SUB, ADD_LINE_BUTTON,
        SHARE_LINE_TITLE, SHARE_LINE_SUB, SHARE_LINE_WARN, SHARE_LINE_COPY, SHARE_LINE_SEND, SHARE_LINE_COPIED,
        STOP_SHARING, STOP_SHARING_Q, STOP_SHARING_Q_UNKNOWN, STOP_SHARING_BUSY, STOP_SHARING_DONE, STOP_SHARING_OFFLINE, STOP_SHARING_REFUSED, STOP_SHARING_UNCHANGED, STOP_SHARING_PENDING,
        JOIN_SHARED_LINE, JOIN_SHARED_HINT, JOIN_SHARED_LABEL, JOIN_SHARED_BUTTON, JOIN_SHARED_BAD, JOIN_SHARED_ADDED,
        JOIN_SHARED_REVIEW_TITLE, JOIN_SHARED_REVIEW_JID, JOIN_SHARED_REVIEW_SERVER, JOIN_SHARED_REVIEW_NUMBER, JOIN_SHARED_REVIEW_LABEL,
        JOIN_SHARED_CONFIRM, JOIN_SHARED_REPLACE, JOIN_SHARED_CANCEL, JOIN_SHARED_EXISTS, JOIN_SHARED_NOT_REPLACED, JOIN_SHARED_NOT_CHECKED, JOIN_SHARED_SAME, JOIN_SHARED_CHECKING,
        ORDER_TITLE, ORDER_DONE_TITLE, ORDER_CONTINUE, ORDER_FINISH,
        NUMLOCK_TITLE, NUMLOCK_SUB_OFF, NUMLOCK_SUB_ON,
    ) + FEATURES + PITCH_BULLETS + PITCH_TABLE_ROWS.flatMap { listOf(it.first, it.second, it.third) } + COST_ROWS.flatMap { listOf(it.first, it.second) }

    /** All customer-visible Phone Link strings (approved + new). */
    val ALL: List<String> get() = listOf(
        DISCLOSE_JMP, NO_PHONE_SERVICE, NOT_AFFILIATED, PERSONAL_USE, EMERGENCY, CODES, SETUP_TITLE, SETUP_INTRO, STEP1_TITLE, STEP1_SUB,
        STEP2_TITLE, STEP2_SUB, ALREADY_HAVE_JMP, ACTIVE_NUMBERS, ADD_ANOTHER_NUMBER, LINE_TAP_HINT, STEP3_TITLE, STEP3_SUB, GO_JMP, SOFTWARE_NOTE, SETUP_FINE_PRINT, NO_911_NOTICE, CHECKOUT_TITLE, CHECKOUT_SUB, PLAN_1Y, PAY_1Y, TERMS_LINE,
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
 * Which payment page the Pay button opens. Placeholder until a live Payment Link for the Phone Link software
 * ($2/mo or $17.99/yr, paid to Archon Aerospace Inc) is created with the owner's OK. Never a Stripe TEST link.
 * The page sells KeyLine software only; JMP's fee is paid by the user on jmp.chat, never here.
 */
object PhoneLinkPayment {
    const val PLACEHOLDER_PAY_URL = "https://keyline.tech/phone-link"   // fallback only
    /** Live Payment Links (Stripe, product "KeyLine My Number", Dec 16, 2026). */
    val LIVE_PAY_URL: String? = "https://buy.stripe.com/7sYcN5g8k8gPe1A7nne3e0l"            // $17.99, one payment
    val LIVE_PAY_URL_MONTHLY: String? = "https://buy.stripe.com/eVq5kDbS48gP1eO0YZe3e0k"    // $2.00 / month

    fun isTestLink(url: String?) = url != null && url.contains("/test_")
    fun isLiveLink(url: String?) = url != null && url.startsWith("https://") && !isTestLink(url)

    /** The plan's live link if set, otherwise the placeholder. Never a test link. */
    fun payUrlFor(plan: PhoneLinkLicense.Plan): String = when (plan) {
        PhoneLinkLicense.Plan.MONTHLY -> LIVE_PAY_URL_MONTHLY
        PhoneLinkLicense.Plan.ONE_YEAR -> LIVE_PAY_URL
    }?.takeIf { isLiveLink(it) } ?: PLACEHOLDER_PAY_URL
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

/**
 * 2.2.52: the share sheet for "Invite to KeyLine". Start it from the screen's own context (the Activity).
 * When [fromActivity] is false the context is not an Activity (for example the app context), and Android refuses to
 * open a screen from it unless the intent carries FLAG_ACTIVITY_NEW_TASK.
 */
fun inviteChooser(send: android.content.Intent, fromActivity: Boolean): android.content.Intent =
    android.content.Intent.createChooser(send, PhoneLinkCopy.INVITE_KEYLINE).also {
        if (!fromActivity) it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
