package pc.security

import kotlin.test.*
import pc.security.PrivacyStatus as PS

class PrivacyStatusTest {

    private fun ok() = PS.Inputs(
        vpn = PS.Vpn.ON,
        tor = PS.Tor.ON_MESSAGES_AND_CALLS,
        battery = PS.Battery.UNRESTRICTED,
        notificationsAllowed = true,
        appLock = true,
        screenSecurityOn = true,
        preview = PS.Preview.HIDDEN,
        servers = PS.Servers.CONNECTED,
    )

    @Test fun quietWhenOptionalProtectionsAreOff() {
        val s = PS.evaluate(ok().copy(vpn = PS.Vpn.OFF, appLock = false, screenSecurityOn = false, preview = PS.Preview.MESSAGE_TEXT, battery = PS.Battery.RESTRICTED, notificationsAllowed = false))
        assertEquals(PS.Rollup.QUIET, s.rollup)
        assertFalse(s.showChip, "no always-on Clear chip")
        assertEquals(PS.Copy.OFF, s.now.single { it.id == PS.RowId.VPN }.state)
        assertEquals(PS.Tone.OFF, s.now.single { it.id == PS.RowId.VPN }.tone)
        assertEquals(PS.Tone.OFF, s.onDevice.single { it.id == PS.RowId.APP_LOCK }.tone)
        assertEquals(PS.Tone.OFF, s.onDevice.single { it.id == PS.RowId.SCREEN_SECURITY }.tone)
        assertEquals(PS.Copy.SCREEN_NAME, s.onDevice.single { it.id == PS.RowId.SCREEN_SECURITY }.name)
        // Battery and notifications are Delivery, outside the roll-up
        assertTrue(s.delivery.any { it.id == PS.RowId.BATTERY && it.state == PS.Copy.BATTERY_RESTRICTED })
        assertTrue(s.delivery.any { it.id == PS.RowId.NOTIFICATIONS && it.state == PS.Copy.NOTIF_BLOCKED })
        assertFalse(s.now.any { it.id == PS.RowId.BATTERY })
    }

    @Test fun alertOnlyForRealFailures() {
        assertEquals(PS.Rollup.ALERT, PS.rollup(ok().copy(securityCodeChanged = true)))
        assertEquals(PS.Rollup.ALERT, PS.rollup(ok().copy(verified = PS.Verified.CODE_CHANGED)))
        assertEquals(PS.Rollup.ALERT, PS.rollup(ok().copy(tor = PS.Tor.CONFIGURED_NOT_CONNECTED)))
        assertEquals(PS.Rollup.ALERT, PS.rollup(ok().copy(call = PS.CallPath.RELAY_FAILED)))
        assertEquals(PS.Rollup.ALERT, PS.rollup(ok().copy(call = PS.CallPath.NOT_SECURE)))
        val s = PS.evaluate(ok().copy(tor = PS.Tor.CONFIGURED_NOT_CONNECTED))
        assertTrue(s.showChip)
        assertEquals(PS.Copy.CHIP_ALERT, s.chipLabel)
        assertEquals(PS.Copy.TOR_NOT_CONNECTED, s.now.single { it.id == PS.RowId.TOR }.state)
        assertEquals(PS.Tone.ALERT, s.now.single { it.id == PS.RowId.TOR }.tone)
        assertEquals(PS.Copy.SUMMARY_TOR_DOWN, s.summary)
    }

    @Test fun checkWhileTorOrCallIsConnecting() {
        val tor = PS.evaluate(ok().copy(tor = PS.Tor.CONNECTING))
        assertEquals(PS.Rollup.CHECK, tor.rollup)
        assertEquals(PS.Copy.CHIP_CHECK, tor.chipLabel)
        val call = PS.evaluate(ok().copy(call = PS.CallPath.CONNECTING_TOR))
        assertEquals(PS.Rollup.CHECK, call.rollup)
        assertEquals(PS.Copy.CHIP_CHECK, call.chipLabel)
    }

