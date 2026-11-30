package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.KeylineConnectFlags
import pc.android.net.AffiliateLinks
import pc.android.net.EsimActivation
import pc.android.net.ProtonVpnLinks
import pc.android.net.VpnStatus

/**
 * Customer-visible strings for Get connected. For 14.1 Legal review (do not message other bots).
 * Paid/affiliate URLs are used only when [paidLinks] is true.
 */
object GetConnectedCopy {
    const val TITLE = "Get connected"
    const val SETTINGS_SUB = "eSIM and VPN"
    const val HOME_ROW_SUB = "Set up a travel eSIM or a VPN"
    const val ESIM_TITLE = "eSIM"
    const val ESIM_BODY = "Buy a travel eSIM from a partner. You buy on their site, not from KeyLine."
    const val OPEN_SAILY = "Get eSIM" // the owner 27 Nov 2026; the Sold-by line below still names Saily
    // Legal 2.0: Saily asks for ID + selfie only for its phone-number feature; data-only eSIMs usually need none
    // (support.saily.com/hc/en-us/articles/29288111980060, read 27 Nov 2026), so the line is hedged.
    const val SAILY_KYC = "Saily may ask for ID, depending on the country."
    const val ESIM_INSTALL = "KeyLine cannot install the eSIM for you. After you buy, use the QR code or activation code the partner gives you in Android Settings."
    const val OPEN_ESIM_SETTINGS = "Open eSIM settings"
    const val ESIM_UNAVAILABLE = "This device may not support eSIM."
    const val VPN_TITLE = "VPN"
    const val VPN_LINE = "A VPN hides your IP address from servers and the people you call. The VPN company can see it."
    const val OPEN_PROTON = "Proton VPN (Proton AG)"
    const val VPN_ON = "VPN on"
    /** Legal 14.1: per-link labels (replace the old general affiliate disclosure). Saily = Nord Security's eSIM brand. */
    const val SAILY_PROVIDER = "Saily"
    const val PROTON_PROVIDER = "Proton AG"
    /** the owner (vc419, 27 Nov 2026): the eSIM small print no longer mentions ID checks (the KYC line above covers it). */
    const val PROVIDER_TERMS = "Provider terms apply."
    /** the owner (vc419): the eSIM commission sentence is body text above the button, only when the Saily link is the tracked one. */
    const val ESIM_COMMISSION = "KeyLine earns a commission if you buy."
    /** Proton (Legal 2.0): no ID check claim. */
    const val PROTON_TERMS = "Provider terms apply."
    /** "Sold by X, not Keyline." plus the commission sentence only when the link really is a tracked (paid) link. */
    fun soldBy(provider: String, commission: Boolean) =
        "Sold by $provider, not KeyLine." + if (commission) " KeyLine earns a commission." else ""
    const val SAILY_PLAIN_URL = "https://saily.com/"
}

