package pc.security

/**
 * Keyline 1.0.5 privacy-status roll-up and copy (design + 1.5 Advanced Research review).
 * Pure logic: the Compose UI only renders what this returns. Rules:
 *  1. Never claim more than is true. Unknown is never green.
 *  2. Red (Alert) only for real failures: a security code changed, Tor is configured but not connected, or a relay failed.
 *  3. Optional protections that are off are grey "Off", not red, and do not raise the chip.
 *  4. Battery and notification delivery are shown on a Delivery line and are outside the roll-up.
 *  5. The chat-list chip is shown only for Check or Alert. When everything is normal, the UI shows a quiet icon, not a "Clear" chip.
 *  6. Call-path labels for a connected, encrypted call are "Encrypted · Tor" / "Encrypted · Relayed (relay sees IP)" / "Encrypted · Direct (peer can see IP)", not "Partially secure" or bare "Secure".
 */
object PrivacyStatus {

    enum class Rollup { QUIET, CHECK, ALERT }

    enum class Tone { OK, OFF, CHECK, ALERT, NEUTRAL }

    enum class Vpn { ON, OFF, UNKNOWN }

    enum class Tor {
        OFF,
        CONNECTING,
        /** SOCKS/Tor is on, but the client has not come up. */
        CONFIGURED_NOT_CONNECTED,
        /** Messaging uses Tor; voice calls are not on the Tor-only path. */
        ON_MESSAGES_ONLY,
        /** Messaging and voice calls use Tor (video may still use a relay — the explainer says so). */
        ON_MESSAGES_AND_CALLS,
    }

    enum class CallPath {
        NONE,
        CHECKING,
        CONNECTING_TOR,
        SECURE_TOR,
        RELAYED,
        RELAYED_IP_VISIBLE,
        DIRECT_IP_VISIBLE,
        RELAY_FAILED,
        NOT_SECURE,
    }

    enum class Verified { NOT_IN_CHAT, NOT_YET, VERIFIED, CODE_CHANGED }

    enum class Battery { UNRESTRICTED, OPTIMIZED, RESTRICTED }

    enum class Disappear { NOT_IN_CHAT, OFF, ON, PENDING }

    enum class Preview { HIDDEN, NAME_ONLY, MESSAGE_TEXT }

    enum class Servers { CONNECTED, PARTIAL, DISCONNECTED }

    enum class RowId {
        VPN, TOR, CALL_PATH, VERIFIED, CODE_CHANGED,
        BATTERY, NOTIFICATIONS, SERVERS, PREVIEW,
        DISAPPEARING, APP_LOCK, SCREEN_SECURITY,
    }

    data class Inputs(
        val vpn: Vpn = Vpn.UNKNOWN,
        val tor: Tor = Tor.OFF,
        val call: CallPath = CallPath.NONE,
        val verified: Verified = Verified.NOT_IN_CHAT,
        /** True when any current contact (or the person on this call) has a changed security code. */
        val securityCodeChanged: Boolean = false,
        val battery: Battery = Battery.OPTIMIZED,
        val notificationsAllowed: Boolean = true,
        val disappearing: Disappear = Disappear.NOT_IN_CHAT,
        val disappearDuration: String? = null,
        val contactName: String? = null,
        val appLock: Boolean = false,
        val screenSecurityOn: Boolean = true,
        val preview: Preview = Preview.HIDDEN,
        val servers: Servers = Servers.CONNECTED,
        /**
         * Keyline 2.0: Settings → Calls → Always use relay. Null = not wired (older callers/tests keep the 1.0.5 behaviour).
         * With a value: no VPN (off or unknown) + relay off + no Tor voice = the IP can reach the other person on a call -> CHECK.
         */
        val relayOn: Boolean? = null,
    )

    data class Row(
        val id: RowId,
        val name: String,
        val state: String,
        val tone: Tone,
        val explainerTitle: String,
        val explainer: List<String>,
        val fixLabel: String? = null,
    )

    data class Snapshot(
        val rollup: Rollup,
        val showChip: Boolean,
        val chipLabel: String,
        val chipContentDescription: String,
        val quietContentDescription: String,
        val summary: String,
        val now: List<Row>,
        val thisChat: List<Row>,
        val delivery: List<Row>,
        val onDevice: List<Row>,
        val callChip: String?,
        val callUnverifiedLabel: String?,
        val vpnChip: String,
        val vpnChipTone: Tone,
    )

