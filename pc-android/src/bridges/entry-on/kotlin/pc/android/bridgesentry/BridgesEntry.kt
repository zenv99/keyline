package pc.android.bridgesentry

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.store.KeystoreBridgeCipher
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesFlowScreen
import pc.android.home.AddContactPlatform
import pc.bridge.api.BridgeKind

/**
 * Settings entry for KeyLine Bridges (-Pkeyline.bridges=true, default on).
 * When built with -Pkeyline.bridges=false, entry-off replaces this with AVAILABLE = false.
 */
object BridgesEntry {
    const val AVAILABLE = true
    const val ROW_TITLE = BridgesCopy.ROW_TITLE
    const val ROW_SUB = BridgesCopy.ROW_SUB

    /** Optional hook provided by the app shell when KeyLine Tor SOCKS is active. */
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    /** 2.2.41 Add contact: bridge platforms in this build. WhatsApp and Signal are not in 2.2.41, so only iMessage. */
    fun addContactPlatforms(): List<AddContactPlatform> = listOf(AddContactPlatform.IMESSAGE)

    /** 2.2.41 Add contact: true if [p] has a saved link. Reads the encrypted store: call off the main thread. */
    fun isLinked(ctx: Context, p: AddContactPlatform): Boolean = runCatching {
        val kind = kindOf(p) ?: return false
        KeystoreBridgeCipher.forContext(ctx.applicationContext).loadAccounts().any { it.kind == kind }
    }.getOrDefault(false)

    /**
     * 2.2.41 Add contact: the chat to open for [address] (phone number or, for iMessage, email) on [p]. An existing chat with
     * that address wins; otherwise a new chat id for that address. Null if this bridge can't open a chat by address.
     * Reads the encrypted store: call off the main thread.
     */
    fun chatForAddress(ctx: Context, p: AddContactPlatform, address: String): String? = runCatching {
        if (p != AddContactPlatform.IMESSAGE) return null
        val store = KeystoreBridgeCipher.forContext(ctx.applicationContext)
        val acc = store.loadAccounts().firstOrNull { it.kind == BridgeKind.IMESSAGE_BLUEBUBBLES } ?: return null
        chatForImessageAddress(store.loadChats(acc.id).map { Triple(it.id, it.address, it.isGroup) }, address)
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

    private fun sameAddress(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (a.contains("@") || b.contains("@")) return a.trim().equals(b.trim(), ignoreCase = true)
        val da = a.filter { it.isDigit() }; val db = b.filter { it.isDigit() }
        if (da.isEmpty() || db.isEmpty()) return false
        return da == db || (da.length >= 10 && db.length >= 10 && da.takeLast(10) == db.takeLast(10))
    }

    private fun kindOf(p: AddContactPlatform): BridgeKind? = when (p) {
        AddContactPlatform.IMESSAGE -> BridgeKind.IMESSAGE_BLUEBUBBLES
        else -> null
    }

    /**
     * [startPlatform] (2.2.41 Add contact): open straight on that platform. With [startChatId], on that chat; without it,
     * on its setup (or its chats if already linked).
     */
    @Composable
    fun Host(onBack: () -> Unit, startPlatform: AddContactPlatform? = null, startChatId: String? = null) {
        val ctx = LocalContext.current.applicationContext
        val controller = remember {
            val store = KeystoreBridgeCipher.forContext(ctx)
            val connector = BlueBubblesConnector()
            BridgesController(
                store = store,
                blueBubbles = connector,
                socksProxyProvider = { socksProxyProvider() },
            )
        }
        LaunchedEffect(controller) {
            controller.loadSaved()
            if (startPlatform == AddContactPlatform.IMESSAGE) {
                if (startChatId != null) controller.openImessageChatFromAddContact(startChatId) else controller.startImessageFromAddContact()
            }
        }
        BridgesFlowScreen(controller = controller, onClose = onBack, closeOnBack = startPlatform != null)
    }
}
