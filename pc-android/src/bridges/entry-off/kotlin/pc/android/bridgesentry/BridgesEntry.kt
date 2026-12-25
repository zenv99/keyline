package pc.android.bridgesentry

import androidx.compose.runtime.Composable
import pc.android.home.AddContactPlatform

/** Stub used when built with -Pkeyline.bridges=false. */
object BridgesEntry {
    const val AVAILABLE = false
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    @Composable
    fun Host(onBack: () -> Unit) {}

    // 2.2.41 Add contact: no bridges in this build, so no bridge rows.
    fun addContactPlatforms(): List<AddContactPlatform> = emptyList()
    fun isLinked(ctx: android.content.Context, p: AddContactPlatform): Boolean = false
    fun chatForAddress(ctx: android.content.Context, p: AddContactPlatform, address: String): String? = null

    @Composable
    fun Host(onBack: () -> Unit, startPlatform: AddContactPlatform?, startChatId: String?) {}
}
