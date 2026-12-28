package pc.android.bridges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pc.android.bridges.store.AesGcmBridgeCipher
import pc.android.bridges.store.EncryptedBridgeStore
import pc.android.bridges.store.KeystoreBridgeCipher
import pc.bridge.api.BridgeAccount
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage
import pc.identity.SeedWrapper
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException

class EncryptedBridgeStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("kl-bridge-store-test").toFile()

    private fun fixedKey(seed: Byte): ByteArray = ByteArray(32) { i -> (seed + i).toByte() }

    @Test
    fun roundTripAccountsSecretsChatsAndMessages() {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(fixedKey(7)))
        val acc = BridgeAccount(
            id = "bb-1",
            kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
            label = "iMessage",
            endpoint = "https://mac.example.com",
            useTorProxy = true,
            createdAtMs = 1_700_000_000_000L,
        )
        store.saveAccount(acc, "secret-pass-999")

        assertEquals(listOf(acc), store.loadAccounts())
        assertEquals("secret-pass-999", store.loadSecret("bb-1"))

        // Verify nothing is written in plaintext on disk.
        val rawBytes = dir.listFiles().orEmpty().joinToString("\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
        assertFalse("Secret must not appear in plaintext on disk", rawBytes.contains("secret-pass-999"))
        assertFalse("Endpoint must not appear in plaintext on disk", rawBytes.contains("mac.example.com"))

        val older = BridgeChat("c-old", "bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Alex", "+15550001", "hi", 100L)
        val newer = BridgeChat("c-new", "bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Sam", "+15550002", "hey", 200L)
        store.saveChats("bb-1", listOf(older, newer))
        assertEquals(listOf("c-new", "c-old"), store.loadChats("bb-1").map { it.id })

        val m2 = BridgeMessage("m2", "c-new", "bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "You", "second", 20L, true)
        val m1 = BridgeMessage("m1", "c-new", "bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Sam", "first", 10L, false)
        store.saveMessages("bb-1", "c-new", listOf(m2, m1, m1))
        val loaded = store.loadMessages("bb-1", "c-new")
        assertEquals(listOf("m1", "m2"), loaded.map { it.id })

        val m3 = BridgeMessage("m3", "c-new", "bb-1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Sam", "third", 30L, false)
        store.appendMessage(m3)
        assertEquals(listOf("m1", "m2", "m3"), store.loadMessages("bb-1", "c-new").map { it.id })
    }

    @Test
    fun tamperDetectionAndWrongKeyRejection() {
        val cipherA = AesGcmBridgeCipher(fixedKey(1))
        val cipherB = AesGcmBridgeCipher(fixedKey(2))

        val blob = cipherA.encrypt("private-bridge-payload".toByteArray())
        assertEquals("private-bridge-payload", String(cipherA.decrypt(blob)))

        // Flip a ciphertext byte
        val tampered = blob.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        try {
            cipherA.decrypt(tampered)
            fail("Tampered ciphertext should fail GCM authentication")
        } catch (_: GeneralSecurityException) {
            // expected
        }

        // Wrong key
        try {
            cipherB.decrypt(blob)
            fail("Wrong key should fail GCM decryption")
        } catch (_: GeneralSecurityException) {
            // expected
        }
    }

    @Test
    fun deleteAccountRemovesOnlyTargetAccount() {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(fixedKey(3)))
        val a1 = BridgeAccount("a1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac 1", "https://m1.example.com")
        val a2 = BridgeAccount("a2", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac 2", "https://m2.example.com")
        store.saveAccount(a1, "p1")
        store.saveAccount(a2, "p2")
        store.saveChats("a1", listOf(BridgeChat("c1", "a1", BridgeKind.IMESSAGE_BLUEBUBBLES, "A", "+1")))
        store.appendMessage(BridgeMessage("m1", "c1", "a1", BridgeKind.IMESSAGE_BLUEBUBBLES, "A", "hi", 1L, false))

        store.deleteAccount("a1")

        assertEquals(listOf(a2), store.loadAccounts())
        assertNull(store.loadSecret("a1"))
        assertEquals("p2", store.loadSecret("a2"))
        assertTrue(store.loadChats("a1").isEmpty())
        assertTrue(store.loadMessages("a1", "c1").isEmpty())
    }

    @Test
    fun keystoreBridgeCipherWrapsAndReloadsDek() {
        val dir = tempDir()
        val fakeWrapper = object : SeedWrapper {
            override val hardwareBacked = true
            override val strongBox = false
            override fun wrap(seed: ByteArray): ByteArray = seed.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            override fun unwrap(blob: ByteArray): ByteArray = blob.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }

        val store1 = EncryptedBridgeStore(dir, KeystoreBridgeCipher(dir, fakeWrapper))
        val acc = BridgeAccount("k1", BridgeKind.IMESSAGE_BLUEBUBBLES, "Mac", "https://mac.local")
        store1.saveAccount(acc, "pw123")

        // New instance pointing to the same directory unwraps the same DEK
        val store2 = EncryptedBridgeStore(dir, KeystoreBridgeCipher(dir, fakeWrapper))
        assertEquals(listOf(acc), store2.loadAccounts())
        assertEquals("pw123", store2.loadSecret("k1"))
    }

    @Test
    fun upgradesLegacy2240StoreWithoutMediaFieldsAndNoDataLoss() {
        val dir = Files.createTempDirectory("kl-store-upgrade").toFile()
        val cipher = AesGcmBridgeCipher(ByteArray(32) { 0x55 })
        // Write raw 2.2.40-era encrypted files (no mediaKind/mediaId/mediaMimeType/mediaDurationSec keys)
        val accJson = """[{"id":"bluebubbles-primary","kind":"imessage_bluebubbles","label":"iMessage","endpoint":"https://mac.local","useTorProxy":true,"createdAtMs":1700000000000}]"""
        val credJson = """{"bluebubbles-primary":"keep-my-password"}"""
        val msgJson = """[{"id":"m-legacy","chatId":"c-1","accountId":"bluebubbles-primary","kind":"imessage_bluebubbles","senderLabel":"Alex","body":"Old message","timestampMs":1700000001000,"isFromMe":false,"status":"SENT"}]"""

        fun hashKey(v: String) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(v.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

        java.io.File(dir, "accounts.enc").writeBytes(cipher.encrypt(accJson.toByteArray(Charsets.UTF_8)))
        java.io.File(dir, "creds.enc").writeBytes(cipher.encrypt(credJson.toByteArray(Charsets.UTF_8)))
        java.io.File(dir, "msg_${hashKey("bluebubbles-primary")}_${hashKey("c-1")}.enc")
            .writeBytes(cipher.encrypt(msgJson.toByteArray(Charsets.UTF_8)))

        val store = EncryptedBridgeStore(dir, cipher)
        assertEquals(1, store.loadAccounts().size)
        assertEquals("keep-my-password", store.loadSecret("bluebubbles-primary"))
        val msgs = store.loadMessages("bluebubbles-primary", "c-1")
        assertEquals(1, msgs.size)
        assertEquals("Old message", msgs.first().body)
        assertEquals(pc.bridge.api.BridgeMediaKind.NONE, msgs.first().mediaKind)
    }

    @Test
    fun sessionAndMediaBlobsAreEncryptedAtRestAndDeletedOnAccountRemoval() {
        val dir = Files.createTempDirectory("kl-store-blobs").toFile()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(ByteArray(32) { 0x77 }))
        val acc = BridgeAccount("wa-1", BridgeKind.WHATSAPP, "WhatsApp", "1555@s.whatsapp.net", true, 100L)
        store.saveAccount(acc, "")
        val sessionPlain = "SQLite format 3\u0000secret-signal-ratchet-key".toByteArray()
        val mediaPlain = byteArrayOf(10, 20, 30, 40, 50)
        store.saveSessionBlob("wa-1", sessionPlain)
        store.saveMediaBlob("wa-1", "img-1", mediaPlain)

        // Ensure plaintext is never stored raw on disk
        val allDiskText = dir.listFiles().orEmpty().joinToString("") { String(it.readBytes(), Charsets.ISO_8859_1) }
        assertFalse(allDiskText.contains("secret-signal-ratchet-key"))

        assertTrue(sessionPlain.contentEquals(store.loadSessionBlob("wa-1")!!))
        assertTrue(mediaPlain.contentEquals(store.loadMediaBlob("wa-1", "img-1")!!))

        store.deleteAccount("wa-1")
        assertNull(store.loadSessionBlob("wa-1"))
        assertNull(store.loadMediaBlob("wa-1", "img-1"))
    }

    @Test
    fun updateAccountTorProxyThrowsWhenTheAccountIsMissing() {
        val dir = tempDir()
        val store = EncryptedBridgeStore(dir, AesGcmBridgeCipher(fixedKey(5)))
        store.saveAccount(
            BridgeAccount(id = "slack-1", kind = BridgeKind.SLACK, label = "Slack", endpoint = "linked", useTorProxy = false),
            "xoxp-test",
        )
        val before = dir.resolve("accounts.enc").readBytes()
        val thrown = runCatching { store.updateAccountTorProxy("missing", true) }.exceptionOrNull()
        assertTrue("missing account must not report success", thrown is IllegalStateException)
        assertTrue(dir.resolve("accounts.enc").readBytes().contentEquals(before))
        assertFalse(store.loadAccounts().single().useTorProxy)

        store.updateAccountTorProxy("slack-1", true)
        assertTrue(store.loadAccounts().single().useTorProxy)
    }
}
