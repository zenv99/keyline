package pc.android.bridges.telegram

import android.content.Context
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import pc.android.BuildConfig
import pc.android.bridges.store.EncryptedBridgeStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Real Telegram bridge factory bound to Telegram's official TDLib (org.drinkless.tdlib.Client, BSL-1.0).
 * Included only when built with -Pkeyline.telegramBridge=true.
 * Reads API credentials from BuildConfig (populated from Gradle properties, never hardcoded).
 */
object TelegramBridgeFactory {
    const val AVAILABLE = true

    fun create(ctx: Context, store: EncryptedBridgeStore): TelegramConnector {
        val dbDir = File(ctx.noBackupFilesDir, "pc-bridges/telegram-tdlib")
        val creds = TelegramCredentialsConfig(
            apiId = BuildConfig.KEYLINE_TELEGRAM_API_ID,
            apiHash = BuildConfig.KEYLINE_TELEGRAM_API_HASH,
        )
        return TelegramConnector(
            store = store,
            workDir = dbDir,
            credentialsConfig = creds,
            engineFactory = TelegramEngineFactory { listener -> TdLibTelegramEngine(listener) },
        )
    }
}

private class TdLibTelegramEngine(
    private val listener: TelegramEventListener,
) : TelegramEngine {

    init {
        // TDLib logs to stderr by default; keep phone numbers and chat ids out of logcat.
        runCatching { Client.execute(TdApi.SetLogVerbosityLevel(0)) }
    }

    private val client: Client = Client.create(
        { obj -> handleUpdate(obj) },
        { err -> emitError(err?.message ?: "TDLib error.") },
        { err -> emitError(err?.message ?: "TDLib default error.") },
    )

    override fun setTdlibParameters(
        databaseDirectory: String,
        filesDirectory: String,
        databaseEncryptionKey: ByteArray,
        apiId: Int,
        apiHash: String,
        deviceModel: String,
        applicationVersion: String,
    ) {
        val params = TdApi.SetTdlibParameters().apply {
            useTestDc = false
            this.databaseDirectory = databaseDirectory
            this.filesDirectory = filesDirectory
            this.databaseEncryptionKey = databaseEncryptionKey
            useFileDatabase = true
            useChatInfoDatabase = true
            useMessageDatabase = true
            useSecretChats = false
            this.apiId = apiId
            this.apiHash = apiHash
            systemLanguageCode = "en"
            this.deviceModel = deviceModel
            this.applicationVersion = applicationVersion
        }
        client.send(params, null)
    }

    private val proxyLatch = CountDownLatch(1)
    private val proxyEnabled = AtomicReference(false)

    override fun holdNetworkOffline() {
        client.send(TdApi.SetNetworkType(TdApi.NetworkTypeNone()), null)
    }

    override fun setSocks5Proxy(host: String, port: Int) {
        client.send(TdApi.AddProxy(TdApi.Proxy(host, port, TdApi.ProxyTypeSocks5("", "")), true, "")) { res ->
            proxyEnabled.set(res is TdApi.AddedProxy && res.isEnabled)
            proxyLatch.countDown()
        }
    }

    override fun awaitSocks5Proxy(): Boolean {
        val answered = proxyLatch.await(15, TimeUnit.SECONDS)
        return answered && proxyEnabled.get()
    }

    override fun releaseNetwork() {
        client.send(TdApi.SetNetworkType(TdApi.NetworkTypeOther()), null)
    }

    override fun disableProxy() {
        client.send(TdApi.DisableProxy(), null)
    }

    override fun requestQrCodeAuthentication() {
        client.send(TdApi.RequestQrCodeAuthentication(longArrayOf()), null)
    }

    override fun setAuthenticationPhoneNumber(phoneNumber: String) {
        client.send(TdApi.SetAuthenticationPhoneNumber(phoneNumber, null), null)
    }

    override fun checkAuthenticationCode(code: String) {
        client.send(TdApi.CheckAuthenticationCode(code), null)
    }

    override fun checkAuthenticationPassword(password: String) {
        client.send(TdApi.CheckAuthenticationPassword(password), null)
    }

    override fun loadChats(limit: Int) {
        client.send(TdApi.LoadChats(TdApi.ChatListMain(), limit), null)
    }

    override fun getChatHistoryJson(chatId: Long, limit: Int): String {
        val latch = CountDownLatch(1)
        val out = AtomicReference("[]")
        client.send(TdApi.GetChatHistory(chatId, 0L, 0, limit, false)) { res ->
            if (res is TdApi.Messages) {
                val items = res.messages.orEmpty().map { m -> messageToJson(m) }
                out.set("[" + items.joinToString(",") + "]")
            }
            latch.countDown()
        }
        latch.await(10, TimeUnit.SECONDS)
        return out.get()
    }

    override fun sendText(chatId: Long, text: String): String {
        val content = TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, false)
        return sendSync(TdApi.SendMessage(chatId, null, null, null, null, content))
    }

    override fun sendPhoto(chatId: Long, filePath: String, caption: String): String {
        val content = TdApi.InputMessagePhoto(
            TdApi.InputPhoto(TdApi.InputFileLocal(filePath), null, null, intArrayOf(), 0, 0),
            TdApi.FormattedText(caption, emptyArray()),
            false,
            null,
            false,
        )
        return sendSync(TdApi.SendMessage(chatId, null, null, null, null, content))
    }

    override fun sendVoice(chatId: Long, filePath: String, durationSec: Int): String {
        val content = TdApi.InputMessageVoiceNote(
            TdApi.InputVoiceNote(TdApi.InputFileLocal(filePath), durationSec, byteArrayOf()),
            TdApi.FormattedText("", emptyArray()),
            null,
        )
        return sendSync(TdApi.SendMessage(chatId, null, null, null, null, content))
    }

    override fun viewMessages(chatId: Long, messageIds: LongArray) {
        client.send(TdApi.ViewMessages(chatId, messageIds, null, true), null)
    }

    override fun logOut() {
        client.send(TdApi.LogOut(), null)
    }

    override fun close() {
        client.send(TdApi.Close(), null)
    }

    private fun sendSync(fn: TdApi.Function<*>): String {
        val latch = CountDownLatch(1)
        val out = AtomicReference("{}")
        client.send(fn) { res ->
            if (res is TdApi.Message) {
                out.set(buildJsonObject { put("id", res.id.toString()) }.toString())
            }
            latch.countDown()
        }
        latch.await(15, TimeUnit.SECONDS)
        return out.get()
    }

    private fun handleUpdate(obj: TdApi.Object?) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> emitAuth(obj.authorizationState)
            is TdApi.UpdateNewChat -> {
                val c = obj.chat
                listener.onEventJson(
                    buildJsonObject {
                        put("type", "chat")
                        put("chat_id", c.id.toString())
                        put("title", c.title)
                        put("unread_count", c.unreadCount)
                        put("is_group", c.type is TdApi.ChatTypeBasicGroup || c.type is TdApi.ChatTypeSupergroup)
                    }.toString(),
                )
            }
            is TdApi.UpdateNewMessage -> {
                listener.onEventJson(messageToJson(obj.message))
            }
        }
    }

    private fun emitAuth(state: TdApi.AuthorizationState?) {
        val payload = when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters ->
                buildJsonObject { put("type", "auth_state"); put("state", "wait_tdlib_parameters") }
            is TdApi.AuthorizationStateWaitPhoneNumber ->
                buildJsonObject { put("type", "auth_state"); put("state", "wait_phone_number") }
            is TdApi.AuthorizationStateWaitCode ->
                buildJsonObject { put("type", "auth_state"); put("state", "wait_code"); put("code_length", 5) }
            is TdApi.AuthorizationStateWaitPassword ->
                buildJsonObject { put("type", "auth_state"); put("state", "wait_password"); put("hint", state.passwordHint) }
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
                buildJsonObject { put("type", "auth_state"); put("state", "wait_other_device_confirmation"); put("link", state.link) }
            is TdApi.AuthorizationStateReady ->
                buildJsonObject { put("type", "auth_state"); put("state", "ready") }
            is TdApi.AuthorizationStateLoggingOut ->
                buildJsonObject { put("type", "auth_state"); put("state", "logging_out") }
            is TdApi.AuthorizationStateClosed ->
                buildJsonObject { put("type", "auth_state"); put("state", "closed") }
            else -> return
        }
        listener.onEventJson(payload.toString())
    }

    private fun messageToJson(m: TdApi.Message): String {
        val body = when (val c = m.content) {
            is TdApi.MessageText -> c.text?.text.orEmpty()
            is TdApi.MessagePhoto -> c.caption?.text.orEmpty().ifBlank { "[Photo]" }
            is TdApi.MessageVoiceNote -> "[Voice message]"
            else -> "[Unsupported message]"
        }
        val mediaKind = when (m.content) {
            is TdApi.MessagePhoto -> "image"
            is TdApi.MessageVoiceNote -> "voice"
            else -> "none"
        }
        return buildJsonObject {
            put("type", "message")
            put("id", m.id.toString())
            put("chat_id", m.chatId.toString())
            put("body", body)
            put("timestamp_ms", m.date.toLong() * 1000L)
            put("is_from_me", m.isOutgoing)
            put("media_kind", mediaKind)
        }.toString()
    }

    private fun emitError(msg: String) {
        listener.onEventJson(buildJsonObject { put("type", "error"); put("message", msg) }.toString())
    }
}
