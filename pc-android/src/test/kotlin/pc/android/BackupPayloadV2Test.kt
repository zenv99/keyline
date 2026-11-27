package pc.android

import pc.identity.*
import org.junit.Test
import org.junit.Assert.*



/** 1.3.7 backups (payload v2) may carry an @username; it still decodes so old backups restore. 1.1.0 ignores it (usernames removed 27 Nov 2026). */
class BackupPayloadV2Test {
    @Test fun v2_roundtrip_and_v1_compat() {
        val seed = ByteArray(32) { it.toByte() }; val nostr = ByteArray(32) { (it + 1).toByte() }
        val v2 = BackupPayload.decode(BackupPayload(seed.copyOf(), nostr.copyOf(), 7, 100, username = "maya_demo").encode())
        assertEquals("maya_demo", v2.username); assertArrayEquals(seed, v2.identitySeed); assertEquals(7, v2.seqLast)
        val v1 = BackupPayload.decode(BackupPayload(seed.copyOf(), nostr.copyOf(), 7, 100).encode())
        assertNull(v1.username); assertArrayEquals(nostr, v1.nostrSecret)
        val pass = "a long passphrase 42".toCharArray()
        assertEquals("maya_demo", BackupCodec.decrypt(pass, BackupCodec.encrypt(pass, BackupPayload(seed.copyOf(), nostr.copyOf(), 1, 2, username = "maya_demo"))).username)
    }
}
