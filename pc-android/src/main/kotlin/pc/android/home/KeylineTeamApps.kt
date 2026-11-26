package pc.android.home

/**
 * Cross-promo listings for other apps from the same team.
 * Shown only as a Settings row — no banners, popups, or badges.
 */
object KeylineTeamApps {
    const val SECTION_TITLE = "More from our team"
    const val APLUS_PACKAGE = "aplussocial.tech"
    const val APLUS_TITLE = "A+ Social"
    const val APLUS_SUBTITLE = "Our social app. Free on Google Play." // 1.3.8: back to the 1.3.6 wording (the 1.3.7 change was not requested)
    /** 1.3.7: the app is not on Google Play (the old Play link was a 404); the row opens the A+ Social site. */
    const val APLUS_URL = "https://aplussocial.tech"
}
