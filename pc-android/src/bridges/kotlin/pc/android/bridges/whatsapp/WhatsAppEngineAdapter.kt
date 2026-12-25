package pc.android.bridges.whatsapp

import java.io.Closeable

/** Event callback from the native WhatsApp engine (JSON-encoded payloads). */
fun interface WhatsAppEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over the gomobile `klwhatsapp.Engine` so unit tests can drive
 * [WhatsAppConnector] with an in-memory fake engine and zero live network access.
 */
interface WhatsAppEngine : Closeable {
    fun setProxy(proxyUrl: String)
    fun isLoggedIn(): Boolean
    fun ownJid(): String
    fun startQrPairing()
    fun requestPairingCode(phoneNumber: String): String
    fun cancelPairing()
    fun connect()
    fun disconnect()
    fun logout()
    fun checkpoint()
    fun sendText(chatJid: String, text: String): String
    fun sendImage(chatJid: String, data: ByteArray, mimeType: String, caption: String): String
    fun sendVoice(chatJid: String, data: ByteArray, mimeType: String, durationSec: Int): String
    fun markRead(chatJid: String, senderJid: String, idsCsv: String)
    fun listGroupsJson(): String
}

/**
 * Factory that opens a [WhatsAppEngine] backed by an AES-256-XTS encrypted SQLite file.
 * [dbKey] is a 32-byte key stored encrypted inside [pc.android.bridges.store.EncryptedBridgeStore].
 */
fun interface WhatsAppEngineFactory {
    fun open(dbPath: String, dbKey: ByteArray, listener: WhatsAppEventListener): WhatsAppEngine
}
