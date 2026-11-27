package pc.security

import kotlin.test.*

class MixedTorCallTest {
    private val M = MixedTorCall
    @Test fun callerWithTorGetsRelayWithNoteWhenPeerHasItOff() {
        assertEquals(MixedTorCall.OfferAction.RELAY_WITH_NOTE, M.onPeerOffer(localTorOn = true, peerSentOnionOffer = false))
        assertEquals(MixedTorCall.OfferAction.PRIVATE_ONION, M.onPeerOffer(localTorOn = true, peerSentOnionOffer = true))
        assertEquals(MixedTorCall.OfferAction.NORMAL, M.onPeerOffer(localTorOn = false, peerSentOnionOffer = false))
        assertEquals(MixedTorCall.OfferAction.PRIVATE_ONION, M.onPeerOffer(localTorOn = false, peerSentOnionOffer = true))
    }
    @Test fun calleeWithTorWaitsForRelayRedialOnlyWhenNothingConnected() {
        assertEquals(MixedTorCall.EndAction.WAIT_FOR_RELAY_REDIAL, M.onPeerEndedBeforeConnect(true, isCallee = true, sessionUp = false, localTorFailed = false))
        assertEquals(MixedTorCall.EndAction.NOTHING, M.onPeerEndedBeforeConnect(true, isCallee = true, sessionUp = true, localTorFailed = false))
        assertEquals(MixedTorCall.EndAction.NOTHING, M.onPeerEndedBeforeConnect(true, isCallee = true, sessionUp = false, localTorFailed = true))
        assertEquals(MixedTorCall.EndAction.NOTHING, M.onPeerEndedBeforeConnect(true, isCallee = false, sessionUp = false, localTorFailed = false))
        assertEquals(MixedTorCall.EndAction.NOTHING, M.onPeerEndedBeforeConnect(false, isCallee = true, sessionUp = false, localTorFailed = false))
    }
    @Test fun relayRedialWindow() {
        assertTrue(M.isRelayRedial(10_000, 9_999, audio = true))
        assertFalse(M.isRelayRedial(10_000, 10_000, audio = true))
        assertFalse(M.isRelayRedial(10_000, 1, audio = false))
        assertFalse(M.isRelayRedial(null, 1, audio = true))
    }
    @Test fun bothOnStaysTorOnly() {
        // Unchanged 1.0.5 policy when both have private calls: Tor-only never picks the relay.
        assertEquals(CallPathPolicy.Path.NONE, CallPathPolicy.choose(onionAvailable = true, onionConnectMs = null, torOnly = true).path)
    }
    @Test fun noteCopyIsPlain() {
        assertFalse(M.NOTE.contains("SimpleX")); assertFalse(M.NOTE.contains("VPN")); assertTrue(M.NOTE.contains("Extra security: Tor"))
    }
}
