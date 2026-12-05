package chat.simplex.common

import chat.simplex.common.model.*
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import chat.simplex.common.views.helpers.withBGApi
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * KeyLine 2.2.11 (owner, 5 Dec 2026): use the nearest/fastest preset relays automatically. App side only, no servers of ours.
 *
 * The chat core (7.1.6, unchanged) picks a server at random from the user's ENABLED servers for every new receiving queue
 * and every file upload (and for private-routing proxies). So instead of changing the core, the app measures how fast each
 * preset relay answers and, per operator and protocol, leaves only the fastest few enabled; the core then picks at random
 * among those. The core's own rules (operator roles, a proxy from a different operator, conditions) are untouched: every
 * enabled operator keeps at least [MIN_KEEP] servers of each protocol, and the result must pass apiValidateServers first.
 *
 * Measurement: the time to get the relay's TLS reply to a standard platform TLS hello (connect + handshake, DNS excluded),
 * best of [PROBE_ROUNDS]. Nothing is sent after the hello, no certificate check is weakened (an untrusted-certificate
 * rejection still counts, because the server has answered), and no app cryptography changes.
 *
 * Never touched: custom servers, servers the user disabled, servers the user turned back on after KeyLine turned them off
 * ("pinned"), operators that are off. Existing contacts and queues keep working: a disabled server is only skipped for NEW
 * queues and uploads, and nothing is deleted. Skipped while a SOCKS proxy (Tor) is on, so no relay is contacted outside the
 * proxy. Turning the setting off turns every server KeyLine turned off back on.
 */
object KeylineRelayPick {
  const val MIN_KEEP = 2
  const val MAX_KEEP = 4
  const val BAND_RATIO = 1.5
  const val BAND_ABS_MS = 80L
  const val MIN_INTERVAL_MS = 30 * 60_000L
  const val NETWORK_CHANGE_MIN_INTERVAL_MS = 5 * 60_000L
  const val START_DELAY_MS = 15_000L
  const val PROBE_TIMEOUT_MS = 3_000
  const val PROBE_ROUNDS = 2
  const val PROBE_PARALLEL = 8

  data class Endpoint(val host: String, val port: Int?)

  /** "smp://keyhash[:pass]@host1,host2[:port]" -> first non-onion host and the port (null = protocol default). */
  fun endpoint(server: String): Endpoint? {
    val rest = server.substringAfter("://", "")
    if (rest.isEmpty()) return null
    val hostsPart = rest.substringAfter('@').substringBefore('/').substringBefore('#').substringBefore('?').trim()
    if (hostsPart.isEmpty() || hostsPart.contains('[')) return null
    val port = hostsPart.substringAfterLast(':', "").toIntOrNull()?.takeIf { it in 1..65535 }
    val hosts = (if (hostsPart.contains(':')) hostsPart.substringBeforeLast(':') else hostsPart)
      .split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val host = hosts.firstOrNull { !it.endsWith(".onion", ignoreCase = true) } ?: return null
    return Endpoint(host, port)
  }

  /** SMP relays listen on 5223 and 443; 443 passes more networks (same host, so the same round trip). XFTP is 443. */
  fun probePorts(protocol: ServerProtocol, port: Int?): List<Int> = when {
    port != null -> listOf(port)
    protocol == ServerProtocol.SMP -> listOf(443, 5223)
    else -> listOf(443)
  }

  /**
   * The servers to keep enabled in one group (one operator, one protocol). Keeps those within [BAND_RATIO] x / +[BAND_ABS_MS]
   * of the fastest, at most [MAX_KEEP], at least [MIN_KEEP] (or the whole group if it is that small). Nothing measured: all kept.
   */
  fun keepSet(group: List<String>, latencyMs: Map<String, Long?>): Set<String> {
    if (group.size <= MIN_KEEP) return group.toSet()
    val ok = group.mapNotNull { s -> latencyMs[s]?.let { s to it } }.sortedWith(compareBy({ it.second }, { it.first }))
    if (ok.isEmpty()) return group.toSet()
    val best = ok.first().second
    val limit = maxOf((best * BAND_RATIO).toLong(), best + BAND_ABS_MS)
    val keep = LinkedHashSet(ok.filter { it.second <= limit }.take(MAX_KEEP).map { it.first })
    for ((s, _) in ok) { if (keep.size >= MIN_KEEP) break; keep += s }
    for (s in group) { if (keep.size >= MIN_KEEP) break; keep += s }
    return keep
  }

  data class Target(val server: String, val protocol: ServerProtocol, val endpoint: Endpoint)

  private fun candidates(list: List<UserServer>, autoOff: Set<String>, pinned: Set<String>): List<UserServer> =
    list.filter { it.preset && !it.deleted && (it.enabled || it.server in autoOff) && it.server !in pinned && endpoint(it.server) != null }

  private fun managedOperator(ops: UserOperatorServers) = ops.operator?.enabled == true

