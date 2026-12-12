package chat.simplex.common

import chat.simplex.common.model.*
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import kotlinx.coroutines.*

/**
 * KeyLine 2.2.12: new contacts go on the fastest messaging relays, automatically.
 *
 * Every relay that holds a contact's inbox is one more connection the phone keeps open (battery), and a slow or overloaded
 * relay makes messages and call invitations late. Upstream spreads new contacts over every enabled preset relay.
 * KeyLine times a plain TCP connect to each preset messaging (SMP) relay of each enabled operator and keeps
 * "use for new connections" (storage) on the [KEEP_PER_OPERATOR] fastest per operator. The others keep serving existing
 * contacts and private routing (proxy role untouched), so nobody is cut off. Both operators stay on, so private routing
 * still sends through one operator and receives on the other.
 *
 * Same rules as [KeylineXftpFastest]: runs on chat start and network change, skipped under Tor/SOCKS (and undone there),
 * never touches custom relays or relays the user set by hand, never turns an operator on or off.
 */
object KeylineSmpFastest {
  const val KEEP_PER_OPERATOR = 2

  private fun isAutoManaged(s: UserServer) = s.preset && !s.deleted && s.enabled

  /** Relays KeyLine may manage. Null when the user has a custom messaging relay on (then hands off). */
  fun candidates(servers: List<UserOperatorServers>): List<Pair<Long, UserServer>>? {
    if (servers.any { op -> op.smpServers.any { !it.preset && it.enabled && !it.deleted } }) return null
    return servers.flatMap { op ->
      val o = op.operator ?: return@flatMap emptyList()
      if (!o.enabled || !o.smpRoles.storage) emptyList() else op.smpServers.filter(::isAutoManaged).map { o.operatorId to it }
    }
  }

  /** The [keep] fastest reachable relays per operator. An operator with nothing reachable is left out (and left alone). */
  fun pick(rtts: Map<String, Long?>, cands: List<Pair<Long, UserServer>>, keep: Int = KEEP_PER_OPERATOR): Set<String> =
    cands.groupBy({ it.first }, { it.second.server }).values
      .flatMap { srvs -> srvs.filter { rtts[it] != null }.sortedBy { rtts[it]!! }.take(keep) }
      .toSet()

  /** Operators that got at least one pick: only their relays change. */
  private fun operatorsWithPick(picked: Set<String>, cands: List<Pair<Long, UserServer>>): Set<Long> =
    cands.filter { it.second.server in picked }.map { it.first }.toSet()

  /** Picked relays take new contacts; the operator's other managed relays do not. Hand-set roles (not in [ours]) stay. */
  fun apply(servers: List<UserOperatorServers>, picked: Set<String>, ours: Set<String>): Pair<List<UserOperatorServers>, Set<String>> {
    val cands = candidates(servers) ?: return servers to ours
    val ops = operatorsWithPick(picked, cands)
    val managed = cands.filter { it.first in ops }.map { it.second.server }.toSet()
    val newOurs = mutableSetOf<String>()
    val out = servers.map { op ->
      op.copy(smpServers = op.smpServers.map { s ->
        val mine = s.roles.storage == null || s.server in ours
        when {
          s.server !in managed || !mine -> { if (s.server in ours && s.roles.storage == false) newOurs += s.server; s }
          s.server in picked -> s.copy(roles = s.roles.copy(storage = null))
          else -> { newOurs += s.server; s.copy(roles = s.roles.copy(storage = false)) }
        }
      })
    }
    return out to newOurs
  }

  /** Undo: every relay KeyLine took off new contacts takes them again. */
  fun restore(servers: List<UserOperatorServers>, ours: Set<String>): List<UserOperatorServers> =
    servers.map { op -> op.copy(smpServers = op.smpServers.map { s -> if (s.server in ours && s.roles.storage == false) s.copy(roles = s.roles.copy(storage = null)) else s }) }

  private val mutex = kotlinx.coroutines.sync.Mutex()
  @Volatile private var lastNetwork: String? = null

  suspend fun refresh(networkKey: String?) {
    if (!PcBranding.KEYLINE) return
    val ctrl = ChatModel.controller
    if (!ctrl.hasChatCtrl() || ChatModel.currentUser.value == null) return
    if (networkKey != null && networkKey == lastNetwork) return
    if (!mutex.tryLock()) return
    try {
      val prefs = ctrl.appPrefs
      val ours = prefs.keylineSmpDemoted.get()?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
      val servers = ctrl.getUserServers(null) ?: return
      if (prefs.networkUseSocksProxy.get()) {
        if (ours.isNotEmpty()) KeylineXftpFastest.saveQuietly(KeylineOperatorPersist.restoreOperatorEnabled(servers, restore(servers, ours)))?.let { prefs.keylineSmpDemoted.set("") }
        return
      }
      val cands = candidates(servers) ?: return
      if (cands.size <= KEEP_PER_OPERATOR) return
      val rtts = withContext(Dispatchers.IO) {
        cands.map { (_, s) -> async { s.server to KeylineXftpFastest.hostOf(s.server)?.let(KeylineXftpFastest::connectMs) } }.awaitAll().toMap()
      }
      val picked = pick(rtts, cands)
      Log.d(TAG, "KeylineSmpFastest: ${rtts.entries.joinToString { "${KeylineXftpFastest.hostOf(it.key)?.host}=${it.value}" }} -> ${picked.mapNotNull { KeylineXftpFastest.hostOf(it)?.host }}")
      if (picked.isEmpty()) return // offline or all blocked: change nothing
      val (updated0, newOurs) = apply(servers, picked, ours)
      val updated = KeylineOperatorPersist.restoreOperatorEnabled(servers, updated0)
      if (updated == servers) { lastNetwork = networkKey; return }
      if (KeylineXftpFastest.saveQuietly(updated) != null) {
        prefs.keylineSmpDemoted.set(newOurs.joinToString("\n"))
        lastNetwork = networkKey
      }
    } catch (e: Throwable) {
      Log.e(TAG, "KeylineSmpFastest: ${e.message}")
    } finally {
      mutex.unlock()
    }
  }
}
