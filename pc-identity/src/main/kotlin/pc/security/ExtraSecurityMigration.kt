package pc.security

/**
 * Keyline 1.1.0 (27 Nov: "can be off by default, and add on ... extra security - TOR"): Tor is OFF by default for
 * messages and calls; Settings > "Extra security: Tor" turns both on. One-time migration for installs that ran an older build.
 *
 * Where the old state lives:
 *  - Messages: upstream SimpleX "Use SOCKS proxy" prefs (networkUseSocksProxy + networkProxy host/port). Keyline 1.0.5 test builds
 *    switched it on by default (KeylineTor.applyDefault) and recorded that in prefs "keyline-tor": default_on_applied_v1 = true and
 *    managed_port = the port it wrote. Public builds before 1.0.5 never set it, so ON there can only be the user's own choice.
 *  - Calls: prefs "pc-voice" key onion_default. Nothing writes it except a user action (the old Private calls screen); absent = never chosen.
 *
 * Rule (safest = respect anything the user chose, undo only what we chose for them):
 *  - SOCKS on, pointing at this device, and NOT exactly our 1.0.5 default (flag + same managed port) => the user chose it (e.g. Orbot):
 *    Extra security ON, their proxy kept as is.
 *  - Our 1.0.5 default still in place => we chose it, so turn it OFF (unless the user explicitly chose private calls, below).
 *  - onion_default explicitly true => the user chose Tor calls: Extra security ON (messages then use the embedded Tor too, so the
 *    one toggle tells the truth: ON = Tor for both, OFF = no Tor process).
 *  - Anything else => OFF. A SOCKS proxy on another host isn't Tor-on-this-device; it is left untouched and not counted.
 */
object ExtraSecurityMigration {
    enum class Messaging { KEEP_USER_PROXY, SET_EMBEDDED_TOR, TURN_OFF_OUR_DEFAULT, NO_CHANGE }
    data class Result(val extraSecurity: Boolean, val messaging: Messaging, val callsOverTor: Boolean, val reason: String)

    fun decide(socksOn: Boolean, proxyHostLocal: Boolean, proxyPort: Int, defaultApplied: Boolean, managedPort: Int?, callsExplicit: Boolean?): Result {
        val ourDefault = socksOn && proxyHostLocal && defaultApplied && managedPort != null && proxyPort == managedPort
        val userLocalProxy = socksOn && proxyHostLocal && !ourDefault
        val extra = userLocalProxy || callsExplicit == true
        val messaging = when {
            userLocalProxy -> Messaging.KEEP_USER_PROXY
            extra -> Messaging.SET_EMBEDDED_TOR
            ourDefault -> Messaging.TURN_OFF_OUR_DEFAULT
            else -> Messaging.NO_CHANGE
        }
        val reason = when {
            userLocalProxy -> "user had their own local SOCKS proxy on"
            callsExplicit == true -> "user had explicitly turned private calls over Tor on"
            ourDefault -> "1.0.5 Tor-on default undone"
            else -> "no earlier Tor choice; default off"
        }
        return Result(extra, messaging, extra, reason)
    }
}
