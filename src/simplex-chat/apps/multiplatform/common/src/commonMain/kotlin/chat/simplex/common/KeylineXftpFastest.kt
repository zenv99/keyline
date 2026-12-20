package chat.simplex.common

import chat.simplex.common.model.*
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket

/**
 * KeyLine 2.2.9 voice speed: upload files and voice notes to the nearest file servers.
 *
 * Upstream picks a random file (XFTP) server for every upload, so most voice notes pay a fresh
 * TLS handshake to a far server on both phones. KeyLine times a plain TCP connect to each preset
 * file server of each enabled operator and keeps upload ("storage") on the fastest one per operator.
 * The others keep their entry and stay "known", so files from them still download as before.
 * Nothing about encryption changes: files are still encrypted on the phone before upload.
 *
 * Runs on chat start and when the network changes (events, no timer). Skipped while a SOCKS proxy
 * (Tor) is on, because a direct test connect would bypass it. Custom servers the user added are never
 * touched, and if any custom file server is on, KeyLine leaves the whole list alone.
 */
object KeylineXftpFastest {
  const val CONNECT_TIMEOUT_MS = 2_500
  const val PROBES = 2

  data class Host(val host: String, val port: Int)

  /** "xftp://fp@host1,host2.onion:port" -> first non-onion host and port (default 443). */
  fun hostOf(server: String): Host? {
    val rest = server.substringAfter("://", "").substringAfter('@')
    if (rest.isEmpty()) return null
    val hostsPart = rest.substringBefore('/').substringBefore('?')
    val port = hostsPart.substringAfterLast(':', "").toIntOrNull()
    val hosts = (if (port != null) hostsPart.substringBeforeLast(':') else hostsPart).split(',').map { it.trim() }
    val h = hosts.firstOrNull { it.isNotEmpty() && !it.endsWith(".onion") } ?: return null
    return Host(h, port ?: 443)
  }

  private fun isAutoManaged(s: UserServer) = s.preset && !s.deleted && s.enabled

  /** Servers KeyLine may manage: preset, enabled, of an enabled operator. Null when the user has a custom file server on. */
  fun candidates(servers: List<UserOperatorServers>): List<Pair<Long, UserServer>>? {
    if (servers.any { op -> op.xftpServers.any { !it.preset && it.enabled && !it.deleted } }) return null
    return servers.flatMap { op ->
      val o = op.operator ?: return@flatMap emptyList()
      if (!o.enabled || !o.xftpRoles.storage) emptyList() else op.xftpServers.filter(::isAutoManaged).map { o.operatorId to it }
    }
  }

  /** Fastest reachable server per operator. Empty when nothing answered (then nothing is changed). */
  /** KeyLine 2.2.23: keep the top 2 fastest reachable XFTP servers per operator for upload failover. */
  const val TOP_N = 2

  fun pick(rtts: Map<String, Long?>, cands: List<Pair<Long, UserServer>>): Set<String> =
    cands.groupBy({ it.first }, { it.second.server })
      .values.flatMap { srvs -> srvs.filter { rtts[it] != null }.sortedBy { rtts[it]!! }.take(TOP_N) }
      .toSet()

  /**
   * New server list: picked servers upload, other managed servers do not (storage = false).
   * Only touches servers whose storage override is unset or was set by KeyLine before (in [ours]).
   */
  fun apply(servers: List<UserOperatorServers>, picked: Set<String>, ours: Set<String>): Pair<List<UserOperatorServers>, Set<String>> {
    val managed = candidates(servers)?.map { it.second.server }?.toSet() ?: return servers to ours
    val newOurs = mutableSetOf<String>()
    val out = servers.map { op ->
      op.copy(xftpServers = op.xftpServers.map { s ->
        val mine = s.roles.storage == null || s.server in ours
        when {
          s.server !in managed || !mine -> s
          s.server in picked -> s.copy(roles = s.roles.copy(storage = null))
          else -> { newOurs += s.server; s.copy(roles = s.roles.copy(storage = false)) }
        }
      })
    }
    return out to newOurs
  }

