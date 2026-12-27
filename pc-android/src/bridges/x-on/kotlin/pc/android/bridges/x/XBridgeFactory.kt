package pc.android.bridges.x

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeConnector

/**
 * X bridge. Disabled by default.
 * The on source set is compiled only with -Pkeyline.xBridge=true, and stays unavailable
 * until an established client library is wired and checked. No account is created here.
 */
object XBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): BridgeConnector? = null
}
