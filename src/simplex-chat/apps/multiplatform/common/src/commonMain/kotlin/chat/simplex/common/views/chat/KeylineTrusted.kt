package chat.simplex.common.views.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.platform.appFilesDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * KeyLine 2.2.10: per-contact "Trusted" mark, stored on this phone only (never sent).
 * 2.2.11: Trusted contacts (only) get one private hello over the E2E chat, see [KeylineSeen].
 * Trusted contacts get seen receipts (green ticks, see [KeylineSeen]) and calls try a direct
 * phone-to-phone path first (WebRTC ICE policy "all": direct, then the existing relay as fallback).
 * Tor/SOCKS mode still forces relay-only for every call.
 */
object KeylineTrusted {
  private val lock = Any()
  private val ids = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_trusted_contacts.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file
      ids.clear()
      loaded = false
      revision++
    }
  }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) f.readLines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { ids.add(it) }
      loaded = true
    }
  }

  private fun persist() {
    val f = file()
    f.parentFile?.mkdirs()
    val tmp = File(f.parentFile, f.name + ".tmp")
    tmp.writeText(ids.sorted().joinToString("\n"))
    if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
  }

  /** chatId is the direct chat id, "@<contactId>". */
  fun isTrusted(chatId: String): Boolean {
    ensureLoaded()
    return ids.contains(chatId)
  }

  fun isTrustedContact(contactId: Long): Boolean = isTrusted("@$contactId")

  fun anyTrusted(): Boolean {
    ensureLoaded()
    return ids.isNotEmpty()
  }

  fun setTrusted(chatId: String, trusted: Boolean) {
    ensureLoaded()
    synchronized(lock) {
      if (trusted) ids.add(chatId) else ids.remove(chatId)
      persist()
      revision++
    }
  }

  /**
   * Pure call-path rule (unit-tested). Tor/SOCKS always forces relay. A Trusted contact skips
   * "Always use relay" so the call tries direct first; WebRTC still falls back to the relay by itself
   * (e.g. when a VPN blocks phone-to-phone traffic). Everyone else keeps the current setting.
   */
  fun relayFor(trusted: Boolean, relayPref: Boolean, torForcesRelay: Boolean): Boolean =
    torForcesRelay || (relayPref && !trusted)

  /**
   * Tor (local proxy) or ANY SOCKS proxy (local, LAN or remote): WebRTC does not use the proxy, so a direct call would
   * show the real IP to the peer. Relay is forced for every contact, Trusted included.
   */
  fun forcesRelay(torOn: Boolean, useSocksProxy: Boolean): Boolean = torOn || useSocksProxy

  /** Full decision for one call (pure, unit-tested). */
  fun relayDecision(trusted: Boolean, relayPref: Boolean, torOn: Boolean, useSocksProxy: Boolean): Boolean =
    relayFor(trusted, relayPref, forcesRelay(torOn, useSocksProxy))

  /** Production: is any SOCKS proxy on (read straight from the setting, not from a hook that may not be installed yet). */
  fun socksOn(): Boolean = runCatching { chat.simplex.common.model.ChatController.appPrefs.networkUseSocksProxy.get() }.getOrDefault(false)

  /** Production: relay flag for a WebRTC call with [contactId]. */
  fun callRelay(contactId: Long): Boolean = relayDecision(
    trusted = chat.simplex.common.PcBranding.KEYLINE && isTrustedContact(contactId),
    relayPref = chat.simplex.common.model.ChatController.appPrefs.webrtcPolicyRelay.get(),
    torOn = chat.simplex.common.views.call.PcCallHooks.forceRelay?.invoke() == true,
    useSocksProxy = socksOn(),
  )

  /** Relay flag each call actually started with, so toggling Trusted mid-call only affects the next call. */
  private val startedRelay = ConcurrentHashMap<Long, Boolean>()
  fun startCallRelay(contactId: Long): Boolean = callRelay(contactId).also { startedRelay[contactId] = it }
  fun currentCallRelay(contactId: Long): Boolean = startedRelay[contactId] ?: callRelay(contactId)
  fun clearCall(contactId: Long) { startedRelay.remove(contactId); endingForProxy.remove(contactId) }

  /**
   * 2.2.11 (pure, unit-tested): Tor or a SOCKS proxy was switched on during a call. A call that is going direct
   * (Trusted call started without relay, or Faster call) would keep sending to the peer from the real IP, outside the
   * proxy. End it. A call that started on the relay stays as it is.
   */
  fun endForProxy(proxyOn: Boolean, startedRelay: Boolean?, directOverride: Boolean): Boolean =
    proxyOn && (startedRelay == false || directOverride)

  private val endingForProxy = ConcurrentHashMap.newKeySet<Long>()

  /** Production: called by the network settings when the SOCKS proxy setting is applied ([proxyOn] = the new value). */
  fun onProxySetting(proxyOn: Boolean) {
    if (!chat.simplex.common.PcBranding.KEYLINE) return
    val call = chat.simplex.common.platform.chatModel.activeCall.value ?: return
    val id = call.contact.contactId
    val on = proxyOn || socksOn() || chat.simplex.common.views.call.PcCallHooks.forceRelay?.invoke() == true
    val direct = runCatching { chat.simplex.common.views.call.PcCallHooks.directOverride?.invoke(call) == true }.getOrDefault(false)
    if (!endForProxy(on, startedRelay[id], direct)) return
    if (!endingForProxy.add(id)) return
    chat.simplex.common.views.helpers.withBGApi { chat.simplex.common.platform.chatModel.callManager.endCall(call) }
    chat.simplex.common.views.helpers.AlertManager.shared.showAlertMsg(title = KeylineTrustedCopy.CALL_ENDED, text = KeylineTrustedCopy.CALL_ENDED_TOR)
  }

  /** Contact deleted: not Trusted any more, and nothing more is sent to them. */
  fun onContactDeleted(chatId: String) {
    ensureLoaded()
    if (ids.contains(chatId)) setTrusted(chatId, false)
    KeylineSeen.forgetContact(chatId)
    KeylinePq.forgetContact(chatId)
    runCatching { if (KeylineBlocked.isBlocked(chatId)) KeylineBlocked.setBlocked(chatId, false) } // 2.2.12: a new contact can get the same id
  }

  /** One-time explainer, shown the first time Trusted is turned on for any contact. Returns true if it should show now. */
  fun takeFirstTimeExplainer(): Boolean {
    val pref = chat.simplex.common.model.ChatController.appPrefs.keylineTrustedExplainerShown
    if (pref.get()) return false
    pref.set(true)
    return true
  }

  /** Turn Trusted on/off from the profile or the call screen (same stored value). */
  fun toggle(chatId: String, on: Boolean, rh: Long?) {
    setTrusted(chatId, on)
    KeylineSeen.syncTrusted(rh) // 2.2.11: private hello to a newly Trusted contact; no profile mark
    if (on) {
      if (takeFirstTimeExplainer()) {
        chat.simplex.common.views.helpers.AlertManager.shared.showAlertMsg(
          title = KeylineTrustedCopy.LABEL, text = KeylineTrustedCopy.EXPLAINER, confirmText = "OK"
        )
      }
    }
  }
}

/** Short UI copy (Zen: as few words as possible). 14.1 reviews later. */
object KeylineTrustedCopy {
  const val LABEL = "Trusted"
  const val SUBTITLE = "Faster calls. They see your IP."
  const val EXPLAINER = "Faster direct calls and read ticks. They'll see your IP and when you read messages. Use a VPN to hide your IP."
  const val NEXT_CALL = "Trusted from your next call."
  // 2.2.12: what Trusted does on a call, shown by tapping the Trusted chip (from KeylineTrusted docs and EXPLAINER)
  const val CALL_INFO = "Direct call, better quality. Your IP may be visible to the caller unless you use a VPN. Read receipts enabled."
  const val CALL_INFO_RELAY = "Tor on: call goes through the relay."
  const val SEEN_ALL = "Seen ticks for everyone"
  const val CALL_ENDED = "Call ended"
  const val CALL_ENDED_TOR = "Tor is on. Call again."
  const val SEEN_ALL_FOOTER = "Off: only Trusted contacts see when you read. Only KeyLine 2.2.10 or newer shows green ticks."
}