  /** Undo: give upload back to every server KeyLine switched off. */
  fun restore(servers: List<UserOperatorServers>, ours: Set<String>): List<UserOperatorServers> =
    servers.map { op -> op.copy(xftpServers = op.xftpServers.map { s -> if (s.server in ours && s.roles.storage == false) s.copy(roles = s.roles.copy(storage = null)) else s }) }

  fun connectMs(h: Host): Long? {
    var best: Long? = null
    repeat(PROBES) {
      val t0 = System.nanoTime()
      val ok = runCatching { Socket().use { it.connect(InetSocketAddress(h.host, h.port), CONNECT_TIMEOUT_MS) } }.isSuccess
      if (ok) { val ms = (System.nanoTime() - t0) / 1_000_000; best = minOf(best ?: ms, ms) }
    }
    return best
  }

  private val mutex = kotlinx.coroutines.sync.Mutex()
  @Volatile private var lastNetwork: String? = null

  /** [networkKey] dedupes repeat events for the same network; null = always run (chat start). 2.2.12: then messaging relays. */
  suspend fun refresh(networkKey: String?) {
    refreshFiles(networkKey)
    KeylineSmpFastest.refresh(networkKey) // after files, never at the same time: both save the same server list
  }

  private suspend fun refreshFiles(networkKey: String?) {
    if (!PcBranding.KEYLINE) return
    val ctrl = ChatModel.controller
    if (!ctrl.hasChatCtrl() || ChatModel.currentUser.value == null) return
    if (networkKey != null && networkKey == lastNetwork) return
    if (!mutex.tryLock()) return
    try {
      val prefs = ctrl.appPrefs
      val ours = prefs.keylineXftpDemoted.get()?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
      val servers = ctrl.getUserServers(null) ?: return
      if (prefs.networkUseSocksProxy.get()) {
        // Tor/SOCKS on: no direct probes. Give upload back to all servers (upstream behaviour).
        if (ours.isNotEmpty()) setQuietly(KeylineOperatorPersist.restoreOperatorEnabled(servers, restore(servers, ours)))?.let { prefs.keylineXftpDemoted.set("") }
        return
      }
      val cands = candidates(servers) ?: return
      if (cands.size < 2) return
      val t0 = System.currentTimeMillis()
      val rtts = withContext(Dispatchers.IO) {
        cands.map { (_, s) -> async { s.server to hostOf(s.server)?.let(::connectMs) } }.awaitAll().toMap()
      }
      val picked = pick(rtts, cands)
      Log.d(TAG, "KeylineXftpFastest: ${rtts.entries.joinToString { "${hostOf(it.key)?.host}=${it.value}" }} -> ${picked.mapNotNull { hostOf(it)?.host }} (${System.currentTimeMillis() - t0} ms)")
      if (picked.isEmpty()) return // offline or all blocked: change nothing
      val (updated0, newOurs) = apply(servers, picked, ours)
      // Never re-enable (or disable) Preset relays / Flux; this path only changes XFTP upload roles.
      val updated = KeylineOperatorPersist.restoreOperatorEnabled(servers, updated0)
      if (updated == servers) { lastNetwork = networkKey; return }
      if (setQuietly(updated) != null) {
        prefs.keylineXftpDemoted.set(newOurs.joinToString("\n"))
        lastNetwork = networkKey
      }
    } catch (e: Throwable) {
      Log.e(TAG, "KeylineXftpFastest: ${e.message}")
    } finally {
      mutex.unlock()
    }
  }

  /** 2.2.12: shared with [KeylineSmpFastest]. */
  internal suspend fun saveQuietly(servers: List<UserOperatorServers>): Unit? = setQuietly(servers)

  /** Validate, then save without the upstream error alert (this runs in the background). */
  private suspend fun setQuietly(servers: List<UserOperatorServers>): Unit? {
    val ctrl = ChatModel.controller
    val (errs, _) = ctrl.validateServers(null, servers) ?: return null
    if (errs.isNotEmpty()) { Log.e(TAG, "KeylineXftpFastest: not saved, ${errs.size} validation errors"); return null }
    val userId = ChatModel.currentUser.value?.userId ?: return null
    val r = ctrl.sendCmd(null, CC.ApiSetUserServers(userId, servers))
    return if (r.result is CR.CmdOk) Unit else null
  }
}
