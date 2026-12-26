package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * KeyLine 2.1: the "More" tab (replaces the Contacts tab) with three sections: Contacts, Mesh network and Gear (KeylineGear.kt).
 *
 * Privacy rule for the Mesh section (same promise as 2.0, "nothing connects before Agree"): this screen makes NO network
 * request of its own. Everything shown here is bundled text. The live map opens in the user's browser only when they tap
 * "Open live map", and every buy/guide link opens the browser the same way. Nothing loads in the background.
 *
 * Naming: Meshtastic® is a registered trademark of Meshtastic LLC. KeyLine is not affiliated with or endorsed by it.
 * The app only says "Works with Meshtastic" (nominative use) and shows the attribution line below.
 */

enum class MoreSection(val label: String) { CONTACTS("Contacts"), MESH("Mesh"), GEAR("Gear"), SOCIAL("Social") }

object MeshCopy {
    const val TITLE = "Mesh network"
    const val TAGLINE = "Text without internet or cell signal, using small LoRa radios. Works with Meshtastic."
    const val STEP_1 = "Pick your country to see the right radio band."
    const val STEP_2 = "Get a radio (starter, pocket or solar rooftop)."
    const val STEP_3 = "Set it up in about 5 minutes and join the map."
    const val PUBLIC_CHANNEL_WARNING = "The default public mesh channel is not private: its key is widely known. Use a private channel for anything personal."
    const val LOCAL_RULES = "Radio rules differ by country. Always check your local rules before you transmit."
    const val UNKNOWN_REGION = "No confirmed band for this country in KeyLine yet. Check your local radio rules before you transmit."
    const val TRADEMARK = "Meshtastic® is a registered trademark of Meshtastic LLC. KeyLine is not affiliated with or endorsed by Meshtastic LLC."
    const val OPEN_MAP = "Open live map"
    const val OPEN_MAP_SUB = "Opens keyline.tech/mesh in your browser"
}

object MeshLinks {
    /** The KeyLine globe page (site/mesh/index.html in this repo), hosted on keyline.tech. */
    const val LIVE_MAP = "https://keyline.tech/mesh"
    const val SETUP_GUIDE = "https://meshtastic.org/docs/getting-started/initial-config/"
    /** Archon store, mesh section. May later move to /shop/keyline-mesh. */
    const val MESH_STORE_URL = "https://archonaerospace.com/shop#mesh"
}

/**
 * Region code(s) a Meshtastic radio should use in a country, first = recommended.
 * Source: meshtastic.org "LoRa Region by Country" and the LoRa region table (checked 28 Nov 2026).
 * VERIFY against https://meshtastic.org/docs/configuration/region-by-country/ before each release; the table changes.
 */
data class MeshCountry(val iso: String, val name: String, val regions: List<String>)

object MeshRegions {
    /** Frequency ranges (MHz) for the region codes we show. Codes without a confirmed range show the code only. */
    val bands: Map<String, String> = mapOf(
        "US" to "902–928 MHz", "EU_868" to "868 MHz", "EU_433" to "433 MHz", "ANZ" to "915–928 MHz", "NZ_865" to "864–868 MHz",
        "IN" to "865–867 MHz", "KR" to "920–923 MHz", "TW" to "920–925 MHz", "TH" to "920–925 MHz", "RU" to "868.7–869.2 MHz",
        "MY_919" to "919–924 MHz", "MY_433" to "433–435 MHz", "SG_923" to "917–925 MHz", "UA_868" to "868–868.6 MHz",
        "UA_433" to "433–434.7 MHz", "CN" to "470–510 MHz", "JP" to "920.8–927.8 MHz",
        "PH_915" to "915 MHz", "PH_868" to "868 MHz", "PH_433" to "433 MHz",
    )

    val countries: List<MeshCountry> = listOf(
        MeshCountry("PH", "Philippines", listOf("PH_915", "PH_868", "PH_433")),
        MeshCountry("ID", "Indonesia", emptyList()), // no confirmed Meshtastic region yet: show the local-rules notice
        MeshCountry("TH", "Thailand", listOf("TH")),
        MeshCountry("MY", "Malaysia", listOf("MY_919", "MY_433")),
        MeshCountry("SG", "Singapore", listOf("SG_923")),
        MeshCountry("JP", "Japan", listOf("JP")),
        MeshCountry("KR", "South Korea", listOf("KR")),
        MeshCountry("TW", "Taiwan", listOf("TW")),
        MeshCountry("CN", "China", listOf("CN")),
        MeshCountry("IN", "India", listOf("IN")),
        MeshCountry("AU", "Australia", listOf("ANZ")),
        MeshCountry("NZ", "New Zealand", listOf("ANZ", "NZ_865")),
        MeshCountry("US", "United States", listOf("US")),
        MeshCountry("CA", "Canada", listOf("US")),
        MeshCountry("BR", "Brazil", listOf("ANZ")),
        MeshCountry("GB", "United Kingdom", listOf("EU_868", "EU_433")),
        MeshCountry("DE", "Germany", listOf("EU_868", "EU_433")),
        MeshCountry("FR", "France", listOf("EU_868", "EU_433")),
        MeshCountry("ES", "Spain", listOf("EU_868", "EU_433")),
        MeshCountry("IT", "Italy", listOf("EU_868", "EU_433")),
        MeshCountry("NL", "Netherlands", listOf("EU_868", "EU_433")),
        MeshCountry("UA", "Ukraine", listOf("UA_868", "UA_433")),
    ).sortedBy { it.name }