    fun evaluate(i: Inputs): Snapshot {
        val rollup = rollup(i)
        val now = nowRows(i)
        val chat = chatRows(i)
        val delivery = deliveryRows(i)
        val device = deviceRows(i)
        val short = shortReasons(i, rollup)
        return Snapshot(
            rollup = rollup,
            showChip = rollup != Rollup.QUIET,
            chipLabel = when (rollup) { Rollup.CHECK -> Copy.CHIP_CHECK; Rollup.ALERT -> Copy.CHIP_ALERT; Rollup.QUIET -> "" },
            chipContentDescription = when (rollup) {
                Rollup.CHECK -> Copy.chipCdCheck(short)
                Rollup.ALERT -> Copy.chipCdAlert(short)
                Rollup.QUIET -> Copy.CHIP_CD_QUIET
            },
            quietContentDescription = Copy.CHIP_CD_QUIET,
            summary = summary(i, rollup),
            now = now,
            thisChat = chat,
            delivery = delivery,
            onDevice = device,
            callChip = callChipLabel(i.call),
            callUnverifiedLabel = when (i.verified) {
                Verified.NOT_YET -> Copy.VERIFIED_NO
                Verified.CODE_CHANGED -> Copy.VERIFIED_CHANGED
                else -> null
            },
            vpnChip = when (i.vpn) { Vpn.ON -> Copy.VPN_CHIP_ON; Vpn.OFF -> Copy.VPN_CHIP_OFF; Vpn.UNKNOWN -> Copy.VPN_CHIP_UNKNOWN },
            vpnChipTone = when (i.vpn) { Vpn.ON -> Tone.OK; Vpn.OFF -> Tone.OFF; Vpn.UNKNOWN -> Tone.NEUTRAL },
        )
    }

    fun rollup(i: Inputs): Rollup {
        if (i.securityCodeChanged || i.verified == Verified.CODE_CHANGED) return Rollup.ALERT
        if (i.tor == Tor.CONFIGURED_NOT_CONNECTED) return Rollup.ALERT
        if (i.call == CallPath.RELAY_FAILED || i.call == CallPath.NOT_SECURE) return Rollup.ALERT
        if (i.tor == Tor.CONNECTING) return Rollup.CHECK
        if (i.call == CallPath.CHECKING || i.call == CallPath.CONNECTING_TOR) return Rollup.CHECK
        if (callIpExposed(i)) return Rollup.CHECK // Keyline 2.0 : amber chip, rule 5
        return Rollup.QUIET
    }

    /** Keyline 2.0: a direct call could show this phone's IP to the other person (no VPN seen, relay off, voice not on Tor). */
    fun callIpExposed(i: Inputs): Boolean = i.relayOn == false && i.vpn != Vpn.ON && i.tor != Tor.ON_MESSAGES_AND_CALLS

    /** Keyline 2.0: relay or Tor voice keeps the IP from the other person (green may say only that; a VPN alone is never "secure"). */
    fun callIpHiddenFromContact(i: Inputs): Boolean = i.relayOn == true || i.tor == Tor.ON_MESSAGES_AND_CALLS

    /** Path-aware call badge label. Replaces "Partially secure" for encrypted-but-not-Tor calls. */
    fun callChipLabel(path: CallPath): String? = when (path) {
        CallPath.NONE -> null
        CallPath.CHECKING -> BadgeEngine.Copy.label(BadgeState.CHECKING)
        CallPath.CONNECTING_TOR -> BadgeEngine.Copy.CONNECTING_OVER_TOR
        CallPath.SECURE_TOR -> Copy.CALL_SECURE
        CallPath.RELAYED -> Copy.CALL_RELAYED
        CallPath.RELAYED_IP_VISIBLE -> Copy.CALL_RELAYED_IP
        CallPath.DIRECT_IP_VISIBLE -> Copy.CALL_DIRECT
        CallPath.RELAY_FAILED, CallPath.NOT_SECURE -> BadgeEngine.Copy.label(BadgeState.NOT_SECURE)
    }

    /** Map a BadgeResult to a call-path row, without changing BadgeEngine's state machine. */
    fun callPathOf(r: BadgeResult): CallPath = when {
        r.state == BadgeState.CHECKING && Reason.CONNECTING_TOR in r.reasons -> CallPath.CONNECTING_TOR
        r.state == BadgeState.CHECKING -> CallPath.CHECKING
        r.state == BadgeState.SECURE -> CallPath.SECURE_TOR
        r.state == BadgeState.NOT_SECURE -> CallPath.NOT_SECURE
        r.state == BadgeState.PARTIAL && Reason.PEER_SEES_IP in r.reasons && Reason.RELAY_SEES_IP in r.reasons -> CallPath.RELAYED_IP_VISIBLE
        r.state == BadgeState.PARTIAL && Reason.PEER_SEES_IP in r.reasons -> CallPath.DIRECT_IP_VISIBLE
        r.state == BadgeState.PARTIAL && (Reason.RELAY_SEES_IP in r.reasons || Reason.ONION_FALLBACK in r.reasons) -> CallPath.RELAYED
        r.state == BadgeState.PARTIAL -> CallPath.RELAYED
        else -> CallPath.NONE
    }

