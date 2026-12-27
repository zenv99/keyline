package pc.android.bridges.linkedin

import android.content.Context
import pc.android.bridges.cookie.CookieBridgeConnector
import pc.android.bridges.cookie.CookieBridgeEngine
import pc.android.bridges.cookie.CookieBridgeEngineFactory
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeConnector
import pc.bridge.api.BridgeKind

/**
 * LinkedIn messages on this phone, using linkedingo from mautrix/linkedin (AGPLv3).
 * Included only when built with the matching bridge flag. Default builds use the off source set.
 * The session is stored in the encrypted bridge store. A requested Tor proxy is passed through;
 * the connection is refused if Tor is not ready.
 */
object LinkedInBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): BridgeConnector =
        CookieBridgeConnector(
            kind = BridgeKind.LINKEDIN,
            store = store,
            engineFactory = CookieBridgeEngineFactory { listener ->
                val nativeEngine = kllinkedin.Kllinkedin.newEngine { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileEngine(nativeEngine)
            },
            credentialOk = { it.contains("li_at=") },
            missingCredential = "Paste your LinkedIn session cookies.",
        )
}

private class GomobileEngine(private val native: kllinkedin.Engine) : CookieBridgeEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun connect(secret: String) = native.connect(secret)
    override fun disconnect() = native.disconnect()
    override fun listChannelsJson(limit: Int): String = native.listChannelsJson(limit.toLong()).orEmpty()
    override fun listHistoryJson(chatId: String, limit: Int): String = native.listHistoryJson(chatId, limit.toLong()).orEmpty()
    override fun sendText(chatId: String, text: String): String = native.sendText(chatId, text).orEmpty()
    override fun close() = native.close()
}
