package pc.android

/**
 * Flags for the Get connected screen (eSIM + VPN).
 *
 * [paidLinks] is ON in debug and release builds (27 Nov 2026). When off (only a build made with
 * `./gradlew … -PkeylinePaidLinks=false`), buttons open official partner homepages, not tracking URLs.
 * Link-out only: the provider is the merchant of record; Keyline has no checkout or payment on Get connected.
 *
 * Mullvad is not linked on this screen (27 Nov 2026): recommend only Proton VPN
 * unless Mullvad later agrees to an affiliate deal.
 */
object KeylineConnectFlags {
    fun paidLinks(): Boolean = BuildConfig.KEYLINE_PAID_LINKS
}