    /** Path-aware label for an existing BadgeResult (used by SecurityBadge). */
    fun badgeLabel(r: BadgeResult): String = callChipLabel(callPathOf(r)) ?: BadgeEngine.Copy.badgeLabel(r)

    private fun nowRows(i: Inputs): List<Row> = buildList {
        add(vpnRow(i))
        add(torRow(i))
        if (i.call != CallPath.NONE) add(callRow(i))
        // 1.0.5: when this chat's contact has the changed code, it is shown once, on the "This chat" Contact verified row.
        if (i.securityCodeChanged && i.verified != Verified.CODE_CHANGED) add(codeChangedRow(i))
    }

    private fun chatRows(i: Inputs): List<Row> = buildList {
        if (i.verified != Verified.NOT_IN_CHAT) add(verifiedRow(i))
        if (i.disappearing != Disappear.NOT_IN_CHAT) add(disappearRow(i))
    }

    private fun deliveryRows(i: Inputs): List<Row> = listOf(batteryRow(i), notificationsRow(i), serversRow(i))

    private fun deviceRows(i: Inputs): List<Row> = listOf(lockRow(i), screenRow(i), previewRow(i))

    private fun vpnRow(i: Inputs) = Row(
        RowId.VPN, Copy.VPN_NAME,
        when (i.vpn) { Vpn.ON -> Copy.ON; Vpn.OFF -> Copy.OFF; Vpn.UNKNOWN -> Copy.VPN_UNKNOWN },
        when {
            callIpExposed(i) -> Tone.CHECK // Keyline 2.0: same wording, amber tone
            else -> when (i.vpn) { Vpn.ON -> Tone.OK; Vpn.OFF -> Tone.OFF; Vpn.UNKNOWN -> Tone.NEUTRAL }
        },
        Copy.VPN_TITLE,
        buildList {
            add(Copy.VPN_BODY); add(Copy.VPN_LIMIT); add(Copy.VPN_NOT); add(Copy.VPN_WEBRTC); add(Copy.VPN_OPTION); if (i.vpn != Vpn.ON) add(Copy.VPN_TOR_HINT)
        },
        if (i.vpn != Vpn.ON) Copy.FIX else null,
    )

    private fun torRow(i: Inputs) = Row(
        RowId.TOR, Copy.TOR_NAME,
        when (i.tor) {
            Tor.OFF -> Copy.OFF
            Tor.CONNECTING -> Copy.TOR_CONNECTING
            Tor.CONFIGURED_NOT_CONNECTED -> Copy.TOR_NOT_CONNECTED
            Tor.ON_MESSAGES_ONLY -> Copy.TOR_ON_MESSAGES
            Tor.ON_MESSAGES_AND_CALLS -> Copy.TOR_ON_BOTH
        },
        when (i.tor) {
            Tor.OFF -> Tone.OFF
            Tor.CONNECTING -> Tone.CHECK
            Tor.CONFIGURED_NOT_CONNECTED -> Tone.ALERT
            Tor.ON_MESSAGES_ONLY, Tor.ON_MESSAGES_AND_CALLS -> Tone.OK
        },
        Copy.TOR_TITLE,
        when (i.tor) {
            Tor.ON_MESSAGES_AND_CALLS -> listOf(Copy.TOR_BODY, Copy.TOR_CALLS_ON, Copy.TOR_VIDEO, Copy.TOR_NOT)
            Tor.ON_MESSAGES_ONLY -> listOf(Copy.TOR_BODY, Copy.TOR_CALLS_OFF, Copy.TOR_NOT)
            Tor.CONFIGURED_NOT_CONNECTED -> listOf(Copy.TOR_BODY, Copy.TOR_NOT_CONNECTED_EXPLAIN, Copy.TOR_NOT)
            Tor.CONNECTING -> listOf(Copy.TOR_BODY, Copy.TOR_CONNECTING_EXPLAIN, Copy.TOR_NOT)
            Tor.OFF -> listOf(Copy.TOR_BODY, Copy.TOR_OFF_EXPLAIN, Copy.TOR_NOT)
        },
        if (i.tor == Tor.OFF || i.tor == Tor.CONFIGURED_NOT_CONNECTED) Copy.FIX else null,
    )

