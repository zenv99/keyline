package pc.android.bridges.store

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import pc.android.KeystoreSeedWrapper
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.MessageDeliveryStatus
import pc.identity.SeedWrapper
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Authenticated encryption primitive for bridge data at rest. */
interface BridgeCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM authenticated cipher.
 * Wire format: 0x01 || 12-byte random IV || ciphertext || 16-byte GCM tag.
 */
class AesGcmBridgeCipher(
    keyBytes: ByteArray,
    private val rng: SecureRandom = SecureRandom(),
) : BridgeCipher {
    private val key = SecretKeySpec(keyBytes.copyOf().also { require(it.size == 32) { "AES-256 requires a 32-byte key" } }, "AES")

    override fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(plain)
        return ByteArray(1 + IV_LEN + ct.size).apply {
            this[0] = VERSION
            System.arraycopy(iv, 0, this, 1, IV_LEN)
            System.arraycopy(ct, 0, this, 1 + IV_LEN, ct.size)
        }
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 1 + IV_LEN + 16 && blob[0] == VERSION) { "Corrupt encrypted bridge blob" }
        val iv = blob.copyOfRange(1, 1 + IV_LEN)
        val ct = blob.copyOfRange(1 + IV_LEN, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        return cipher.doFinal(ct)
    }

    companion object {
        private const val VERSION: Byte = 0x01
        private const val IV_LEN = 12
        private const val TAG_BITS = 128
        private val AAD = "pc-bridge-store-v1".toByteArray(Charsets.UTF_8)
    }
}

/**
 * Android Keystore-backed cipher: wraps a random 32-byte AES-256 DEK inside Android Keystore
 * (StrongBox when available, TEE otherwise) via [KeystoreSeedWrapper].
 */
class KeystoreBridgeCipher(
    dir: File,
    private val wrapper: SeedWrapper,
    private val rng: SecureRandom = SecureRandom(),
) : BridgeCipher {
    private val dekFile = File(dir, "dek.wrap")
    private val delegate: AesGcmBridgeCipher by lazy {
        dir.mkdirs()
        val dek = if (dekFile.exists()) {
            wrapper.unwrap(dekFile.readBytes())
        } else {
            ByteArray(32).also { raw ->
                rng.nextBytes(raw)
                atomicWrite(dekFile, wrapper.wrap(raw))
            }
        }
        AesGcmBridgeCipher(dek, rng)
    }

    override fun encrypt(plain: ByteArray): ByteArray = delegate.encrypt(plain)
    override fun decrypt(blob: ByteArray): ByteArray = delegate.decrypt(blob)

    companion object {
        fun forContext(ctx: Context): EncryptedBridgeStore {
            val dir = File(ctx.noBackupFilesDir, "pc-bridges")
            val wrapper = KeystoreSeedWrapper(ctx.applicationContext, alias = "pc-bridge-store-v1")
            return EncryptedBridgeStore(dir, KeystoreBridgeCipher(dir, wrapper))
        }
    }
}

private fun atomicWrite(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(target)) {
        target.writeBytes(bytes)
        tmp.delete()
    }
}

/**
 * Isolated AES-256-GCM encrypted local store for bridged accounts, credentials, chats, and messages.
 * Completely separate from the main chat-core database (stored under noBackupFilesDir/pc-bridges).
 */
