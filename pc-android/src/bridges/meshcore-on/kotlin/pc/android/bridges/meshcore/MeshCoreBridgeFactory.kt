package pc.android.bridges.meshcore

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/**
 * Real MeshCore companion radio bridge factory (MIT Companion Radio Protocol).
 * Supports Android BLE (Nordic UART), USB Serial, and TCP companion radios.
 * Included only when built with -Pkeyline.meshcoreBridge=true.
 */
object MeshCoreBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): MeshCoreConnector {
        val appCtx = ctx.applicationContext
        return MeshCoreConnector(
            store = store,
            transportFactory = MeshCoreTransportFactory { RoutingMeshCoreTransport(appCtx) },
        )
    }
}