  /** Servers worth measuring: candidates in groups big enough to choose from. */
  fun targets(servers: List<UserOperatorServers>, autoOff: Set<String>, pinned: Set<String>): List<Target> =
    servers.filter(::managedOperator).flatMap { ops ->
      listOf(ServerProtocol.SMP to ops.smpServers, ServerProtocol.XFTP to ops.xftpServers).flatMap { (p, list) ->
        val c = candidates(list, autoOff, pinned)
        if (c.size <= MIN_KEEP) emptyList() else c.map { Target(it.server, p, endpoint(it.server)!!) }
      }
    }

  data class Plan(val servers: List<UserOperatorServers>, val autoOff: Set<String>, val changed: Boolean)

  fun plan(servers: List<UserOperatorServers>, latencyMs: Map<String, Long?>, autoOff: Set<String>, pinned: Set<String>): Plan {
    val newAutoOff = autoOff.toMutableSet()
    var changed = false
    fun pick(list: List<UserServer>): List<UserServer> {
      val c = candidates(list, autoOff, pinned)
      if (c.size <= MIN_KEEP) return list
      val keep = keepSet(c.map { it.server }, latencyMs)
      val cs = c.map { it.server }.toSet()
      return list.map { s ->
        if (s.server !in cs) s else {
          val on = s.server in keep
          if (on) newAutoOff -= s.server else newAutoOff += s.server
          if (on != s.enabled) { changed = true; s.copy(enabled = on) } else s
        }
      }
    }
    val out = servers.map { ops -> if (!managedOperator(ops)) ops else ops.copy(smpServers = pick(ops.smpServers), xftpServers = pick(ops.xftpServers)) }
    val present = out.flatMap { it.smpServers + it.xftpServers }.filter { !it.deleted && !it.enabled }.map { it.server }.toSet()
    newAutoOff.retainAll(present)
    return Plan(out, newAutoOff, changed)
  }

  /** Setting turned off: every server KeyLine turned off is turned back on. */
  fun restorePlan(servers: List<UserOperatorServers>, autoOff: Set<String>): Plan {
    var changed = false
    val out = servers.map { ops ->
      fun r(list: List<UserServer>) = list.map { s -> if (s.server in autoOff && !s.enabled && !s.deleted) { changed = true; s.copy(enabled = true) } else s }
      ops.copy(smpServers = r(ops.smpServers), xftpServers = r(ops.xftpServers))
    }
    return Plan(out, emptySet(), changed)
  }

  data class State(val autoOff: Set<String> = emptySet(), val pinned: Set<String> = emptySet())

  /** The user saved servers in Settings: a server KeyLine had turned off that the user turned on stays on for good. */
  fun afterUserSave(state: State, before: List<UserOperatorServers>, after: List<UserOperatorServers>): State {
    fun m(l: List<UserOperatorServers>) = l.flatMap { it.smpServers + it.xftpServers }.filter { !it.deleted }.associate { it.server to it.enabled }
    val b = m(before); val a = m(after)
    val turnedOn = a.filter { (s, on) -> on && b[s] == false }.keys
    val turnedOff = a.filter { (s, on) -> !on && b[s] == true }.keys
    val pinned = (state.pinned + turnedOn.filter { it in state.autoOff }) - turnedOff
    val autoOff = state.autoOff.filter { a[it] == false }.toSet() - pinned
    return State(autoOff, pinned.filter { it in a }.toSet())
  }

  // Stored per user: lines "userId<TAB>A|P<TAB>server" (A = turned off by KeyLine, P = pinned on by the user).
  fun encode(all: Map<Long, State>): String = buildString {
    all.toSortedMap().forEach { (u, st) ->
      st.autoOff.sorted().forEach { append(u).append("\tA\t").append(it).append('\n') }
      st.pinned.sorted().forEach { append(u).append("\tP\t").append(it).append('\n') }
    }
  }

  fun decode(s: String?): Map<Long, State> {
    val m = mutableMapOf<Long, State>()
    s?.lineSequence()?.forEach { line ->
      val p = line.split('\t', limit = 3)
      if (p.size != 3) return@forEach
      val u = p[0].toLongOrNull() ?: return@forEach
      val st = m[u] ?: State()
      m[u] = when (p[1]) { "A" -> st.copy(autoOff = st.autoOff + p[2]); "P" -> st.copy(pinned = st.pinned + p[2]); else -> st }
    }
    return m
  }

  // ---- I/O ----

  /** One TLS hello round trip in ms (DNS excluded), or null if the relay did not answer. */
  fun probeOnceMs(host: String, port: Int, timeoutMs: Int = PROBE_TIMEOUT_MS): Long? {
    val addr = try { InetAddress.getByName(host) } catch (e: Exception) { return null }
    val start = System.nanoTime()
    fun elapsed() = (System.nanoTime() - start) / 1_000_000
    return try {
      Socket().use { raw ->
        raw.connect(InetSocketAddress(addr, port), timeoutMs)
        raw.soTimeout = timeoutMs
        val f = SSLSocketFactory.getDefault() as SSLSocketFactory
        (f.createSocket(raw, host, port, true) as SSLSocket).use { it.startHandshake() }
      }
      elapsed()
    } catch (e: SSLHandshakeException) {
      // the relay answered with a certificate the platform does not trust (relays pin their own): that is still a reply
      var c: Throwable? = e
      var certReject = false
      while (c != null) { if (c is CertificateException) { certReject = true; break }; c = c.cause }
      if (certReject) elapsed() else null
    } catch (e: Exception) {
      null
    }
  }

