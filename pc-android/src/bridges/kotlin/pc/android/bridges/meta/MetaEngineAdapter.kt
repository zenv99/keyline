package pc.android.bridges.meta

import java.io.Closeable

/** Platform mode for mautrix/meta (AGPLv3). */
enum class MetaPlatform(val wireId: String) {
    MESSENGER("messenger"),
    INSTAGRAM("instagram"),
}

/** Asynchronous JSON event callback from the on-device mautrix/meta engine. */
fun interface MetaEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over the gomobile `klmeta.Engine` wrapping `go.mau.fi/mautrix-meta/pkg/messagix` (AGPLv3).
 * Runs completely on-device with zero KeyLine relay server.
 */
interface MetaEngine : Closeable {
    fun setProxy(proxyUrl: String)
    fun connect(platform: String, cookiesJson: String)
    fun disconnect()
    fun exportCookiesJson(): String
    fun listThreadsJson(limit: Int): String
    fun listMessagesJson(threadId: String, limit: Int): String
    fun sendText(threadId: String, text: String): String
    fun sendImage(threadId: String, data: ByteArray, mimeType: String, caption: String): String
    fun markRead(threadId: String, messageId: String)
}

fun interface MetaEngineFactory {
    fun open(listener: MetaEventListener): MetaEngine
}
