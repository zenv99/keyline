package pc.android.bridges.discord

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeConnector

/**
 * Discord bridge. Disabled by default.
 * The on source set is compiled only with -Pkeyline.discordBridge=true, and stays unavailable
 * until an established client library is wired and checked. No account is created here.
 */
object DiscordBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): BridgeConnector? = null
}
