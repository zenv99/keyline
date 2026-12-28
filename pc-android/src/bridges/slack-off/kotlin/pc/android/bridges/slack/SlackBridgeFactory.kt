package pc.android.bridges.slack

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.slackBridge=false (default until klslack.aar is built & verified). */
object SlackBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): SlackConnector? = null
}
