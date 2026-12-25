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
        }
    }

    fun onRadioWake() {
        connectSavedAccounts()
    }

    fun setOpenChat(kind: BridgeKind?, chatId: String?) {
        openChatKey = if (kind != null && chatId != null) "${kind.id}:$chatId" else null
        if (kind != null && chatId != null) {
            cancelCallback?.invoke(kind.id, chatId)
        }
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
        // 30s background poll for BlueBubbles iMessage keeps battery usage low while still delivering messages
        const val IMESSAGE_BG_POLL_MS = 30_000L

        @Volatile private var instance: BridgesRuntime? = null

        fun getOrCreate(ctx: Context, socksProxyProvider: () -> Pair<String, Int>?): BridgesRuntime {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appCtx = ctx.applicationContext
                    val store = KeystoreBridgeCipher.forContext(appCtx)
                    val bb = BlueBubblesConnector(pollIntervalMs = IMESSAGE_BG_POLL_MS)
                    val wa = WhatsAppBridgeFactory.create(appCtx, store)
                    val sig = SignalBridgeFactory.create(appCtx, store)
                    BridgesRuntime(store, bb, wa, sig, socksProxyProvider).also { instance = it }
                }
            }
        }
    }
}