    private fun callRow(i: Inputs): Row {
        val label = callChipLabel(i.call) ?: Copy.CALL_NONE
        val tone = when (i.call) {
            CallPath.SECURE_TOR -> Tone.OK
            CallPath.RELAYED, CallPath.RELAYED_IP_VISIBLE, CallPath.DIRECT_IP_VISIBLE -> Tone.CHECK
            CallPath.CHECKING, CallPath.CONNECTING_TOR -> Tone.CHECK
            CallPath.RELAY_FAILED, CallPath.NOT_SECURE -> Tone.ALERT
            CallPath.NONE -> Tone.NEUTRAL
        }
        val text = when (i.call) {
            CallPath.SECURE_TOR -> listOf(Copy.CALL_EXPLAIN_TOR)
            CallPath.RELAYED -> listOf(Copy.CALL_EXPLAIN_RELAY)
            CallPath.RELAYED_IP_VISIBLE -> listOf(Copy.CALL_EXPLAIN_RELAY, Copy.CALL_EXPLAIN_IP_SHARED)
            CallPath.DIRECT_IP_VISIBLE -> listOf(Copy.CALL_EXPLAIN_DIRECT)
            CallPath.CONNECTING_TOR -> listOf(Copy.CALL_EXPLAIN_CONNECTING)
            CallPath.RELAY_FAILED -> listOf(Copy.CALL_EXPLAIN_RELAY_FAILED)
            CallPath.NOT_SECURE -> listOf(Copy.CALL_EXPLAIN_NOT_SECURE)
            else -> listOf(Copy.CALL_EXPLAIN_CHECKING)
        }
        return Row(RowId.CALL_PATH, Copy.CALL_NAME, label, tone, Copy.CALL_TITLE, text, null)
    }

    private fun codeChangedRow(i: Inputs) = Row(
        RowId.CODE_CHANGED, Copy.VERIFIED_NAME, Copy.VERIFIED_CHANGED, Tone.ALERT,
        Copy.VERIFIED_TITLE,
        listOf(Copy.VERIFIED_BODY, Copy.codeChanged(i.contactName)),
        Copy.FIX_VERIFY,
    )

    private fun verifiedRow(i: Inputs) = Row(
        RowId.VERIFIED, Copy.VERIFIED_NAME,
        when (i.verified) {
            Verified.VERIFIED -> Copy.VERIFIED_YES
            Verified.CODE_CHANGED -> Copy.VERIFIED_CHANGED
            else -> Copy.VERIFIED_NO
        },
        when (i.verified) {
            Verified.VERIFIED -> Tone.OK
            Verified.CODE_CHANGED -> Tone.ALERT
            else -> Tone.NEUTRAL
        },
        Copy.VERIFIED_TITLE,
        when (i.verified) {
            Verified.VERIFIED -> listOf(Copy.VERIFIED_BODY, Copy.verifiedYes(i.contactName))
            Verified.CODE_CHANGED -> listOf(Copy.VERIFIED_BODY, Copy.codeChanged(i.contactName))
            else -> listOf(Copy.VERIFIED_BODY, Copy.verifiedNo(i.contactName))
        },
        if (i.verified != Verified.VERIFIED) Copy.FIX_VERIFY else null,
    )

    private fun disappearRow(i: Inputs) = Row(
        RowId.DISAPPEARING, Copy.DISAPPEAR_NAME,
        when (i.disappearing) {
            Disappear.ON -> Copy.disappearOn(i.disappearDuration ?: Copy.DISAPPEAR_DEFAULT_DURATION)
            Disappear.PENDING -> Copy.disappearPending(i.contactName)
            else -> Copy.OFF
        },
        when (i.disappearing) { Disappear.ON -> Tone.OK; Disappear.PENDING -> Tone.CHECK; else -> Tone.OFF },
        Copy.DISAPPEAR_TITLE,
        when (i.disappearing) {
            Disappear.ON -> listOf(Copy.disappearOnExplain(i.disappearDuration ?: Copy.DISAPPEAR_DEFAULT_DURATION), Copy.DISAPPEAR_LIMIT)
            Disappear.PENDING -> listOf(Copy.disappearPending(i.contactName), Copy.DISAPPEAR_LIMIT)
            else -> listOf(Copy.DISAPPEAR_OFF_EXPLAIN, Copy.DISAPPEAR_LIMIT)
        },
        if (i.disappearing != Disappear.ON) Copy.FIX else null,
    )