    @Test fun torRowReflectsRealCallPath() {
        val both = PS.evaluate(ok()).now.single { it.id == PS.RowId.TOR }
        assertEquals(PS.Copy.TOR_ON_BOTH, both.state)
        assertTrue(both.explainer.contains(PS.Copy.TOR_CALLS_ON))
        assertTrue(both.explainer.contains(PS.Copy.TOR_VIDEO))
        val messages = PS.evaluate(ok().copy(tor = PS.Tor.ON_MESSAGES_ONLY)).now.single { it.id == PS.RowId.TOR }
        assertEquals(PS.Copy.TOR_ON_MESSAGES, messages.state)
        assertTrue(messages.explainer.contains(PS.Copy.TOR_CALLS_OFF))
        assertFalse(messages.explainer.contains(PS.Copy.TOR_CALLS_ON))
    }

    @Test fun callChipsReplacePartiallySecure() {
        assertEquals(PS.Copy.CALL_RELAYED, PS.callChipLabel(PS.CallPath.RELAYED))
        assertEquals(PS.Copy.CALL_DIRECT, PS.callChipLabel(PS.CallPath.DIRECT_IP_VISIBLE))
        assertEquals(PS.Copy.CALL_RELAYED_IP, PS.callChipLabel(PS.CallPath.RELAYED_IP_VISIBLE))
        assertFalse(PS.Copy.CALL_RELAYED.contains("Partially secure"))
        assertFalse(PS.Copy.CALL_DIRECT.contains("Partially secure"))
        val relay = BadgeEngine.evaluate(CallSecurityInputs(Transport.RELAY, true, null, true, false, false, millisSinceStart = 5000))
        assertEquals(BadgeState.PARTIAL, relay.state)
        assertEquals(PS.CallPath.RELAYED, PS.callPathOf(relay))
        assertEquals(PS.Copy.CALL_RELAYED, BadgeEngine.Copy.badgeLabel(relay))
        val direct = BadgeEngine.evaluate(CallSecurityInputs(Transport.DIRECT, true, null, true, false, false, millisSinceStart = 5000))
        assertEquals(PS.Copy.CALL_DIRECT, BadgeEngine.Copy.badgeLabel(direct))
        val both = BadgeResult(BadgeState.PARTIAL, listOf(Reason.RELAY_SEES_IP, Reason.PEER_SEES_IP))
        assertEquals(PS.CallPath.RELAYED_IP_VISIBLE, PS.callPathOf(both))
        assertEquals(PS.Copy.CALL_RELAYED_IP, BadgeEngine.Copy.badgeLabel(both))
        val secure = BadgeEngine.evaluate(CallSecurityInputs(Transport.ONION_DIRECT, true, true, false, false, false, millisSinceStart = 5000))
        assertEquals(PS.Copy.CALL_SECURE, BadgeEngine.Copy.badgeLabel(secure))
    }

    @Test fun unverifiedIsNeutralAndNotInRollup() {
        val s = PS.evaluate(ok().copy(verified = PS.Verified.NOT_YET, contactName = "Alex Rivera"))
        assertEquals(PS.Rollup.QUIET, s.rollup)
        val row = s.thisChat.single { it.id == PS.RowId.VERIFIED }
        assertEquals(PS.Copy.VERIFIED_NO, row.state)
        assertEquals(PS.Tone.NEUTRAL, row.tone)
        assertEquals(PS.Copy.VERIFIED_NO, s.callUnverifiedLabel)
        assertTrue(row.explainer.last().contains("Alex Rivera"))
        assertTrue(row.explainer.last().contains("That is normal"))
    }