    fun find(iso: String?): MeshCountry? = countries.firstOrNull { it.iso.equals(iso, ignoreCase = true) }

    /** Frequency shown to the user for a region code (codes themselves are never shown). */
    fun mhz(code: String): String = bands[code] ?: code.substringAfterLast('_').let { if (it.all(Char::isDigit)) "$it MHz" else it }

    /** One line for the country card, e.g. "Use 915 MHz · also 868 MHz, 433 MHz". Region codes are not shown (owner, 28 Nov 2026). */
    fun summary(c: MeshCountry): String {
        if (c.regions.isEmpty()) return MeshCopy.UNKNOWN_REGION
        val also = c.regions.drop(1).takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = " · also ") { mhz(it) } ?: ""
        return "Use ${mhz(c.regions.first())}$also"
    }
}

data class MeshDevice(val kind: String, val examples: String, val why: String)

object MeshDevices {
    val starter = listOf(
        MeshDevice("Starter board", "Heltec V3 class boards", "Cheapest way to start. Needs a case and a battery."),
        MeshDevice("Pocket unit", "Seeed SenseCAP T1000-E, LilyGO T-Echo class", "Ready to carry: case, battery and GPS built in."),
        MeshDevice("Solar rooftop node", "RAK WisBlock solar kits", "Stays on the roof and extends the network for everyone nearby."),
    )
}

internal object MoreIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black)).build()
    /** Material "more_horiz" (Apache 2.0). */
    val More by lazy { icon("more_horiz", "M6,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z") }
}

