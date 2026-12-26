package pc.android.bridges.signal

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.signalBridge=false or when libklsignal.so is not built. */
object SignalBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): SignalConnector? = null
}
