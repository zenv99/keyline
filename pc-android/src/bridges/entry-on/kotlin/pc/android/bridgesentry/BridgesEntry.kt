package pc.android.bridgesentry

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.runBlocking
import pc.android.bridges.BridgesRuntime
import pc.android.bridges.signal.SignalBridgeFactory
import pc.android.bridges.signal.SignalConnector
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesFlowScreen
import pc.android.bridges.gmessages.GoogleMessagesBridgeFactory
import pc.android.bridges.meshcore.MeshCoreBridgeFactory
import pc.android.bridges.x.XBridgeFactory
import pc.android.bridges.discord.DiscordBridgeFactory
import pc.android.bridges.linkedin.LinkedInBridgeFactory
import pc.android.bridges.meta.MetaBridgeFactory
import pc.android.bridges.slack.SlackBridgeFactory
import pc.android.bridges.telegram.TelegramBridgeFactory
import pc.android.bridges.whatsapp.WhatsAppBridgeFactory
import pc.android.bridges.whatsapp.WhatsAppConnector
import pc.android.home.AddContactPlatform
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeResult

/**
 * Settings & background service entry for KeyLine Bridges (-Pkeyline.bridges=true, default on).
 * Reuses KeyLine's existing SimplexService foreground service (no second permanent notification).
 * When built with -Pkeyline.bridges=false, entry-off replaces this with AVAILABLE = false.
 */
object BridgesEntry {
    const val AVAILABLE = true
    const val ROW_TITLE = BridgesCopy.ROW_TITLE
    const val ROW_SUB = BridgesCopy.ROW_SUB

    /**
     * 2.2.42: set by the app shell. Returns the user's permanent KeyLine address as https://keyline.tech/c#<payload>,
     * creating the address only if there is none. Null if it can't be made. Never logged.
     */
    @Volatile
    var inviteLinkProvider: suspend () -> BridgeInviteLink = { BridgeInviteLink(null) }

    /** Optional hook provided by the app shell when KeyLine Tor SOCKS is active. */
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    /** 2.2.45 Add contact: bridge platforms in this build (WhatsApp, Signal when enabled, plus iMessage). */
    fun addContactPlatforms(): List<AddContactPlatform> = buildList {
        if (WhatsAppBridgeFactory.AVAILABLE) add(AddContactPlatform.WHATSAPP)
        if (SignalBridgeFactory.AVAILABLE) add(AddContactPlatform.SIGNAL)
        add(AddContactPlatform.IMESSAGE)
        if (TelegramBridgeFactory.AVAILABLE) add(AddContactPlatform.TELEGRAM)
        if (MetaBridgeFactory.AVAILABLE) {
            add(AddContactPlatform.MESSENGER)
            add(AddContactPlatform.INSTAGRAM)
        }
        if (GoogleMessagesBridgeFactory.AVAILABLE) add(AddContactPlatform.GOOGLE_MESSAGES)
        if (SlackBridgeFactory.AVAILABLE) add(AddContactPlatform.SLACK)
        if (MeshCoreBridgeFactory.AVAILABLE) add(AddContactPlatform.MESHCORE)
        if (XBridgeFactory.AVAILABLE) add(AddContactPlatform.X)
        if (DiscordBridgeFactory.AVAILABLE) add(AddContactPlatform.DISCORD)
        if (LinkedInBridgeFactory.AVAILABLE) add(AddContactPlatform.LINKEDIN)
    }

