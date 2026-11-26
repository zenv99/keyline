package pc.security

/**
 * In-call security badge engine (design-v1 §8, §8.3b, §10; threat-model-v1 §5, §8). Pure logic: the Compose badge
 * only renders what this returns. Rules:
 *  1. Never claim more than is true. Unknown input -> never SECURE.
 *  2. Secure does NOT require manual verification: trust-on-first-use + key-change detection
 *     (residual first-contact MITM risk documented in threat-model-v1 §8).
 *  3. Any detected anomaly (key change, encryption failure, downgrade to a weaker path, record conflict) turns the
 *     badge RED (NOT_SECURE) with a plain-words banner. Anomalies win over everything, including the checking window.
 *  4. When everything is fine, nothing extra is shown: just the badge.
 */
enum class BadgeState { CHECKING, SECURE, PARTIAL, NOT_SECURE }
enum class Transport { ONION_DIRECT, RELAY, DIRECT, PSTN }
enum class Anomaly { KEY_CHANGED, KEY_ROTATED, ENCRYPTION_FAILED, DOWNGRADE, RECORD_CONFLICT }
enum class Reason { ONION_FALLBACK, RELAY_SEES_IP, PEER_SEES_IP, E2E_LAYER_OFF, ICE_OPEN, TOR_UNCONFIRMED, PSTN, UNCONFIRMED,
    KEY_CHANGED, KEY_ROTATED, ENCRYPTION_FAILED, DOWNGRADE, RECORD_CONFLICT }

/** null = not yet known. */
data class CallSecurityInputs(
    val transport: Transport? = null,
    val e2eConfirmed: Boolean? = null,       // WebRTC E2E frame encryption (relay/direct) or secretstream session (onion)
    val torConfirmed: Boolean? = null,       // our Tor client confirms the onion stream
    val iceSocketsOpen: Boolean? = null,     // any WebRTC/ICE socket open for this call
    val verified: Boolean? = null,           // optional in-person QR check: informational only, never changes the state
    val keyChanged: Boolean? = null,         // TOFU: key differs from the pinned key and the user hasn't accepted it
    val keyRotatedSigned: Boolean = false,   // that change came with a valid key-move signed by the pinned key
    val millisSinceStart: Long = 0,
    val anomalies: Set<Anomaly> = emptySet(),// reported by the call / directory layers (DOWNGRADE, RECORD_CONFLICT, ENCRYPTION_FAILED)
    val onionFellBack: Boolean = false,      // onion was tried first and didn't connect in time, so the call started on the relay
)

/** [banner] non-empty only when something is wrong; the UI shows a red banner per entry. */
data class BadgeResult(val state: BadgeState, val reasons: List<Reason>, val banner: List<Anomaly> = emptyList())

object BadgeEngine {
    const val CHECKING_MAX_MS = 3000L

    fun anomaliesOf(i: CallSecurityInputs): Set<Anomaly> {
        val a = i.anomalies.toMutableSet()
        if (i.keyChanged == true) a += if (i.keyRotatedSigned) Anomaly.KEY_ROTATED else Anomaly.KEY_CHANGED
        if (i.e2eConfirmed == false && i.transport == Transport.ONION_DIRECT) a += Anomaly.ENCRYPTION_FAILED // onion voice has no other layer
        if (a.contains(Anomaly.KEY_CHANGED)) a -= Anomaly.KEY_ROTATED
        return a
    }

    fun evaluate(i: CallSecurityInputs): BadgeResult {
        if (i.transport == Transport.PSTN) return BadgeResult(BadgeState.NOT_SECURE, listOf(Reason.PSTN)) // expected, not an anomaly: no banner
        val an = anomaliesOf(i)
        if (an.isNotEmpty()) { val l = Anomaly.entries.filter { it in an }; return BadgeResult(BadgeState.NOT_SECURE, l.map { Reason.valueOf(it.name) }, l) }
        val unknown = listOf(i.transport, i.e2eConfirmed, i.keyChanged).any { it == null } ||
            (i.transport == Transport.ONION_DIRECT && (i.torConfirmed == null || i.iceSocketsOpen == null))
        if (unknown && i.millisSinceStart < CHECKING_MAX_MS) return BadgeResult(BadgeState.CHECKING, emptyList())
        if (i.transport == null || i.keyChanged == null || (i.transport == Transport.ONION_DIRECT && i.e2eConfirmed != true))
            return BadgeResult(BadgeState.NOT_SECURE, listOf(Reason.UNCONFIRMED))
        val r = mutableListOf<Reason>()
        when (i.transport) {
            Transport.RELAY -> { if (i.onionFellBack) r += Reason.ONION_FALLBACK; r += Reason.RELAY_SEES_IP }
            Transport.DIRECT -> r += Reason.PEER_SEES_IP
            Transport.ONION_DIRECT -> { if (i.torConfirmed != true) r += Reason.TOR_UNCONFIRMED; if (i.iceSocketsOpen != false) r += Reason.ICE_OPEN }
            else -> {}
        }
        if (i.transport != Transport.ONION_DIRECT && i.e2eConfirmed != true) r += Reason.E2E_LAYER_OFF // DTLS-SRTP still on
        return if (r.isEmpty()) BadgeResult(BadgeState.SECURE, emptyList()) else BadgeResult(BadgeState.PARTIAL, r.distinct())
    }

