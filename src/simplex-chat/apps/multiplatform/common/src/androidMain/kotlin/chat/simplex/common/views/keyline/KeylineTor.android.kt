package chat.simplex.common.views.keyline

import android.content.Context
import chat.simplex.common.model.ChatController
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.model.NetCfg
import chat.simplex.common.model.NetworkProxy
import chat.simplex.common.platform.Log
import chat.simplex.common.platform.TAG
import chat.simplex.common.platform.chatModel
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

/**
 * Keyline 1.0.5: Tor ON by default. Keyline 1.1.0: OFF by default, opt-in via Settings > "Extra security: Tor" (see applyDefault).
 *
 * Messaging: SimpleX's own SOCKS proxy setting (upstream "Use SOCKS proxy"), pointed at the app's embedded Tor
 * (Guardian Project tor-android TorService, the instance private calls already run). Nothing new is built: while the
 * proxy is set, the SimpleX core sends every SMP/XFTP connection through it and never connects directly, so messaging is
 * fail-closed until Tor is up (same as Orbot's SOCKS mode; Briar/Cwtch also run an embedded Tor and have no clearnet path).
 * We only (1) switch the default on once, with the same timeout adjustments as the upstream toggle, and (2) keep the
 * proxy port pointed at the embedded Tor, whose SOCKS port can change between starts.
 *
 * Calls: Tor ON makes calls Tor-only (PcCallFlow, TorOnlyCallPolicy): never the relay or a direct path.
 *
 * The user can still turn Tor off in Network settings (upstream toggle). We never turn it back on after the one-time default,
 * and we never rewrite a proxy the user pointed somewhere else (e.g. Orbot on 9050).
 */
object KeylineTor {
  private const val PREFS = "keyline-tor"
  private const val K_DEFAULT_APPLIED = "default_on_applied_v1"
  private const val K_MANAGED_PORT = "managed_port" // last embedded-Tor SOCKS port we wrote into the proxy setting
  private val LOCAL = setOf("localhost", "127.0.0.1", "::1")
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** Tor ON = SimpleX uses a SOCKS proxy on this device (the embedded Tor, or Orbot if the user chose it). */
  fun isOn(): Boolean = runCatching {
    appPrefs.networkUseSocksProxy.get() && appPrefs.networkProxy.get().host.trim('[', ']') in LOCAL
  }.getOrDefault(false)

  private const val K_EXTRA = "extra_security_tor"          // Keyline 1.1.0: the Settings switch (default off)
  private const val K_MIGRATED_110 = "extra_security_migrated_v110"

  /** Keyline 1.1.0: Settings > "Extra security: Tor" (off by default). ON = Tor for messages and calls; OFF = no Tor process. */
  fun extraSecurityOn(ctx: Context): Boolean = isOn()

  /**
   * KeyLine 2.2.6: the Settings switch shows what messaging really does ([isOn]: the core's SOCKS proxy on this device),
   * not only the saved switch. Before, the switch read the saved flag, so turning the upstream SOCKS proxy off in
   * Network settings left the switch on while messages went direct (and the other way round).
   */
  fun extraSecurityFlag(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_EXTRA, false)

  /** Last local check that something listens on the proxy port (only for a proxy we don't manage, e.g. Orbot). */
  @Volatile private var proxyListening: Boolean? = null
  @Volatile private var proxyListeningPort: Int = -1

  /** KeyLine 2.2.6: inputs for [pc.security.TorRouteStatus] (honest Tor status). Cheap; no network on the caller's thread. */
  fun routeInputs(ctx: Context): pc.security.TorRouteStatus.Inputs {
    val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val proxy = runCatching { appPrefs.networkProxy.get() }.getOrNull()
    val tor = chat.simplex.common.views.call.PcCallFlow.embeddedTor()
    val port = proxy?.port ?: -1
    return pc.security.TorRouteStatus.Inputs(
      socksOn = runCatching { appPrefs.networkUseSocksProxy.get() }.getOrDefault(false),
      proxyHostLocal = proxy?.host?.trim('[', ']')?.let { it in LOCAL } == true,
      proxyPort = port,
      managedPort = if (p.contains(K_MANAGED_PORT)) p.getInt(K_MANAGED_PORT, -1) else null,
      embeddedRunning = tor?.running == true,
      embeddedReady = tor?.isReady() == true,
      embeddedSocksPort = tor?.socksPort ?: -1,
      proxyListening = if (proxyListeningPort == port) proxyListening else null,
    )
  }