  fun probeMs(t: Target): Long? {
    for (port in probePorts(t.protocol, t.endpoint.port)) {
      val r = (1..PROBE_ROUNDS).mapNotNull { probeOnceMs(t.endpoint.host, port) }.minOrNull()
      if (r != null) return r
    }
    return null
  }

  private val mutex = Mutex()
  @Volatile private var lastNetworkType: UserNetworkType? = null
  @Volatile private var lastAttemptMs = 0L

  private val prefs get() = ChatModel.controller.appPrefs

  fun onChatStarted() {
    if (!PcBranding.KEYLINE) return
    withBGApi { delay(START_DELAY_MS); safeRun("start", MIN_INTERVAL_MS) }
  }

  fun onNetworkOnline(type: UserNetworkType) {
    if (!PcBranding.KEYLINE) return
    val prev = lastNetworkType
    lastNetworkType = type
    if (prev == null || prev == type) return
    withBGApi { delay(10_000); safeRun("network $prev -> $type", NETWORK_CHANGE_MIN_INTERVAL_MS) }
  }

  fun onSettingChanged(on: Boolean) {
    withBGApi { if (on) safeRun("setting on", 0L) else safeRestore() }
  }

  /** Called after the user saved servers in Settings (before = what the screen loaded, after = what was saved). */
  fun onUserSavedServers(before: List<UserOperatorServers>, after: List<UserOperatorServers>) {
    val userId = ChatModel.currentUser.value?.userId ?: return
    val all = decode(prefs.keylineRelayPickState.get()).toMutableMap()
    all[userId] = afterUserSave(all[userId] ?: State(), before, after)
    prefs.keylineRelayPickState.set(encode(all))
  }

  private suspend fun safeRun(reason: String, minIntervalMs: Long) {
    try { run(reason, minIntervalMs) } catch (e: Throwable) { Log.e(TAG, "relay pick ($reason) failed: ${e.message}") }
  }

  private suspend fun safeRestore() {
    try {
      mutex.withLock {
        val userId = ChatModel.currentUser.value?.userId ?: return
        val all = decode(prefs.keylineRelayPickState.get()).toMutableMap()
        val st = all[userId] ?: return
        val servers = ChatModel.controller.getUserServers(null) ?: return
        val p = restorePlan(servers, st.autoOff)
        if (!p.changed || ChatModel.controller.setUserServers(null, p.servers, quiet = true)) {
          all[userId] = st.copy(autoOff = emptySet())
          prefs.keylineRelayPickState.set(encode(all))
        }
      }
    } catch (e: Throwable) { Log.e(TAG, "relay pick restore failed: ${e.message}") }
  }

  private suspend fun run(reason: String, minIntervalMs: Long) { mutex.withLock {
    val m = ChatModel
    if (!prefs.keylineRelayPickAuto.get()) return
    if (prefs.networkUseSocksProxy.get()) return // Tor/SOCKS on: never contact a relay outside the proxy
    if (m.chatRunning.value != true || !m.networkInfo.value.online) return
    if (m.remoteHostId() != null) return
    val now = System.currentTimeMillis()
    val last = maxOf(prefs.keylineRelayPickLastRun.get(), lastAttemptMs)
    if (now - last < minIntervalMs) return
    lastAttemptMs = now
    val userId = m.currentUser.value?.userId ?: return
    val all = decode(prefs.keylineRelayPickState.get()).toMutableMap()
    val st = all[userId] ?: State()
    val servers = m.controller.getUserServers(null) ?: return
    val ts = targets(servers, st.autoOff, st.pinned)
    if (ts.isEmpty()) return
    val sem = Semaphore(PROBE_PARALLEL)
    val latency: Map<String, Long?> = coroutineScope {
      ts.map { t -> async(Dispatchers.IO) { sem.withPermit { t.server to probeMs(t) } } }.awaitAll().toMap()
    }
    if (latency.values.all { it == null }) return // offline or blocked: change nothing
    if (prefs.networkUseSocksProxy.get()) return
    prefs.keylineRelayPickLastRun.set(now)
    prefs.keylineRelayPickLastResult.set(ts.joinToString("\n") { t -> "${t.endpoint.host}\t${latency[t.server] ?: "-"}" })
    val p = plan(servers, latency, st.autoOff, st.pinned)
    Log.d(TAG, "relay pick ($reason): ${ts.size} measured, changed=${p.changed}")
    if (p.changed) {
      val v = m.controller.validateServers(null, p.servers) ?: return
      if (v.first.isNotEmpty()) { Log.e(TAG, "relay pick: plan rejected by core validation, nothing changed"); return }
      // the user may have edited servers while we measured: then leave theirs alone this time
      if (m.controller.getUserServers(null) != servers) return
      if (!m.controller.setUserServers(null, p.servers, quiet = true)) return
    }
    all[userId] = st.copy(autoOff = p.autoOff)
    prefs.keylineRelayPickState.set(encode(all))
  } }
}
