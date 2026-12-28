package pc.android.bridges.meshcore

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.meshcoreBridge=false (default until hardware-tested). */
object MeshCoreBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): MeshCoreConnector? = null
}