    private fun batteryRow(i: Inputs) = Row(
        RowId.BATTERY, Copy.BATTERY_NAME,
        when (i.battery) {
            Battery.UNRESTRICTED -> Copy.BATTERY_UNRESTRICTED
            Battery.OPTIMIZED -> Copy.BATTERY_OPTIMIZED
            Battery.RESTRICTED -> Copy.BATTERY_RESTRICTED
        },
        when (i.battery) {
            Battery.UNRESTRICTED -> Tone.OK
            Battery.OPTIMIZED -> Tone.CHECK
            Battery.RESTRICTED -> Tone.CHECK
        },
        Copy.BATTERY_TITLE,
        listOf(
            when (i.battery) {
                Battery.UNRESTRICTED -> Copy.BATTERY_UNRESTRICTED_EXPLAIN
                Battery.OPTIMIZED -> Copy.BATTERY_OPTIMIZED_EXPLAIN
                Battery.RESTRICTED -> Copy.BATTERY_RESTRICTED_EXPLAIN
            },
            Copy.BATTERY_HOW,
        ),
        if (i.battery != Battery.UNRESTRICTED) Copy.FIX else null,
    )

    private fun notificationsRow(i: Inputs) = Row(
        RowId.NOTIFICATIONS, Copy.NOTIF_NAME,
        if (i.notificationsAllowed) Copy.NOTIF_ALLOWED else Copy.NOTIF_BLOCKED,
        if (i.notificationsAllowed) Tone.OK else Tone.CHECK,
        Copy.NOTIF_TITLE,
        listOf(if (i.notificationsAllowed) Copy.NOTIF_ALLOWED_EXPLAIN else Copy.NOTIF_BLOCKED_EXPLAIN),
        if (!i.notificationsAllowed) Copy.FIX else null,
    )

    private fun serversRow(i: Inputs) = Row(
        RowId.SERVERS, Copy.SERVERS_NAME,
        when (i.servers) { Servers.CONNECTED -> Copy.SERVERS_CONNECTED; Servers.PARTIAL -> Copy.SERVERS_PARTIAL; Servers.DISCONNECTED -> Copy.SERVERS_OFF },
        when (i.servers) { Servers.CONNECTED -> Tone.OK; Servers.PARTIAL -> Tone.CHECK; Servers.DISCONNECTED -> Tone.CHECK },
        Copy.SERVERS_TITLE,
        listOf(Copy.SERVERS_EXPLAIN),
        if (i.servers != Servers.CONNECTED) Copy.FIX else null,
    )

    private fun lockRow(i: Inputs) = Row(
        RowId.APP_LOCK, Copy.LOCK_NAME, if (i.appLock) Copy.ON else Copy.OFF,
        if (i.appLock) Tone.OK else Tone.OFF,
        Copy.LOCK_TITLE,
        listOf(if (i.appLock) Copy.LOCK_ON_EXPLAIN else Copy.LOCK_OFF_EXPLAIN),
        if (!i.appLock) Copy.FIX else null,
    )

    private fun screenRow(i: Inputs) = Row(
        RowId.SCREEN_SECURITY, Copy.SCREEN_NAME,
        if (i.screenSecurityOn) Copy.SCREEN_ON else Copy.SCREEN_OFF,
        if (i.screenSecurityOn) Tone.OK else Tone.OFF,
        Copy.SCREEN_TITLE,
        listOf(if (i.screenSecurityOn) Copy.SCREEN_ON_EXPLAIN else Copy.SCREEN_OFF_EXPLAIN, Copy.SCREEN_LIMIT),
        if (!i.screenSecurityOn) Copy.FIX else null,
    )

    private fun previewRow(i: Inputs) = Row(
        RowId.PREVIEW, Copy.PREVIEW_NAME,
        when (i.preview) { Preview.HIDDEN -> Copy.PREVIEW_HIDDEN; Preview.NAME_ONLY -> Copy.PREVIEW_NAME_ONLY; Preview.MESSAGE_TEXT -> Copy.PREVIEW_MESSAGE },
        when (i.preview) { Preview.HIDDEN -> Tone.OK; Preview.NAME_ONLY -> Tone.NEUTRAL; Preview.MESSAGE_TEXT -> Tone.NEUTRAL },
        Copy.PREVIEW_TITLE,
        listOf(
            when (i.preview) {
                Preview.HIDDEN -> Copy.PREVIEW_HIDDEN_EXPLAIN
                Preview.NAME_ONLY -> Copy.PREVIEW_NAME_EXPLAIN
                Preview.MESSAGE_TEXT -> Copy.PREVIEW_MESSAGE_EXPLAIN
            },
        ),
        if (i.preview != Preview.HIDDEN) Copy.FIX else null,
    )

