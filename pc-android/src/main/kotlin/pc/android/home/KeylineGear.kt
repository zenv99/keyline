package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * KeyLine 2.1: Gear section of the More tab. Travel and privacy gear, sold by partners.
 *
 * Same privacy rule as the Mesh screen: this screen makes NO network request. Product text is bundled; a shop link
 * or a video opens in the browser only when tapped. No click tracking in the app.
 *
 * Links: every URL lives in [GearLinks] only. Until a partner approves an affiliate link, the item points at the
 * maker's own homepage (or has no link yet) and shows NO commission line. When an approved affiliate link replaces
 * a URL, set its `affiliate` flag so the FTC line (AffiliateLinks.DISCLOSURE) is shown beside it.
 * Play builds: physical goods are outside Google Play billing, so these stay ordinary links in every build.
 */

data class GearLink(val url: String, val affiliate: Boolean = false)

object GearLinks {
    // Placeholders: makers' homepages, no affiliate yet. Swap for approved links here only.
    val TRAVEL_ROUTER: GearLink? = GearLink("https://www.gl-inet.com/")
    val SECURITY_KEY: GearLink? = GearLink("https://www.yubico.com/")
    val DATA_BLOCKER: GearLink? = null
    val FARADAY_POUCH: GearLink? = null
    val PRIVACY_SCREEN: GearLink? = null
    val DOOR_ALARM: GearLink? = null
    val SOLAR_BANK: GearLink? = null
    /** The 31 s explainer (site/gear/travel-router.mp4), hosted on keyline.tech. */
    const val TRAVEL_ROUTER_VIDEO = "https://keyline.tech/gear/travel-router.mp4"
}

enum class GearKind { TRAVEL_ROUTER, SECURITY_KEY, DATA_BLOCKER, FARADAY_POUCH, PRIVACY_SCREEN, DOOR_ALARM, SOLAR_BANK, MESH_RADIO }

data class GearItem(
    val kind: GearKind,
    val title: String,
    val why: String,
    val examples: String?,
    val link: GearLink?,
    val video: String? = null,
    /** VPN-capable gear: shows the VPN-law notice. */
    val vpn: Boolean = false,
)

object GearCopy {
    const val TITLE = "Travel safe"
    const val TAGLINE = "Gear that keeps your devices off hotel networks and your accounts locked down. Sold by partners, chosen by KeyLine."
    const val PRIVACY = "Nothing on this screen goes online. Shop links and videos open in your browser only when you tap them."
    const val VPN_LIMITS = "A VPN hides your traffic from the hotel or café network. It does not hide you from the websites you use."
    const val VPN_LAW = "VPN use is restricted or regulated in some countries. Check local law before you use one."
    const val VPN_LAW_HERE = "VPN use is restricted or regulated where you are. Check local law before you use one."
    const val NO_LINK = "Shop link coming soon"
    const val SOLD_BY = "Sold by the maker or a partner, not by KeyLine."
}

object GearCatalog {
    /** Countries where VPN use is banned, restricted to approved services, or heavily regulated (ISO alpha-2). Re-check before release. */
    val VPN_RESTRICTED = setOf("CN", "IR", "RU", "BY", "TM", "KP", "AE")

    val items: List<GearItem> = listOf(
        GearItem(GearKind.TRAVEL_ROUTER, "Travel router",
            "Connect it to the hotel Wi-Fi once. Your phone, laptop and tablet join your own private Wi-Fi, and a built-in VPN encrypts everything.",
            "GL.iNet Slate, Beryl, Opal class", GearLinks.TRAVEL_ROUTER, video = GearLinks.TRAVEL_ROUTER_VIDEO, vpn = true),
        GearItem(GearKind.MESH_RADIO, "Mesh radio",
            "Text without internet or cell signal. Pick the right one for your country in Mesh network.", null, null),
        GearItem(GearKind.SECURITY_KEY, "Hardware security key",
            "A physical key for logging in to email, banking and cloud accounts. Stops most phishing.", "YubiKey class", GearLinks.SECURITY_KEY),
        GearItem(GearKind.DATA_BLOCKER, "USB data blocker",
            "Charge from airport and hotel USB ports with power only, no data.", null, GearLinks.DATA_BLOCKER),
        GearItem(GearKind.FARADAY_POUCH, "Signal-blocking pouch",
            "Blocks wireless signals to a phone or car key while it's inside.", null, GearLinks.FARADAY_POUCH),
        GearItem(GearKind.PRIVACY_SCREEN, "Privacy screen filter",
            "People beside you on a plane or train can't read your phone or laptop screen.", null, GearLinks.PRIVACY_SCREEN),
        GearItem(GearKind.DOOR_ALARM, "Door-stop alarm",
            "Wedges under a hotel room door and sounds an alarm if it's pushed open.", null, GearLinks.DOOR_ALARM),
        GearItem(GearKind.SOLAR_BANK, "Solar power bank",
            "Keeps a phone and a mesh radio charged off-grid.", null, GearLinks.SOLAR_BANK),
    )

