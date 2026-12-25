package pc.android.bridges.signal

import java.io.Closeable

/** Event callback from the native Signal engine (JSON-encoded payloads). */
fun interface SignalEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over the Rust presage JNI library (`libklsignal.so`)
 * so unit tests can drive [SignalConnector] with an in-memory fake engine.
 */
interface SignalEngine : Closeable {
    fun startQrPairing(deviceName: String)
    fun connect()
    fun sendText(recipientId: String, isGroup: Boolean, text: String): String
    fun sendAttachment(
        recipientId: String,
        isGroup: Boolean,
        data: ByteArray,
        mimeType: String,
        caption: String,
        isVoice: Boolean,
        durationSec: Int,
    ): String
    fun markRead(recipientId: String, idsCsv: String)

    /** CDSI phone lookup. JSON: id, notFound, or error. Never logs the number. */
    fun lookupPhone(phoneNumber: String): String
}

/**
 * Factory opening a [SignalEngine] backed by a SQLCipher-encrypted SQLite database.
 * [dbKey] is a 32-byte key stored encrypted inside [pc.android.bridges.store.EncryptedBridgeStore].
 */
fun interface SignalEngineFactory {
    fun open(dbPath: String, dbKey: ByteArray, proxyUrl: String, listener: SignalEventListener): SignalEngine
}