    @Test fun lockScreenPreviewRow() {
        val hidden = PS.evaluate(ok())
        assertEquals(PS.Copy.PREVIEW_HIDDEN, hidden.onDevice.single { it.id == PS.RowId.PREVIEW }.state)
        assertEquals(PS.Tone.OK, hidden.onDevice.single { it.id == PS.RowId.PREVIEW }.tone)
        val msg = PS.evaluate(ok().copy(preview = PS.Preview.MESSAGE_TEXT))
        assertEquals(PS.Copy.PREVIEW_MESSAGE, msg.onDevice.single { it.id == PS.RowId.PREVIEW }.state)
        assertEquals(PS.Rollup.QUIET, msg.rollup)
        assertTrue(msg.onDevice.single { it.id == PS.RowId.PREVIEW }.explainer.first().contains("lock screen"))
    }

    @Test fun vpnExplainerHasWebRtcLineAndNoAffiliateCta() {
        val row = PS.evaluate(ok().copy(vpn = PS.Vpn.OFF)).now.single { it.id == PS.RowId.VPN }
        assertTrue(row.explainer.contains(PS.Copy.VPN_WEBRTC))
        assertTrue(row.explainer.contains(PS.Copy.VPN_OPTION))
        assertTrue(row.explainer.contains(PS.Copy.VPN_TOR_HINT))
        assertFalse(PS.evaluate(ok().copy(vpn = PS.Vpn.ON)).now.single { it.id == PS.RowId.VPN }.explainer.contains(PS.Copy.VPN_TOR_HINT))
        val blob = row.explainer.joinToString("\n")
        assertFalse(blob.contains("Affiliate", ignoreCase = true))
        assertFalse(blob.contains("commission", ignoreCase = true))
        assertFalse(blob.contains("Learn about Proton"))
        assertFalse(blob.contains("protonvpn.com"))
        assertEquals(PS.Copy.VPN_CHIP_OFF, PS.evaluate(ok().copy(vpn = PS.Vpn.OFF)).vpnChip)
        assertEquals(PS.Tone.OFF, PS.evaluate(ok().copy(vpn = PS.Vpn.OFF)).vpnChipTone)
    }

    @Test fun fixLabelsOnActionableRows() {
        val s = PS.evaluate(ok().copy(vpn = PS.Vpn.OFF, appLock = false, screenSecurityOn = false, battery = PS.Battery.OPTIMIZED, verified = PS.Verified.NOT_YET, disappearing = PS.Disappear.OFF))
        assertEquals(PS.Copy.FIX, s.now.single { it.id == PS.RowId.VPN }.fixLabel)
        assertEquals(PS.Copy.FIX, s.onDevice.single { it.id == PS.RowId.APP_LOCK }.fixLabel)
        assertEquals(PS.Copy.FIX, s.delivery.single { it.id == PS.RowId.BATTERY }.fixLabel)
        assertEquals(PS.Copy.FIX_VERIFY, s.thisChat.single { it.id == PS.RowId.VERIFIED }.fixLabel)
        assertNull(PS.evaluate(ok()).now.single { it.id == PS.RowId.VPN }.fixLabel)
    }

    @Test fun unusedClearChipStringIsNotShown() {
        val s = PS.evaluate(ok())
        assertEquals("", s.chipLabel)
        assertFalse(s.showChip)
        assertFalse(s.chipContentDescription.contains("Clear"))
    }


