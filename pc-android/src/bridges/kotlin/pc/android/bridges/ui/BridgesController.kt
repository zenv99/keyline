package pc.android.bridges.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.signal.SignalConnector
import pc.android.bridges.gmessages.GoogleMessagesConnector
import pc.android.bridges.telegram.TelegramConnector
import pc.android.bridges.whatsapp.WhatsAppConnector
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeError
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgePairingEvent
import pc.bridge.api.BridgeResult
import pc.bridge.api.LinkedDeviceConnector

/** Navigation destination inside the KeyLine Bridges flow. */
sealed class BridgesRoute {
    data object Hub : BridgesRoute()
    data object BlueBubblesSetup : BridgesRoute()
    data object WhatsAppWarning : BridgesRoute()
    data object WhatsAppLink : BridgesRoute()
    data object SignalWarning : BridgesRoute()
    data object SignalLink : BridgesRoute()
    data object ChatList : BridgesRoute()
    data class ExtraSetup(val kind: BridgeKind) : BridgesRoute()
    data class Conversation(val chatId: String) : BridgesRoute()
    /** 2.2.55: one list of chats from every connected bridge. */
    data object AllMessages : BridgesRoute()
}

enum class WhatsAppPairingMode {
    QR,
    PHONE_CODE,
}

/** Immutable UI state for the Bridges hub, setup/linking, chat list, and conversation screens. */
data class ExtraBridgeState(
    val kind: BridgeKind,
    val available: Boolean = false,
    val account: BridgeAccount? = null,
    val connectionState: BridgeConnectionState = BridgeConnectionState.Disconnected,
    val useTorProxy: Boolean = false,   // 2.2.55: "Route through Tor" starts OFF
    val endpointInput: String = "",
    val secretInput: String = "",
    val secondaryInput: String = "",
    val qrData: String? = null,
    val chats: List<BridgeChat> = emptyList(),
    val messagesByChat: Map<String, List<BridgeMessage>> = emptyMap(),
) {
    val isConnected: Boolean get() = connectionState is BridgeConnectionState.Connected
}

data class BridgesUiState(
    val route: BridgesRoute = BridgesRoute.Hub,
    val activeKind: BridgeKind = BridgeKind.IMESSAGE_BLUEBUBBLES,
    // iMessage (BlueBubbles)
    val account: BridgeAccount? = null,
    val connectionState: BridgeConnectionState = BridgeConnectionState.Disconnected,
    val serverUrlInput: String = "",
    val passwordInput: String = "",
    val useTorProxy: Boolean = false,   // 2.2.55: "Route through Tor" starts OFF
    val chats: List<BridgeChat> = emptyList(),
    val messagesByChat: Map<String, List<BridgeMessage>> = emptyMap(),
    // WhatsApp (on-device linked device via whatsmeow)
    val whatsappAvailable: Boolean = true,
    val whatsappAccount: BridgeAccount? = null,
    val whatsappConnectionState: BridgeConnectionState = BridgeConnectionState.Disconnected,
    val whatsappUseTorProxy: Boolean = false,
    val whatsappPairingMode: WhatsAppPairingMode = WhatsAppPairingMode.QR,
    val whatsappQrData: String? = null,
    val whatsappCountryIso: String = DEFAULT_BRIDGE_COUNTRY.iso,
    val whatsappPhoneInput: String = "",
    val whatsappPairingCode: String? = null,
    val whatsappChats: List<BridgeChat> = emptyList(),
    val whatsappMessagesByChat: Map<String, List<BridgeMessage>> = emptyMap(),
    // Signal (on-device linked device via presage)
    val signalAvailable: Boolean = false,
    val signalAccount: BridgeAccount? = null,
    val signalConnectionState: BridgeConnectionState = BridgeConnectionState.Disconnected,
    val signalUseTorProxy: Boolean = false,
    val signalQrData: String? = null,
    val signalChats: List<BridgeChat> = emptyList(),
    val signalMessagesByChat: Map<String, List<BridgeMessage>> = emptyMap(),
    // Additional bridges (Telegram, Messenger, Instagram, Google Messages, Slack, MeshCore)
    val extraBridges: Map<BridgeKind, ExtraBridgeState> = emptyMap(),
    // Shared UI state
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val composerText: String = "",
    val isSending: Boolean = false,
    // 2.2.42: "Making your link…" while the permanent KeyLine link is read or made.
    val inviteMaking: Boolean = false,
    // 2.2.42: one-line notes under the Invite button after the invite went into the box.
    val inviteAutoAcceptNote: Boolean = false,
    val inviteMadeNote: Boolean = false,
    // 2.2.55 All messages: the bridge filter chip (null = All), and whether the open chat was opened from All messages.
    val allMessagesFilter: BridgeKind? = null,
    val conversationFromAllMessages: Boolean = false,
) {
    val isConnected: Boolean
        get() = connectionState is BridgeConnectionState.Connected

    val isWhatsAppConnected: Boolean
        get() = whatsappConnectionState is BridgeConnectionState.Connected

    val isSignalConnected: Boolean
        get() = signalConnectionState is BridgeConnectionState.Connected

    val visibleChats: List<BridgeChat>
        get() = when (activeKind) {
            BridgeKind.WHATSAPP -> whatsappChats
            BridgeKind.SIGNAL -> signalChats
            BridgeKind.IMESSAGE_BLUEBUBBLES -> chats
            else -> extraBridges[activeKind]?.chats.orEmpty()
        }

    val activeChat: BridgeChat?
        get() = (route as? BridgesRoute.Conversation)?.let { r ->
            visibleChats.firstOrNull { it.id == r.chatId }
                ?: chats.firstOrNull { it.id == r.chatId }
                ?: whatsappChats.firstOrNull { it.id == r.chatId }
                ?: signalChats.firstOrNull { it.id == r.chatId }
                ?: extraBridges.values.asSequence().flatMap { it.chats.asSequence() }.firstOrNull { it.id == r.chatId }
        }

    val activeMessages: List<BridgeMessage>
        get() = (route as? BridgesRoute.Conversation)?.let { r ->
            when (activeKind) {
                BridgeKind.WHATSAPP -> whatsappMessagesByChat[r.chatId]
                BridgeKind.SIGNAL -> signalMessagesByChat[r.chatId]
                BridgeKind.IMESSAGE_BLUEBUBBLES -> messagesByChat[r.chatId]
                else -> extraBridges[activeKind]?.messagesByChat?.get(r.chatId)
            } ?: messagesByChat[r.chatId] ?: whatsappMessagesByChat[r.chatId] ?: signalMessagesByChat[r.chatId]
                ?: extraBridges.values.firstNotNullOfOrNull { it.messagesByChat[r.chatId] }
        }.orEmpty()
}

/**
 * Pure Kotlin controller / ViewModel for KeyLine Bridges.
 * Coordinates [EncryptedBridgeStore], [BlueBubblesConnector], and [LinkedDeviceConnector] (WhatsApp)
 * without touching the main chat-core database.
 */
