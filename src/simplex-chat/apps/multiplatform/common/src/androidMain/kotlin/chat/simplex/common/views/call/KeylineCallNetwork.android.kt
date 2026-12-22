package chat.simplex.common.views.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import chat.simplex.common.PcBranding
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.chatModel

/**
 * KeyLine 2.2.33: faster call recovery on weak cell / Wi-Fi. While a call is active, watches the phone's default network.
 * When it changes (Wi-Fi <-> mobile data, or back after a dead spot), tells the call page (call.js "klNetwork"), which
 * starts reconnecting right away if the call dropped, or sends the next ICE restart offer now if it is already
 * reconnecting. A healthy call is left alone. The existing upstream reconnect logic (30 s window, 10 s restart timer) is unchanged.
 */
class KeylineCallNetwork {
  private val cm = androidAppContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
  private var current: Network? = null
  /** The default network was lost since it was last seen: the same network coming back also counts as a change. */
  private var lostSince = false
  private var registered = false

  private val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      val changed = networkChanged(current?.toString(), network.toString(), lostSince)
      lostSince = false
      current = network
      if (changed) nudge()
    }

    override fun onLost(network: Network) {
      if (network == current) lostSince = true
    }
  }

  fun start() {
    if (registered || cm == null || !PcBranding.KEYLINE) return
    registered = runCatching { cm!!.registerDefaultNetworkCallback(callback) }.isSuccess
  }

  fun stop() {
    if (!registered || cm == null) return
    registered = false
    runCatching { cm!!.unregisterNetworkCallback(callback) }
  }

  private fun nudge() {
    val call = chatModel.activeCall.value ?: return
    // callCommand is Compose state read by the call view: change it on the main thread
    if (shouldNudge(call.callState)) android.os.Handler(android.os.Looper.getMainLooper()).post {
      if (chatModel.activeCall.value != null) chatModel.callCommand.add(WCallCommand.KlNetwork)
    }
  }

  companion object {
    /** A different default network than the one seen before (the first report only records the current network). */
    fun networkChanged(previous: String?, now: String, lostSince: Boolean = false): Boolean =
      previous != null && (lostSince || previous != now)

    /** Only a call that was connected can be reconnected; setup states are left to the normal flow. */
    fun shouldNudge(state: CallState): Boolean = state == CallState.Connected || state == CallState.Reconnecting
  }
}