    @Test fun legalReview20261126Replacements() {
        assertEquals("Encrypted · Tor", PS.Copy.CALL_SECURE)
        assertEquals("Encrypted · Relayed (relay sees IP)", PS.Copy.CALL_RELAYED)
        assertEquals("Encrypted · Relayed (relay and peer see IP)", PS.Copy.CALL_RELAYED_IP)
        assertEquals("Encrypted · Direct (peer can see IP)", PS.Copy.CALL_DIRECT)
        assertEquals("This call is end-to-end encrypted and routed through Tor, so the other person and the call relay do not see your IP address.", PS.Copy.CALL_EXPLAIN_TOR)
        assertEquals("Tor is starting. Until it is connected, KeyLine holds your messages and does not send them without Tor.", PS.Copy.TOR_CONNECTING_EXPLAIN)
        assertEquals("Privacy status. No failures to report. Double tap for details.", PS.Copy.CHIP_CD_QUIET)
        assertEquals("On (messages and voice calls)", PS.Copy.TOR_ON_BOTH)
        assertEquals("The other person can also see your IP address.", PS.Copy.CALL_EXPLAIN_IP_SHARED)
        assertEquals("This call is end-to-end encrypted and is going through a third-party relay, which can see your IP address.", PS.Copy.CALL_EXPLAIN_RELAY)
        assertEquals("The relay for this call could not be reached. Do not assume this call is private.", PS.Copy.CALL_EXPLAIN_RELAY_FAILED)
        assertTrue(PS.Copy.VPN_NOT.contains("The VPN service can still see your IP address and that you are connected"))
        assertEquals("KeyLine asks for your PIN or biometric before it opens. This helps if someone picks up a locked phone. It does not protect a compromised phone, or chats that are already open.", PS.Copy.LOCK_ON_EXPLAIN)
        assertEquals("Someone can still photograph the screen with another camera, and this does not protect a compromised phone. Contacts can also copy messages.", PS.Copy.SCREEN_LIMIT)
        assertTrue(PS.Copy.VERIFIED_BODY.contains("the keys were not swapped"))
        assertFalse(PS.Copy.VERIFIED_BODY.contains("nobody"))
        assertFalse(PS.Copy.CALL_EXPLAIN_TOR.contains("Nobody in the middle"))
        val secureHeadline = BadgeEngine.Copy.headline(BadgeState.SECURE, "Alex Rivera", null)
        assertTrue(secureHeadline.contains("The other person and the call relay do not see your IP address."))
        assertFalse(secureHeadline.contains("Nobody in the middle"))
    }

    @Test fun amberCheckContrastAtLeast45() {
        // BadgeEngine PARTIAL #FFB95C and theme amber #F5B942 on obsidian / surface / surface-high.
        assertTrue(contrast(0xFFB95C, 0x0B0E14) >= 4.5)
        assertTrue(contrast(0xFFB95C, 0x141923) >= 4.5)
        assertTrue(contrast(0xFFB95C, 0x1B2230) >= 4.5)
        assertTrue(contrast(0xF5B942, 0x0B0E14) >= 4.5)
        assertTrue(contrast(0xF5B942, 0x141923) >= 4.5)
        // Muted #9AA6C2 (not Dim #6E7A96) on surface.
        assertTrue(contrast(0x9AA6C2, 0x141923) >= 4.5)
        assertTrue(contrast(0x9AA6C2, 0x0B0E14) >= 4.5)
    }

    private fun contrast(fg: Int, bg: Int): Double {
        fun lin(c: Int): Double {
            val s = (c and 0xFF) / 255.0
            return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        fun lum(rgb: Int): Double {
            val r = lin(rgb shr 16); val g = lin(rgb shr 8); val b = lin(rgb)
            return 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val a = lum(fg); val b = lum(bg)
        val hi = if (a > b) a else b; val lo = if (a > b) b else a
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun code_changed_in_chat_is_shown_once_in_this_chat() {
        val s = PS.evaluate(PS.Inputs(vpn = PS.Vpn.OFF, securityCodeChanged = true, verified = PS.Verified.CODE_CHANGED, contactName = "Alex Rivera"))
        assertFalse(s.now.any { it.id == PS.RowId.CODE_CHANGED || it.id == PS.RowId.VERIFIED })
        val rows = s.thisChat.filter { it.id == PS.RowId.VERIFIED || it.id == PS.RowId.CODE_CHANGED }
        assertEquals(1, rows.size); assertEquals(PS.Copy.VERIFIED_CHANGED, rows.single().state)
        // not in a chat (chat list): the alert stays under "Right now"
        val list = PS.evaluate(PS.Inputs(securityCodeChanged = true, contactName = "Alex Rivera"))
        assertEquals(1, list.now.count { it.id == PS.RowId.CODE_CHANGED }); assertTrue(list.thisChat.isEmpty())
    }
}