@Composable
fun GetConnectedScreen(
    onBack: () -> Unit,
    paidLinks: Boolean = KeylineConnectFlags.paidLinks(),
    /** Approved Proton Partners tracking URL, if the paid-links flag is also on. Tests may inject one. */
    paidVpnUrl: String? = ProtonVpnLinks.paidTrackingUrl(paidLinks),
    vpnOn: Boolean? = null,
    esimAvailable: Boolean? = null,
    openUrl: ((String) -> Boolean)? = null,
    openProton: (() -> Boolean)? = null,
    openEsimSettings: (() -> Boolean)? = null,
) {
    val ctx = LocalContext.current
    val catalog = AffiliateLinks.catalog(ctx)
    val saily = catalog.partner("saily")
    val sailyUrl = if (paidLinks) (saily?.url ?: GetConnectedCopy.SAILY_PLAIN_URL) else GetConnectedCopy.SAILY_PLAIN_URL
    val vpnAffiliateUrl = paidVpnUrl ?: ProtonVpnLinks.paidTrackingUrl(paidLinks)
    val open = openUrl ?: { url: String -> AffiliateLinks.openInCustomTab(ctx, url) }
    val vpnActive = vpnOn ?: VpnStatus.isActive(ctx)
    val esimOk = esimAvailable ?: EsimActivation.isEsimAvailable(ctx)

    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState())
            .padding(16.dp).testTag("kl-get-connected"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-get-connected-back")) {
                Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text)
            }
            Text(GetConnectedCopy.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }

        ConnectCard(testTag = "kl-connect-esim") {
            Text(GetConnectedCopy.ESIM_TITLE, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-connect-esim-title"))
            Text(GetConnectedCopy.ESIM_BODY, color = KeylineColors.Text, fontSize = 14.sp)
            val sailyTracked = sailyUrl != GetConnectedCopy.SAILY_PLAIN_URL
            if (sailyTracked) Text(GetConnectedCopy.ESIM_COMMISSION, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-connect-saily-commission"))
            Text(GetConnectedCopy.SAILY_KYC, color = KeylineColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-connect-saily-kyc"))
            ConnectPrimaryButton(GetConnectedCopy.OPEN_SAILY, "kl-connect-open-saily") { open(sailyUrl) }
            // Legal 14.1: next to the link. vc419: the commission sentence moved into the body text above the button.
            AffiliateDisclosure(GetConnectedCopy.soldBy(GetConnectedCopy.SAILY_PROVIDER, commission = false),
                tag = "kl-connect-saily-disclosure")
            AffiliateDisclosure(GetConnectedCopy.PROVIDER_TERMS, tag = "kl-connect-saily-terms")
            Text(GetConnectedCopy.ESIM_INSTALL, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-connect-esim-install"))
            if (esimOk) {
                TextButton(
                    onClick = { (openEsimSettings ?: { EsimActivation.openSystemEsimSettings(ctx) })() },
                    modifier = Modifier.fillMaxWidth().testTag("kl-connect-esim-settings"),
                ) { Text(GetConnectedCopy.OPEN_ESIM_SETTINGS, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
            } else {
                Text(GetConnectedCopy.ESIM_UNAVAILABLE, color = KeylineColors.Dim, fontSize = 13.sp, modifier = Modifier.testTag("kl-connect-esim-unavailable"))
            }
        }

        ConnectCard(testTag = "kl-connect-vpn") {
            Text(GetConnectedCopy.VPN_TITLE, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-connect-vpn-title"))
            Text(GetConnectedCopy.VPN_LINE, color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.testTag("kl-connect-vpn-line"))
            if (vpnActive) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).testTag("kl-connect-vpn-on"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF6DD58C), modifier = Modifier.size(20.dp))
                    Text(GetConnectedCopy.VPN_ON, color = Color(0xFF6DD58C), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                ConnectPrimaryButton(GetConnectedCopy.OPEN_PROTON, "kl-connect-open-proton") {
                    (openProton ?: { ProtonVpnLinks.open(ctx, paidLinks) })()
                }
                // Legal 14.1: Proton has no approved Partners URL (PARTNERS_TRACKING_URL is null), so the link is plain
                // and untracked: no commission claim until that URL is set and the flag is on.
                AffiliateDisclosure(GetConnectedCopy.soldBy(GetConnectedCopy.PROTON_PROVIDER, commission = !vpnAffiliateUrl.isNullOrBlank()),
                    tag = "kl-connect-vpn-disclosure")
                AffiliateDisclosure(GetConnectedCopy.PROTON_TERMS, tag = "kl-connect-vpn-terms")
            }
        }
    }
}

@Composable
internal fun GetConnectedHomeRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("kl-home-get-connected"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(GetConnectedCopy.TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(GetConnectedCopy.HOME_ROW_SUB, color = KeylineColors.Muted, fontSize = 13.sp)
        }
        Icon(KeylineIcons.Globe, contentDescription = null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AffiliateDisclosure(text: String, tag: String) {
    Text(
        text,
        color = KeylineColors.Dim,
        fontSize = 12.sp,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun ConnectCard(testTag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .padding(16.dp).testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun ConnectPrimaryButton(label: String, tag: String, onClick: () -> Unit) {
    Button(
        onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(48.dp).testTag(tag),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
    ) { Text(label, fontWeight = FontWeight.Bold) }
}
