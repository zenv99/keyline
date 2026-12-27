package pc.android.bridges.gmessages

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.gmessagesBridge=false (default until klgmessages.aar is built & verified). */
object GoogleMessagesBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): GoogleMessagesConnector? = null
}
