package pc.android.bridges.telegram

import java.io.Closeable

/**
 * Telegram API app credentials from my.telegram.org (passed via Gradle properties, never hardcoded).
 * Redacts [apiHash] in [toString].
 */
data class TelegramCredentialsConfig(
    val apiId: Int,
    val apiHash: String,
) {
    val isConfigured: Boolean
        get() = apiId > 0 && apiHash.isNotBlank()

    override fun toString(): String =
        "TelegramCredentialsConfig(apiId=$apiId, apiHash=${if (apiHash.isBlank()) "<empty>" else "***"})"
}

/** Authorization step reported by Telegram's official TDLib (Boost Software License 1.0). */
sealed class TelegramAuthStep {
    data object Idle : TelegramAuthStep()
    data object WaitingParameters : TelegramAuthStep()
    data object WaitingPhoneNumber : TelegramAuthStep()
    data class WaitingCode(val codeLength: Int = 5) : TelegramAuthStep()
    data class WaitingPassword(val hint: String = "") : TelegramAuthStep()
    data class WaitingQrScan(val qrLink: String) : TelegramAuthStep()
    data object Ready : TelegramAuthStep()
    data object LoggingOut : TelegramAuthStep()
    data object Closed : TelegramAuthStep()
}

/** Asynchronous JSON event callback from TDLib (or fake engine in unit tests). */
fun interface TelegramEventListener {
    fun onEventJson(eventJson: String)
}

/**
 * Thin Kotlin abstraction over Telegram's official TDLib (org.drinkless.tdlib.Client, BSL-1.0)
 * so [TelegramConnector] is 100% unit-testable on the JVM without live Telegram network access.
 */
interface TelegramEngine : Closeable {
    fun setTdlibParameters(
        databaseDirectory: String,
        filesDirectory: String,
        databaseEncryptionKey: ByteArray,
        apiId: Int,
        apiHash: String,
        deviceModel: String,
        applicationVersion: String,
    )
    fun setSocks5Proxy(host: String, port: Int)
    fun disableProxy()
    fun requestQrCodeAuthentication()
    fun setAuthenticationPhoneNumber(phoneNumber: String)
    fun checkAuthenticationCode(code: String)
    fun checkAuthenticationPassword(password: String)
    fun loadChats(limit: Int)
    fun getChatHistoryJson(chatId: Long, limit: Int): String
    fun sendText(chatId: Long, text: String): String
    fun sendPhoto(chatId: Long, filePath: String, caption: String): String
    fun sendVoice(chatId: Long, filePath: String, durationSec: Int): String
    fun viewMessages(chatId: Long, messageIds: LongArray)
    fun logOut()
}

fun interface TelegramEngineFactory {
    fun open(listener: TelegramEventListener): TelegramEngine
}
