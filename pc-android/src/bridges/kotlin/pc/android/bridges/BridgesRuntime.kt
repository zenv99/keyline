package pc.android.bridges

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.store.KeystoreBridgeCipher
import pc.android.bridges.signal.SignalBridgeFactory
import pc.android.bridges.gmessages.GoogleMessagesBridgeFactory
import pc.android.bridges.meshcore.MeshCoreBridgeFactory
import pc.android.bridges.meta.MetaBridgeFactory
import pc.android.bridges.slack.SlackBridgeFactory
import pc.android.bridges.x.XBridgeFactory
import pc.android.bridges.discord.DiscordBridgeFactory
import pc.android.bridges.linkedin.LinkedInBridgeFactory
import pc.android.bridges.telegram.TelegramBridgeFactory
import pc.android.bridges.whatsapp.WhatsAppBridgeFactory
import pc.android.bridgesentry.BridgeMessageNote
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.LinkedDeviceConnector

/**
 * Shared runtime for KeyLine Bridges so WhatsApp and iMessage stay connected and notify
 * inside KeyLine's existing SimplexService foreground service (no second permanent notification).
 *
 * Lifecycle:
 * - Started by SimplexService.onStartCommand via BridgesEntry.onServiceStart.
 * - Stopped by SimplexService.onDestroy via BridgesEntry.onServiceStop.
 * - Reconnects dropped accounts on KeylineRadioWake via BridgesEntry.onRadioWake.
 * - Immediately stops receiving when the user disconnects iMessage or unlinks WhatsApp.
 */
