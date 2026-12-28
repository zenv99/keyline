package pc.android.bridges.linkedin

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeConnector

/**
 * LinkedIn bridge. Disabled by default.
 * The on source set is compiled only with -Pkeyline.linkedinBridge=true, and stays unavailable
 * until an established client library is wired and checked. No account is created here.
 */
object LinkedInBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): BridgeConnector? = null
}
