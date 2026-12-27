package pc.android.bridges.gmessages

import java.io.Closeable

/** Asynchronous JSON event callback from the on-device mautrix/gmessages (libgm, AGPLv3) engine. */
fun interface GoogleMessagesEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over gomobile `klgmessages.Engine` wrapping `go.mau.fi/mautrix-gmessages/pkg/libgm` (AGPLv3).
 */
interface GoogleMessagesEngine : Closeable {
    fun setProxy(proxyUrl: String)
    fun startQrPairing()
    fun connect(sessionJson: String)
    fun disconnect()
    fun unpair()
    fun exportSessionJson(): String
    fun listConversationsJson(limit: Int): String
    fun listMessagesJson(conversationId: String, limit: Int): String
    fun sendText(conversationId: String, text: String): String
    fun sendImage(conversationId: String, data: ByteArray, mimeType: String, caption: String): String
    fun markRead(conversationId: String, messageId: String)
}

fun interface GoogleMessagesEngineFactory {
    fun open(listener: GoogleMessagesEventListener): GoogleMessagesEngine
}