    private fun summary(i: Inputs, r: Rollup): String = when (r) {
        Rollup.QUIET -> Copy.SUMMARY_QUIET
        Rollup.CHECK -> when {
            i.tor == Tor.CONNECTING -> Copy.SUMMARY_TOR_CONNECTING
            i.call == CallPath.CONNECTING_TOR || i.call == CallPath.CHECKING -> Copy.SUMMARY_CALL_CHECKING
            else -> Copy.SUMMARY_CHECK
        }
        Rollup.ALERT -> when {
            i.securityCodeChanged || i.verified == Verified.CODE_CHANGED -> Copy.SUMMARY_CODE_CHANGED
            i.tor == Tor.CONFIGURED_NOT_CONNECTED -> Copy.SUMMARY_TOR_DOWN
            i.call == CallPath.RELAY_FAILED -> Copy.SUMMARY_RELAY_FAILED
            else -> Copy.SUMMARY_ALERT
        }
    }

    private fun shortReasons(i: Inputs, r: Rollup): String = when {
        r == Rollup.ALERT && (i.securityCodeChanged || i.verified == Verified.CODE_CHANGED) -> Copy.VERIFIED_CHANGED
        r == Rollup.ALERT && i.tor == Tor.CONFIGURED_NOT_CONNECTED -> Copy.TOR_NOT_CONNECTED
        r == Rollup.ALERT && i.call == CallPath.RELAY_FAILED -> Copy.CALL_RELAY_FAILED_SHORT
        r == Rollup.ALERT -> Copy.SUMMARY_ALERT
        r == Rollup.CHECK && i.tor == Tor.CONNECTING -> Copy.TOR_CONNECTING
        r == Rollup.CHECK -> Copy.SUMMARY_CHECK
        else -> ""
    }

    object Copy {
        const val CHIP_CHECK = "Check"
        const val CHIP_ALERT = "Alert"
        const val CHIP_CD_QUIET = "Privacy status. No failures to report. Double tap for details."
        fun chipCdCheck(reasons: String) = "Privacy status: check. $reasons Double tap for details."
        fun chipCdAlert(reasons: String) = "Privacy status: needs attention. $reasons Double tap for details."

        const val SHEET_TITLE = "Privacy status"
        const val SECTION_NOW = "Right now"
        const val SECTION_CHAT = "This chat"
        const val SECTION_DELIVERY = "Delivery"
        const val SECTION_DEVICE = "On this device"
        const val FIX = "Fix"
        const val FIX_VERIFY = "Verify"
        const val ON = "On"
        const val OFF = "Off"

        const val SUMMARY_QUIET = "No privacy failures right now."
        const val SUMMARY_CHECK = "One or more checks need a closer look."
        const val SUMMARY_TOR_CONNECTING = "Connecting to Tor…"
        const val SUMMARY_CALL_CHECKING = "Checking how this call is protected."
        const val SUMMARY_CODE_CHANGED = "A security code changed. Confirm with this person before you share anything sensitive."
        const val SUMMARY_TOR_DOWN = "Tor is turned on, but it is not connected."
        const val SUMMARY_RELAY_FAILED = "The relay for this call could not be reached."
        const val SUMMARY_ALERT = "Something here needs your attention."

        const val VPN_NAME = "VPN"
        const val VPN_UNKNOWN = "Can't tell"
        const val VPN_CHIP_ON = "VPN on"
        const val VPN_CHIP_OFF = "VPN off"
        const val VPN_CHIP_UNKNOWN = "VPN unknown"
        const val VPN_TITLE = "What a VPN does"
        const val VPN_BODY = "A VPN sends your internet traffic through another server, so websites and many networks see that server's IP address instead of your home or mobile IP."
        const val VPN_LIMIT = "KeyLine can only see that a VPN connection is on, not which app you use, and it can't tell if the VPN is leaking."
        const val VPN_NOT = "A VPN does not encrypt your KeyLine messages or calls on its own — those are already end-to-end encrypted. The VPN service can still see your IP address and that you are connected, and unless you also use Tor, the internet addresses you reach."
        const val VPN_WEBRTC = "A direct call can show your IP address to the other person through WebRTC. KeyLine cannot tell whether your VPN is covering that. If the VPN is on and covering the call, they usually see the VPN's IP. If it is not, they can see your home or mobile IP."
        const val VPN_OPTION = "You can use any VPN you trust, or none."
        /** Keyline 1.1.0 (11:29). Legal review. */
        const val VPN_TOR_HINT = "No VPN? Turn on Extra security: Tor to hide your IP address in KeyLine for free."

