package pc.bridge.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeModelsTest {

    @Test
    fun bridgeKindLookupAndMetadata() {
        assertEquals(BridgeKind.IMESSAGE_BLUEBUBBLES, BridgeKind.fromId("imessage_bluebubbles"))
        assertEquals(BridgeKind.WHATSAPP, BridgeKind.fromId("whatsapp"))
        assertEquals(BridgeKind.SIGNAL, BridgeKind.fromId("signal"))
        assertEquals(BridgeKind.TELEGRAM, BridgeKind.fromId("telegram"))
        assertEquals(BridgeKind.MESSENGER, BridgeKind.fromId("messenger"))
        assertEquals(BridgeKind.INSTAGRAM, BridgeKind.fromId("instagram"))
        assertEquals(BridgeKind.GOOGLE_MESSAGES, BridgeKind.fromId("google_messages"))
        assertEquals(BridgeKind.SLACK, BridgeKind.fromId("slack"))
        assertEquals(BridgeKind.MESHCORE, BridgeKind.fromId("meshcore"))
        assertNull(BridgeKind.fromId("unknown"))
        assertEquals("iMessage", BridgeKind.IMESSAGE_BLUEBUBBLES.badgeLabel)
        assertEquals("Uses a Mac that stays on. Not KeyLine private chats.", BridgeKind.IMESSAGE_BLUEBUBBLES.privacyNote)
    }

    @Test
    fun everyBridgeKindLabelsChatsAsNotPrivate() {
        for (kind in BridgeKind.entries) {
            val note = kind.privacyNote.lowercase()
            assertTrue(
                "BridgeKind.${kind.name} privacyNote must state chats are not private: '${kind.privacyNote}'",
                note.contains("not private") || note.contains("not keyline private"),
            )
            assertTrue(kind.displayName.isNotBlank())
            assertTrue(kind.badgeLabel.isNotBlank())
        }
    }

    @Test
    fun credentialsRedactSecretInToString() {
        val creds = BridgeCredentials(accountId = "acc-1", secret = "super-secret-password")
        val printed = creds.toString()
        assertFalse("toString must never leak the raw secret", printed.contains("super-secret-password"))
        assertTrue(printed.contains("acc-1"))
        assertTrue(printed.contains("***"))
    }

    @Test
    fun bridgeResultMapAndHelpers() {
        val ok: BridgeResult<Int> = BridgeResult.Ok(21)
        val mapped = ok.map { it * 2 }
        assertEquals(42, mapped.getOrNull())
        assertNull(mapped.errorOrNull())

        val err: BridgeResult<Int> = BridgeResult.Err(BridgeError.AuthFailed())
        assertNull(err.getOrNull())
        assertEquals("Wrong password.", err.errorOrNull()?.userMessage)
    }
}