class BridgesRuntime(
    val store: EncryptedBridgeStore,
    val blueBubbles: BridgeConnector,
    val whatsapp: LinkedDeviceConnector?,
    val signal: LinkedDeviceConnector? = null,
    val telegram: LinkedDeviceConnector? = null,
    val messenger: BridgeConnector? = null,
    val instagram: BridgeConnector? = null,
    val googleMessages: LinkedDeviceConnector? = null,
    val slack: BridgeConnector? = null,
    val meshcore: BridgeConnector? = null,
    val x: BridgeConnector? = null,
    val discord: BridgeConnector? = null,
    val linkedin: BridgeConnector? = null,
    private val socksProxyProvider: () -> Pair<String, Int>?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    @Volatile private var notifyCallback: ((BridgeMessageNote) -> Unit)? = null
    @Volatile private var cancelCallback: ((kindId: String, chatId: String) -> Unit)? = null
    @Volatile private var openChatKey: String? = null
    private var eventJobs: List<Job> = emptyList()
    private val lock = Any()

    fun startBackground(
        notify: (BridgeMessageNote) -> Unit,
        cancel: (kindId: String, chatId: String) -> Unit = { _, _ -> },
    ) {
        synchronized(lock) {
            notifyCallback = notify
            cancelCallback = cancel
            if (eventJobs.isEmpty()) {
                val jobs = mutableListOf<Job>()
                jobs += scope.launch { blueBubbles.events.collect { onBridgeEvent(it) } }
                if (whatsapp != null) {
                    jobs += scope.launch { whatsapp.events.collect { onBridgeEvent(it) } }
                }
                if (signal != null) {
                    jobs += scope.launch { signal.events.collect { onBridgeEvent(it) } }
                }
                if (telegram != null) jobs += scope.launch { telegram.events.collect { onBridgeEvent(it) } }
                if (messenger != null) jobs += scope.launch { messenger.events.collect { onBridgeEvent(it) } }
                if (instagram != null) jobs += scope.launch { instagram.events.collect { onBridgeEvent(it) } }
                if (googleMessages != null) jobs += scope.launch { googleMessages.events.collect { onBridgeEvent(it) } }
                if (slack != null) jobs += scope.launch { slack.events.collect { onBridgeEvent(it) } }
                if (meshcore != null) jobs += scope.launch { meshcore.events.collect { onBridgeEvent(it) } }
                if (x != null) jobs += scope.launch { x.events.collect { onBridgeEvent(it) } }
                if (discord != null) jobs += scope.launch { discord.events.collect { onBridgeEvent(it) } }
                if (linkedin != null) jobs += scope.launch { linkedin.events.collect { onBridgeEvent(it) } }
                eventJobs = jobs
            }
        }
        connectSavedAccounts()
    }

    fun stopBackground() {
        synchronized(lock) {
            eventJobs.forEach { it.cancel() }
            eventJobs = emptyList()
            notifyCallback = null
            cancelCallback = null
        }
        scope.launch {
            runCatching { blueBubbles.disconnect() }
            runCatching { whatsapp?.disconnect() }
            runCatching { signal?.disconnect() }
            runCatching { telegram?.disconnect() }
            runCatching { messenger?.disconnect() }
            runCatching { instagram?.disconnect() }
            runCatching { googleMessages?.disconnect() }
            runCatching { slack?.disconnect() }
            runCatching { meshcore?.disconnect() }
            runCatching { x?.disconnect() }
            runCatching { discord?.disconnect() }
            runCatching { linkedin?.disconnect() }
        }
    }

    fun onRadioWake() {
        connectSavedAccounts()
        pollImessageNow()
    }

    fun setOpenChat(kind: BridgeKind?, chatId: String?) {
        openChatKey = if (kind != null && chatId != null) "${kind.id}:${chatId}" else null
        if (kind != null && chatId != null) {
            if (!pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeChat(kind.id, chatId))) {
                cancelCallback?.invoke(kind.id, chatId)
            }
        }
    }

    fun clearChatNotification(kind: BridgeKind, chatId: String) {
        if (!pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeChat(kind.id, chatId))) {
            cancelCallback?.invoke(kind.id, chatId)
        }
    }

    /** Checks the Mac for new iMessage messages once, if iMessage is connected. */
    fun pollImessageNow() {
        val bb = blueBubbles as? BlueBubblesConnector ?: return
        if (bb.state.value is BridgeConnectionState.Connected || bb.state.value is BridgeConnectionState.Error) {
            scope.launch { runCatching { bb.pollOnce() } }
        }
    }

    /**
     * iMessage has no live push here: BlueBubbles sends new messages over a socket.io
     * connection, and KeyLine has no socket.io client, so it asks the Mac for new messages.
     * Every 30 s while KeyLine is open on screen; every 15 min while it is in the background,
     * plus once on each of KeyLine's existing idle wakes. In the background a new iMessage can
     * show up to about 15 minutes late, and later if Android delays the app.
     */
    fun setAppVisible(visible: Boolean) {
        val bb = blueBubbles as? BlueBubblesConnector ?: return
        bb.setPollIntervalMs(if (visible) IMESSAGE_OPEN_POLL_MS else IMESSAGE_BG_POLL_MS)
        if (visible) pollImessageNow()
    }

    internal fun connectSavedAccounts() {
        val accounts = store.loadAccounts()
        val bbAcc = accounts.firstOrNull { it.kind == BridgeKind.IMESSAGE_BLUEBUBBLES }
        if (bbAcc != null && blueBubbles.state.value !is BridgeConnectionState.Connected && blueBubbles.state.value !is BridgeConnectionState.Connecting) {
            val secret = store.loadSecret(bbAcc.id)
            if (secret != null) {
                scope.launch {
                    val proxy = if (bbAcc.useTorProxy) socksProxyProvider() else null
                    if (!bbAcc.useTorProxy || proxy != null) {
                        blueBubbles.connect(bbAcc, secret, proxy)
                    }
                }
            }
        }
        val waAcc = accounts.firstOrNull { it.kind == BridgeKind.WHATSAPP }
        if (waAcc != null && whatsapp != null && whatsapp.state.value !is BridgeConnectionState.Connected && whatsapp.state.value !is BridgeConnectionState.Connecting) {
            scope.launch {
                val proxy = if (waAcc.useTorProxy) socksProxyProvider() else null
                if (!waAcc.useTorProxy || proxy != null) {
                    whatsapp.connect(waAcc, secret = "", socksProxy = proxy)
                }
            }
        }
        val sigAcc = accounts.firstOrNull { it.kind == BridgeKind.SIGNAL }
        if (sigAcc != null && signal != null && signal.state.value !is BridgeConnectionState.Connected && signal.state.value !is BridgeConnectionState.Connecting) {
            scope.launch {
                val proxy = if (sigAcc.useTorProxy) socksProxyProvider() else null
                if (!sigAcc.useTorProxy || proxy != null) {
                    signal.connect(sigAcc, secret = "", socksProxy = proxy)
                }
            }
        }
        val tgAcc = accounts.firstOrNull { it.kind == BridgeKind.TELEGRAM }
        if (tgAcc != null && telegram != null && telegram.state.value !is BridgeConnectionState.Connected && telegram.state.value !is BridgeConnectionState.Connecting) {
            scope.launch {
                val proxy = if (tgAcc.useTorProxy) socksProxyProvider() else null
                if (!tgAcc.useTorProxy || proxy != null) {
                    telegram.connect(tgAcc, secret = "", socksProxy = proxy)
                }
            }
        }
    }

    private fun onBridgeEvent(event: BridgeEvent) {
        if (event is BridgeEvent.MessageReceived) {
            val msg = event.message
            if (msg.isFromMe) return
            val key = "${msg.kind.id}:${msg.chatId}"
            if (openChatKey == key) return
            notifyCallback?.invoke(
                BridgeMessageNote(
                    kindId = msg.kind.id,
                    kindLabel = msg.kind.badgeLabel,
                    chatId = msg.chatId,
                    sender = msg.senderLabel,
                    body = msg.body,
                ),
            )
        }
    }

    companion object {
        // iMessage poll while KeyLine is open on screen.
        const val IMESSAGE_OPEN_POLL_MS = 30_000L
        // iMessage poll while KeyLine is in the background. Matches KeyLine's 15 min idle wake.
        const val IMESSAGE_BG_POLL_MS = 15 * 60_000L

        @Volatile private var instance: BridgesRuntime? = null

        fun getOrCreate(ctx: Context, socksProxyProvider: () -> Pair<String, Int>?): BridgesRuntime {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appCtx = ctx.applicationContext
                    val store = KeystoreBridgeCipher.forContext(appCtx)
                    val bb = BlueBubblesConnector(pollIntervalMs = IMESSAGE_BG_POLL_MS)
                    val wa = WhatsAppBridgeFactory.create(appCtx, store)
                    val sig = SignalBridgeFactory.create(appCtx, store)
                    val tg = TelegramBridgeFactory.create(appCtx, store)
                    val msgr = MetaBridgeFactory.create(appCtx, store, BridgeKind.MESSENGER)
                    val ig = MetaBridgeFactory.create(appCtx, store, BridgeKind.INSTAGRAM)
                    val gm = GoogleMessagesBridgeFactory.create(appCtx, store)
                    val sl = SlackBridgeFactory.create(appCtx, store)
                    val mc = MeshCoreBridgeFactory.create(appCtx, store)
                    val x = XBridgeFactory.create(appCtx, store)
                    val discord = DiscordBridgeFactory.create(appCtx, store)
                    val linkedin = LinkedInBridgeFactory.create(appCtx, store)
                    BridgesRuntime(store, bb, wa, sig, tg, msgr, ig, gm, sl, mc, x, discord, linkedin, socksProxyProvider).also { instance = it }
                }
            }
        }
    }
}
