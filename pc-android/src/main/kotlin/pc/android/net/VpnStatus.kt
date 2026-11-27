package pc.android.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Detects an active VPN using only [android.Manifest.permission.ACCESS_NETWORK_STATE].
 *
 * Official API: [ConnectivityManager.getNetworkCapabilities] and
 * [NetworkCapabilities.TRANSPORT_VPN]
 * (https://developer.android.com/reference/android/net/NetworkCapabilities#TRANSPORT_VPN,
 * https://developer.android.com/develop/connectivity/network-ops/reading-network-state).
 *
 * We look at every returned network, not only the default, so a VPN that is up
 * still counts if it is not the sole active default.
 *
 * Do not name a specific VPN provider in the call UI.
 */
object VpnStatus {
    fun isActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return isActive(cm)
    }

    fun isActive(cm: ConnectivityManager): Boolean {
        val networks = runCatching { cm.allNetworks }.getOrDefault(emptyArray())
        if (networks.any { caps -> hasVpnTransport(cm.getNetworkCapabilities(caps)) }) return true
        val active = runCatching { cm.activeNetwork }.getOrNull()
        return hasVpnTransport(cm.getNetworkCapabilities(active))
    }

    fun hasVpnTransport(caps: NetworkCapabilities?): Boolean =
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
}