        const val TOR_NAME = "Tor"
        const val TOR_CONNECTING = "Connecting…"
        const val TOR_NOT_CONNECTED = "Configured, not connected"
        const val TOR_ON_MESSAGES = "On (messages only)"
        const val TOR_ON_BOTH = "On (messages and voice calls)"
        const val TOR_TITLE = "How Tor hides your IP"
        const val TOR_BODY = "Tor sends your traffic through several volunteer relays so the other end does not see your IP address. KeyLine marks Tor as on only when it can confirm that path is in use, not just that the setting is enabled."
        const val TOR_CALLS_ON = "Messages and voice calls are going over Tor on this phone, so a call relay does not see your IP. If the person you call doesn't have Extra security: Tor on, the call still connects, encrypted, through a relay instead. The relay can see your IP address, and KeyLine tells you."
        const val TOR_VIDEO = "Video calls still use a relay that can see your IP address."
        const val TOR_CALLS_OFF = "Messages are going over Tor. Calls are not on the Tor-only path, so a call may use a relay or go direct."
        const val TOR_CONNECTING_EXPLAIN = "Tor is starting. Until it is connected, KeyLine holds your messages and does not send them without Tor."
        const val TOR_NOT_CONNECTED_EXPLAIN = "Tor is turned on in settings, but KeyLine cannot confirm a working Tor connection right now."
        const val TOR_OFF_EXPLAIN = "Tor is off. Message and call traffic is not being sent through Tor."
        const val TOR_NOT = "Tor does not hide you from the person you are chatting with, and it does not replace end-to-end encryption."

        const val CALL_NAME = "Call path"
        const val CALL_TITLE = "How this call is routed"
        const val CALL_NONE = "No call in progress"
        const val CALL_SECURE = "Encrypted · Tor"
        const val CALL_RELAYED = "Encrypted · Relayed (relay sees IP)"
        const val CALL_DIRECT = "Encrypted · Direct (peer can see IP)"
        const val CALL_RELAYED_IP = "Encrypted · Relayed (relay and peer see IP)"
        const val CALL_RELAY_FAILED_SHORT = "Relay failed"
        const val CALL_EXPLAIN_TOR = "This call is end-to-end encrypted and routed through Tor, so the other person and the call relay do not see your IP address."
        const val CALL_EXPLAIN_RELAY = "This call is end-to-end encrypted and is going through a third-party relay, which can see your IP address."
        const val CALL_EXPLAIN_IP_SHARED = "The other person can also see your IP address."
        const val CALL_EXPLAIN_DIRECT = "This call is end-to-end encrypted and is going directly. The other person can see your IP address."
        const val CALL_EXPLAIN_CONNECTING = "The call is still connecting over Tor. Don't share anything sensitive until this finishes."
        const val CALL_EXPLAIN_CHECKING = "Checking how this call is protected. Don't share anything sensitive until this finishes."
        const val CALL_EXPLAIN_RELAY_FAILED = "The relay for this call could not be reached. Do not assume this call is private."
        const val CALL_EXPLAIN_NOT_SECURE = "Encryption for this call can't be confirmed. Don't share anything sensitive."

        const val VERIFIED_NAME = "Contact verified"
        const val VERIFIED_YES = "Verified"
        const val VERIFIED_NO = "Not verified yet"
        const val VERIFIED_CHANGED = "Security code changed"
        const val VERIFIED_TITLE = "What verification means"
        const val VERIFIED_BODY = "Messages and calls are already end-to-end encrypted. Verification is an extra check that the keys were not swapped when you first connected, by comparing a security code with this person — in person, by scanning their code, or by reading it aloud on a call you already trust."
        fun verifiedYes(name: String?) = "You compared security codes with ${name ?: "this person"}. This does not prove their real-world identity, and you should compare again if the app says their key changed."
        fun verifiedNo(name: String?) = "You have not compared security codes with ${name ?: "this person"} yet. That is normal. It does not mean the chat is being intercepted. For sensitive conversations, compare codes in person or on a call you already trust."
        fun codeChanged(name: String?) = "The security code for ${name ?: "this person"} changed. This could be a new phone, or someone could be in the middle. Don't share anything sensitive until you compare codes again."

