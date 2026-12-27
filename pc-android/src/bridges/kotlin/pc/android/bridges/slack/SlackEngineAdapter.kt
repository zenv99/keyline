package pc.android.bridges.slack

import java.io.Closeable

/** Asynchronous JSON event callback from the on-device Slack engine (mautrix/slack AGPLv3 model). */
fun interface SlackEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over gomobile `klslack.Engine` (on-device Slack workspace client, no KeyLine relay server).
 */
interface SlackEngine : Closeable {
    fun setProxy(proxyUrl: String)
    fun connect(token: String, cookieD: String)
    fun disconnect()
    fun listChannelsJson(limit: Int): String
    fun listHistoryJson(channelId: String, limit: Int): String
    fun sendText(channelId: String, text: String): String
    fun markRead(channelId: String, ts: String)
}

fun interface SlackEngineFactory {
    fun open(listener: SlackEventListener): SlackEngine
}
