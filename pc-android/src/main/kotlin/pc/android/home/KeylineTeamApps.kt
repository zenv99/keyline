package pc.android.home

/**
 * Cross-promo listings for other apps from the same team.
 * Shown only as a Settings row — no banners, popups, or badges.
 */
object KeylineTeamApps {
    const val SECTION_TITLE = "More from our team"
    const val APLUS_PACKAGE = "aplussocial.tech"
    const val APLUS_TITLE = "A+ Social"
    // 1.0.2: real features, taken word for word from the team's software page (A+ Social details). The old
    // "Free on Google Play" was wrong: the site says "Coming soon to App Store & Google Play"; it is a live web app.
    const val APLUS_SUBTITLE = "See who's nearby on a map and chat right away. No swiping, no matching."
    const val APLUS_FEATURES = "Messages can be translated into your language. Messages stay saved, or set them to disappear."
    fun aplusSubtitle(): String = "$APLUS_SUBTITLE\n$APLUS_FEATURES"
    /** 1.3.7: the app is not on Google Play (the old Play link was a 404); the row opens the A+ Social site. */
    const val APLUS_URL = "https://aplussocial.tech"
    /** Public A+ Social page (Social tab Download and any other A+ Social button). Live at aplussocial.tech. Not /app/ (web-app shell) and never the /android-beta Play testing page. */
    const val APLUS_SOFTWARE_URL = "https://aplussocial.tech"
    /** Archon software & ventures page. Used by the Social-tab credit line. Domain links only; no App Store or Play links. */
    const val ARCHON_SOFTWARE_URL = "https://www.archonaerospace.com/software"

    /** 1.0.2: Secure Keyboard recommendation card (Settings, "More from our team"). Dismissible; dismissal is remembered. */
    const val KEYBOARD_TITLE = "Is your keyboard safe?"
    const val KEYBOARD_LINE = "Get a secure keyboard. Don't give every keypress to Google or Apple."
    /** Verified 2026-11-26 in the Secure Keyboard v1.0.9 APK (aapt dump permissions): no android.permission.INTERNET. */
    const val KEYBOARD_FACT = "No internet permission: your typing stays on your phone."
    /** 2.0.2 (owner, 28 Nov 2026): KeyLine links only to its own pages. The card is hidden until the keyboard has
     *  its own page; set that URL here and SHOW_SECURE_KEYBOARD = true to bring it back. */
    const val KEYBOARD_URL = ""
    const val SHOW_SECURE_KEYBOARD = false
    /** Tests only: render the hidden card. */
    var secureKeyboardForTests = false
    fun showSecureKeyboard() = (SHOW_SECURE_KEYBOARD || secureKeyboardForTests)
    /** Price shown on the card. null = no price shown (the software page lists it as free, GPL-3.0; no Play listing yet). */
    val KEYBOARD_PRICE: String? = null
    const val KEYBOARD_DISMISSED_PREF = "kl_secure_keyboard_card_dismissed"
    fun keyboardSubtitle(): String = "$KEYBOARD_LINE\n$KEYBOARD_FACT" + (KEYBOARD_PRICE?.let { " · $it" } ?: "")
}
