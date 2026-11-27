package pc.android.net

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.telephony.TelephonyManager

/**
 * How the device is reaching the network right now.
 * SATELLITE covers T-Satellite / Starlink Direct-to-Cell and any other TRANSPORT_SATELLITE path.
 */
enum class ConnectionTransport(
    val label: String,
    val shortBadge: String,
    val isLowBandwidth: Boolean,
) {
    WIFI("Wi-Fi", "Wi-Fi", false),
    CELLULAR("Cellular", "Cellular", false),
    SATELLITE("Satellite (Low-Bandwidth)", "Satellite", true),
    OFFLINE("Offline", "Offline", false),
    ;

    val indicatorLabel: String get() = label
}

/** SecureComms link profile. Satellite automatically selects the low-bandwidth / high-latency profile. */
data class SecureCommsLinkProfile(
    val name: String,
    val compactPayloads: Boolean,
    val lowBitrateVoice: Boolean,
    val mediaAutoDownload: Boolean,
    val connectTimeoutMs: Int,
    val retryBackoffMs: Int,
    val maxRetries: Int,
) {
    val isLowBandwidth: Boolean get() = compactPayloads && lowBitrateVoice && !mediaAutoDownload

    companion object {
        val NORMAL = SecureCommsLinkProfile(
            name = "Normal",
            compactPayloads = false,
            lowBitrateVoice = false,
            mediaAutoDownload = true,
            connectTimeoutMs = 10_000,
            retryBackoffMs = 500,
            maxRetries = 3,
        )
        val LOW_BANDWIDTH = SecureCommsLinkProfile(
            name = "Low-Bandwidth / High-Latency",
            compactPayloads = true,
            lowBitrateVoice = true,
            mediaAutoDownload = false,
            connectTimeoutMs = 45_000,
            retryBackoffMs = 2_000,
            maxRetries = 8,
        )

        fun forTransport(transport: ConnectionTransport): SecureCommsLinkProfile =
            if (transport == ConnectionTransport.SATELLITE) LOW_BANDWIDTH else NORMAL
    }
}

object TransportDetector {
    /** NetworkCapabilities.TRANSPORT_SATELLITE, added in API 35. Hard-coded so tests can run on older compile stubs if needed. */
    const val TRANSPORT_SATELLITE = 10
    val SATELLITE_OPERATOR_MARKERS = listOf("T-Mobile SpaceX", "T-Sat", "Starlink")

    fun matchesSatelliteOperator(name: String?): Boolean {
        val n = name?.lowercase() ?: return false
        return SATELLITE_OPERATOR_MARKERS.any { n.contains(it.lowercase()) }
    }

    /**
     * Pure detection so unit tests can drive every branch without a live radio.
     * Priority: satellite (API 35 transport or operator heuristic) → Wi-Fi → cellular → offline.
     */
    fun fromCapabilities(
        hasTransport: (Int) -> Boolean,
        hasInternet: Boolean,
        operatorName: String? = null,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ConnectionTransport {
        val satellite = (sdkInt >= 35 && hasTransport(TRANSPORT_SATELLITE)) || matchesSatelliteOperator(operatorName)
        if (satellite) return ConnectionTransport.SATELLITE
        if (hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return ConnectionTransport.WIFI
        if (hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return ConnectionTransport.CELLULAR
        return if (hasInternet) ConnectionTransport.CELLULAR else ConnectionTransport.OFFLINE
    }

    fun from(context: Context, sdkInt: Int = Build.VERSION.SDK_INT, operatorOverride: String? = null): ConnectionTransport {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return ConnectionTransport.OFFLINE
        val network: Network? = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val operator = operatorOverride ?: runCatching {
            (context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.networkOperatorName
        }.getOrNull()
        if (caps == null) return fromCapabilities({ false }, hasInternet = false, operatorName = operator, sdkInt = sdkInt)
        return fromCapabilities(
            hasTransport = { caps.hasTransport(it) },
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            operatorName = operator,
            sdkInt = sdkInt,
        )
    }
}

object TSatelliteSetup {
    const val ENROLL_URL = "https://www.t-mobile.com/coverage/satellite-phone-service"
    const val TITLE = "T-Satellite eSIM"
    const val HEADLINE = "Starlink Direct-to-Cell backup when cell towers are out of reach."
    const val EXPLAINER =
        "T-Satellite is T-Mobile's Starlink Direct-to-Cell add-on. When you're off the regular tower network, messages and calls can still go through satellite. Pricing is shown by T-Mobile; it may be included on some T-Mobile plans. It works as a second eSIM on an unlocked phone (including AT&T and Verizon), and you can cancel anytime."
    val STEPS = listOf(
        "Confirm this phone is unlocked and has room for a second eSIM.",
        "Tap Open T-Satellite setup. T-Mobile's official enrollment page opens — activate the satellite eSIM there.",
        "When activation finishes, come back to KeyLine. You don't need to reconfigure anything.",
        "KeyLine detects T-Satellite automatically and switches SecureComms into Low-Bandwidth / High-Latency mode until Cellular or Wi-Fi returns.",
    )

    fun enrollmentIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(ENROLL_URL)).apply {
        // Prefer a Custom Tab when a browser supports it; otherwise the system browser handles ACTION_VIEW.
        putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
        putExtra("androidx.browser.customtabs.extra.TITLE_VISIBILITY", 1)
    }

    fun openEnrollment(context: Context, launch: (Intent) -> Unit = { context.startActivity(it) }) {
        launch(enrollmentIntent())
    }
}

/**
 * Maya Mobile (Mobile Maya Inc) data-only travel eSIM. Keyline is not the seller
 * and does not set or display a Keyline price. The public homepage is used until Impact
 * approves a tracking link; restore the disclosure and the tracking URL together then.
 */
object MayaTravelEsim {
    // Restore the affiliate disclosure and the Impact tracking URL together once Maya
    // approves the account. Swap instructions: docs/maya-affiliate-link.txt.
    val MAYA_AFFILIATE_URL: String get() = AffiliateLinks.partner("maya")?.url ?: "https://maya.net/"
    const val TITLE = "Travel eSIM"
    const val PILL = "Travel eSIM"
    const val CARD_LINE =
        "Data-only travel eSIM. Sold by Maya Mobile, not by KeyLine."

    fun affiliateIntent(): Intent = AffiliateLinks.customTabIntent(MAYA_AFFILIATE_URL)

    fun openAffiliate(context: Context, launch: (Intent) -> Unit = { context.startActivity(it) }) {
        launch(affiliateIntent())
    }
}