        const val DISAPPEAR_NAME = "Disappearing messages"
        const val DISAPPEAR_TITLE = "Disappearing messages"
        const val DISAPPEAR_DEFAULT_DURATION = "1 week"
        fun disappearOn(duration: String) = "On · $duration"
        fun disappearPending(name: String?) = "Waiting for ${name ?: "your contact"} to allow it"
        fun disappearOnExplain(duration: String) = "New messages in this chat are set to be deleted after $duration, if your contact allows it. You can change this."
        const val DISAPPEAR_OFF_EXPLAIN = "Messages in this chat are not set to delete automatically. You can turn this on in the chat settings."
        const val DISAPPEAR_LIMIT = "Messages you sent are removed from this device, and from your contact's device if they also have this on. Contacts can still copy or screenshot messages. This is not a guarantee that a message is gone everywhere."

        const val BATTERY_NAME = "Battery mode"
        const val BATTERY_UNRESTRICTED = "Unrestricted"
        const val BATTERY_OPTIMIZED = "Optimized"
        const val BATTERY_RESTRICTED = "Restricted"
        const val BATTERY_TITLE = "Why battery mode matters"
        const val BATTERY_UNRESTRICTED_EXPLAIN = "KeyLine is allowed to run in the background, so message notifications can arrive when the app is closed."
        const val BATTERY_OPTIMIZED_EXPLAIN = "Android may pause KeyLine to save battery. Notifications can be late or missing."
        const val BATTERY_RESTRICTED_EXPLAIN = "Android is limiting KeyLine in the background. Notifications may not arrive until you open the app."
        const val BATTERY_HOW = "In Android settings, set battery use for KeyLine to Unrestricted. This uses a little more battery so messages can arrive on time."

        const val NOTIF_NAME = "Notifications"
        const val NOTIF_ALLOWED = "Allowed"
        const val NOTIF_BLOCKED = "Blocked"
        const val NOTIF_TITLE = "Notification delivery"
        const val NOTIF_ALLOWED_EXPLAIN = "Android is allowing KeyLine to show notifications."
        const val NOTIF_BLOCKED_EXPLAIN = "Android is blocking KeyLine notifications. You will not see new-message alerts until you allow them."

        const val SERVERS_NAME = "Message servers"
        const val SERVERS_CONNECTED = "Connected"
        const val SERVERS_PARTIAL = "Some servers disconnected"
        const val SERVERS_OFF = "Disconnected"
        const val SERVERS_TITLE = "Message servers"
        const val SERVERS_EXPLAIN = "This is the connection to your message relays, not a privacy score. Open details to see which servers are up."

        const val LOCK_NAME = "App lock"
        const val LOCK_TITLE = "App lock"
        const val LOCK_ON_EXPLAIN = "KeyLine asks for your PIN or biometric before it opens. This helps if someone picks up a locked phone. It does not protect a compromised phone, or chats that are already open."
        const val LOCK_OFF_EXPLAIN = "KeyLine opens without a PIN or fingerprint. Anyone who can unlock this phone can open your chats."

        const val SCREEN_NAME = "Screen security"
        const val SCREEN_ON = "On"
        const val SCREEN_OFF = "Off"
        const val SCREEN_TITLE = "Screen security"
        const val SCREEN_ON_EXPLAIN = "Screenshot and screen-recording protection is on in KeyLine."
        const val SCREEN_OFF_EXPLAIN = "KeyLine is not blocking screenshots or screen recording in chats. You can turn protection on in settings."
        const val SCREEN_LIMIT = "Someone can still photograph the screen with another camera, and this does not protect a compromised phone. Contacts can also copy messages."

        const val PREVIEW_NAME = "Lock screen preview"
        const val PREVIEW_HIDDEN = "Hidden"
        const val PREVIEW_NAME_ONLY = "Name only"
        const val PREVIEW_MESSAGE = "Message text"
        const val PREVIEW_TITLE = "Lock screen notification preview"
        const val PREVIEW_HIDDEN_EXPLAIN = "Lock-screen notifications do not show a name or message text."
        const val PREVIEW_NAME_EXPLAIN = "Lock-screen notifications can show a contact name, but not the message text."
        const val PREVIEW_MESSAGE_EXPLAIN = "Lock-screen notifications can show message text. Anyone who can see this phone's lock screen may be able to read it."
    }
}
