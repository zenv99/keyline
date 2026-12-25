package pc.android.bridgesentry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import pc.android.bridges.bluebubbles.BlueBubblesConnector
import pc.android.bridges.store.KeystoreBridgeCipher
import pc.android.bridges.ui.BridgesController
import pc.android.bridges.ui.BridgesCopy
import pc.android.bridges.ui.BridgesFlowScreen
import pc.android.bridges.whatsapp.WhatsAppBridgeFactory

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

    @Composable
    fun Host(onBack: () -> Unit) {
        val ctx = LocalContext.current.applicationContext
        val controller = remember {
            val store = KeystoreBridgeCipher.forContext(ctx)
            val blueBubbles = BlueBubblesConnector()
            val whatsapp = WhatsAppBridgeFactory.create(ctx, store)
            BridgesController(
                store = store,
                blueBubbles = blueBubbles,
                whatsapp = whatsapp,
                socksProxyProvider = { socksProxyProvider() },
            )
        }
        LaunchedEffect(controller) {
            controller.loadSaved()
        }
        BridgesFlowScreen(controller = controller, onClose = onBack)
    }
}