/** The "More" tab: a section switcher on top, then Contacts (the existing list) or the Mesh network screen. */
@Composable
fun MoreTab(section: MoreSection, onSection: (MoreSection) -> Unit, contacts: @Composable () -> Unit, mesh: @Composable () -> Unit,
            gear: @Composable () -> Unit = { GearScreenForApp(onOpenMesh = { onSection(MoreSection.MESH) }) },
            social: @Composable () -> Unit = { SocialLanding() }) {
    Column(Modifier.fillMaxSize().testTag("kl-more")) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp).testTag("kl-more-tabs"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MoreSection.entries.forEach { s ->
                val selected = s == section
                Box(Modifier.clip(CircleShape)
                    .background(if (selected) KeylineColors.Accent else KeylineColors.SurfaceHigh)
                    .clickable { onSection(s) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("kl-more-${s.name.lowercase()}")) {
                    Text(s.label, color = if (selected) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (section) { MoreSection.CONTACTS -> contacts(); MoreSection.MESH -> mesh(); MoreSection.GEAR -> gear(); MoreSection.SOCIAL -> social() }
        }
    }
}

/**
 * Mesh network screen. Offline only (see the file header). [openUrl] opens a link in the user's browser; the app wires it
 * to AffiliateLinks.openInCustomTab. [initialCountry] lets the app preselect from the SIM/locale country (never from GPS).
 */
@Composable
fun MeshNetworkScreen(
    openUrl: (String) -> Unit,
    openStore: () -> Unit = { openUrl(MeshLinks.MESH_STORE_URL) },
    initialCountry: String? = null,
    meshChatContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    onOpenMeshChat: (() -> Unit)? = null,
    meshUnreadCount: Int = 0,
) {
    var iso by rememberSaveable { mutableStateOf(MeshRegions.find(initialCountry)?.iso) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var inChat by rememberSaveable { mutableStateOf(false) }
    val country = MeshRegions.find(iso)
    if (inChat && meshChatContent != null) {
        meshChatContent { inChat = false }
        return
    }
    if (picking) {
        MeshCountryPicker(onPick = { iso = it.iso; picking = false }, onClose = { picking = false })
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (meshChatContent != null || onOpenMeshChat != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
                    .border(1.dp, KeylineColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                    .clickable {
                        if (onOpenMeshChat != null) onOpenMeshChat() else inChat = true
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("kl-mesh-open-chat"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Mesh chat", color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Connect radio over Bluetooth · no internet", color = KeylineColors.Muted, fontSize = 12.sp)
                }
                if (meshUnreadCount > 0) {
                    Box(
                        Modifier.defaultMinSize(minWidth = 22.dp, minHeight = 22.dp).clip(CircleShape)
                            .background(KeylineColors.Accent).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (meshUnreadCount > 99) "99+" else "$meshUnreadCount", color = KeylineColors.AccentInk, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text("Open", color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("kl-mesh"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            MeshCard(Modifier.testTag("kl-mesh-section-setup")) {
                Text("1 · Set it up in 5 minutes", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                // KeyLine 2.2: picture-by-picture setup
                MeshSetupSteps(country?.regions?.firstOrNull()?.let { MeshRegions.mhz(it) })
                Spacer(Modifier.height(8.dp))
                Text("Want your radio on the public map? Turn on map reporting in the Meshtastic app.", color = KeylineColors.Muted, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                MeshButton("Step-by-step setup guide", "kl-mesh-setup") { openUrl(MeshLinks.SETUP_GUIDE) }
            }
        }
        item {
            MeshCard(Modifier.testTag("kl-mesh-section-map")) {
                MeshButton(MeshCopy.OPEN_MAP, "kl-mesh-map", primary = true) { openUrl(MeshLinks.LIVE_MAP) }
                Text(MeshCopy.OPEN_MAP_SUB, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            MeshCard(Modifier.testTag("kl-mesh-section-intro")) {
                Text(MeshCopy.TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(MeshCopy.TAGLINE, color = KeylineColors.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                listOf(MeshCopy.STEP_1, MeshCopy.STEP_2, MeshCopy.STEP_3).forEachIndexed { i, s ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(KeylineColors.Accent), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(s, color = KeylineColors.Text, fontSize = 14.sp)
                    }
                }
            }
        }
        item {
            MeshCard(Modifier.clickable { picking = true }.testTag("kl-mesh-country")) {
                Text("2 · Your country", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(country?.name ?: "Choose your country", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(country?.let { MeshRegions.summary(it) } ?: "Tap to pick. KeyLine shows the right radio band.",
                    color = if (country != null && country.regions.isEmpty()) KeylineColors.Amber else KeylineColors.Accent, fontSize = 14.sp,
                    modifier = Modifier.testTag("kl-mesh-band"))
                Spacer(Modifier.height(6.dp))
                Text(MeshCopy.LOCAL_RULES, color = KeylineColors.Muted, fontSize = 12.sp)
            }
        }
        item {
            MeshCard {
                Text("3 · Get a radio", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                MeshButton("Shop", "kl-mesh-shop", primary = true, onClick = openStore)
            }
        }
        item {
            MeshCard {
                Text(MeshCopy.PUBLIC_CHANNEL_WARNING, color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.testTag("kl-mesh-warning"))
                Spacer(Modifier.height(8.dp))
                Text(MeshCopy.TRADEMARK, color = KeylineColors.Dim, fontSize = 11.sp, modifier = Modifier.testTag("kl-mesh-trademark"))
            }
        }
        }
    }
}

@Composable
private fun MeshCountryPicker(onPick: (MeshCountry) -> Unit, onClose: () -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().testTag("kl-mesh-picker")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Choose your country", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClose) { Text("Close", color = KeylineColors.Accent) }
        }
        KeylineSearchBar(q) { q = it }
        val list = MeshRegions.countries.filter { q.isBlank() || it.name.contains(q.trim(), ignoreCase = true) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.iso }) { c ->
                Column(Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 18.dp, vertical = 12.dp).testTag("kl-mesh-pick-${c.iso}")) {
                    Text(c.name, color = KeylineColors.Text, fontSize = 16.sp)
                    Text(MeshRegions.summary(c), color = KeylineColors.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun MeshCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp)).then(modifier).padding(16.dp), content = content)

@Composable
private fun MeshButton(label: String, tag: String, primary: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape)
        .background(if (primary) KeylineColors.Accent else KeylineColors.SurfaceHigh)
        .clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(label, color = if (primary) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }

/** Wires the browser opener for the real app (kept here so callers don't need the Context plumbing). */
@Composable
fun MeshNetworkScreenForApp(initialCountry: String? = null) {
    val ctx = LocalContext.current
    MeshNetworkScreen(
        openUrl = { pc.android.net.AffiliateLinks.openInCustomTab(ctx, it) },
        openStore = { pc.android.net.AffiliateLinks.openInSystemBrowser(ctx, MeshLinks.MESH_STORE_URL) },
        initialCountry = initialCountry,
        meshChatContent = { onBack -> pc.android.mesh.MeshChatScreenForApp(onBack = onBack) },
    )
}
