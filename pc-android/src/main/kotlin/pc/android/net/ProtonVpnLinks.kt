package pc.android.net

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Official Proton VPN (Proton AG) destinations. Homepage / store listings only until
 * a Proton Partners tracking link is approved; that link must also stay behind
 * the paid-links flag, and the affiliate disclosure is shown next to the button.
 *
 * Play package: ch.protonvpn.android
 * Official Android page: https://protonvpn.com/download-android
 * F-Droid: https://f-droid.org/packages/ch.protonvpn.android/
 *
 * Mullvad is not linked (27 Nov 2026) unless they later agree to an affiliate deal.
 */
object ProtonVpnLinks {
    const val PACKAGE_ID = "ch.protonvpn.android"
    const val PLAY_MARKET = "market://details?id=$PACKAGE_ID"
    const val PLAY_HTTPS = "https://play.google.com/store/apps/details?id=$PACKAGE_ID"
    const val OFFICIAL_ANDROID = "https://protonvpn.com/download-android"
    const val FDROID = "https://f-droid.org/packages/ch.protonvpn.android/"

    /**
     * Approved Proton Partners tracking URL, or null if none is issued yet.
     * When non-null, [paidTrackingUrl] returns it only if the paid-links flag is on.
     */
    val PARTNERS_TRACKING_URL: String? = null

    fun paidTrackingUrl(paidLinks: Boolean): String? {
        val url = PARTNERS_TRACKING_URL?.trim() ?: return null
        if (!paidLinks || !url.startsWith("https://")) return null
        return url
    }

    /**
     * If a paid tracking URL is active, open it in a Custom Tab.
     * Otherwise prefer the Play Store app via market://, then the official Android
     * download page in a Custom Tab.
     */
    fun open(context: Context, paidLinks: Boolean = false): Boolean {
        paidTrackingUrl(paidLinks)?.let { return AffiliateLinks.openInCustomTab(context, it) }
        if (openView(context, PLAY_MARKET)) return true
        return AffiliateLinks.openInCustomTab(context, OFFICIAL_ANDROID)
    }

    private fun openView(context: Context, uri: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }
}
