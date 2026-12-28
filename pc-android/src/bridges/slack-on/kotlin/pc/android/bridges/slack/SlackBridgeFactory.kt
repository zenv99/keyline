package pc.android.bridges.slack

import android.content.Context
import klslack.Klslack
import pc.android.bridges.store.EncryptedBridgeStore

/**
 * Real Slack bridge factory bound to gomobile `klslack.aar` (mautrix/slack AGPLv3 model).
 * Included only when built with -Pkeyline.slackBridge=true.
 */
object SlackBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): SlackConnector =
        SlackConnector(
            store = store,
            engineFactory = SlackEngineFactory { listener ->
                val nativeEngine = Klslack.newEngine { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileSlackEngine(nativeEngine)
            },
        )
}

private class GomobileSlackEngine(private val native: klslack.Engine) : SlackEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun connect(token: String, cookieD: String) = native.connect(token, cookieD)
    override fun disconnect() = native.disconnect()
    override fun listChannelsJson(limit: Int): String = native.listChannelsJson(limit.toLong()).orEmpty()
    override fun listHistoryJson(channelId: String, limit: Int): String = native.listHistoryJson(channelId, limit.toLong()).orEmpty()
    override fun sendText(channelId: String, text: String): String = native.sendText(channelId, text).orEmpty()
    override fun markRead(channelId: String, ts: String) = native.markRead(channelId, ts)
    override fun close() = native.close()
}