    /** Fixed security colors (design-v1 §8.2), ARGB. Never derived from dynamic color. */
    object Colors {
        val dark = mapOf(BadgeState.CHECKING to 0xFF9AA0A6, BadgeState.SECURE to 0xFF6DD58C, BadgeState.PARTIAL to 0xFFFFB95C, BadgeState.NOT_SECURE to 0xFFFFB4AB)
        val light = mapOf(BadgeState.CHECKING to 0xFF5F6368, BadgeState.SECURE to 0xFF146C2E, BadgeState.PARTIAL to 0xFF8A5100, BadgeState.NOT_SECURE to 0xFFBA1A1A)
    }

    object Copy {
        /**
         * The ONE plain sentence shown under/behind the badge (minimal security UI). Anomalies use the banner text.
         * Names the path that was used.
         */
        fun sentence(r: BadgeResult, name: String): String = when {
            r.banner.isNotEmpty() -> banner(r.banner.first(), name)
            r.state == BadgeState.CHECKING -> "Checking the connection…"
            r.state == BadgeState.SECURE -> "Private: encrypted end to end and routed through Tor."
            r.state == BadgeState.NOT_SECURE && Reason.PSTN in r.reasons -> "Regular phone call: the phone company can hear it."
            r.state == BadgeState.NOT_SECURE -> "Encryption can't be confirmed. Don't share anything sensitive."
            Reason.ONION_FALLBACK in r.reasons -> "Encrypted end to end. Tor couldn't connect, so a third-party relay carries this call and can see your IP address."
            Reason.RELAY_SEES_IP in r.reasons -> "Encrypted end to end, through a third-party relay, which can see your IP address."
            Reason.PEER_SEES_IP in r.reasons -> "Encrypted end to end, directly: $name can see your IP address."
            Reason.E2E_LAYER_OFF in r.reasons -> "Encrypted, but update Android System WebView for full protection."
            else -> "Encrypted end to end, through Tor, but not fully confirmed yet."
        }
        fun badgeLabel(r: BadgeResult): String = if (r.banner.isNotEmpty()) "Warning" else label(r.state)
        fun label(s: BadgeState) = when (s) { BadgeState.CHECKING -> "Checking…"; BadgeState.SECURE -> "Secure"; BadgeState.PARTIAL -> "Partially secure"; BadgeState.NOT_SECURE -> "Not secure" }

        /** Plain-words red banner, one per anomaly. */
        fun banner(a: Anomaly, name: String) = when (a) {
            Anomaly.KEY_CHANGED -> "Warning: $name's security key changed. Could be a new phone or interception. Don't share anything sensitive until you confirm."
            Anomaly.KEY_ROTATED -> "Warning: $name switched to a new security key (signed by their old one). Probably a new phone, but don't share anything sensitive until you confirm with $name."
            Anomaly.ENCRYPTION_FAILED -> "Warning: encryption for this call failed. Assume others could listen. Hang up and call again."
            Anomaly.DOWNGRADE -> "Warning: this call dropped to a less private connection than it started with. Someone could be interfering. Don't share anything sensitive."
            Anomaly.RECORD_CONFLICT -> "Warning: the directory gave conflicting information for $name. Someone could be impersonating them. Don't share anything sensitive until you confirm."
        }

        fun headline(s: BadgeState, name: String, verifiedOn: String?) = when (s) {
            BadgeState.CHECKING -> "Checking how this call is protected. Don't share anything sensitive until this finishes."
            BadgeState.SECURE -> "This call is end-to-end encrypted and routed through Tor, using the same key $name has used since your first contact. Nobody in the middle sees your IP address." +
                (verifiedOn?.let { " You also checked $name's QR code in person on $it." } ?: "")
            BadgeState.PARTIAL -> "This call is encrypted, but not everything is protected:"
            BadgeState.NOT_SECURE -> "This call is not secure."
        }
        fun reason(r: Reason, name: String) = when (r) {
            Reason.ONION_FALLBACK -> "Tor couldn't connect in time, so this call uses a third-party relay."
            Reason.RELAY_SEES_IP -> "Your audio is encrypted, but the third-party relay server can see your IP address and when the call happens. Tor routing isn't active for this call."
            Reason.PEER_SEES_IP -> "Your audio is encrypted, but $name's device can see your IP address."
            Reason.E2E_LAYER_OFF -> "Your audio is encrypted between the two devices, but the extra end-to-end layer is off because this phone's Android System WebView is outdated. Update it to turn it on."
            Reason.ICE_OPEN -> "A direct network connection is open for this call, which could reveal your IP address."
            Reason.TOR_UNCONFIRMED -> "Tor routing for this call isn't confirmed yet."
            Reason.PSTN -> "This is a regular phone call. The phone company can see the number, the time and length of the call, and can hear the audio. Invite $name to the app to make calls free and secure."
            Reason.UNCONFIRMED -> "Encryption for this call can't be confirmed."
            Reason.KEY_CHANGED -> banner(Anomaly.KEY_CHANGED, name); Reason.KEY_ROTATED -> banner(Anomaly.KEY_ROTATED, name)
            Reason.ENCRYPTION_FAILED -> banner(Anomaly.ENCRYPTION_FAILED, name); Reason.DOWNGRADE -> banner(Anomaly.DOWNGRADE, name)
            Reason.RECORD_CONFLICT -> banner(Anomaly.RECORD_CONFLICT, name)
        }
    }
}