class EncryptedBridgeStore(
    private val dir: File,
    private val cipher: BridgeCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val accountsFile = File(dir, "accounts.enc")
    private val credsFile = File(dir, "creds.enc")
    private val lock = Any()

    fun saveAccount(account: BridgeAccount, secret: String) = synchronized(lock) {
        val current = loadAccounts().filterNot { it.id == account.id } + account
        writeEncryptedJson(accountsFile, buildJsonArray { current.forEach { add(it.toJson()) } }.toString())

        val creds = loadAllSecrets().toMutableMap()
        creds[account.id] = secret
        writeEncryptedJson(credsFile, buildJsonObject { creds.forEach { (k, v) -> put(k, v) } }.toString())
    }

    /** Updates only accounts.enc. Does not read, overwrite, or delete creds.enc. */
    fun updateAccountTorProxy(accountId: String, enabled: Boolean) = synchronized(lock) {
        val current = loadAccounts()
        if (current.none { it.id == accountId }) {
            // The caller shows a save error. Do not report success when nothing was saved.
            throw IllegalStateException("account not found")
        }
        val updated = current.map { if (it.id == accountId) it.copy(useTorProxy = enabled) else it }
        writeEncryptedJson(accountsFile, buildJsonArray { updated.forEach { add(it.toJson()) } }.toString())
    }

    fun loadAccounts(): List<BridgeAccount> = synchronized(lock) {
        val raw = readEncryptedJson(accountsFile) ?: return emptyList()
        val arr = json.parseToJsonElement(raw).jsonArray
        arr.mapNotNull { it.jsonObject.toBridgeAccount() }
    }

    fun loadSecret(accountId: String): String? = synchronized(lock) {
        loadAllSecrets()[accountId]
    }

    fun deleteAccount(accountId: String) = synchronized(lock) {
        val current = loadAccounts().filterNot { it.id == accountId }
        writeEncryptedJson(accountsFile, buildJsonArray { current.forEach { add(it.toJson()) } }.toString())

        val creds = loadAllSecrets().toMutableMap()
        creds.remove(accountId)
        writeEncryptedJson(credsFile, buildJsonObject { creds.forEach { (k, v) -> put(k, v) } }.toString())

        chatsFile(accountId).delete()
        val prefix = "msg_${hashKey(accountId)}_"
        val mediaPrefix = "media_${hashKey(accountId)}_"
        dir.listFiles()?.filter { it.name.startsWith(prefix) || it.name.startsWith(mediaPrefix) }?.forEach { it.delete() }
        sessionFile(accountId).delete()
    }

    fun saveChats(accountId: String, chats: List<BridgeChat>) = synchronized(lock) {
        val sorted = chats.sortedByDescending { it.lastMessageAtMs }
        writeEncryptedJson(chatsFile(accountId), buildJsonArray { sorted.forEach { add(it.toJson()) } }.toString())
    }

    fun loadChats(accountId: String): List<BridgeChat> = synchronized(lock) {
        val raw = readEncryptedJson(chatsFile(accountId)) ?: return emptyList()
        json.parseToJsonElement(raw).jsonArray
            .mapNotNull { it.jsonObject.toBridgeChat() }
            .sortedByDescending { it.lastMessageAtMs }
    }

    fun saveMessages(accountId: String, chatId: String, messages: List<BridgeMessage>) = synchronized(lock) {
        val dedup = linkedMapOf<String, BridgeMessage>()
        messages.sortedBy { it.timestampMs }.forEach { dedup[it.id] = it }
        writeEncryptedJson(
            messagesFile(accountId, chatId),
            buildJsonArray { dedup.values.forEach { add(it.toJson()) } }.toString(),
        )
    }

    fun appendMessage(message: BridgeMessage) = synchronized(lock) {
        val existing = loadMessages(message.accountId, message.chatId)
        saveMessages(message.accountId, message.chatId, existing + message)
    }

    fun loadMessages(accountId: String, chatId: String): List<BridgeMessage> = synchronized(lock) {
        val raw = readEncryptedJson(messagesFile(accountId, chatId)) ?: return emptyList()
        json.parseToJsonElement(raw).jsonArray
            .mapNotNull { it.jsonObject.toBridgeMessage() }
            .sortedBy { it.timestampMs }
    }

    /** Update delivery/read status for an existing message in place. */
    fun updateMessageStatus(
        accountId: String,
        chatId: String,
        messageId: String,
        status: MessageDeliveryStatus,
    ): Boolean = synchronized(lock) {
        val existing = loadMessages(accountId, chatId)
        var changed = false
        val updated = existing.map { msg ->
            if (msg.id == messageId && msg.status != status) {
                changed = true
                msg.copy(status = status)
            } else msg
        }
        if (changed) saveMessages(accountId, chatId, updated)
        changed
    }

    /** Encrypt and store opaque linked-device session state (e.g. WhatsApp SQLite DB) at rest. */
    fun saveSessionBlob(accountId: String, plainBytes: ByteArray) = synchronized(lock) {
        atomicWrite(sessionFile(accountId), cipher.encrypt(plainBytes))
    }

    /** Decrypt and return saved linked-device session state, or null if none exists. */
    fun loadSessionBlob(accountId: String): ByteArray? = synchronized(lock) {
        val file = sessionFile(accountId)
        if (!file.exists()) return null
        cipher.decrypt(file.readBytes())
    }

    fun deleteSessionBlob(accountId: String) = synchronized(lock) {
        sessionFile(accountId).delete()
    }

    /** Encrypt and store bridged media attachment bytes (pictures, voice notes) at rest. */
    fun saveMediaBlob(accountId: String, mediaId: String, plainBytes: ByteArray) = synchronized(lock) {
        atomicWrite(mediaFile(accountId, mediaId), cipher.encrypt(plainBytes))
    }

    /** Decrypt and return bridged media attachment bytes, or null if missing. */
    fun loadMediaBlob(accountId: String, mediaId: String): ByteArray? = synchronized(lock) {
        val file = mediaFile(accountId, mediaId)
        if (!file.exists()) return null
        cipher.decrypt(file.readBytes())
    }

    fun clearAll() = synchronized(lock) {
        dir.listFiles()?.filter { it.name.endsWith(".enc") }?.forEach { it.delete() }
    }

    private fun loadAllSecrets(): Map<String, String> {
        val raw = readEncryptedJson(credsFile) ?: return emptyMap()
        val obj = json.parseToJsonElement(raw).jsonObject
        return obj.mapValues { it.value.jsonPrimitive.content }
    }

    private fun writeEncryptedJson(file: File, plainJson: String) {
        val encrypted = cipher.encrypt(plainJson.toByteArray(Charsets.UTF_8))
        atomicWrite(file, encrypted)
    }

    private fun readEncryptedJson(file: File): String? {
        if (!file.exists()) return null
        val plain = cipher.decrypt(file.readBytes())
        return String(plain, Charsets.UTF_8)
    }

    private fun chatsFile(accountId: String) = File(dir, "chats_${hashKey(accountId)}.enc")
    private fun messagesFile(accountId: String, chatId: String) =
        File(dir, "msg_${hashKey(accountId)}_${hashKey(chatId)}.enc")
    private fun sessionFile(accountId: String) = File(dir, "session_${hashKey(accountId)}.enc")
    private fun mediaFile(accountId: String, mediaId: String) =
        File(dir, "media_${hashKey(accountId)}_${hashKey(mediaId)}.enc")

    private fun hashKey(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun BridgeAccount.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("kind", kind.id)
        put("label", label)
        put("endpoint", endpoint)
        put("useTorProxy", useTorProxy)
        put("createdAtMs", createdAtMs)
    }

    private fun JsonObject.toBridgeAccount(): BridgeAccount? {
        val id = str("id") ?: return null
        val kind = BridgeKind.fromId(str("kind") ?: return null) ?: return null
        return BridgeAccount(
            id = id,
            kind = kind,
            label = str("label") ?: kind.displayName,
            endpoint = str("endpoint") ?: "",
            useTorProxy = bool("useTorProxy") ?: false,
            createdAtMs = long("createdAtMs") ?: 0L,
        )
    }

    private fun BridgeChat.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("accountId", accountId)
        put("kind", kind.id)
        put("title", title)
        put("address", address)
        put("lastMessagePreview", lastMessagePreview)
        put("lastMessageAtMs", lastMessageAtMs)
        put("unreadCount", unreadCount)
        put("isGroup", isGroup)
    }

    private fun JsonObject.toBridgeChat(): BridgeChat? {
        val id = str("id") ?: return null
        val accountId = str("accountId") ?: return null
        val kind = BridgeKind.fromId(str("kind") ?: return null) ?: return null
        return BridgeChat(
            id = id,
            accountId = accountId,
            kind = kind,
            title = str("title") ?: "",
            address = str("address") ?: "",
            lastMessagePreview = str("lastMessagePreview") ?: "",
            lastMessageAtMs = long("lastMessageAtMs") ?: 0L,
            unreadCount = int("unreadCount") ?: 0,
            isGroup = bool("isGroup") ?: false,
        )
    }

    private fun BridgeMessage.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("chatId", chatId)
        put("accountId", accountId)
        put("kind", kind.id)
        put("senderLabel", senderLabel)
        put("body", body)
        put("timestampMs", timestampMs)
        put("isFromMe", isFromMe)
        put("status", status.name)
        if (mediaKind != BridgeMediaKind.NONE) put("mediaKind", mediaKind.name)
        if (mediaId != null) put("mediaId", mediaId)
        if (mediaMimeType != null) put("mediaMimeType", mediaMimeType)
        if (mediaDurationSec != null) put("mediaDurationSec", mediaDurationSec)
    }

    private fun JsonObject.toBridgeMessage(): BridgeMessage? {
        val id = str("id") ?: return null
        val chatId = str("chatId") ?: return null
        val accountId = str("accountId") ?: return null
        val kind = BridgeKind.fromId(str("kind") ?: return null) ?: return null
        val status = runCatching { MessageDeliveryStatus.valueOf(str("status") ?: "SENT") }
            .getOrDefault(MessageDeliveryStatus.SENT)
        val mediaKind = runCatching { BridgeMediaKind.valueOf(str("mediaKind") ?: "NONE") }
            .getOrDefault(BridgeMediaKind.NONE)
        return BridgeMessage(
            id = id,
            chatId = chatId,
            accountId = accountId,
            kind = kind,
            senderLabel = str("senderLabel") ?: "",
            body = str("body") ?: "",
            timestampMs = long("timestampMs") ?: 0L,
            isFromMe = bool("isFromMe") ?: false,
            status = status,
            mediaKind = mediaKind,
            mediaId = str("mediaId"),
            mediaMimeType = str("mediaMimeType"),
            mediaDurationSec = int("mediaDurationSec"),
        )
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
