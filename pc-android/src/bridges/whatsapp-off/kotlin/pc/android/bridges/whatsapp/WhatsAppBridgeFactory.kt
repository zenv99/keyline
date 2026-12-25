package pc.android.bridges.whatsapp

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.whatsappBridge=false. */
object WhatsAppBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): WhatsAppConnector? = null
}