    /** 2.2.41 Add contact: true if [p] has a saved link. Reads the encrypted store: call off the main thread. */
    fun isLinked(ctx: Context, p: AddContactPlatform): Boolean = runCatching {
        val kind = kindOf(p) ?: return false
        val runtime = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }
        runtime.store.loadAccounts().any { it.kind == kind }
    }.getOrDefault(false)

    /**
     * Add contact: the chat to open for [address] (phone number or, for iMessage, email) on [p]. An existing chat with
     * that address wins; otherwise a new chat id for that address. Null if this bridge can't open a chat by address.
     * Reads the encrypted store (and for Signal may run CDSI phone lookup): call off the main thread.
     */
    fun chatForAddress(ctx: Context, p: AddContactPlatform, address: String): String? = runCatching {
        val runtime = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }
        val store = runtime.store
        when (p) {
            AddContactPlatform.IMESSAGE -> {
                val acc = store.loadAccounts().firstOrNull { it.kind == BridgeKind.IMESSAGE_BLUEBUBBLES } ?: return null
                chatForImessageAddress(store.loadChats(acc.id).map { Triple(it.id, it.address, it.isGroup) }, address)
            }
            AddContactPlatform.WHATSAPP -> {
                val acc = store.loadAccounts().firstOrNull { it.kind == BridgeKind.WHATSAPP } ?: return null
                chatForWhatsAppAddress(store.loadChats(acc.id).map { Triple(it.id, it.address, it.isGroup) }, address)
            }
            AddContactPlatform.SIGNAL -> {
                val acc = store.loadAccounts().firstOrNull { it.kind == BridgeKind.SIGNAL } ?: return null
                val existing = store.loadChats(acc.id).firstOrNull { c ->
                    !c.isGroup && sameAddress(c.address, address)
                }?.id
                if (existing != null) return existing
                val sig = runtime.signal as? SignalConnector ?: return null
                val res = runBlocking { sig.lookupPhoneNumber(address.trim()) }
                (res as? BridgeResult.Ok)?.value
            }
            else -> null
        }
    }.getOrNull()

    /**
     * Existing 1:1 iMessage chat whose address is [address] (phone numbers compared by digits, emails ignoring case),
     * else the BlueBubbles id of a new iMessage chat with that address ("iMessage;-;<address>").
     */
    fun chatForImessageAddress(chats: List<Triple<String, String, Boolean>>, address: String): String {
        val want = address.trim()
        val hit = chats.firstOrNull { (id, addr, group) ->
            !group && !id.startsWith("SMS;") && (sameAddress(addr, want) || sameAddress(id.substringAfterLast(";"), want))
        }
        return hit?.first ?: "iMessage;-;$want"
    }

    /**
     * Existing 1:1 WhatsApp chat whose address or JID matches [address], else "<digits>@s.whatsapp.net".
     */
    fun chatForWhatsAppAddress(chats: List<Triple<String, String, Boolean>>, address: String): String? {
        val digits = WhatsAppConnector.normalizePhoneDigits(address) ?: return null
        val hit = chats.firstOrNull { (id, addr, group) ->
            !group && !id.endsWith("@g.us") && (sameAddress(addr, digits) || sameAddress(id.substringBefore("@"), digits))
        }
        return hit?.first ?: "$digits@s.whatsapp.net"
    }

    private fun sameAddress(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (a.contains("@") || b.contains("@")) return a.trim().equals(b.trim(), ignoreCase = true)
        val da = a.filter { it.isDigit() }; val db = b.filter { it.isDigit() }
        if (da.isEmpty() || db.isEmpty()) return false
        return da == db || (da.length >= 10 && db.length >= 10 && da.takeLast(10) == db.takeLast(10))
    }

    /**
     * More > Contacts: every saved chat of every linked platform, as (platform, chat id, title, address).
     * Reads the encrypted store on this phone only; nothing is sent or logged. Call off the main thread.
     */
    fun listContacts(ctx: Context): List<BridgeContactRef> = runCatching {
        val store = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }.store
        val out = ArrayList<BridgeContactRef>()
        store.loadAccounts().forEach { acc ->
            val p = platformOf(acc.kind) ?: return@forEach
            if (p !in addContactPlatforms()) return@forEach
            store.loadChats(acc.id).forEach { c -> out.add(BridgeContactRef(p, c.id, c.title, c.address)) }
        }
        out
    }.getOrDefault(emptyList())


    /** 2.2.47: bridged chats for the main Chats list. Reads the encrypted store on this phone only. */
    fun listHomeChats(ctx: Context): List<pc.android.home.BridgeChatSummary> = runCatching {
        val store = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }.store
        val out = ArrayList<pc.android.home.BridgeChatSummary>()
        store.loadAccounts().forEach { acc ->
            val p = platformOf(acc.kind) ?: return@forEach
            if (p !in addContactPlatforms()) return@forEach
            store.loadChats(acc.id).forEach { c ->
                val incoming = store.loadMessages(acc.id, c.id).filter { !it.isFromMe }.map { it.timestampMs }
                val unread = pc.android.home.BridgeReadMarks.unread(ctx, acc.id, c.id, incoming)
                out.add(pc.android.home.BridgeChatSummary(p, acc.id, c.id, c.title.ifBlank { c.address }, c.lastMessagePreview, c.lastMessageAtMs, unread))
            }
        }
        out
    }.getOrDefault(emptyList())

    fun anyLinked(ctx: Context): Boolean = addContactPlatforms().any { isLinked(ctx, it) }

    fun markChatRead(ctx: Context, accountId: String, chatId: String) {
        runCatching {
            val store = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }.store
            val latest = store.loadMessages(accountId, chatId).filter { !it.isFromMe }.maxOfOrNull { it.timestampMs } ?: 0L
            pc.android.home.BridgeReadMarks.markRead(ctx, accountId, chatId, latest)
            store.loadAccounts().firstOrNull { it.id == accountId }?.let { account ->
                val runtime = BridgesRuntime.getOrCreate(ctx.applicationContext) { socksProxyProvider() }
                runtime.clearChatNotification(account.kind, chatId)
            }
        }
    }

    private fun kindOf(p: AddContactPlatform): BridgeKind? = when (p) {
        AddContactPlatform.IMESSAGE -> BridgeKind.IMESSAGE_BLUEBUBBLES
        AddContactPlatform.WHATSAPP -> BridgeKind.WHATSAPP
        AddContactPlatform.SIGNAL -> BridgeKind.SIGNAL
        AddContactPlatform.TELEGRAM -> BridgeKind.TELEGRAM
        AddContactPlatform.MESSENGER -> BridgeKind.MESSENGER
        AddContactPlatform.INSTAGRAM -> BridgeKind.INSTAGRAM
        AddContactPlatform.GOOGLE_MESSAGES -> BridgeKind.GOOGLE_MESSAGES
        AddContactPlatform.SLACK -> BridgeKind.SLACK
        AddContactPlatform.MESHCORE -> BridgeKind.MESHCORE
        AddContactPlatform.X -> BridgeKind.X
        AddContactPlatform.DISCORD -> BridgeKind.DISCORD
        AddContactPlatform.LINKEDIN -> BridgeKind.LINKEDIN
        else -> null
    }

    private fun platformOf(kind: BridgeKind): AddContactPlatform? = when (kind) {
        BridgeKind.WHATSAPP -> AddContactPlatform.WHATSAPP
        BridgeKind.SIGNAL -> AddContactPlatform.SIGNAL
        BridgeKind.IMESSAGE_BLUEBUBBLES -> AddContactPlatform.IMESSAGE
        BridgeKind.TELEGRAM -> AddContactPlatform.TELEGRAM
        BridgeKind.MESSENGER -> AddContactPlatform.MESSENGER
        BridgeKind.INSTAGRAM -> AddContactPlatform.INSTAGRAM
        BridgeKind.GOOGLE_MESSAGES -> AddContactPlatform.GOOGLE_MESSAGES
        BridgeKind.SLACK -> AddContactPlatform.SLACK
        BridgeKind.MESHCORE -> AddContactPlatform.MESHCORE
        BridgeKind.X -> AddContactPlatform.X
        BridgeKind.DISCORD -> AddContactPlatform.DISCORD
        BridgeKind.LINKEDIN -> AddContactPlatform.LINKEDIN
    }

    fun onServiceStart(
        ctx: Context,
        notify: (BridgeMessageNote) -> Unit,
        cancel: (kindId: String, chatId: String) -> Unit = { _, _ -> },
    ) {
        BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() }.startBackground(notify, cancel)
    }

    fun onServiceStop(ctx: Context) {
        BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() }.stopBackground()
    }

    /** Called by SimplexApp when KeyLine comes to the screen or leaves it. */
    fun onForeground(ctx: Context, visible: Boolean) {
        BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() }.setAppVisible(visible)
    }

    fun onRadioWake(ctx: Context) {
        BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() }.onRadioWake()
    }

    /**
     * [startPlatform] (Add contact): open straight on that platform. With [startChatId], on that chat; without it,
     * on its setup (or its chats if already linked).
     */
    @Composable
    fun Host(onBack: () -> Unit, startPlatform: AddContactPlatform? = null, startChatId: String? = null) {
        val ctx = LocalContext.current.applicationContext
        val runtime = remember { BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() } }
        val controller = remember(runtime) {
            BridgesController(
                store = runtime.store,
                blueBubbles = runtime.blueBubbles,
                whatsapp = runtime.whatsapp,
                signal = runtime.signal,
                telegram = runtime.telegram,
                messenger = runtime.messenger,
                instagram = runtime.instagram,
                googleMessages = runtime.googleMessages,
                slack = runtime.slack,
                meshcore = runtime.meshcore,
                x = runtime.x,
                discord = runtime.discord,
                linkedin = runtime.linkedin,
                telegramAvailable = TelegramBridgeFactory.AVAILABLE,
                messengerAvailable = MetaBridgeFactory.AVAILABLE,
                instagramAvailable = MetaBridgeFactory.AVAILABLE,
                googleMessagesAvailable = GoogleMessagesBridgeFactory.AVAILABLE,
                slackAvailable = SlackBridgeFactory.AVAILABLE,
                meshcoreAvailable = MeshCoreBridgeFactory.AVAILABLE,
                xAvailable = XBridgeFactory.AVAILABLE,
                discordAvailable = DiscordBridgeFactory.AVAILABLE,
                linkedinAvailable = LinkedInBridgeFactory.AVAILABLE,
                socksProxyProvider = { socksProxyProvider() },
                onActiveChatChanged = { kind, chatId -> runtime.setOpenChat(kind, chatId) },
                inviteLinkProvider = { inviteLinkProvider() },
            )
        }
        LaunchedEffect(controller) {
            controller.loadSaved()
            when (startPlatform) {
                AddContactPlatform.IMESSAGE ->
                    if (startChatId != null) controller.openImessageChatFromAddContact(startChatId) else controller.startImessageFromAddContact()
                AddContactPlatform.WHATSAPP ->
                    if (startChatId != null) controller.openWhatsAppChatFromAddContact(startChatId) else controller.startWhatsAppFromAddContact()
                AddContactPlatform.SIGNAL ->
                    if (startChatId != null) controller.openSignalChatFromAddContact(startChatId) else controller.startSignalFromAddContact()
                AddContactPlatform.TELEGRAM,
                AddContactPlatform.MESSENGER,
                AddContactPlatform.INSTAGRAM,
                AddContactPlatform.GOOGLE_MESSAGES,
                AddContactPlatform.SLACK,
                AddContactPlatform.MESHCORE,
                AddContactPlatform.X,
                AddContactPlatform.DISCORD,
                AddContactPlatform.LINKEDIN -> {
                    val k = kindOf(startPlatform)
                    if (k != null) {
                        if (startChatId != null) controller.openExtraChatFromHome(k, startChatId)
                        else controller.openExtraBridgeCard(k)
                    }
                }
                else -> Unit
            }
        }
        BridgesFlowScreen(
            controller = controller,
            onClose = {
                runtime.setOpenChat(null, null)
                onBack()
            },
            closeOnBack = startPlatform != null,
        )
    }
}

/** One chat of a connected platform, for More > Contacts. */
data class BridgeContactRef(val platform: AddContactPlatform, val chatId: String, val title: String, val address: String)
