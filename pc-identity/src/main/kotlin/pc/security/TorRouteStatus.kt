package pc.security

/**
 * KeyLine 2.2.6 (Zen, 1 Dec: "when we switched tor on before there was zero lag ... not even sure if it worked"):
 * one honest answer to "is KeyLine messaging really going through Tor right now?".
 *
 * Messaging uses SimpleX's own SOCKS proxy setting (networkUseSocksProxy + networkProxy). While it is on, the core sends
 * every SMP/XFTP connection to that proxy and never goes direct (SocksMode Always), so with nothing listening messages just
 * wait: fail-closed. Before 2.2.6 the status only looked at the embedded Tor, so a proxy that pointed somewhere else
 * (e.g. the upstream "Use SOCKS proxy" switch at 127.0.0.1:9050 with no Orbot running) could still show Tor as on.
 *
 * Rule: CONNECTED only when the proxy the core uses is really a working Tor SOCKS port:
 *  - our proxy (port == the port KeylineTor manages): the embedded Tor is bootstrapped AND listening on that same port;
 *  - the user's own local proxy (e.g. Orbot): something is listening on that port (we can't see inside Orbot, so
 *    "listening" is the best local check; it never reports CONNECTED for a dead port).
 */
object TorRouteStatus {
    enum class State { OFF, STARTING, CONNECTED, NOT_RUNNING }
    /** Whose proxy the core is pointed at. */
    enum class Owner { NONE, EMBEDDED, USER_LOCAL }

    data class Inputs(
        val socksOn: Boolean,
        val proxyHostLocal: Boolean,
        val proxyPort: Int,
        /** Port KeylineTor last wrote into the proxy setting; null if it never did. */
        val managedPort: Int?,
        val embeddedRunning: Boolean,
        val embeddedReady: Boolean,
        /** Embedded Tor's SOCKS port, or <= 0 when not running. */
        val embeddedSocksPort: Int,
        /** Result of a local TCP connect to 127.0.0.1:[proxyPort]; null = not checked yet. */
        val proxyListening: Boolean?,
    )

    fun owner(i: Inputs): Owner = when {
        !i.socksOn || !i.proxyHostLocal -> Owner.NONE
        i.managedPort != null && i.proxyPort == i.managedPort -> Owner.EMBEDDED
        else -> Owner.USER_LOCAL
    }

    fun decide(i: Inputs): State = when (owner(i)) {
        Owner.NONE -> State.OFF
        Owner.EMBEDDED -> when {
            i.embeddedReady && i.embeddedSocksPort > 0 && i.embeddedSocksPort == i.proxyPort -> State.CONNECTED
            i.embeddedRunning -> State.STARTING // bootstrapping, or ready but the port sync hasn't happened yet
            else -> State.NOT_RUNNING
        }
        Owner.USER_LOCAL -> when (i.proxyListening) {
            true -> State.CONNECTED
            false -> State.NOT_RUNNING
            null -> State.STARTING
        }
    }

    /** Short status line under Settings > Extra security: Tor. New copy: 14.1 Legal review before release. */
    object Copy {
        const val CONNECTED = "Status: Tor connected."
        const val STARTING = "Status: connecting to Tor. Messages wait until it connects."
        const val NOT_RUNNING_EMBEDDED = "Status: Tor isn't running. Messages wait until it connects."
        const val NOT_RUNNING_USER = "Status: your Tor app (for example Orbot) isn't running. Start it, or turn this off. Messages wait until Tor connects."
    }

    fun line(i: Inputs): String? = when (decide(i)) {
        State.OFF -> null
        State.CONNECTED -> Copy.CONNECTED
        State.STARTING -> Copy.STARTING
        State.NOT_RUNNING -> if (owner(i) == Owner.USER_LOCAL) Copy.NOT_RUNNING_USER else Copy.NOT_RUNNING_EMBEDDED
    }
}
