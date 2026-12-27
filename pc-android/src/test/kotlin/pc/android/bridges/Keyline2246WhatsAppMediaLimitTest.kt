package pc.android.bridges

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.android.bridges.whatsapp.incomingMediaBase64TooLarge
import pc.android.bridges.whatsapp.incomingMediaBytesTooLarge
import pc.bridge.api.BridgeMediaKind

class Keyline2246WhatsAppMediaLimitTest {
    @Test fun pictures_over_16_mb_are_rejected() {
        assertFalse(incomingMediaBytesTooLarge(BridgeMediaKind.IMAGE, 16 * 1024 * 1024))
        assertTrue(incomingMediaBytesTooLarge(BridgeMediaKind.IMAGE, 16 * 1024 * 1024 + 1))
    }

    @Test fun voice_notes_over_8_mb_are_rejected() {
        assertFalse(incomingMediaBytesTooLarge(BridgeMediaKind.VOICE, 8 * 1024 * 1024))
        assertTrue(incomingMediaBytesTooLarge(BridgeMediaKind.VOICE, 8 * 1024 * 1024 + 1))
    }

    @Test fun oversized_base64_is_rejected_before_decode() {
        val tooBig = ((16 * 1024 * 1024 + 3) * 4) / 3 + 8
        assertTrue(incomingMediaBase64TooLarge(BridgeMediaKind.IMAGE, tooBig))
        assertFalse(incomingMediaBase64TooLarge(BridgeMediaKind.IMAGE, 1024))
    }
}
