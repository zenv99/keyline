package pc.android.bridges.meshcore

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/**
 * Real MeshCore companion radio bridge factory (MIT Companion Radio Protocol).
 * Included only when built with -Pkeyline.meshcoreBridge=true.
 */
object MeshCoreBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): MeshCoreConnector =
        MeshCoreConnector(store = store)
}
