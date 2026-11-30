package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * KeyLine 2.1: Gear section of the More tab.
 *
 * This screen makes NO network request. Product text and placeholder drawings are bundled;
 * a shop link opens in the browser only when tapped. No click tracking in the app.
 *
 * The store URL lives in [GearLinks.GEAR_STORE_URL] only (the security section of the Archon shop;
 * it may later move to /shop/keyline-gear). Play builds: physical goods are outside Google Play
 * billing, so this stays an ordinary link in every build.
 */

object GearLinks {
    /** Archon store, security/gear section. May later move to /shop/keyline-gear. */
    const val GEAR_STORE_URL = "https://archonaerospace.com/shop#safety"
}

object GearCopy {
    const val TITLE = "Travel safe"
    const val TAGLINE = "Gear that keeps your devices off hotel networks and your accounts locked down. Sold by partners, chosen by KeyLine."
    const val PRIVACY = "Nothing on this screen goes online. Shop links and videos open in your browser only when you tap them."
    const val VPN_LIMITS = "A VPN hides your traffic from the hotel or café network. It does not hide you from the websites you use."
    const val VPN_LAW = "VPN use is restricted or regulated in some countries. Check local law before you use one."
    const val VPN_LAW_HERE = "VPN use is restricted or regulated where you are. Check local law before you use one."
    const val NO_LINK = "Shop link coming soon"
    const val SOLD_BY = "Sold by the maker or a partner, not by KeyLine."
    const val SHOP = "Shop"
}

/**
 * Gear screen. [openUrl] opens a link in the system browser (the app wires AffiliateLinks.openInSystemBrowser).
 * [onOpenMesh] is kept so existing More-tab callers do not need a signature change.
 */
@Composable
fun GearScreen(openUrl: (String) -> Unit, onOpenMesh: () -> Unit = {}, country: String? = null) {
    var openPackage by remember { mutableStateOf<GearPackageId?>(null) }
    val pack = openPackage?.let { GearPackages.byId(it) }
    if (pack != null) {
        GearPackageDetailScreen(pack, openUrl = openUrl, onBack = { openPackage = null })
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("kl-gear"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GearPackages.all.forEach { pack ->
            item(pack.id.name) {
                GearCard {
                    Column(Modifier.clickable { openPackage = pack.id }.testTag(pack.cardTag)) {
                        Text(pack.title, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(pack.blurb, color = KeylineColors.Muted, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    GearButton(GearCopy.SHOP, pack.shopTag, primary = true) { openUrl(GearPackages.STORE_URL) }
                }
            }
        }
        item {
            GearCard {
                Text(GearCopy.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(GearCopy.TAGLINE, color = KeylineColors.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                GearButton(GearCopy.SHOP, "kl-gear-shop", primary = true) { openUrl(GearLinks.GEAR_STORE_URL) }
            }
        }
        item {
            Text(GearCopy.PRIVACY, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        }
    }
}

@Composable
internal fun GearCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp)).then(modifier).padding(16.dp), content = content)

@Composable
internal fun GearButton(label: String, tag: String, primary: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().height(44.dp).clip(CircleShape)
        .background(if (primary) KeylineColors.Accent else KeylineColors.SurfaceHigh)
        .clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(label, color = if (primary) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }

/** Real-app wiring: Shop opens the Archon store in the system browser. */
@Composable
fun GearScreenForApp(onOpenMesh: () -> Unit) {
    val ctx = LocalContext.current
    GearScreen(openUrl = { pc.android.net.AffiliateLinks.openInSystemBrowser(ctx, it) }, onOpenMesh = onOpenMesh)
}
