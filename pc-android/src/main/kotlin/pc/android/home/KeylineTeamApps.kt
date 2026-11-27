package pc.android.home

/**
 * Cross-promo listings for other apps from the same team.
 * Shown only as a Settings row — no banners, popups, or badges.
 */
object KeylineTeamApps {
    const val SECTION_TITLE = "More from our team"
    const val APLUS_PACKAGE = "aplussocial.tech"
    const val APLUS_TITLE = "A+ Social"
    // 1.0.2: real features, taken word for word from archonaerospace.com/software (A+ Social details). The old
    // "Free on Google Play" was wrong: the site says "Coming soon to App Store & Google Play"; it is a live web app.
    const val APLUS_SUBTITLE = "See who's nearby on a map and chat right away. No swiping, no matching."
    const val APLUS_FEATURES = "Auto-translate across 20 languages. Messages erased after 7 days."
    fun aplusSubtitle(): String = "$APLUS_SUBTITLE\n$APLUS_FEATURES"
    /** 1.3.7: the app is not on Google Play (the old Play link was a 404); the row opens the A+ Social site. */
    const val APLUS_URL = "https://aplussocial.tech"

    /** 1.0.2: Secure Keyboard recommendation card (Settings, "More from our team"). Dismissible; dismissal is remembered. */
    const val KEYBOARD_TITLE = "Is your keyboard safe?"
    const val KEYBOARD_LINE = "Get a secure keyboard. Don't give every keypress to Google or Apple."
    /** Verified 2026-11-26 in the Secure Keyboard v1.0.9 APK (aapt dump permissions): no android.permission.INTERNET. */
    const val KEYBOARD_FACT = "No internet permission: your typing stays on your phone."
    /** No store listing yet: the card opens the company software page. Replace with the listing URL once it exists. */
    const val KEYBOARD_URL = "https://www.archonaerospace.com/software"
    /** Price shown on the card. null = no price shown (the software page lists it as free, GPL-3.0; no Play listing yet). */
    val KEYBOARD_PRICE: String? = null
    const val KEYBOARD_DISMISSED_PREF = "kl_secure_keyboard_card_dismissed"
    fun keyboardSubtitle(): String = "$KEYBOARD_LINE\n$KEYBOARD_FACT" + (KEYBOARD_PRICE?.let { " · $it" } ?: "")
}
