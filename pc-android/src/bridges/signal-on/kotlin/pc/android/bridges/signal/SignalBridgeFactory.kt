package pc.android.bridges.signal

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore
import java.io.File

/**
 * Real Signal bridge factory bound to the Rust presage JNI library (`libklsignal.so`).
 * Included only when built with -Pkeyline.signalBridge=true (default when libklsignal.so is present).
 */
object SignalBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): SignalConnector {
        val dbDir = File(ctx.noBackupFilesDir, "pc-bridges/signal-db")
        return SignalConnector(
            store = store,
            workDir = dbDir,
            engineFactory = SignalEngineFactory { dbPath, dbKey, proxyUrl, listener ->
                val handle = SignalNative.nativeOpen(dbPath, dbKey, proxyUrl, listener)
                require(handle != 0L) { "Could not initialize Signal native engine" }
                JniSignalEngine(handle)
            },
        )
    }
}

internal object SignalNative {
    init {
        System.loadLibrary("klsignal")
    }

    external fun nativeOpen(dbPath: String, dbKey: ByteArray, proxyUrl: String, callback: SignalEventListener): Long
    external fun nativeStartQrPairing(handle: Long, deviceName: String): Boolean
    external fun nativeConnect(handle: Long): Boolean
    external fun nativeSendText(handle: Long, recipientId: String, isGroup: Boolean, text: String): String
    external fun nativeSendAttachment(
        handle: Long,
        recipientId: String,
        isGroup: Boolean,
        data: ByteArray,
        mimeType: String,
        caption: String,
        isVoice: Boolean,
        durationSec: Int,
    ): String
    external fun nativeMarkRead(handle: Long, recipientId: String, timestampsCsv: String)
    external fun nativeLookupPhone(handle: Long, phoneNumber: String): String
    external fun nativeClose(handle: Long)
}

private class JniSignalEngine(private val handle: Long) : SignalEngine {
    override fun startQrPairing(deviceName: String) {
        if (!SignalNative.nativeStartQrPairing(handle, deviceName)) {
            error("Could not start Signal QR pairing")
        }
    }
    override fun connect() {
        if (!SignalNative.nativeConnect(handle)) {
            error("Could not connect to Signal")
        }
    }
    override fun sendText(recipientId: String, isGroup: Boolean, text: String): String =
        SignalNative.nativeSendText(handle, recipientId, isGroup, text)
    override fun sendAttachment(
        recipientId: String,
        isGroup: Boolean,
        data: ByteArray,
        mimeType: String,
        caption: String,
        isVoice: Boolean,
        durationSec: Int,
    ): String = SignalNative.nativeSendAttachment(handle, recipientId, isGroup, data, mimeType, caption, isVoice, durationSec)
    override fun markRead(recipientId: String, idsCsv: String) =
        SignalNative.nativeMarkRead(handle, recipientId, idsCsv)
    override fun lookupPhone(phoneNumber: String): String =
        SignalNative.nativeLookupPhone(handle, phoneNumber).orEmpty()
    override fun close() = SignalNative.nativeClose(handle)
}
