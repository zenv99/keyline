package pc.android.bridges.whatsapp

import android.content.Context
import klwhatsapp.Klwhatsapp
import pc.android.bridges.store.EncryptedBridgeStore
import java.io.File

/**
 * Real WhatsApp bridge factory bound to the gomobile `klwhatsapp.aar` library.
 * Included only when built with -Pkeyline.whatsappBridge=true (default when klwhatsapp.aar is present).
 */
object WhatsAppBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): WhatsAppConnector {
        val dbDir = File(ctx.noBackupFilesDir, "pc-bridges/wa-db")
        return WhatsAppConnector(
            store = store,
            workDir = dbDir,
            engineFactory = WhatsAppEngineFactory { dbPath, dbKey, listener ->
                val nativeEngine = Klwhatsapp.newEngine(dbPath, dbKey) { eventJson ->
                    if (eventJson != null) listener.onEventJson(eventJson)
                }
                GomobileWhatsAppEngine(nativeEngine)
            },
        )
    }
}

private class GomobileWhatsAppEngine(
    private val native: klwhatsapp.Engine,
) : WhatsAppEngine {
    override fun setProxy(proxyUrl: String) = native.setProxy(proxyUrl)
    override fun isLoggedIn(): Boolean = native.isLoggedIn
    override fun ownJid(): String = native.ownJid().orEmpty()
    override fun startQrPairing() = native.startQrPairing()
    override fun requestPairingCode(phoneNumber: String): String = native.requestPairingCode(phoneNumber).orEmpty()
    override fun cancelPairing() = native.cancelPairing()
    override fun connect() = native.connect()
    override fun disconnect() = native.disconnect()
    override fun logout() = native.logout()
    override fun checkpoint() = native.checkpoint()
    override fun close() = native.close()
    override fun sendText(chatJid: String, text: String): String = native.sendText(chatJid, text).orEmpty()
    override fun sendImage(chatJid: String, data: ByteArray, mimeType: String, caption: String): String =
        native.sendImage(chatJid, data, mimeType, caption).orEmpty()
    override fun sendVoice(chatJid: String, data: ByteArray, mimeType: String, durationSec: Int): String =
        native.sendVoice(chatJid, data, mimeType, durationSec.toLong()).orEmpty()
    override fun markRead(chatJid: String, senderJid: String, idsCsv: String) =
        native.markRead(chatJid, senderJid, idsCsv)
    override fun listGroupsJson(): String = native.listGroupsJson().orEmpty()
}
