package pc.android.bridges.meta

import android.content.Context
import klmeta.Klmeta
import pc.android.bridges.store.EncryptedBridgeStore
import pc.bridge.api.BridgeKind

/**
 * Real Meta (Messenger + Instagram) bridge factory bound to gomobile `klmeta.aar` (mautrix/meta, AGPLv3).
 * Included only when built with -Pkeyline.metaBridge=true.
 */
object MetaBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore, kind: BridgeKind): MetaConnector =
        MetaConnector(
            kind = kind,
            store = store,
            engineFactory = MetaEngineFactory { listener ->
                val nativeEngine = Klmeta.newEngine { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileMetaEngine(nativeEngine)
            },
        )
}

private class GomobileMetaEngine(private val native: klmeta.Engine) : MetaEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun connect(platform: String, cookiesJson: String) = native.connect(platform, cookiesJson)
    override fun disconnect() = native.disconnect()
    override fun exportCookiesJson(): String = native.exportCookiesJson().orEmpty()
    override fun listThreadsJson(limit: Int): String = native.listThreadsJson(limit.toLong()).orEmpty()
    override fun listMessagesJson(threadId: String, limit: Int): String = native.listMessagesJson(threadId, limit.toLong()).orEmpty()
    override fun sendText(threadId: String, text: String): String = native.sendText(threadId, text).orEmpty()
    override fun sendImage(threadId: String, data: ByteArray, mimeType: String, caption: String): String =
        native.sendImage(threadId, data, mimeType, caption).orEmpty()
    override fun markRead(threadId: String, messageId: String) = native.markRead(threadId, messageId)
    override fun close() = native.close()
}
