package pc.android.bridges.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeEvent
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.BridgeResult

/** Navigation destination inside the KeyLine Bridges flow. */
sealed class BridgesRoute {
    data object Hub : BridgesRoute()
    data object BlueBubblesSetup : BridgesRoute()
    data object ChatList : BridgesRoute()
    data class Conversation(val chatId: String) : BridgesRoute()
}

/** Immutable UI state for the Bridges hub, setup, chat list, and conversation screens. */
data class BridgesUiState(
    val route: BridgesRoute = BridgesRoute.Hub,
    val account: BridgeAccount? = null,
    val connectionState: BridgeConnectionState = BridgeConnectionState.Disconnected,
    val serverUrlInput: String = "",
    val passwordInput: String = "",
    val useTorProxy: Boolean = true,   // 2.2.27: "Route through Tor" starts ON for a new setup
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val chats: List<BridgeChat> = emptyList(),
    val messagesByChat: Map<String, List<BridgeMessage>> = emptyMap(),
    val composerText: String = "",
    val isSending: Boolean = false,
) {
    val isConnected: Boolean
        get() = connectionState is BridgeConnectionState.Connected

    val activeChat: BridgeChat?
        get() = (route as? BridgesRoute.Conversation)?.let { r -> chats.firstOrNull { it.id == r.chatId } }

    val activeMessages: List<BridgeMessage>
        get() = (route as? BridgesRoute.Conversation)?.let { r -> messagesByChat[r.chatId].orEmpty() } ?: emptyList()
}

/**
 * Pure Kotlin controller / ViewModel for KeyLine Bridges.
 * Coordinates [EncryptedBridgeStore] and [BridgeConnector] without touching the main chat-core database.
 */
