package chat.simplex.common.helpers

import android.net.*
import android.util.Log
import androidx.core.content.getSystemService
import chat.simplex.common.model.ChatModel.controller
import chat.simplex.common.model.UserNetworkInfo
import chat.simplex.common.model.UserNetworkType
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.withBGApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

class NetworkObserver {
  private var prevInfo: UserNetworkInfo? = null

  // When having both mobile and Wi-Fi networks enabled with Wi-Fi being active, then disabling Wi-Fi, network reports its offline (which is true)
  // but since it will be online after switching to mobile, there is no need to inform backend about such temporary change.
  // But if it will not be online after some seconds, report it and apply required measures
  private var noNetworkJob = Job() as Job
  private val networkCallback = object: ConnectivityManager.NetworkCallback() {
    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = networkCapabilitiesChanged(networkCapabilities)
    override fun onLost(network: Network) = networkLost()
  }
  private val connectivityManager: ConnectivityManager? = androidAppContext.getSystemService()

  fun restartNetworkObserver() {
    if (connectivityManager == null) {
      Log.e(TAG, "Connectivity manager is unavailable, network observer is disabled")
      val info = UserNetworkInfo(
        networkType = UserNetworkType.OTHER,
        online = true,
      )
      prevInfo = info
      setNetworkInfo(info)
      return
    }
    try {
      connectivityManager.unregisterNetworkCallback(networkCallback)
    } catch (e: Exception) {
      // do nothing
    }
    val initialCapabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
    if (initialCapabilities != null) {
      networkCapabilitiesChanged(initialCapabilities)
    } else {
      networkLost()
    }
    try {
      connectivityManager.registerDefaultNetworkCallback(networkCallback)
    } catch (e: Exception) {
      Log.e(TAG, "Error registering network callback: ${e.stackTraceToString()}")
    }
  }

  private fun networkCapabilitiesChanged(capabilities: NetworkCapabilities) {
    connectivityManager ?: return
    val info = UserNetworkInfo(
      networkType = networkTypeFromCapabilities(capabilities),
      online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    )
    if (prevInfo != info) {
      prevInfo = info
      setNetworkInfo(info)
    }
  }

  private fun networkLost() {
    Log.d(TAG, "Network changed: lost")
    val none = UserNetworkInfo(networkType = UserNetworkType.NONE, false)
    prevInfo = none
    setNetworkInfo(none)
  }

  // Keyline 2.0 (KeylineWakePolicy): one network wake lock at a time, sized to the reconnect, and flap backoff.
  private var releaseNetworkLock: () -> Unit = {}
  private val flapBackoff = chat.simplex.common.NetworkFlapBackoff()

  private fun setNetworkInfo(info: UserNetworkInfo) {
    val viaProxy = runCatching { controller.appPrefs.networkUseSocksProxy.get() }.getOrDefault(false)
    releaseNetworkLock() // upstream stacked a new 180 s lock on every change
    val release = getWakeLock(timeout = chat.simplex.common.KeylineWakePolicy.networkLockMs(info.online, viaProxy))
    releaseNetworkLock = release
    val backoff = flapBackoff.delayFor(android.os.SystemClock.elapsedRealtime())
    Log.d(TAG, "Network changed: $info (apply in ${backoff} ms)")
    chat.simplex.common.KeylineDeliveryLog.log("net", "${info.networkType} online=${info.online} proxy=$viaProxy")
    noNetworkJob.cancel()
    if (info.online) {
      // a lone change applies at once; only flapping networks wait (only the latest state is applied)
      // upstream: an online apply is never cancelled by a later change (only the pending offline report is)
      withBGApi {
        if (backoff > 0) delay(backoff)
        if (controller.hasChatCtrl() && controller.apiSetNetworkInfo(info)) {
          chatModel.networkInfo.value = info
        }
        // Keyline 2.2.9: new network, re-time the file servers (event, no timer)
        chat.simplex.common.KeylineXftpFastest.refresh("${info.networkType}:${connectivityManager?.activeNetwork}")
        // the lock then runs out on its timeout while the core reconnects (60 s direct, 180 s via Tor)
      }
    } else {
      noNetworkJob = withBGApi {
        delay(maxOf(chat.simplex.common.KeylineWakePolicy.OFFLINE_REPORT_DELAY_MS, backoff))
        if (controller.hasChatCtrl() && controller.apiSetNetworkInfo(info)) {
          chatModel.networkInfo.value = info
        }
        // 2.2.12: keep the lock (upstream): the next network usually comes up within it and the relays reconnect
      }
    }
  }

  private fun networkTypeFromCapabilities(capabilities: NetworkCapabilities): UserNetworkType = when {
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> UserNetworkType.ETHERNET
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> UserNetworkType.WIFI
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> UserNetworkType.CELLULAR
    else -> UserNetworkType.OTHER
  }

  companion object {
    val shared = NetworkObserver()
  }
}
