package pc.android.bridges.gmessages

import android.content.Context
import klgmessages.Klgmessages
import pc.android.bridges.store.EncryptedBridgeStore

/**
 * Real Google Messages bridge factory bound to gomobile `klgmessages.aar` (mautrix/gmessages libgm, AGPLv3).
 * Included only when built with -Pkeyline.gmessagesBridge=true.
 */
object GoogleMessagesBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): GoogleMessagesConnector =
        GoogleMessagesConnector(
            store = store,
            engineFactory = GoogleMessagesEngineFactory { listener ->
                val nativeEngine = Klgmessages.newEngine { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileGoogleMessagesEngine(nativeEngine)
            },
        )
}

private class GomobileGoogleMessagesEngine(private val native: klgmessages.Engine) : GoogleMessagesEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun startQrPairing() = native.startQrPairing()
    override fun connect(sessionJson: String) = native.connect(sessionJson)
    override fun disconnect() = native.disconnect()
    override fun unpair() = native.unpair()
    override fun exportSessionJson(): String = native.exportSessionJson().orEmpty()
    override fun listConversationsJson(limit: Int): String = native.listConversationsJson(limit.toLong()).orEmpty()
    override fun listMessagesJson(conversationId: String, limit: Int): String = native.listMessagesJson(conversationId, limit.toLong()).orEmpty()
    override fun sendText(conversationId: String, text: String): String = native.sendText(conversationId, text).orEmpty()
    override fun sendImage(conversationId: String, data: ByteArray, mimeType: String, caption: String): String =
        native.sendImage(conversationId, data, mimeType, caption).orEmpty()
    override fun markRead(conversationId: String, messageId: String) = native.markRead(conversationId, messageId)
    override fun close() = native.close()
}