class BridgesController(
    private val store: EncryptedBridgeStore,
    private val blueBubbles: BridgeConnector,
    private val socksProxyProvider: () -> Pair<String, Int>? = { null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _ui = MutableStateFlow(BridgesUiState())
    val ui: StateFlow<BridgesUiState> = _ui.asStateFlow()

    init {
        scope.launch {
            blueBubbles.state.collect { st ->
                _ui.update { it.copy(connectionState = st) }
            }
        }
        scope.launch {
            blueBubbles.events.collect { event ->
                when (event) {
                    is BridgeEvent.ChatUpdated -> {
                        val accountId = _ui.value.account?.id ?: return@collect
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
        }
    }

    /** Load any saved iMessage bridge account and cached chats from the encrypted store. */
    fun loadSaved() {
        val saved = store.loadAccounts().firstOrNull { it.kind == BridgeKind.IMESSAGE_BLUEBUBBLES } ?: return
        val cachedChats = store.loadChats(saved.id)
        val cachedMsgs = cachedChats.associate { c -> c.id to store.loadMessages(saved.id, c.id) }
        _ui.update {
            it.copy(
                account = saved,
                serverUrlInput = saved.endpoint,
                useTorProxy = saved.useTorProxy,
                chats = cachedChats,
                messagesByChat = cachedMsgs,
            )
        }
        val secret = store.loadSecret(saved.id) ?: return
        scope.launch {
            val proxy = if (saved.useTorProxy) socksProxyProvider() else null
            if (blueBubbles.connect(saved, secret, proxy) is BridgeResult.Ok) {
                refreshChatsInternal(saved.id)
            }
        }
    }

    fun onServerUrlChanged(value: String) {
        _ui.update { it.copy(serverUrlInput = value, errorMessage = null, statusMessage = null) }
    }

    fun onPasswordChanged(value: String) {
        _ui.update { it.copy(passwordInput = value, errorMessage = null, statusMessage = null) }
    }

    fun onUseTorChanged(enabled: Boolean) {
        _ui.update { it.copy(useTorProxy = enabled, errorMessage = null) }
    }

    fun onComposerChanged(value: String) {
        _ui.update { it.copy(composerText = value) }
    }

    fun openBlueBubblesCard() {
        val cur = _ui.value
        val next = if (cur.account != null) BridgesRoute.ChatList else BridgesRoute.BlueBubblesSetup
        _ui.update { it.copy(route = next, errorMessage = null, statusMessage = null) }
        if (next == BridgesRoute.ChatList && cur.account != null && cur.isConnected) {
            refreshChats()
        }
    }

    fun openBlueBubblesSetup() {
        val acc = _ui.value.account
        _ui.update {
            it.copy(
                route = BridgesRoute.BlueBubblesSetup,
                serverUrlInput = acc?.endpoint ?: it.serverUrlInput,
                useTorProxy = acc?.useTorProxy ?: it.useTorProxy,
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun openChat(chatId: String) {
        val acc = _ui.value.account
        val cached = if (acc != null) store.loadMessages(acc.id, chatId) else emptyList()
        _ui.update { cur ->
            cur.copy(
                route = BridgesRoute.Conversation(chatId),
                messagesByChat = cur.messagesByChat + (chatId to (cur.messagesByChat[chatId] ?: cached)),
                errorMessage = null,
            )
        }
        refreshMessages(chatId)
    }

    /** Returns true if navigation was handled internally, false if the host should close Bridges. */
    fun navigateBack(): Boolean {
        val cur = _ui.value
        val next = when (cur.route) {
            BridgesRoute.Hub -> return false
            BridgesRoute.BlueBubblesSetup -> if (cur.account != null) BridgesRoute.ChatList else BridgesRoute.Hub
            BridgesRoute.ChatList -> BridgesRoute.Hub
            is BridgesRoute.Conversation -> BridgesRoute.ChatList
        }
        _ui.update { it.copy(route = next, errorMessage = null, statusMessage = null) }
        return true
    }

    /** Test connection, save encrypted credentials, connect, and open bridged chats on success. */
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
                            account = account,
                            serverUrlInput = url,
                            passwordInput = "",
                            isBusy = false,
                            statusMessage = "Connected",
                            errorMessage = null,
                            route = BridgesRoute.ChatList,
                        )
                    }
                    refreshChatsInternal(account.id)
                }
            }
        }
    }

    fun disconnectBlueBubbles() {
        val acc = _ui.value.account
        scope.launch {
            blueBubbles.disconnect()
            if (acc != null) {
                store.deleteAccount(acc.id)
            }
            _ui.update {
                BridgesUiState(
                    route = BridgesRoute.Hub,
                    statusMessage = "Disconnected",
                )
            }
        }
    }

    fun refreshChats() {
        val accId = _ui.value.account?.id ?: return
        scope.launch { refreshChatsInternal(accId) }
    }

    private suspend fun refreshChatsInternal(accountId: String) {
        _ui.update { it.copy(isBusy = true, errorMessage = null) }
        when (val res = blueBubbles.listChats(limit = 50)) {
            is BridgeResult.Ok -> {
                store.saveChats(accountId, res.value)
                _ui.update { it.copy(chats = res.value, isBusy = false) }
            }
            is BridgeResult.Err -> {
                _ui.update { it.copy(isBusy = false, errorMessage = res.error.userMessage) }
            }
        }
    }

    fun refreshMessages(chatId: String) {
        val accId = _ui.value.account?.id ?: return
        scope.launch {
            when (val res = blueBubbles.listMessages(chatId, limit = 50)) {
                is BridgeResult.Ok -> {
                    store.saveMessages(accId, chatId, res.value)
                    _ui.update { cur ->
                        cur.copy(messagesByChat = cur.messagesByChat + (chatId to res.value))
                    }
                }
                is BridgeResult.Err -> {
                    _ui.update { it.copy(errorMessage = res.error.userMessage) }
                }
            }
        }
    }

    fun sendCurrentMessage() {
        val cur = _ui.value
        val chatId = (cur.route as? BridgesRoute.Conversation)?.chatId ?: return
        val accId = cur.account?.id ?: return
        val text = cur.composerText.trim()
        if (text.isEmpty() || cur.isSending) return

        _ui.update { it.copy(isSending = true, composerText = "", errorMessage = null) }
        scope.launch {
            when (val res = blueBubbles.sendMessage(chatId, text)) {
                is BridgeResult.Ok -> {
                    store.appendMessage(res.value)
                    val refreshed = store.loadMessages(accId, chatId)
                    val updatedChats = _ui.value.chats.map { c ->
                        if (c.id == chatId) c.copy(lastMessagePreview = text, lastMessageAtMs = res.value.timestampMs) else c
                    }.sortedByDescending { it.lastMessageAtMs }
                    store.saveChats(accId, updatedChats)
                    _ui.update { state ->
                        state.copy(
                            isSending = false,
                            chats = updatedChats,
                            messagesByChat = state.messagesByChat + (chatId to refreshed),
                        )
                    }
                }
                is BridgeResult.Err -> {
                    _ui.update {
                        it.copy(
                            isSending = false,
                            composerText = text,
                            errorMessage = res.error.userMessage,
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_IMESSAGE_ACCOUNT_ID = "bluebubbles-primary"
    }
}
