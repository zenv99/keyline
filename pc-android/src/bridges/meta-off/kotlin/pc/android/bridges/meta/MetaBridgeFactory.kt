package pc.android.bridges.meta

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeKind

/** Stub used when built with -Pkeyline.metaBridge=false (default until klmeta.aar is built & verified). */
object MetaBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore, kind: BridgeKind): MetaConnector? = null
}
