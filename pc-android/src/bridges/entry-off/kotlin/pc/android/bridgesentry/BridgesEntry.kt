package pc.android.bridgesentry

import android.content.Context
import androidx.compose.runtime.Composable
import pc.android.home.AddContactPlatform

/** Stub used when built with -Pkeyline.bridges=false. */
object BridgesEntry {
    const val AVAILABLE = false
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    /**
     * 2.2.42: set by the app shell. Returns the user's permanent KeyLine address as https://keyline.tech/c#<payload>,
     * creating the address only if there is none. Null if it can't be made. Never logged.
     */
    @Volatile
    var inviteLinkProvider: suspend () -> BridgeInviteLink = { BridgeInviteLink(null) }

    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    fun onServiceStart(
        ctx: Context,
        notify: (BridgeMessageNote) -> Unit,
        cancel: (kindId: String, chatId: String) -> Unit = { _, _ -> },
    ) {}

    fun onServiceStop(ctx: Context) {}

    fun onForeground(ctx: Context, visible: Boolean) {}

    fun onRadioWake(ctx: Context) {}

    // 2.2.41 Add contact: no bridges in this build, so no bridge rows.
    fun addContactPlatforms(): List<AddContactPlatform> = emptyList()
    fun isLinked(ctx: Context, p: AddContactPlatform): Boolean = false
    fun chatForAddress(ctx: Context, p: AddContactPlatform, address: String): String? = null
    fun listContacts(ctx: Context): List<BridgeContactRef> = emptyList()
    fun listHomeChats(ctx: Context): List<pc.android.home.BridgeChatSummary> = emptyList()
    fun anyLinked(ctx: Context): Boolean = false
    fun markChatRead(ctx: Context, accountId: String, chatId: String) {}

    @Composable
    fun Host(onBack: () -> Unit, startPlatform: AddContactPlatform? = null, startChatId: String? = null) {}
}

/** One chat of a connected platform, for More > Contacts. */
data class BridgeContactRef(val platform: AddContactPlatform, val chatId: String, val title: String, val address: String)