  fun routeState(ctx: Context): pc.security.TorRouteStatus.State = pc.security.TorRouteStatus.decide(routeInputs(ctx))

  /** Local TCP connect to the user's own proxy port (IO thread only). Never sends anything. */
  private fun probeUserProxy(ctx: Context) {
    val i = routeInputs(ctx)
    if (pc.security.TorRouteStatus.owner(i) != pc.security.TorRouteStatus.Owner.USER_LOCAL) { proxyListening = null; return }
    val host = appPrefs.networkProxy.get().host.trim('[', ']')
    val ok = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, i.proxyPort), 500) }; true }.getOrDefault(false)
    proxyListeningPort = i.proxyPort; proxyListening = ok
  }

  /**
   * App start, before the chat core starts. Keyline 1.1.0 (27 Nov): Tor is OFF by default. Replaces the 1.0.5
   * one-time default ON. One-time migration for older installs (pc.security.ExtraSecurityMigration): keep anything the user chose
   * (their own local SOCKS proxy such as Orbot, or private calls turned on in the old Private calls screen); undo only the 1.0.5
   * default that we switched on for them; otherwise off.
   */
  fun applyDefault(ctx: Context) = runCatching {
    val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (p.getBoolean(K_MIGRATED_110, false)) return@runCatching
    val voice = ctx.getSharedPreferences(pc.android.voice.PrivateCallEngine.PREFS, Context.MODE_PRIVATE)
    val proxy = appPrefs.networkProxy.get()
    val r = pc.security.ExtraSecurityMigration.decide(
      socksOn = appPrefs.networkUseSocksProxy.get(),
      proxyHostLocal = proxy.host.trim('[', ']') in LOCAL,
      proxyPort = proxy.port,
      defaultApplied = p.getBoolean(K_DEFAULT_APPLIED, false),
      managedPort = if (p.contains(K_MANAGED_PORT)) p.getInt(K_MANAGED_PORT, -1) else null,
      callsExplicit = if (voice.contains(pc.android.voice.PrivateCallEngine.KEY_ENABLED)) voice.getBoolean(pc.android.voice.PrivateCallEngine.KEY_ENABLED, false) else null,
    )
    when (r.messaging) {
      pc.security.ExtraSecurityMigration.Messaging.SET_EMBEDDED_TOR -> ChatController.setNetCfg(proxyOnConfig(p))
      pc.security.ExtraSecurityMigration.Messaging.TURN_OFF_OUR_DEFAULT -> ChatController.setNetCfg(proxyOffConfig())
      else -> {}
    }
    voice.edit().putBoolean(pc.android.voice.PrivateCallEngine.KEY_ENABLED, r.callsOverTor).apply()
    p.edit().putBoolean(K_EXTRA, r.extraSecurity).putBoolean(K_MIGRATED_110, true).apply()
    Log.d(TAG, "keyline extra security migration: ${r.extraSecurity} (${r.reason})")
  }.onFailure { Log.e(TAG, "keyline tor migration: ${it.message}") }

  /** Upstream "Use SOCKS proxy" ON, pointed at the embedded Tor, with the same timeout adjustments as the upstream switch. */
  private fun proxyOnConfig(p: android.content.SharedPreferences): NetCfg {
    val port = p.getInt(K_MANAGED_PORT, NetworkProxy().port)
    val proxy = NetworkProxy(host = "127.0.0.1", port = port) // auth ISOLATE (upstream default): separate circuits per connection
    appPrefs.networkProxy.set(proxy)
    p.edit().putInt(K_MANAGED_PORT, port).apply()
    val def = NetCfg.defaults; val proxyDef = NetCfg.proxyDefaults
    var conf = ChatController.getNetCfg().withProxy(proxy)
    if (conf.tcpConnectTimeout == def.tcpConnectTimeout) conf = conf.copy(tcpConnectTimeout = proxyDef.tcpConnectTimeout)
    if (conf.tcpTimeout == def.tcpTimeout) conf = conf.copy(tcpTimeout = proxyDef.tcpTimeout)
    if (conf.tcpTimeoutPerKb == def.tcpTimeoutPerKb) conf = conf.copy(tcpTimeoutPerKb = proxyDef.tcpTimeoutPerKb)
    if (conf.rcvConcurrency == def.rcvConcurrency) conf = conf.copy(rcvConcurrency = proxyDef.rcvConcurrency)
    return conf
  }

  /** Upstream "Use SOCKS proxy" OFF: no proxy, proxy timeouts back to the direct defaults where unchanged. */
  private fun proxyOffConfig(): NetCfg {
    val def = NetCfg.defaults; val proxyDef = NetCfg.proxyDefaults
    var conf = ChatController.getNetCfg().copy(socksProxy = null)
    if (conf.tcpConnectTimeout == proxyDef.tcpConnectTimeout) conf = conf.copy(tcpConnectTimeout = def.tcpConnectTimeout)
    if (conf.tcpTimeout == proxyDef.tcpTimeout) conf = conf.copy(tcpTimeout = def.tcpTimeout)
    if (conf.tcpTimeoutPerKb == proxyDef.tcpTimeoutPerKb) conf = conf.copy(tcpTimeoutPerKb = def.tcpTimeoutPerKb)
    if (conf.rcvConcurrency == proxyDef.rcvConcurrency) conf = conf.copy(rcvConcurrency = def.rcvConcurrency)
    return conf
  }

  /**
   * Keyline 1.1.0: the Settings switch. ON: messages through the embedded Tor (a user's own local proxy, e.g. Orbot, is kept),
   * private calls over Tor. OFF: messages and calls direct, embedded Tor stopped (unless a call is in progress, then after it).
   * OFF never touches a non-local proxy the user set up in Advanced network settings.
   */
  private val extraMutex = kotlinx.coroutines.sync.Mutex()
  /** 2.2.11: taps run one after another in tap order (on, off, on), on their own coroutine. */
  suspend fun setExtraSecurityOrdered(ctx: Context, on: Boolean) = extraMutex.withLock { setExtraSecurity(ctx, on) }

  suspend fun setExtraSecurity(ctx: Context, on: Boolean) {
    val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    p.edit().putBoolean(K_EXTRA, on).apply()
    val cur = appPrefs.networkProxy.get()
    val localProxy = cur.host.trim('[', ']') in LOCAL
    val conf = when {
      on && !isOn() -> proxyOnConfig(p)
      !on && appPrefs.networkUseSocksProxy.get() && localProxy -> proxyOffConfig()
      else -> null
    }
    var coreApplied = true
    if (conf != null) {
      ChatController.setNetCfg(conf)
      // 2.2.6: the result used to be ignored. If the core didn't take the new config, it kept sending to the old proxy
      // (with Tor just stopped below, nothing could send or receive until the app restarted). Retry, and if it still
      // fails keep Tor running for the old config and ask for a restart (the saved setting applies on next start).
      if (chatModel.chatRunning.value == true) coreApplied = applyToCore(conf)
    }
    chat.simplex.common.views.call.PcCallFlow.setPrivateCalls(on)
    appForegroundTick?.invoke()
    if (!on && coreApplied) chat.simplex.common.views.call.PcCallFlow.torDemand()?.stopNowIfIdle()
    if (!coreApplied) {
      Log.e(TAG, "keyline tor: core did not accept the network config (extra security $on)")
      chat.simplex.common.views.helpers.AlertManager.shared.showAlertMsg(
        title = TorApplyCopy.TITLE, text = TorApplyCopy.BODY)
    }
  }

  /** New copy (14.1 Legal review before release). */
  object TorApplyCopy {
    const val TITLE = "Restart KeyLine"
    const val BODY = "Your Tor setting is saved, but KeyLine couldn't switch over yet. Close KeyLine and open it again to finish."
  }

  private suspend fun applyToCore(conf: NetCfg): Boolean {
    repeat(3) { attempt ->
      if (runCatching { ChatController.apiSetNetworkConfig(conf, showAlertOnError = false) }.getOrDefault(false)) return true
      if (attempt < 2) delay(1_000)
    }
    return false
  }

  /**
   * Start the embedded Tor and, once it's bootstrapped, point SimpleX's proxy at its SOCKS port (and re-apply the network
   * config if the core is already running). Until then SimpleX keeps using the proxy setting: connections fail, none go direct.
   *
   * Keyline 1.1.0: Tor is held for messaging only while it's needed (TorDemand / TorRunPolicy): Tor is on for messages AND
   * (Instant mode is on, or the app is open). In Battery saver / Off modes the periodic check holds it (FETCH) and it stops
   * afterwards. With Tor off for messages, nothing here keeps Tor running; calls start it on ring/dial.
   * Checks are a cheap local poll on a coroutine delay (no alarm, no wake lock): every second while Tor bootstraps, then 60 s.
   */
  fun start(ctx: Context, tor: pc.android.voice.EmbeddedTor, demand: pc.android.voice.TorDemand) {
    scope.launch {
      while (isActive) {
        val need = messagingNeedsTor()
        demand.hold(pc.security.TorRunPolicy.Reason.MESSAGING, need)
        if (need && tor.isReady()) tor.socksPort.takeIf { it > 0 }?.let { syncPort(ctx, it) }
        // 2.2.6: honest status for a proxy we don't manage (e.g. Orbot): is anything listening there?
        if (isOn()) runCatching { probeUserProxy(ctx) }
        val userProxyDown = isOn() && proxyListening == false
        delay(if (need && !tor.isReady()) 1_000 else if (userProxyDown) 5_000 else 60_000)
      }
    }
    // react at once when the app comes to the foreground or Tor is switched on in settings, instead of waiting for the poll
    appForegroundTick = { scope.launch {
      demand.hold(pc.security.TorRunPolicy.Reason.MESSAGING, messagingNeedsTor())
      if (isOn()) runCatching { probeUserProxy(ctx) }
    } }
  }

  /** Called by the app on foreground/background changes (SimplexApp.onStateChanged). */
  @Volatile var appForegroundTick: (() -> Unit)? = null

  private fun messagingNeedsTor(): Boolean = isOn() && (
    appPrefs.notificationsMode.get() == chat.simplex.common.model.NotificationsMode.SERVICE ||
      chat.simplex.common.platform.isAppOnForeground)

  /**
   * Keyline 1.1.0: periodic check (Battery saver) with Tor on for messages: hold Tor for the check and wait (bounded) until
   * it's bootstrapped, so the check isn't spent waiting for Tor. Returns the release function.
   */
  suspend fun holdForFetch(maxWaitMs: Long): () -> Unit {
    val demand = chat.simplex.common.views.call.PcCallFlow.torDemand()
    val tor = chat.simplex.common.views.call.PcCallFlow.embeddedTor()
    if (!isOn() || demand == null || tor == null) return {}
    demand.acquire(pc.security.TorRunPolicy.Reason.FETCH)
    val deadline = System.currentTimeMillis() + maxWaitMs
    while (!tor.isReady() && System.currentTimeMillis() < deadline) delay(500)
    tor.socksPort.takeIf { it > 0 && tor.isReady() }?.let { syncPort(chat.simplex.common.platform.androidAppContext, it) }
    return { demand.release(pc.security.TorRunPolicy.Reason.FETCH) }
  }

  private suspend fun syncPort(ctx: Context, port: Int) {
    val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val cur = appPrefs.networkProxy.get()
    val managed = p.getInt(K_MANAGED_PORT, -1)
    // only the proxy we set up: a user-chosen proxy (e.g. Orbot) stays as is
    if (!isOn() || cur.port != managed || cur.port == port) return
    appPrefs.networkProxy.set(cur.copy(port = port))
    p.edit().putInt(K_MANAGED_PORT, port).apply()
    if (chatModel.chatRunning.value == true) runCatching { ChatController.apiSetNetworkConfig(ChatController.getNetCfg(), showAlertOnError = false) }
    Log.d(TAG, "keyline tor: messaging proxy -> embedded Tor SOCKS")
    chat.simplex.common.KeylineDeliveryLog.log("tor", "messaging proxy port changed")
  }
}
