package pc.android.bridgesentry

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import pc.android.bridges.BridgesRuntime
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesFlowScreen

/**
 * Settings & background service entry for KeyLine Bridges (-Pkeyline.bridges=true, default on).
 * Reuses KeyLine's existing SimplexService foreground service (no second permanent notification).
 * When built with -Pkeyline.bridges=false, entry-off replaces this with AVAILABLE = false.
 */
object BridgesEntry {
    const val AVAILABLE = true
    const val ROW_TITLE = BridgesCopy.ROW_TITLE
    const val ROW_SUB = BridgesCopy.ROW_SUB

    /** Optional hook provided by the app shell when KeyLine Tor SOCKS is active. */
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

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

    @Composable
    fun Host(onBack: () -> Unit) {
        val ctx = LocalContext.current.applicationContext
        val runtime = remember { BridgesRuntime.getOrCreate(ctx) { socksProxyProvider() } }
        val controller = remember(runtime) {
            BridgesController(
                store = runtime.store,
                blueBubbles = runtime.blueBubbles,
                whatsapp = runtime.whatsapp,
                signal = runtime.signal,
                socksProxyProvider = { socksProxyProvider() },
                onActiveChatChanged = { kind, chatId -> runtime.setOpenChat(kind, chatId) },
            )
        }
        LaunchedEffect(controller) {
            controller.loadSaved()
        }
        BridgesFlowScreen(controller = controller, onClose = {
            runtime.setOpenChat(null, null)
            onBack()
        })
    }
}