class BridgesController(
    private val store: EncryptedBridgeStore,
    private val blueBubbles: BridgeConnector,
    private val whatsapp: LinkedDeviceConnector? = null,
    private val signal: LinkedDeviceConnector? = null,
    private val socksProxyProvider: () -> Pair<String, Int>? = { null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onActiveChatChanged: (BridgeKind?, String?) -> Unit = { _, _ -> },
    // 2.2.42: gives the user's permanent KeyLine address as https://keyline.tech/c#... (set by the app through BridgesEntry).
    private val inviteLinkProvider: suspend () -> pc.android.bridgesentry.BridgeInviteLink =
        { pc.android.bridgesentry.BridgeInviteLink(null) },
    private val telegram: BridgeConnector? = null,
    private val messenger: BridgeConnector? = null,
    private val instagram: BridgeConnector? = null,
    private val googleMessages: BridgeConnector? = null,
    private val slack: BridgeConnector? = null,
    private val meshcore: BridgeConnector? = null,
    private val x: BridgeConnector? = null,
    private val discord: BridgeConnector? = null,
    private val linkedin: BridgeConnector? = null,
    telegramAvailable: Boolean = telegram != null,
    messengerAvailable: Boolean = messenger != null,
    instagramAvailable: Boolean = instagram != null,
    googleMessagesAvailable: Boolean = googleMessages != null,
    slackAvailable: Boolean = slack != null,
    meshcoreAvailable: Boolean = meshcore != null,
    xAvailable: Boolean = x != null,
    discordAvailable: Boolean = discord != null,
    linkedinAvailable: Boolean = linkedin != null,
) {
    private val extraRouteEpoch = mutableMapOf<BridgeKind, Int>()

    private fun extraEpoch(kind: BridgeKind): Int = synchronized(extraRouteEpoch) { extraRouteEpoch[kind] ?: 0 }

    private fun bumpExtraEpoch(kind: BridgeKind): Int = synchronized(extraRouteEpoch) {
        val next = (extraRouteEpoch[kind] ?: 0) + 1
        extraRouteEpoch[kind] = next
        next
    }

    // Connections that have been started but may not have published Connecting yet.
    private val extraInFlight = mutableMapOf<BridgeKind, Int>()
    private val extraRouteMutex = mutableMapOf<BridgeKind, Mutex>()

    private fun beginExtraConnect(kind: BridgeKind) = synchronized(extraInFlight) {
        extraInFlight[kind] = (extraInFlight[kind] ?: 0) + 1
    }

    private fun endExtraConnect(kind: BridgeKind) = synchronized(extraInFlight) {
        val next = (extraInFlight[kind] ?: 1) - 1
        if (next <= 0) extraInFlight.remove(kind) else extraInFlight[kind] = next
    }

    private fun extraConnectInFlight(kind: BridgeKind): Boolean =
        synchronized(extraInFlight) { (extraInFlight[kind] ?: 0) > 0 }

    private fun extraMutex(kind: BridgeKind): Mutex = synchronized(extraRouteMutex) {
        extraRouteMutex.getOrPut(kind) { Mutex() }
    }

    // Set when a connect or pairing starts. Cleared only when that bridge is unlinked.
    // The screen copy can lag behind the connector, so Tor changes do not use the screen.
    private val extraSessionStarted = mutableSetOf<BridgeKind>()

    private fun markExtraSession(kind: BridgeKind) = synchronized(extraSessionStarted) {
        extraSessionStarted.add(kind)
    }

    private fun clearExtraSession(kind: BridgeKind) = synchronized(extraSessionStarted) {
        extraSessionStarted.remove(kind)
    }

    private fun extraSessionActive(kind: BridgeKind): Boolean =
        synchronized(extraSessionStarted) { kind in extraSessionStarted }

    private fun extraWantsTor(kind: BridgeKind, stored: Boolean): Boolean =
        stored || _ui.value.extraBridges[kind]?.useTorProxy == true

    private val extraConnectors: Map<BridgeKind, BridgeConnector> = buildMap {
        if (telegram != null) put(BridgeKind.TELEGRAM, telegram)
        if (messenger != null) put(BridgeKind.MESSENGER, messenger)
        if (instagram != null) put(BridgeKind.INSTAGRAM, instagram)
        if (googleMessages != null) put(BridgeKind.GOOGLE_MESSAGES, googleMessages)
        if (slack != null) put(BridgeKind.SLACK, slack)
        if (meshcore != null) put(BridgeKind.MESHCORE, meshcore)
        if (x != null) put(BridgeKind.X, x)
        if (discord != null) put(BridgeKind.DISCORD, discord)
        if (linkedin != null) put(BridgeKind.LINKEDIN, linkedin)
    }

    private val _ui = MutableStateFlow(
        BridgesUiState(
            whatsappAvailable = whatsapp != null,
            signalAvailable = signal != null,
            extraBridges = mapOf(
                BridgeKind.TELEGRAM to ExtraBridgeState(BridgeKind.TELEGRAM, available = telegramAvailable && telegram != null),
                BridgeKind.MESSENGER to ExtraBridgeState(BridgeKind.MESSENGER, available = messengerAvailable && messenger != null),
                BridgeKind.INSTAGRAM to ExtraBridgeState(BridgeKind.INSTAGRAM, available = instagramAvailable && instagram != null),
                BridgeKind.GOOGLE_MESSAGES to ExtraBridgeState(BridgeKind.GOOGLE_MESSAGES, available = googleMessagesAvailable && googleMessages != null),
                BridgeKind.SLACK to ExtraBridgeState(BridgeKind.SLACK, available = slackAvailable && slack != null),
                BridgeKind.MESHCORE to ExtraBridgeState(BridgeKind.MESHCORE, available = meshcoreAvailable && meshcore != null, useTorProxy = false),
                BridgeKind.X to ExtraBridgeState(BridgeKind.X, available = xAvailable && x != null),
                BridgeKind.DISCORD to ExtraBridgeState(BridgeKind.DISCORD, available = discordAvailable && discord != null),
                BridgeKind.LINKEDIN to ExtraBridgeState(BridgeKind.LINKEDIN, available = linkedinAvailable && linkedin != null),
            ),
        ),
    )
    val ui: StateFlow<BridgesUiState> = _ui.asStateFlow()

    // Unsent text and invite notes per chat, kept in memory only (never written to disk or logs), so text or an
    // invite from one chat never shows in, or is sent to, another chat. Keyed by network and chat id.
    private class ChatDraft(val text: String = "", val madeNote: Boolean = false, val autoNote: Boolean = false)
    private val drafts = HashMap<Pair<BridgeKind, String>, ChatDraft>()
    private val draftLock = Any()
    private var inviteMakingFor: Pair<BridgeKind, String>? = null

    // Send errors for a chat the user had left, kept in memory only, so the chat shows its own error when opened again.
    private val sendErrors = HashMap<Pair<BridgeKind, String>, String>()

    private fun sendErrorOf(key: Pair<BridgeKind, String>): String? = synchronized(draftLock) { sendErrors[key] }

    // The kept send error of the chat on screen, if any. A chat list refresh must not wipe it.
    private fun keptSendErrorOnScreen(state: BridgesUiState): String? = openKey(state)?.let { sendErrorOf(it) }

    private fun openKey(state: BridgesUiState): Pair<BridgeKind, String>? =
        (state.route as? BridgesRoute.Conversation)?.let { state.activeKind to it.chatId }

    private fun draftOf(key: Pair<BridgeKind, String>): ChatDraft = synchronized(draftLock) { drafts[key] ?: ChatDraft() }

    private fun editDraft(key: Pair<BridgeKind, String>, change: (ChatDraft) -> ChatDraft) = synchronized(draftLock) {
        val d = change(drafts[key] ?: ChatDraft())
        if (d.text.isEmpty() && !d.madeNote && !d.autoNote) drafts.remove(key) else drafts[key] = d
    }

    /** Shows [key]'s own draft, notes and "making" state in the message box. */
    private fun BridgesUiState.withDraft(key: Pair<BridgeKind, String>?): BridgesUiState {
        val d = if (key == null) ChatDraft() else draftOf(key)
        val making = key != null && synchronized(draftLock) { inviteMakingFor == key }
        return copy(composerText = d.text, inviteMadeNote = d.madeNote, inviteAutoAcceptNote = d.autoNote, inviteMaking = making)
    }

    private fun saveOpenDraft(state: BridgesUiState) {
        val key = openKey(state) ?: return
        editDraft(key) { ChatDraft(state.composerText, state.inviteMadeNote, state.inviteAutoAcceptNote) }
    }

    private fun dropDrafts(kind: BridgeKind) = synchronized(draftLock) {
        drafts.keys.removeAll { it.first == kind }
        sendErrors.keys.removeAll { it.first == kind }
        if (inviteMakingFor?.first == kind) inviteMakingFor = null
    }

    init {
        scope.launch {
            blueBubbles.state.collect { st ->
                _ui.update { it.copy(connectionState = st) }
            }
        }
        scope.launch {
            blueBubbles.events.collect { event ->
                handleImessageEvent(event)
            }
        }
        if (whatsapp != null) {
            scope.launch {
                whatsapp.state.collect { st ->
                    _ui.update { it.copy(whatsappConnectionState = st) }
                }
            }
            scope.launch {
                whatsapp.events.collect { event ->
                    handleWhatsAppEvent(event)
                }
            }
        }
        if (signal != null) {
            scope.launch {
                signal.state.collect { st ->
                    _ui.update { it.copy(signalConnectionState = st) }
                }
            }
            scope.launch {
                signal.events.collect { event ->
                    handleSignalEvent(event)
                }
            }
        }
        extraConnectors.forEach { (kind, conn) ->
            scope.launch {
                conn.state.collect { st ->
                    updateExtra(kind) { it.copy(connectionState = st) }
                }
            }
            scope.launch {
                conn.events.collect { event ->
                    handleExtraEvent(kind, event)
                }
            }
        }
    }

    private fun updateExtra(kind: BridgeKind, transform: (ExtraBridgeState) -> ExtraBridgeState) {
        _ui.update { state ->
            val cur = state.extraBridges[kind] ?: ExtraBridgeState(kind)
            state.copy(extraBridges = state.extraBridges + (kind to transform(cur)))
        }
    }

    private fun handleExtraEvent(kind: BridgeKind, event: BridgeEvent) {
        when (event) {
            is BridgeEvent.ConnectionChanged -> {
                updateExtra(kind) { it.copy(connectionState = event.state) }
                if (event.state is BridgeConnectionState.Connected) {
                    _ui.update { it.copy(isBusy = false, statusMessage = "Connected", errorMessage = null) }
                } else if (event.state is BridgeConnectionState.Error) {
                    val errState = event.state as BridgeConnectionState.Error
                    _ui.update { it.copy(isBusy = false, errorMessage = errState.error.userMessage) }
                }
            }
            is BridgeEvent.PairingUpdated -> when (val p = event.pairing) {
                is BridgePairingEvent.QrCode -> {
                    updateExtra(kind) { it.copy(qrData = p.qrData) }
                    _ui.update { it.copy(isBusy = false, statusMessage = "Scan the QR code.", errorMessage = null) }
                }
                is BridgePairingEvent.Linked -> {
                    val curExtra = _ui.value.extraBridges[kind] ?: ExtraBridgeState(kind)
                    val acc = curExtra.account ?: BridgeAccount(
                        id = defaultExtraAccountId(kind),
                        kind = kind,
                        label = p.displayLabel.ifBlank { kind.displayName },
                        endpoint = p.deviceId,
                        useTorProxy = curExtra.useTorProxy,
                        createdAtMs = System.currentTimeMillis(),
                    )
                    store.saveAccount(acc, secret = "")
                    updateExtra(kind) { it.copy(account = acc, qrData = null) }
                    _ui.update {
                        it.copy(
                            activeKind = kind,
                            route = BridgesRoute.ChatList,
                            isBusy = false,
                            statusMessage = "Connected",
                            errorMessage = null,
                        )
                    }
                    scope.launch { refreshChatsInternal(kind, acc.id) }
                }
                is BridgePairingEvent.Failed -> {
                    _ui.update { it.copy(isBusy = false, errorMessage = p.error.userMessage) }
                }
                else -> Unit
            }
            is BridgeEvent.ChatUpdated -> {
                val accId = _ui.value.extraBridges[kind]?.account?.id ?: event.chat.accountId
                updateExtra(kind) { ex ->
                    val updated = (ex.chats.filterNot { it.id == event.chat.id } + event.chat)
                        .sortedByDescending { it.lastMessageAtMs }
                    store.saveChats(accId, updated)
                    ex.copy(chats = updated)
                }
            }
            is BridgeEvent.MessageReceived -> {
                val refreshed = store.loadMessages(event.message.accountId, event.message.chatId)
                updateExtra(kind) { ex ->
                    ex.copy(messagesByChat = ex.messagesByChat + (event.message.chatId to refreshed))
                }
            }
            else -> Unit
        }
    }

    private fun handleImessageEvent(event: BridgeEvent) {
        when (event) {
            is BridgeEvent.ChatUpdated -> {
                val accountId = _ui.value.account?.id ?: return
                val updated = (_ui.value.chats.filterNot { it.id == event.chat.id } + event.chat)
                    .sortedByDescending { it.lastMessageAtMs }
                store.saveChats(accountId, updated)
                _ui.update { it.copy(chats = updated) }
            }
            is BridgeEvent.MessageReceived -> {
                store.appendMessage(event.message)
                val refreshed = store.loadMessages(event.message.accountId, event.message.chatId)
                _ui.update { cur ->
                    cur.copy(messagesByChat = cur.messagesByChat + (event.message.chatId to refreshed))
                }
            }
            else -> Unit
        }
    }

    private fun handleWhatsAppEvent(event: BridgeEvent) {
        when (event) {
            is BridgeEvent.PairingUpdated -> when (val p = event.pairing) {
                is BridgePairingEvent.QrCode -> {
                    _ui.update { cur ->
                        if (cur.whatsappPairingMode == WhatsAppPairingMode.PHONE_CODE) {
                            cur.copy(whatsappQrData = p.qrData)
                        } else {
                            cur.copy(
                                isBusy = false,
                                whatsappQrData = p.qrData,
                                statusMessage = "Scan this code in WhatsApp.",
                                errorMessage = null,
                            )
                        }
                    }
                }
                is BridgePairingEvent.PairingCode -> {
                    _ui.update {
                        it.copy(
                            isBusy = false,
                            whatsappPairingCode = p.code,
                            statusMessage = "Enter this code in WhatsApp.",
                            errorMessage = null,
                        )
                    }
                }
                is BridgePairingEvent.Linked -> {
                    val existing = _ui.value.whatsappAccount ?: BridgeAccount(
                        id = event.accountId,
                        kind = BridgeKind.WHATSAPP,
                        label = "WhatsApp",
                        endpoint = p.deviceId,
                        useTorProxy = _ui.value.whatsappUseTorProxy,
                        createdAtMs = System.currentTimeMillis(),
                    )
                    val linked = existing.copy(endpoint = p.deviceId.ifBlank { existing.endpoint })
                    store.saveAccount(linked, secret = "")
                    _ui.update {
                        it.copy(
                            whatsappAccount = linked,
                            whatsappQrData = null,
                            whatsappPairingCode = null,
                            isBusy = false,
                            statusMessage = "Linked",
                            errorMessage = null,
                            activeKind = BridgeKind.WHATSAPP,
                            route = BridgesRoute.ChatList,
                        )
                    }
                    refreshChats()
                }
                is BridgePairingEvent.Failed -> {
                    _ui.update {
                        it.copy(
                            isBusy = false,
                            whatsappQrData = null,
                            statusMessage = null,
                            errorMessage = p.error.userMessage,
                        )
                    }
                }
            }
            is BridgeEvent.ChatUpdated -> {
                val accId = _ui.value.whatsappAccount?.id ?: event.chat.accountId
                val updated = (_ui.value.whatsappChats.filterNot { it.id == event.chat.id } + event.chat)
                    .sortedByDescending { it.lastMessageAtMs }
                store.saveChats(accId, updated)
                _ui.update { it.copy(whatsappChats = updated) }
            }
            is BridgeEvent.MessageReceived -> {
                val refreshed = store.loadMessages(event.message.accountId, event.message.chatId)
                _ui.update { cur ->
                    cur.copy(whatsappMessagesByChat = cur.whatsappMessagesByChat + (event.message.chatId to refreshed))
                }
            }
            is BridgeEvent.MessageStatusChanged -> {
                val accId = _ui.value.whatsappAccount?.id ?: return
                val refreshed = store.loadMessages(accId, event.chatId)
                _ui.update { cur ->
                    cur.copy(whatsappMessagesByChat = cur.whatsappMessagesByChat + (event.chatId to refreshed))
                }
            }
            is BridgeEvent.LoggedOut -> {
                _ui.update {
                    it.copy(
                        whatsappQrData = null,
                        whatsappPairingCode = null,
                        statusMessage = null,
                        errorMessage = "WhatsApp was unlinked. Link again.",
                    )
                }
            }
            else -> Unit
        }
    }

    private fun handleSignalEvent(event: BridgeEvent) {
        when (event) {
            is BridgeEvent.PairingUpdated -> when (val p = event.pairing) {
                is BridgePairingEvent.QrCode -> _ui.update {
                    it.copy(isBusy = false, signalQrData = p.qrData, statusMessage = "Scan this code in Signal.", errorMessage = null)
                }
                is BridgePairingEvent.Linked -> {
                    val existing = _ui.value.signalAccount ?: BridgeAccount(
                        id = event.accountId,
                        kind = BridgeKind.SIGNAL,
                        label = "Signal",
                        endpoint = p.deviceId,
                        useTorProxy = _ui.value.signalUseTorProxy,
                        createdAtMs = System.currentTimeMillis(),
                    )
                    val linked = existing.copy(endpoint = p.deviceId.ifBlank { existing.endpoint })
                    store.saveAccount(linked, secret = "")
                    _ui.update {
                        it.copy(
                            signalAccount = linked,
                            signalQrData = null,
                            isBusy = false,
                            statusMessage = "Linked",
                            errorMessage = null,
                            activeKind = BridgeKind.SIGNAL,
                            route = BridgesRoute.ChatList,
                        )
                    }
                    refreshChats()
                }
                is BridgePairingEvent.Failed -> _ui.update {
                    it.copy(isBusy = false, signalQrData = null, statusMessage = null, errorMessage = p.error.userMessage)
                }
                else -> Unit
            }
            is BridgeEvent.ChatUpdated -> {
                val accId = _ui.value.signalAccount?.id ?: event.chat.accountId
                val updated = (_ui.value.signalChats.filterNot { it.id == event.chat.id } + event.chat)
                    .sortedByDescending { it.lastMessageAtMs }
                store.saveChats(accId, updated)
                _ui.update { it.copy(signalChats = updated) }
            }
            is BridgeEvent.MessageReceived -> {
                val refreshed = store.loadMessages(event.message.accountId, event.message.chatId)
                _ui.update { cur -> cur.copy(signalMessagesByChat = cur.signalMessagesByChat + (event.message.chatId to refreshed)) }
            }
            is BridgeEvent.MessageStatusChanged -> {
                val accId = _ui.value.signalAccount?.id ?: return
                val refreshed = store.loadMessages(accId, event.chatId)
                _ui.update { cur -> cur.copy(signalMessagesByChat = cur.signalMessagesByChat + (event.chatId to refreshed)) }
            }
            is BridgeEvent.LoggedOut -> _ui.update {
                it.copy(signalQrData = null, statusMessage = null, errorMessage = "Signal was unlinked. Link again.")
            }
            else -> Unit
        }
    }

    /** Load any saved bridge accounts and cached chats from the encrypted store. */
    fun loadSaved() {
        val accounts = store.loadAccounts()
        val imessage = accounts.firstOrNull { it.kind == BridgeKind.IMESSAGE_BLUEBUBBLES }
        val wa = accounts.firstOrNull { it.kind == BridgeKind.WHATSAPP }
        val sig = accounts.firstOrNull { it.kind == BridgeKind.SIGNAL }

        val bbChats = imessage?.let { store.loadChats(it.id) }.orEmpty()
        val bbMsgs = imessage?.let { acc -> bbChats.associate { c -> c.id to store.loadMessages(acc.id, c.id) } }.orEmpty()

        val waChats = wa?.let { store.loadChats(it.id) }.orEmpty()
        val waMsgs = wa?.let { acc -> waChats.associate { c -> c.id to store.loadMessages(acc.id, c.id) } }.orEmpty()
        val sigChats = sig?.let { store.loadChats(it.id) }.orEmpty()
        val sigMsgs = sig?.let { acc -> sigChats.associate { c -> c.id to store.loadMessages(acc.id, c.id) } }.orEmpty()

        _ui.update {
            it.copy(
                account = imessage ?: it.account,
                serverUrlInput = imessage?.endpoint ?: it.serverUrlInput,
                useTorProxy = imessage?.useTorProxy ?: it.useTorProxy,
                chats = bbChats,
                messagesByChat = bbMsgs,
                whatsappAccount = wa ?: it.whatsappAccount,
                whatsappUseTorProxy = wa?.useTorProxy ?: it.whatsappUseTorProxy,
                whatsappChats = waChats,
                whatsappMessagesByChat = waMsgs,
                signalAccount = sig ?: it.signalAccount,
                signalUseTorProxy = sig?.useTorProxy ?: it.signalUseTorProxy,
                signalChats = sigChats,
                signalMessagesByChat = sigMsgs,
            )
        }

        if (imessage != null) {
            val secret = store.loadSecret(imessage.id)
            if (secret != null) {
                scope.launch {
                    val proxy = if (imessage.useTorProxy) socksProxyProvider() else null
                    if (blueBubbles.connect(imessage, secret, proxy) is BridgeResult.Ok) {
                        refreshChatsInternal(BridgeKind.IMESSAGE_BLUEBUBBLES, imessage.id)
                    }
                }
            }
        }
        if (wa != null && whatsapp != null) {
            scope.launch {
                val proxy = if (wa.useTorProxy) socksProxyProvider() else null
                if (whatsapp.connect(wa, secret = "", socksProxy = proxy) is BridgeResult.Ok) {
                    refreshChatsInternal(BridgeKind.WHATSAPP, wa.id)
                }
            }
        }
        if (sig != null && signal != null) {
            scope.launch {
                val proxy = if (sig.useTorProxy) socksProxyProvider() else null
                if (!sig.useTorProxy || proxy != null) {
                    if (signal.connect(sig, secret = "", socksProxy = proxy) is BridgeResult.Ok) {
                        refreshChatsInternal(BridgeKind.SIGNAL, sig.id)
                    }
                }
            }
        }
        extraConnectors.forEach { (kind, conn) ->
            val acc = accounts.firstOrNull { it.kind == kind }
            if (acc != null) {
                val cList = store.loadChats(acc.id)
                val mMap = cList.associate { c -> c.id to store.loadMessages(acc.id, c.id) }
                updateExtra(kind) {
                    it.copy(
                        account = acc,
                        useTorProxy = acc.useTorProxy,
                        endpointInput = acc.endpoint,
                        chats = cList,
                        messagesByChat = mMap,
                    )
                }
                val epoch = extraEpoch(kind)
                beginExtraConnect(kind)
                markExtraSession(kind)
                scope.launch {
                    try {
                        extraMutex(kind).withLock {
                            val secret = store.loadSecret(acc.id).orEmpty()
                            val latest = store.loadAccounts().firstOrNull { it.id == acc.id } ?: acc
                            if (extraEpoch(kind) != epoch) return@withLock
                            val wantTor = extraWantsTor(kind, latest.useTorProxy)
                            val proxy = if (wantTor) socksProxyProvider() else null
                            if (wantTor && proxy == null) {
                                conn.disconnect()
                                return@withLock
                            }
                            val routed = latest.copy(useTorProxy = wantTor)
                            val ok = conn.connect(routed, secret, proxy) is BridgeResult.Ok
                            if (extraEpoch(kind) != epoch) {
                                conn.disconnect()
                                return@withLock
                            }
                            if (ok) {
                                refreshChatsInternal(kind, latest.id)
                            }
                        }
                    } finally {
                        endExtraConnect(kind)
                    }
                }
            }
        }
    }

    fun loadMediaBytes(accountId: String, mediaId: String): ByteArray? =
        store.loadMediaBlob(accountId, mediaId)

    // ---- Input handlers ----

    fun onServerUrlChanged(value: String) {
        _ui.update { it.copy(serverUrlInput = value, errorMessage = null, statusMessage = null) }
    }

    fun onPasswordChanged(value: String) {
        _ui.update { it.copy(passwordInput = value, errorMessage = null, statusMessage = null) }
    }

    /** Tor changes from the main Bridges page. Existing accounts keep the choice after reopening setup. */
    fun onHubTorChanged(kind: BridgeKind, enabled: Boolean) {
        when (kind) {
            BridgeKind.IMESSAGE_BLUEBUBBLES -> {
                onUseTorChanged(enabled)
                val acc = _ui.value.account ?: return
                if (runCatching { store.updateAccountTorProxy(acc.id, enabled) }.isSuccess) {
                    _ui.update { it.copy(account = acc.copy(useTorProxy = enabled)) }
                } else _ui.update { it.copy(errorMessage = "Couldn't save the Tor setting.") }
                if (enabled) {
                    _ui.update { it.copy(connectionState = BridgeConnectionState.Disconnected) }
                    scope.launch { runCatching { blueBubbles.disconnect() } }
                }
            }
            BridgeKind.WHATSAPP -> {
                onWhatsAppUseTorChanged(enabled)
                val acc = _ui.value.whatsappAccount ?: return
                if (runCatching { store.updateAccountTorProxy(acc.id, enabled) }.isSuccess) {
                    _ui.update { it.copy(whatsappAccount = acc.copy(useTorProxy = enabled)) }
                } else _ui.update { it.copy(errorMessage = "Couldn't save the Tor setting.") }
                if (enabled) {
                    _ui.update { it.copy(whatsappConnectionState = BridgeConnectionState.Disconnected) }
                    scope.launch { runCatching { whatsapp?.disconnect() } }
                }
            }
            BridgeKind.SIGNAL, BridgeKind.MESHCORE -> Unit
            else -> onExtraUseTorChanged(kind, enabled)
        }
    }

    fun onUseTorChanged(enabled: Boolean) {
        _ui.update { it.copy(useTorProxy = enabled, errorMessage = null) }
    }

    fun onWhatsAppUseTorChanged(enabled: Boolean) {
        _ui.update { it.copy(whatsappUseTorProxy = enabled, errorMessage = null) }
    }

    fun onSignalUseTorChanged(enabled: Boolean) {
        _ui.update { it.copy(signalUseTorProxy = enabled, errorMessage = null) }
    }

    fun onWhatsAppPairingModeChanged(mode: WhatsAppPairingMode) {
        _ui.update { it.copy(whatsappPairingMode = mode, errorMessage = null, statusMessage = null) }
    }

    fun onWhatsAppCountryChanged(iso: String) {
        val validIso = bridgeCountryByIso(iso).iso
        _ui.update { it.copy(whatsappCountryIso = validIso, errorMessage = null, statusMessage = null) }
    }

    fun onWhatsAppPhoneChanged(value: String) {
        _ui.update { it.copy(whatsappPhoneInput = value, errorMessage = null, statusMessage = null) }
    }

    private val inviteInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 2.2.42 "Invite to KeyLine": puts the invite text and the user's permanent KeyLine link into the message box.
     * Never sends. Keeps any draft and adds the invite after it. A second tap while the link is being made, or when the
     * invite is already in the box, does nothing. If the link can't be made, the box stays as it was.
     */
    fun inviteToKeyLine() {
        val cur = _ui.value
        val key = openKey(cur) ?: return
        if (KeylineBridgeInvite.alreadyIn(cur.composerText)) return
        if (!inviteInFlight.compareAndSet(false, true)) return
        synchronized(draftLock) { inviteMakingFor = key }
        _ui.update { it.copy(inviteMaking = true, errorMessage = null) }
        scope.launch {
            val res = try { inviteLinkProvider() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            val link = res?.link
            val ok = KeylineBridgeInvite.isKeylineLink(link)
            synchronized(draftLock) { if (inviteMakingFor == key) inviteMakingFor = null }
            // The invite goes into the chat where Invite was tapped, even if another chat is open now.
            if (ok && accountLinked(key.first)) {
                editDraft(key) { d ->
                    ChatDraft(KeylineBridgeInvite.append(d.text, link!!), d.madeNote || res!!.madePermanentLink, d.autoNote || res.autoAcceptOn)
                }
            }
            _ui.update { st ->
                val here = openKey(st) == key
                when {
                    !ok && here -> st.withDraft(key).copy(inviteMaking = false, errorMessage = KeylineBridgeInvite.FAILED,
                        inviteAutoAcceptNote = false, inviteMadeNote = false)
                    else -> st.withDraft(openKey(st))
                }
            }
            if (!ok) editDraft(key) { ChatDraft(it.text) }
            inviteInFlight.set(false)
        }
    }

    private fun accountLinked(kind: BridgeKind): Boolean = when (kind) {
        BridgeKind.WHATSAPP -> _ui.value.whatsappAccount != null
        BridgeKind.SIGNAL -> _ui.value.signalAccount != null
        BridgeKind.IMESSAGE_BLUEBUBBLES -> _ui.value.account != null
        else -> _ui.value.extraBridges[kind]?.account != null
    }

    fun onComposerChanged(value: String) {
        _ui.update { st ->
            openKey(st)?.let { key -> editDraft(key) { ChatDraft(value, it.madeNote, it.autoNote) } }
            st.copy(composerText = value)
        }
    }

    // ---- Navigation ----

    fun openBlueBubblesCard() {
        val cur = _ui.value
        val next = if (cur.account != null) BridgesRoute.ChatList else BridgesRoute.BlueBubblesSetup
        _ui.update {
            it.copy(
                activeKind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                route = next,
                errorMessage = null,
                statusMessage = null,
            )
        }
        if (next == BridgesRoute.ChatList && cur.account != null && cur.isConnected) {
            refreshChats()
        }
    }

    fun openBlueBubblesSetup() {
        val acc = _ui.value.account
        _ui.update {
            it.copy(
                activeKind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                route = BridgesRoute.BlueBubblesSetup,
                serverUrlInput = acc?.endpoint ?: it.serverUrlInput,
                useTorProxy = acc?.useTorProxy ?: it.useTorProxy,
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun openWhatsAppCard() {
        val cur = _ui.value
        if (!cur.whatsappAvailable) return
        val next = if (cur.whatsappAccount != null) BridgesRoute.ChatList else BridgesRoute.WhatsAppWarning
        _ui.update {
            it.copy(
                activeKind = BridgeKind.WHATSAPP,
                route = next,
                errorMessage = null,
                statusMessage = null,
            )
        }
        if (next == BridgesRoute.ChatList && cur.whatsappAccount != null) {
            refreshChats()
        }
    }

    fun acceptWhatsAppWarning() {
        _ui.update {
            it.copy(
                activeKind = BridgeKind.WHATSAPP,
                route = BridgesRoute.WhatsAppLink,
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun openWhatsAppSettings() {
        _ui.update {
            it.copy(
                activeKind = BridgeKind.WHATSAPP,
                route = BridgesRoute.WhatsAppLink,
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun openSignalCard() {
        val cur = _ui.value
        if (!cur.signalAvailable) return
        val next = if (cur.signalAccount != null) BridgesRoute.ChatList else BridgesRoute.SignalWarning
        _ui.update { it.copy(activeKind = BridgeKind.SIGNAL, route = next, errorMessage = null, statusMessage = null) }
        if (next == BridgesRoute.ChatList && cur.signalAccount != null) refreshChats()
    }

    fun acceptSignalWarning() {
        _ui.update { it.copy(activeKind = BridgeKind.SIGNAL, route = BridgesRoute.SignalLink, errorMessage = null, statusMessage = null) }
    }

    fun openSignalSettings() {
        _ui.update { it.copy(activeKind = BridgeKind.SIGNAL, route = BridgesRoute.SignalLink, errorMessage = null, statusMessage = null) }
    }

    fun openActiveSettings() {
        val kind = _ui.value.activeKind
        when (kind) {
            BridgeKind.WHATSAPP -> openWhatsAppSettings()
            BridgeKind.SIGNAL -> openSignalSettings()
            BridgeKind.IMESSAGE_BLUEBUBBLES -> openBlueBubblesSetup()
            else -> openExtraBridgeSettings(kind)
        }
    }

    fun openExtraBridgeCard(kind: BridgeKind) {
        val ex = _ui.value.extraBridges[kind] ?: return
        if (!ex.available) return
        val next = if (ex.account != null) BridgesRoute.ChatList else BridgesRoute.ExtraSetup(kind)
        _ui.update { it.copy(activeKind = kind, route = next, errorMessage = null, statusMessage = null) }
        if (next == BridgesRoute.ChatList && ex.account != null) refreshChats()
    }

    fun openExtraBridgeSettings(kind: BridgeKind) {
        _ui.update { it.copy(activeKind = kind, route = BridgesRoute.ExtraSetup(kind), errorMessage = null, statusMessage = null) }
    }

    fun onExtraEndpointChanged(kind: BridgeKind, value: String) {
        updateExtra(kind) { it.copy(endpointInput = value) }
        _ui.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun onExtraSecretChanged(kind: BridgeKind, value: String) {
        updateExtra(kind) { it.copy(secretInput = value) }
        _ui.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun onExtraSecondaryChanged(kind: BridgeKind, value: String) {
        updateExtra(kind) { it.copy(secondaryInput = value) }
        _ui.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun onExtraUseTorChanged(kind: BridgeKind, enabled: Boolean) {
        updateExtra(kind) { it.copy(useTorProxy = enabled) }
        _ui.update { it.copy(errorMessage = null) }
        val ex = _ui.value.extraBridges[kind] ?: return
        val acc = ex.account
        var storageFailed = false
        try {
            if (acc != null && acc.useTorProxy != enabled) {
                // Tor is stored with the account, not with the secret.
                store.updateAccountTorProxy(acc.id, enabled)
                updateExtra(kind) { it.copy(account = acc.copy(useTorProxy = enabled)) }
            }
        } catch (_: Exception) {
            storageFailed = true
        } finally {
            // A storage error must not skip closing the direct connection.
            try {
                applyExtraTorRoute(kind, enabled)
            } catch (_: Exception) {
                _ui.update { it.copy(errorMessage = "Couldn't change the connection.") }
            }
        }
        // A route-change error matters more than a save error. Keep it if the route change already failed.
        if (storageFailed && _ui.value.errorMessage == null) {
            _ui.update { it.copy(errorMessage = "Couldn't save the Tor setting.") }
        }
    }

    private fun applyExtraTorRoute(kind: BridgeKind, enabled: Boolean) {
        if (!enabled) return
        // Bump even before Connecting or a QR code is shown, so a start already under way cannot keep a direct route.
        val epoch = bumpExtraEpoch(kind)
        val conn = extraConnectors[kind] ?: return
        // Use the connector and the session started with connect or pairing, not the screen.
        val connectorState = conn.state.value
        val hadSession = extraSessionActive(kind) ||
            extraConnectInFlight(kind) ||
            connectorState is BridgeConnectionState.Connected ||
            connectorState is BridgeConnectionState.Connecting
        beginExtraConnect(kind)
        scope.launch {
            try {
              try {
                extraMutex(kind).withLock {
                    // Always close this bridge when Tor is turned on, even if the screen is stale
                    // or saving the account failed.
                    conn.disconnect()
                    if (!hadSession) return@withLock
                    if (extraEpoch(kind) != epoch) return@withLock
                    updateExtra(kind) { it.copy(connectionState = BridgeConnectionState.Disconnected, qrData = null) }
                    val proxy = socksProxyProvider()
                    if (proxy == null) {
                        _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = "Tor is not ready yet.") }
                        return@withLock
                    }
                    val current = _ui.value.extraBridges[kind] ?: return@withLock
                    val account = (current.account ?: BridgeAccount(
                        id = defaultExtraAccountId(kind),
                        kind = kind,
                        label = kind.displayName,
                        endpoint = current.endpointInput.trim(),
                        useTorProxy = true,
                        createdAtMs = System.currentTimeMillis(),
                    )).copy(useTorProxy = true)
                    val secret = current.account?.let { store.loadSecret(it.id).orEmpty() }.orEmpty()
                    val res = if (current.account == null && conn is pc.bridge.api.LinkedDeviceConnector) {
                        conn.startQrPairing(account, proxy)
                    } else {
                        conn.connect(account, secret, proxy)
                    }
                    if (extraEpoch(kind) != epoch) {
                        conn.disconnect()
                        return@withLock
                    }
                    if (res is BridgeResult.Err) {
                        _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                    }
                }
              } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
              } catch (_: Exception) {
                _ui.update { it.copy(errorMessage = "Couldn't change the connection.") }
              }
            } finally {
                endExtraConnect(kind)
            }
        }
    }

    fun connectExtraBridge(kind: BridgeKind) {
        val conn = extraConnectors[kind] ?: return
        val ex = _ui.value.extraBridges[kind] ?: return
        val proxy = if (ex.useTorProxy) socksProxyProvider() else null
        if (ex.useTorProxy && proxy == null) {
            _ui.update { it.copy(errorMessage = "Tor is not ready yet.", statusMessage = null) }
            return
        }
        val account = BridgeAccount(
            id = ex.account?.id ?: defaultExtraAccountId(kind),
            kind = kind,
            label = kind.displayName,
            endpoint = ex.endpointInput.trim(),
            useTorProxy = ex.useTorProxy,
            createdAtMs = ex.account?.createdAtMs ?: System.currentTimeMillis(),
        )
        val secret = when (kind) {
            BridgeKind.SLACK -> {
                val tok = ex.secretInput.trim()
                val cookie = ex.secondaryInput.trim()
                if (cookie.isNotEmpty()) "$tok|$cookie" else tok
            }
            else -> ex.secretInput.trim()
        }
        _ui.update { it.copy(isBusy = true, statusMessage = "Connecting...", errorMessage = null) }
        val epoch = extraEpoch(kind)
        beginExtraConnect(kind)
        markExtraSession(kind)
        scope.launch {
          try {
            extraMutex(kind).withLock {
            if (kind == BridgeKind.GOOGLE_MESSAGES && conn is GoogleMessagesConnector && ex.account == null) {
                if (extraEpoch(kind) != epoch) return@withLock
                when (val res = conn.startQrPairing(account, proxy)) {
                    is BridgeResult.Err -> _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                    is BridgeResult.Ok -> Unit
                }
                if (extraEpoch(kind) != epoch) {
                    conn.disconnect()
                }
                return@withLock
            }
            if (extraEpoch(kind) != epoch) return@withLock
            // Telegram: connect() only starts TDLib, so start QR login or phone-code login instead.
            val res: BridgeResult<Unit> = if (kind == BridgeKind.TELEGRAM && conn is TelegramConnector) {
                if (ex.endpointInput.isNotBlank()) {
                    when (val pr = conn.requestPairingCode(account, ex.endpointInput.trim(), proxy)) {
                        is BridgeResult.Err -> pr
                        is BridgeResult.Ok -> BridgeResult.Ok(Unit)
                    }
                } else {
                    conn.startQrPairing(account, proxy)
                }
            } else {
                conn.connect(account, secret, proxy)
            }
            if (extraEpoch(kind) != epoch) {
                conn.disconnect()
                return@withLock
            }
            when (res) {
                is BridgeResult.Err -> _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                is BridgeResult.Ok -> {
                    val latestTor = _ui.value.extraBridges[kind]?.useTorProxy ?: account.useTorProxy
                    val savedAccount = account.copy(useTorProxy = latestTor)
                    store.saveAccount(savedAccount, secret)
                    updateExtra(kind) { it.copy(account = savedAccount, secretInput = "", secondaryInput = "") }
                    val nextRoute = if (kind == BridgeKind.TELEGRAM) BridgesRoute.ExtraSetup(kind) else BridgesRoute.ChatList
                    _ui.update {
                        it.copy(
                            activeKind = kind,
                            isBusy = false,
                            statusMessage = if (kind == BridgeKind.TELEGRAM) "Check Telegram to finish sign-in." else "Connected",
                            errorMessage = null,
                            route = nextRoute,
                        )
                    }
                    if (nextRoute == BridgesRoute.ChatList) refreshChatsInternal(kind, account.id)
                }
            }
            }
          } finally {
            endExtraConnect(kind)
          }
        }
    }

    fun submitTelegramCode(code: String) {
        val tg = extraConnectors[BridgeKind.TELEGRAM] as? TelegramConnector ?: return
        scope.launch { tg.submitAuthCode(code.trim()) }
    }

    fun submitTelegramPassword(password: String) {
        val tg = extraConnectors[BridgeKind.TELEGRAM] as? TelegramConnector ?: return
        scope.launch { tg.submitPassword(password) }
    }

    fun unlinkExtraBridge(kind: BridgeKind) {
        val conn = extraConnectors[kind] ?: return
        val acc = _ui.value.extraBridges[kind]?.account
        scope.launch {
            conn.unlink()
            pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeKind(kind.id))
            clearExtraSession(kind)
            if (acc != null) store.deleteAccount(acc.id)
            dropDrafts(kind)
            updateExtra(kind) {
                it.copy(
                    account = null,
                    connectionState = BridgeConnectionState.Disconnected,
                    chats = emptyList(),
                    messagesByChat = emptyMap(),
                    endpointInput = "",
                    secretInput = "",
                    secondaryInput = "",
                    qrData = null,
                )
            }
            _ui.update { cur ->
                (if (cur.activeKind == kind) cur.withDraft(null) else cur).copy(
                    route = BridgesRoute.Hub,
                    statusMessage = "${kind.displayName} unlinked",
                    errorMessage = null,
                )
            }
        }
    }

    fun openExtraChatFromHome(kind: BridgeKind, chatId: String) {
        val ex = _ui.value.extraBridges[kind] ?: return
        val acc = ex.account
        _ui.update { it.copy(activeKind = kind) }
        if (ex.chats.none { it.id == chatId } && acc != null) {
            val placeholder = BridgeChat(
                id = chatId, accountId = acc.id, kind = kind, title = chatId, address = chatId,
                lastMessagePreview = "", lastMessageAtMs = 0L, unreadCount = 0, isGroup = false,
            )
            updateExtra(kind) { it.copy(chats = it.chats + placeholder) }
        }
        openChat(chatId)
    }

    fun openChat(chatId: String) {
        val cur = _ui.value
        onActiveChatChanged(cur.activeKind, chatId)
        when (cur.activeKind) {
            BridgeKind.WHATSAPP -> {
                val acc = cur.whatsappAccount
                val cached = if (acc != null) store.loadMessages(acc.id, chatId) else emptyList()
                _ui.update { state ->
                    saveOpenDraft(state)
                    state.withDraft(state.activeKind to chatId).copy(
                        route = BridgesRoute.Conversation(chatId),
                        whatsappMessagesByChat = state.whatsappMessagesByChat + (chatId to (state.whatsappMessagesByChat[chatId] ?: cached)),
                        errorMessage = sendErrorOf(state.activeKind to chatId),
                    )
                }
                refreshMessages(chatId)
                val unreadIds = (cur.whatsappMessagesByChat[chatId] ?: cached)
                    .filter { !it.isFromMe }
                    .takeLast(10)
                    .map { it.id }
                if (unreadIds.isNotEmpty() && whatsapp != null) {
                    scope.launch { whatsapp.markRead(chatId, unreadIds) }
                }
            }
            BridgeKind.SIGNAL -> {
                val acc = cur.signalAccount
                val cached = if (acc != null) store.loadMessages(acc.id, chatId) else emptyList()
                _ui.update { state ->
                    saveOpenDraft(state)
                    state.withDraft(state.activeKind to chatId).copy(
                        route = BridgesRoute.Conversation(chatId),
                        signalMessagesByChat = state.signalMessagesByChat + (chatId to (state.signalMessagesByChat[chatId] ?: cached)),
                        errorMessage = sendErrorOf(state.activeKind to chatId),
                    )
                }
                refreshMessages(chatId)
                val unreadIds = (cur.signalMessagesByChat[chatId] ?: cached)
                    .filter { !it.isFromMe }
                    .takeLast(10)
                    .map { it.id }
                if (unreadIds.isNotEmpty() && signal != null) {
                    scope.launch { signal.markRead(chatId, unreadIds) }
                }
            }
            BridgeKind.IMESSAGE_BLUEBUBBLES -> {
                val acc = cur.account
                val cached = if (acc != null) store.loadMessages(acc.id, chatId) else emptyList()
                _ui.update { state ->
                    saveOpenDraft(state)
                    state.withDraft(state.activeKind to chatId).copy(
                        route = BridgesRoute.Conversation(chatId),
                        messagesByChat = state.messagesByChat + (chatId to (state.messagesByChat[chatId] ?: cached)),
                        errorMessage = sendErrorOf(state.activeKind to chatId),
                    )
                }
                refreshMessages(chatId)
            }
            else -> {
                val kind = cur.activeKind
                val ex = cur.extraBridges[kind]
                val acc = ex?.account
                val cached = if (acc != null) store.loadMessages(acc.id, chatId) else emptyList()
                _ui.update { state ->
                    saveOpenDraft(state)
                    val curEx = state.extraBridges[kind] ?: ExtraBridgeState(kind)
                    state.withDraft(kind to chatId).copy(
                        route = BridgesRoute.Conversation(chatId),
                        extraBridges = state.extraBridges + (kind to curEx.copy(
                            messagesByChat = curEx.messagesByChat + (chatId to (curEx.messagesByChat[chatId] ?: cached)),
                        )),
                        errorMessage = sendErrorOf(kind to chatId),
                    )
                }
                refreshMessages(chatId)
                val unreadIds = (ex?.messagesByChat?.get(chatId) ?: cached)
                    .filter { !it.isFromMe }
                    .takeLast(10)
                    .map { it.id }
                val conn = extraConnectors[kind]
                if (unreadIds.isNotEmpty() && conn != null) {
                    scope.launch { conn.markRead(chatId, unreadIds) }
                }
            }
        }
    }

    // ---- 2.2.55 All messages (unified bridges inbox) ----

    /** Bridges whose chats belong in All messages: linked and not disconnected. Hub order. */
    fun connectedBridgeKinds(state: BridgesUiState = _ui.value): List<BridgeKind> = connectedBridgeKindsOf(state)

    fun openAllMessages() {
        _ui.update { it.copy(route = BridgesRoute.AllMessages, conversationFromAllMessages = false, errorMessage = null, statusMessage = null) }
        refreshAllMessages()
    }

    fun setAllMessagesFilter(kind: BridgeKind?) {
        _ui.update { it.copy(allMessagesFilter = kind) }
    }

    /** Refresh the chat list of every bridge shown in All messages. */
    fun refreshAllMessages() {
        val cur = _ui.value
        connectedBridgeKinds(cur).forEach { kind ->
            val accId = when (kind) {
                BridgeKind.WHATSAPP -> cur.whatsappAccount?.id
                BridgeKind.SIGNAL -> cur.signalAccount?.id
                BridgeKind.IMESSAGE_BLUEBUBBLES -> cur.account?.id
                else -> cur.extraBridges[kind]?.account?.id
            } ?: return@forEach
            scope.launch { refreshChatsInternal(kind, accId) }
        }
    }

    /** Open one chat from All messages. Back from it returns to All messages, not the bridge's own list. */
    fun openChatFromAllMessages(kind: BridgeKind, chatId: String) {
        _ui.update { it.copy(activeKind = kind, conversationFromAllMessages = true) }
        openChat(chatId)
        _ui.update { if (it.route is BridgesRoute.Conversation) it.copy(conversationFromAllMessages = true) else it }
    }

    /** Returns true if navigation was handled internally, false if the host should close Bridges. */
    fun navigateBack(): Boolean {
        val cur = _ui.value
        val next = when (cur.route) {
            BridgesRoute.Hub -> return false
            BridgesRoute.BlueBubblesSetup -> if (cur.account != null) BridgesRoute.ChatList else BridgesRoute.Hub
            BridgesRoute.WhatsAppWarning -> BridgesRoute.Hub
            BridgesRoute.WhatsAppLink -> if (cur.whatsappAccount != null) BridgesRoute.ChatList else BridgesRoute.Hub
            BridgesRoute.SignalWarning -> BridgesRoute.Hub
            BridgesRoute.SignalLink -> if (cur.signalAccount != null) BridgesRoute.ChatList else BridgesRoute.Hub
            is BridgesRoute.ExtraSetup -> if (cur.extraBridges[cur.route.kind]?.account != null) BridgesRoute.ChatList else BridgesRoute.Hub
            BridgesRoute.ChatList -> BridgesRoute.Hub
            is BridgesRoute.Conversation -> if (cur.conversationFromAllMessages) BridgesRoute.AllMessages else BridgesRoute.ChatList
            BridgesRoute.AllMessages -> BridgesRoute.Hub
        }
        if (next !is BridgesRoute.Conversation) onActiveChatChanged(null, null)
        _ui.update {
            saveOpenDraft(it)
            val left = it.route is BridgesRoute.Conversation
            (if (left) it.withDraft(null) else it).copy(
                route = next,
                errorMessage = null,
                statusMessage = null,
                conversationFromAllMessages = if (left) false else it.conversationFromAllMessages,
            )
        }
        return true
    }

    // ---- iMessage actions ----

    fun testAndConnect() {
        val cur = _ui.value
        val url = BlueBubblesConnector.normalizeServerUrl(cur.serverUrlInput)
        if (url == null) {
            _ui.update { it.copy(errorMessage = "Enter a valid Mac server URL.", statusMessage = null) }
            return
        }
        val secret = cur.passwordInput.trim().ifEmpty {
            cur.account?.let { store.loadSecret(it.id) }.orEmpty()
        }
        if (secret.isEmpty()) {
            _ui.update { it.copy(errorMessage = "Enter your BlueBubbles password.", statusMessage = null) }
            return
        }
        val proxy = if (cur.useTorProxy) socksProxyProvider() else null
        if (cur.useTorProxy && proxy == null) {
            _ui.update { it.copy(errorMessage = "Tor is not ready yet.", statusMessage = null) }
            return
        }

        _ui.update { it.copy(isBusy = true, statusMessage = "Checking connection...", errorMessage = null) }
        scope.launch {
            val account = BridgeAccount(
                id = cur.account?.id ?: DEFAULT_IMESSAGE_ACCOUNT_ID,
                kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                label = "iMessage",
                endpoint = url,
                useTorProxy = cur.useTorProxy,
                createdAtMs = cur.account?.createdAtMs ?: System.currentTimeMillis(),
            )
            when (val res = blueBubbles.connect(account, secret, proxy)) {
                is BridgeResult.Err -> {
                    _ui.update {
                        it.copy(
                            isBusy = false,
                            statusMessage = null,
                            errorMessage = res.error.userMessage,
                        )
                    }
                }
                is BridgeResult.Ok -> {
                    store.saveAccount(account, secret)
                    _ui.update {
                        it.copy(
                            activeKind = BridgeKind.IMESSAGE_BLUEBUBBLES,
                            account = account,
                            serverUrlInput = url,
                            passwordInput = "",
                            isBusy = false,
                            statusMessage = "Connected",
                            errorMessage = null,
                            route = BridgesRoute.ChatList,
                        )
                    }
                    refreshChatsInternal(BridgeKind.IMESSAGE_BLUEBUBBLES, account.id)
                }
            }
        }
    }

    fun disconnectBlueBubbles() {
        val acc = _ui.value.account
        scope.launch {
            blueBubbles.disconnect()
            pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeKind(BridgeKind.IMESSAGE_BLUEBUBBLES.id))
            if (acc != null) {
                store.deleteAccount(acc.id)
            }
            dropDrafts(BridgeKind.IMESSAGE_BLUEBUBBLES)
            _ui.update { cur ->
                (if (cur.activeKind == BridgeKind.IMESSAGE_BLUEBUBBLES) cur.withDraft(null) else cur).copy(
                    route = BridgesRoute.Hub,
                    account = null,
                    connectionState = BridgeConnectionState.Disconnected,
                    chats = emptyList(),
                    messagesByChat = emptyMap(),
                    serverUrlInput = "",
                    passwordInput = "",
                    statusMessage = "Disconnected",
                    errorMessage = null,
                )
            }
        }
    }

    // ---- WhatsApp actions ----

    fun startWhatsAppQrPairing() {
        val wa = whatsapp ?: return
        val cur = _ui.value
        val proxy = if (cur.whatsappUseTorProxy) socksProxyProvider() else null
        if (cur.whatsappUseTorProxy && proxy == null) {
            _ui.update { it.copy(errorMessage = "Tor is not ready yet.", statusMessage = null) }
            return
        }
        val account = cur.whatsappAccount ?: BridgeAccount(
            id = WhatsAppConnector.DEFAULT_ACCOUNT_ID,
            kind = BridgeKind.WHATSAPP,
            label = "WhatsApp",
            endpoint = "",
            useTorProxy = cur.whatsappUseTorProxy,
            createdAtMs = System.currentTimeMillis(),
        )
        _ui.update {
            it.copy(
                isBusy = true,
                whatsappQrData = null,
                whatsappPairingCode = null,
                statusMessage = "Getting QR code...",
                errorMessage = null,
            )
        }
        scope.launch {
            when (val res = wa.startQrPairing(account.copy(useTorProxy = cur.whatsappUseTorProxy), proxy)) {
                is BridgeResult.Err -> {
                    _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                }
                is BridgeResult.Ok -> Unit
            }
        }
    }

    fun requestWhatsAppPairingCode() {
        val wa = whatsapp ?: return
        val cur = _ui.value
        val validated = normalizeBridgePhone(cur.whatsappPhoneInput, bridgeCountryByIso(cur.whatsappCountryIso))
        if (validated is BridgePhoneValidation.Invalid) {
            _ui.update { it.copy(errorMessage = validated.message, statusMessage = null) }
            return
        }
        val phoneDigits = (validated as BridgePhoneValidation.Valid).digitsOnly
        val proxy = if (cur.whatsappUseTorProxy) socksProxyProvider() else null
        if (cur.whatsappUseTorProxy && proxy == null) {
            _ui.update { it.copy(errorMessage = "Tor is not ready yet.", statusMessage = null) }
            return
        }
        val account = cur.whatsappAccount ?: BridgeAccount(
            id = WhatsAppConnector.DEFAULT_ACCOUNT_ID,
            kind = BridgeKind.WHATSAPP,
            label = "WhatsApp",
            endpoint = "",
            useTorProxy = cur.whatsappUseTorProxy,
            createdAtMs = System.currentTimeMillis(),
        )
        _ui.update {
            it.copy(
                isBusy = true,
                whatsappPairingCode = null,
                statusMessage = "Getting pairing code...",
                errorMessage = null,
            )
        }
        scope.launch {
            when (val res = wa.requestPairingCode(account.copy(useTorProxy = cur.whatsappUseTorProxy), phoneDigits, proxy)) {
                is BridgeResult.Err -> {
                    _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                }
                is BridgeResult.Ok -> {
                    _ui.update {
                        it.copy(
                            isBusy = false,
                            whatsappPairingCode = res.value,
                            statusMessage = "Enter this code in WhatsApp.",
                            errorMessage = null,
                        )
                    }
                }
            }
        }
    }

    fun reconnectWhatsApp() {
        val wa = whatsapp ?: return
        val cur = _ui.value
        val acc = cur.whatsappAccount ?: return
        val proxy = if (cur.whatsappUseTorProxy) socksProxyProvider() else null
        if (cur.whatsappUseTorProxy && proxy == null) {
            _ui.update { it.copy(errorMessage = "Tor is not ready yet.", statusMessage = null) }
            return
        }
        val updatedAcc = acc.copy(useTorProxy = cur.whatsappUseTorProxy)
        store.saveAccount(updatedAcc, secret = "")
        _ui.update { it.copy(whatsappAccount = updatedAcc, isBusy = true, statusMessage = "Reconnecting...", errorMessage = null) }
        scope.launch {
            when (val res = wa.connect(updatedAcc, secret = "", socksProxy = proxy)) {
                is BridgeResult.Err -> {
                    _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                }
                is BridgeResult.Ok -> {
                    _ui.update { it.copy(isBusy = false, statusMessage = "Connected", errorMessage = null) }
                    refreshChatsInternal(BridgeKind.WHATSAPP, updatedAcc.id)
                }
            }
        }
    }

    fun unlinkWhatsApp() {
        val wa = whatsapp ?: return
        val acc = _ui.value.whatsappAccount
        scope.launch {
            wa.unlink()
            pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeKind(BridgeKind.WHATSAPP.id))
            if (acc != null) {
                store.deleteAccount(acc.id)
            }
            dropDrafts(BridgeKind.WHATSAPP)
            _ui.update { cur ->
                (if (cur.activeKind == BridgeKind.WHATSAPP) cur.withDraft(null) else cur).copy(
                    route = BridgesRoute.Hub,
                    whatsappAccount = null,
                    whatsappConnectionState = BridgeConnectionState.Disconnected,
                    whatsappChats = emptyList(),
                    whatsappMessagesByChat = emptyMap(),
                    whatsappQrData = null,
                    whatsappPairingCode = null,
                    whatsappPhoneInput = "",
                    statusMessage = "WhatsApp unlinked",
                    errorMessage = null,
                )
            }
        }
    }

    // ---- Signal actions ----

    fun startSignalQrPairing() {
        val sig = signal ?: return
        val cur = _ui.value
        // Signal follows its own Tor setting (off by default, like every other bridge).
        val torOn = cur.signalUseTorProxy
        val proxy = if (torOn) socksProxyProvider() else null
        val account = cur.signalAccount ?: BridgeAccount(
            id = SignalConnector.DEFAULT_ACCOUNT_ID,
            kind = BridgeKind.SIGNAL,
            label = "Signal",
            endpoint = "",
            useTorProxy = torOn,
            createdAtMs = System.currentTimeMillis(),
        )
        _ui.update { it.copy(isBusy = true, signalQrData = null, statusMessage = "Getting QR code...", errorMessage = null) }
        scope.launch {
            when (val res = sig.startQrPairing(account.copy(useTorProxy = torOn), proxy)) {
                is BridgeResult.Err -> _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                is BridgeResult.Ok -> Unit
            }
        }
    }

    fun reconnectSignal() {
        val sig = signal ?: return
        val cur = _ui.value
        val acc = cur.signalAccount ?: return
        val torOn = cur.signalUseTorProxy
        val proxy = if (torOn) socksProxyProvider() else null
        val updated = acc.copy(useTorProxy = torOn)
        store.saveAccount(updated, secret = "")
        _ui.update { it.copy(signalAccount = updated, isBusy = true, statusMessage = "Reconnecting...", errorMessage = null) }
        scope.launch {
            when (val res = sig.connect(updated, secret = "", socksProxy = proxy)) {
                is BridgeResult.Err -> _ui.update { it.copy(isBusy = false, statusMessage = null, errorMessage = res.error.userMessage) }
                is BridgeResult.Ok -> {
                    _ui.update { it.copy(isBusy = false, statusMessage = "Connected", errorMessage = null) }
                    refreshChatsInternal(BridgeKind.SIGNAL, updated.id)
                }
            }
        }
    }

    fun unlinkSignal() {
        val sig = signal ?: return
        val acc = _ui.value.signalAccount
        scope.launch {
            sig.unlink()
            pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeKind(BridgeKind.SIGNAL.id))
            if (acc != null) store.deleteAccount(acc.id)
            dropDrafts(BridgeKind.SIGNAL)
            _ui.update { cur ->
                (if (cur.activeKind == BridgeKind.SIGNAL) cur.withDraft(null) else cur).copy(
                    route = BridgesRoute.Hub,
                    signalAccount = null,
                    signalConnectionState = BridgeConnectionState.Disconnected,
                    signalChats = emptyList(),
                    signalMessagesByChat = emptyMap(),
                    signalQrData = null,
                    statusMessage = "Signal unlinked",
                    errorMessage = null,
                )
            }
        }
    }

    // ---- Shared chat & messaging ----

    fun refreshChats() {
        val cur = _ui.value
        when (cur.activeKind) {
            BridgeKind.WHATSAPP -> {
                val accId = cur.whatsappAccount?.id ?: return
                scope.launch { refreshChatsInternal(BridgeKind.WHATSAPP, accId) }
            }
            BridgeKind.SIGNAL -> {
                val accId = cur.signalAccount?.id ?: return
                scope.launch { refreshChatsInternal(BridgeKind.SIGNAL, accId) }
            }
            BridgeKind.IMESSAGE_BLUEBUBBLES -> {
                val accId = cur.account?.id ?: return
                scope.launch { refreshChatsInternal(BridgeKind.IMESSAGE_BLUEBUBBLES, accId) }
            }
            else -> {
                val accId = cur.extraBridges[cur.activeKind]?.account?.id ?: return
                scope.launch { refreshChatsInternal(cur.activeKind, accId) }
            }
        }
    }

    private suspend fun refreshChatsInternal(kind: BridgeKind, accountId: String) {
        val connector: BridgeConnector = when (kind) {
            BridgeKind.WHATSAPP -> whatsapp ?: return
            BridgeKind.SIGNAL -> signal ?: return
            BridgeKind.IMESSAGE_BLUEBUBBLES -> blueBubbles
            else -> extraConnectors[kind] ?: return
        }
        _ui.update { it.copy(isBusy = true, errorMessage = keptSendErrorOnScreen(it)) }
        when (val res = connector.listChats(limit = 50)) {
            is BridgeResult.Ok -> {
                store.saveChats(accountId, res.value)
                // Add contact: keep a new chat opened by address that the server does not list yet.
                _ui.update { state ->
                    val open = if (state.activeKind == kind) (state.route as? BridgesRoute.Conversation)?.chatId else null
                    when (kind) {
                        BridgeKind.WHATSAPP -> {
                            val keep = state.whatsappChats.filter { c -> c.id == open && res.value.none { it.id == c.id } }
                            state.copy(whatsappChats = res.value + keep, isBusy = false)
                        }
                        BridgeKind.SIGNAL -> {
                            val keep = state.signalChats.filter { c -> c.id == open && res.value.none { it.id == c.id } }
                            state.copy(signalChats = res.value + keep, isBusy = false)
                        }
                        BridgeKind.IMESSAGE_BLUEBUBBLES -> {
                            val keep = state.chats.filter { c -> c.id == open && res.value.none { it.id == c.id } }
                            state.copy(chats = res.value + keep, isBusy = false)
                        }
                        else -> {
                            val curEx = state.extraBridges[kind] ?: ExtraBridgeState(kind)
                            val keep = curEx.chats.filter { c -> c.id == open && res.value.none { it.id == c.id } }
                            state.copy(
                                extraBridges = state.extraBridges + (kind to curEx.copy(chats = res.value + keep)),
                                isBusy = false,
                            )
                        }
                    }
                }
            }
            is BridgeResult.Err -> {
                _ui.update { it.copy(isBusy = false, errorMessage = keptSendErrorOnScreen(it) ?: res.error.userMessage) }
            }
        }
    }

    fun refreshMessages(chatId: String) {
        val cur = _ui.value
        when (cur.activeKind) {
            BridgeKind.WHATSAPP -> {
                val accId = cur.whatsappAccount?.id ?: return
                val wa = whatsapp ?: return
                scope.launch {
                    when (val res = wa.listMessages(chatId, limit = 50)) {
                        is BridgeResult.Ok -> {
                            store.saveMessages(accId, chatId, res.value)
                            _ui.update { state ->
                                state.copy(whatsappMessagesByChat = state.whatsappMessagesByChat + (chatId to res.value))
                            }
                        }
                        is BridgeResult.Err -> _ui.update { it.copy(errorMessage = res.error.userMessage) }
                    }
                }
            }
            BridgeKind.SIGNAL -> {
                val accId = cur.signalAccount?.id ?: return
                val sig = signal ?: return
                scope.launch {
                    when (val res = sig.listMessages(chatId, limit = 50)) {
                        is BridgeResult.Ok -> {
                            store.saveMessages(accId, chatId, res.value)
                            _ui.update { state ->
                                state.copy(signalMessagesByChat = state.signalMessagesByChat + (chatId to res.value))
                            }
                        }
                        is BridgeResult.Err -> _ui.update { it.copy(errorMessage = res.error.userMessage) }
                    }
                }
            }
            BridgeKind.IMESSAGE_BLUEBUBBLES -> {
                val accId = cur.account?.id ?: return
                scope.launch {
                    when (val res = blueBubbles.listMessages(chatId, limit = 50)) {
                        is BridgeResult.Ok -> {
                            store.saveMessages(accId, chatId, res.value)
                            _ui.update { state ->
                                state.copy(messagesByChat = state.messagesByChat + (chatId to res.value))
                            }
                        }
                        is BridgeResult.Err -> {
                            // 2.2.41 Add contact: the Mac answers 404 for a chat that has no first message yet; that is not an error.
                            val notStarted = (res.error as? BridgeError.ServerError)?.httpCode == 404 &&
                                chatId.contains(";-;") && store.loadChats(accId).none { it.id == chatId }
                            if (!notStarted) _ui.update { it.copy(errorMessage = res.error.userMessage) }
                        }
                    }
                }
            }
            else -> {
                val kind = cur.activeKind
                val accId = cur.extraBridges[kind]?.account?.id ?: return
                val conn = extraConnectors[kind] ?: return
                scope.launch {
                    when (val res = conn.listMessages(chatId, limit = 50)) {
                        is BridgeResult.Ok -> {
                            store.saveMessages(accId, chatId, res.value)
                            updateExtra(kind) { ex -> ex.copy(messagesByChat = ex.messagesByChat + (chatId to res.value)) }
                        }
                        is BridgeResult.Err -> _ui.update { it.copy(errorMessage = res.error.userMessage) }
                    }
                }
            }
        }
    }

    fun sendCurrentMessage() {
        val cur = _ui.value
        val chatId = (cur.route as? BridgesRoute.Conversation)?.chatId ?: return
        val text = cur.composerText.trim()
        if (text.isEmpty() || cur.isSending) return

        val kind = cur.activeKind
        val accId = when (kind) {
            BridgeKind.WHATSAPP -> cur.whatsappAccount?.id
            BridgeKind.SIGNAL -> cur.signalAccount?.id
            BridgeKind.IMESSAGE_BLUEBUBBLES -> cur.account?.id
            else -> cur.extraBridges[kind]?.account?.id
        }
        val connector: BridgeConnector = when (kind) {
            BridgeKind.WHATSAPP -> whatsapp ?: return
            BridgeKind.SIGNAL -> signal ?: return
            BridgeKind.IMESSAGE_BLUEBUBBLES -> blueBubbles
            else -> extraConnectors[kind] ?: return
        }
        if (accId == null) return

        val key = kind to chatId
        editDraft(key) { ChatDraft("", it.madeNote, it.autoNote) }
        synchronized(draftLock) { sendErrors.remove(key) }
        _ui.update { it.copy(isSending = true, composerText = "", errorMessage = null) }
        scope.launch {
            // 2.2.41 Add contact: an iMessage chat with no saved record yet gets its first message through chat/new (sent once).
            val bb = if (kind == BridgeKind.IMESSAGE_BLUEBUBBLES) blueBubbles as? BlueBubblesConnector else null
            val isNewImessage = bb != null && chatId.contains(";-;") && store.loadChats(accId).none { it.id == chatId }
            val result = if (isNewImessage) bb!!.startChatWithMessage(chatId, text) else connector.sendMessage(chatId, text)
            when (val res = result) {
                is BridgeResult.Ok -> applySentMessage(kind, accId, chatId, res.value)
                is BridgeResult.Err -> {
                    // Put the text back in the chat it was sent from, unless newer text is there now.
                    if (accountLinked(kind)) {
                        editDraft(key) { if (it.text.isEmpty()) ChatDraft(text, it.madeNote, it.autoNote) else it }
                        // Keep the error with that chat, to show when it is opened again.
                        synchronized(draftLock) { sendErrors[key] = res.error.userMessage }
                    }
                    _ui.update {
                        val here = openKey(it) == key
                        it.copy(
                            isSending = false,
                            composerText = if (here) draftOf(key).text else it.composerText,
                            errorMessage = if (here) res.error.userMessage else it.errorMessage,
                        )
                    }
                }
            }
        }
    }

    fun sendCurrentImage(bytes: ByteArray, mimeType: String, caption: String = "") {
        val cur = _ui.value
        val chatId = (cur.route as? BridgesRoute.Conversation)?.chatId ?: return
        if (cur.isSending) return
        val kind = cur.activeKind
        val (accId, conn) = when (kind) {
            BridgeKind.WHATSAPP -> cur.whatsappAccount?.id to whatsapp
            BridgeKind.SIGNAL -> cur.signalAccount?.id to signal
            else -> return
        }
        if (accId == null || conn == null) return

        _ui.update { it.copy(isSending = true, errorMessage = null) }
        scope.launch {
            when (val res = conn.sendImage(chatId, bytes, mimeType, caption)) {
                is BridgeResult.Ok -> applySentMessage(kind, accId, chatId, res.value)
                is BridgeResult.Err -> _ui.update { it.copy(isSending = false, errorMessage = res.error.userMessage) }
            }
        }
    }

    fun sendCurrentVoice(bytes: ByteArray, mimeType: String, durationSec: Int) {
        val cur = _ui.value
        val chatId = (cur.route as? BridgesRoute.Conversation)?.chatId ?: return
        if (cur.isSending) return
        val kind = cur.activeKind
        val (accId, conn) = when (kind) {
            BridgeKind.WHATSAPP -> cur.whatsappAccount?.id to whatsapp
            BridgeKind.SIGNAL -> cur.signalAccount?.id to signal
            else -> return
        }
        if (accId == null || conn == null) return

        _ui.update { it.copy(isSending = true, errorMessage = null) }
        scope.launch {
            when (val res = conn.sendVoice(chatId, bytes, mimeType, durationSec)) {
                is BridgeResult.Ok -> applySentMessage(kind, accId, chatId, res.value)
                is BridgeResult.Err -> _ui.update { it.copy(isSending = false, errorMessage = res.error.userMessage) }
            }
        }
    }

    private fun applySentMessage(kind: BridgeKind, accId: String, chatId: String, sent: BridgeMessage) {
        val realId = sent.chatId.ifBlank { chatId }
        if (kind == BridgeKind.IMESSAGE_BLUEBUBBLES) {
            store.appendMessage(sent)
        }
        val refreshed = store.loadMessages(accId, realId)
        val currentChats = when (kind) {
            BridgeKind.WHATSAPP -> _ui.value.whatsappChats
            BridgeKind.SIGNAL -> _ui.value.signalChats
            BridgeKind.IMESSAGE_BLUEBUBBLES -> _ui.value.chats
            else -> _ui.value.extraBridges[kind]?.chats.orEmpty()
        }
        val renamed = currentChats.map { c ->
            if (c.id == chatId) c.copy(id = realId, lastMessagePreview = sent.body, lastMessageAtMs = sent.timestampMs) else c
        }
        val updatedChats = renamed.filterIndexed { i, c -> renamed.indexOfFirst { it.id == c.id } == i }
            .sortedByDescending { it.lastMessageAtMs }
        store.saveChats(accId, updatedChats)
        _ui.update { state ->
            val route = if (realId != chatId && (state.route as? BridgesRoute.Conversation)?.chatId == chatId)
                BridgesRoute.Conversation(realId) else state.route
            when (kind) {
                BridgeKind.WHATSAPP -> state.copy(
                    isSending = false,
                    route = route,
                    whatsappChats = updatedChats,
                    whatsappMessagesByChat = state.whatsappMessagesByChat - chatId + (realId to refreshed),
                )
                BridgeKind.SIGNAL -> state.copy(
                    isSending = false,
                    route = route,
                    signalChats = updatedChats,
                    signalMessagesByChat = state.signalMessagesByChat - chatId + (realId to refreshed),
                )
                BridgeKind.IMESSAGE_BLUEBUBBLES -> state.copy(
                    isSending = false,
                    route = route,
                    chats = updatedChats,
                    messagesByChat = state.messagesByChat - chatId + (realId to refreshed),
                )
                else -> {
                    val curEx = state.extraBridges[kind] ?: ExtraBridgeState(kind)
                    state.copy(
                        isSending = false,
                        route = route,
                        extraBridges = state.extraBridges + (kind to curEx.copy(
                            chats = updatedChats,
                            messagesByChat = curEx.messagesByChat - chatId + (realId to refreshed),
                        )),
                    )
                }
            }
        }
    }

    // ---- Add contact ----

    /** Add contact: open iMessage setup when no Mac is linked, else its chats. */
    fun startImessageFromAddContact() {
        if (_ui.value.account != null) openBlueBubblesCard() else openBlueBubblesSetup()
    }

    /** Add contact: open iMessage chat with [chatId], creating an unsaved placeholder if new. */
    fun openImessageChatFromAddContact(chatId: String) {
        val cur = _ui.value
        val acc = cur.account
        _ui.update { it.copy(activeKind = BridgeKind.IMESSAGE_BLUEBUBBLES) }
        if (cur.chats.none { it.id == chatId } && acc != null) {
            val address = chatId.substringAfterLast(";")
            val placeholder = BridgeChat(
                id = chatId, accountId = acc.id, kind = BridgeKind.IMESSAGE_BLUEBUBBLES, title = address, address = address,
                lastMessagePreview = "", lastMessageAtMs = 0L, unreadCount = 0, isGroup = false,
            )
            _ui.update { it.copy(chats = it.chats + placeholder) }
        }
        openChat(chatId)
    }

    /** Add contact: open WhatsApp setup/warning when not linked, else its chats. */
    fun startWhatsAppFromAddContact() {
        openWhatsAppCard()
    }

    /** Add contact: open WhatsApp chat with [chatId], creating an unsaved placeholder if new. */
    fun openWhatsAppChatFromAddContact(chatId: String) {
        val cur = _ui.value
        val acc = cur.whatsappAccount
        _ui.update { it.copy(activeKind = BridgeKind.WHATSAPP) }
        if (cur.whatsappChats.none { it.id == chatId } && acc != null) {
            val label = "+" + chatId.substringBefore("@")
            val placeholder = BridgeChat(
                id = chatId, accountId = acc.id, kind = BridgeKind.WHATSAPP, title = label, address = chatId,
                lastMessagePreview = "", lastMessageAtMs = 0L, unreadCount = 0, isGroup = false,
            )
            _ui.update { it.copy(whatsappChats = it.whatsappChats + placeholder) }
        }
        openChat(chatId)
    }

    /** Add contact: open Signal setup/warning when not linked, else its chats. */
    fun startSignalFromAddContact() {
        openSignalCard()
    }

    /** Add contact: open Signal chat with [chatId], creating an unsaved placeholder if new. */
    fun openSignalChatFromAddContact(chatId: String) {
        val cur = _ui.value
        val acc = cur.signalAccount
        _ui.update { it.copy(activeKind = BridgeKind.SIGNAL) }
        if (cur.signalChats.none { it.id == chatId } && acc != null) {
            val placeholder = BridgeChat(
                id = chatId, accountId = acc.id, kind = BridgeKind.SIGNAL, title = chatId, address = chatId,
                lastMessagePreview = "", lastMessageAtMs = 0L, unreadCount = 0, isGroup = false,
            )
            _ui.update { it.copy(signalChats = it.signalChats + placeholder) }
        }
        openChat(chatId)
    }

    companion object {
        const val DEFAULT_IMESSAGE_ACCOUNT_ID = "bluebubbles-primary"
        fun defaultExtraAccountId(kind: BridgeKind): String = "${kind.id}-primary"
    }
}
