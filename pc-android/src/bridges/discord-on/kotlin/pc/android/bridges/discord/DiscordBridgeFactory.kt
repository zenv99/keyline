package pc.android.bridges.discord

import android.content.Context
import pc.android.bridges.cookie.CookieBridgeConnector
import pc.android.bridges.cookie.CookieBridgeEngine
import pc.android.bridges.cookie.CookieBridgeEngineFactory
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeKind

/**
 * Discord direct messages on this phone, using discordgo as used by mautrix/discord. User-token automation stays off unless this flag is set.
 * Included only when built with the matching bridge flag. Default builds use the off source set.
 * The session is stored in the encrypted bridge store. A requested Tor proxy is passed through;
 * the connection is refused if Tor is not ready.
 */
object DiscordBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): BridgeConnector =
        CookieBridgeConnector(
            kind = BridgeKind.DISCORD,
            store = store,
            engineFactory = CookieBridgeEngineFactory { listener ->
                val nativeEngine = kldiscord.Kldiscord.newEngine { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileEngine(nativeEngine)
            },
            credentialOk = { it.isNotBlank() },
            missingCredential = "Paste your Discord token.",
        )
}

private class GomobileEngine(private val native: kldiscord.Engine) : CookieBridgeEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun connect(secret: String) = native.connect(secret)
    override fun disconnect() = native.disconnect()
    override fun listChannelsJson(limit: Int): String = native.listChannelsJson(limit.toLong()).orEmpty()
    override fun listHistoryJson(chatId: String, limit: Int): String = native.listHistoryJson(chatId, limit.toLong()).orEmpty()
    override fun sendText(chatId: String, text: String): String = native.sendText(chatId, text).orEmpty()
    override fun close() = native.close()
}