    fun vpnRestricted(iso: String?): Boolean = iso != null && iso.uppercase() in VPN_RESTRICTED
}

/**
 * Gear screen. [openUrl] opens a link in the browser (the app wires AffiliateLinks.openInCustomTab).
 * [onOpenMesh] switches the More tab to Mesh network. [country] is the SIM/locale country (never GPS), for the VPN notice.
 */
@Composable
fun GearScreen(openUrl: (String) -> Unit, onOpenMesh: () -> Unit, country: String? = null) {
    val restrictedHere = GearCatalog.vpnRestricted(country)
    LazyColumn(Modifier.fillMaxSize().testTag("kl-gear"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            GearCard {
                Text(GearCopy.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(GearCopy.TAGLINE, color = KeylineColors.Muted, fontSize = 14.sp)
            }
        }
        items(GearCatalog.items, key = { it.kind.name }) { g ->
            GearCard(Modifier.testTag("kl-gear-${g.kind.name.lowercase()}")) {
                Text(g.title, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                g.examples?.let { Text(it, color = KeylineColors.Accent, fontSize = 13.sp) }
                Spacer(Modifier.height(4.dp))
                Text(g.why, color = KeylineColors.Muted, fontSize = 14.sp)
                if (g.vpn) {
                    Spacer(Modifier.height(8.dp))
                    Text(GearCopy.VPN_LIMITS, color = KeylineColors.Dim, fontSize = 12.sp)
                    Text(if (restrictedHere) GearCopy.VPN_LAW_HERE else GearCopy.VPN_LAW,
                        color = if (restrictedHere) KeylineColors.Amber else KeylineColors.Dim, fontSize = 12.sp,
                        modifier = Modifier.testTag("kl-gear-vpn-law"))
                }
                Spacer(Modifier.height(12.dp))
                when {
                    g.kind == GearKind.MESH_RADIO -> GearButton("Open Mesh network", "kl-gear-open-mesh", primary = true, onClick = onOpenMesh)
                    g.link != null -> {
                        GearButton("See it", "kl-gear-shop-${g.kind.name.lowercase()}", primary = true) { openUrl(g.link.url) }
                        Text(if (g.link.affiliate) pc.android.net.AffiliateLinks.DISCLOSURE else GearCopy.SOLD_BY,
                            color = KeylineColors.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp).testTag("kl-gear-disclosure-${g.kind.name.lowercase()}"))
                    }
                    else -> Text(GearCopy.NO_LINK, color = KeylineColors.Dim, fontSize = 13.sp)
                }
                g.video?.let { v ->
                    Spacer(Modifier.height(8.dp))
                    GearButton("Watch: why it matters (31 s)", "kl-gear-video-${g.kind.name.lowercase()}") { openUrl(v) }
                }
            }
        }
        item {
            Text(GearCopy.PRIVACY, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun GearCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp)).then(modifier).padding(16.dp), content = content)

@Composable
private fun GearButton(label: String, tag: String, primary: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape)
        .background(if (primary) KeylineColors.Accent else KeylineColors.SurfaceHigh)
        .clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(label, color = if (primary) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }

/** Real-app wiring: browser opener + the SIM/locale country for the VPN notice. */
@Composable
fun GearScreenForApp(onOpenMesh: () -> Unit) {
    val ctx = LocalContext.current
    val country = runCatching {
        (ctx.getSystemService(android.content.Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager)?.simCountryIso?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: java.util.Locale.getDefault().country.takeIf { it.isNotBlank() }
    GearScreen(openUrl = { pc.android.net.AffiliateLinks.openInCustomTab(ctx, it) }, onOpenMesh = onOpenMesh, country = country)
}
