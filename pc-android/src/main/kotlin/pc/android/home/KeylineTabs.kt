package pc.android.home

import androidx.compose.foundation.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.activity.compose.BackHandler
import pc.android.R
import pc.android.ui.QrCode
import pc.links.KeylineLink
import pc.pstn.MockNumberDirectoryProvider
import pc.pstn.NumberDirectoryProvider
import pc.pstn.GlobalCoverage
import pc.pstn.CityCode
import pc.pstn.NumberOrderBook
import pc.android.port.*
import pc.android.net.AffiliateLinks
import pc.android.net.TSatelliteSetup
import pc.android.net.MayaTravelEsim

// ---------------- Numbers ----------------

internal enum class NumbersPage { HOME, SATELLITE, PARTNERS, DID_YOU_BUY, INSTALL_ESIM, ADD_SAVED }

/** System back (button, gesture, predictive back) inside Numbers: every sub-page goes to Numbers home; home itself is not handled here. */
internal fun numbersBackTarget(page: NumbersPage): NumbersPage? = if (page == NumbersPage.HOME) null else NumbersPage.HOME

/** Numbers tab: affiliate partner cards. Keyline does not sell numbers. */
@Composable
fun NumbersTab(provider: NumberDirectoryProvider = MockNumberDirectoryProvider(), initialPage: String = "home", initialCountry: String? = null, initialQuery: String = "",
               orderStore: NumberOrderStore? = null, pickerRequest: Int = 0, sellsTelecom: Boolean = false,
               initialAddPartnerId: String? = null) {
    val ctx = LocalContext.current
    val store = orderStore ?: remember { NumberOrderStore.forContext(ctx) }
    val catalog = remember { AffiliateLinks.catalog(ctx) }
    var book by remember { mutableStateOf(store.load()) }
    fun resolvePage(raw: String): NumbersPage {
        val requested = runCatching { NumbersPage.valueOf(raw.uppercase()) }.getOrDefault(NumbersPage.HOME)
        return if (requested == NumbersPage.HOME || requested == NumbersPage.SATELLITE || requested == NumbersPage.PARTNERS || requested == NumbersPage.DID_YOU_BUY || requested == NumbersPage.INSTALL_ESIM || requested == NumbersPage.ADD_SAVED) requested else NumbersPage.PARTNERS
    }
    var page by rememberSaveable { mutableStateOf(resolvePage(initialPage)) }
    var addPartnerId by rememberSaveable { mutableStateOf(initialAddPartnerId) }
    var esimContinueToAdd by rememberSaveable { mutableStateOf(initialPage.equals("install_esim", ignoreCase = true) && !initialAddPartnerId.isNullOrBlank()) }
    val openPartners: () -> Unit = { page = NumbersPage.PARTNERS }
    LaunchedEffect(pickerRequest) { if (pickerRequest > 0) openPartners() }
    BackHandler(enabled = numbersBackTarget(page) != null) {
        if (page == NumbersPage.ADD_SAVED || page == NumbersPage.DID_YOU_BUY) addPartnerId = null
        page = numbersBackTarget(page) ?: NumbersPage.HOME
    }
    // sellsTelecom is ignored in the customer app (legacy plan UI is not compiled in).
    when (page) {
        NumbersPage.PARTNERS -> GetANumberScreen(
            onBack = { page = NumbersPage.HOME },
            onReturnedFromPartner = { p -> addPartnerId = p.id; page = NumbersPage.DID_YOU_BUY },
            catalog = catalog,
            initialAddPartnerId = null,
        )
        NumbersPage.DID_YOU_BUY -> {
            val partner = catalog.partner(addPartnerId ?: "")
            DidYouBuyScreen(
                partner = partner,
                onYes = { esimContinueToAdd = EsimInstallGuide.sellsPhoneNumber(addPartnerId); page = NumbersPage.INSTALL_ESIM },
                onNotYet = { addPartnerId = null; page = NumbersPage.HOME },
                onBack = { page = NumbersPage.PARTNERS },
            )
        }
        NumbersPage.INSTALL_ESIM -> {
            val partner = catalog.partner(addPartnerId ?: "")
            InstallEsimGuideScreen(
                partner = partner,
                onContinue = { page = if (esimContinueToAdd && EsimInstallGuide.sellsPhoneNumber(partner?.id)) NumbersPage.ADD_SAVED else NumbersPage.HOME },
                onBack = { page = NumbersPage.HOME },
            )
        }
        NumbersPage.ADD_SAVED -> {
            val partner = catalog.partner(addPartnerId ?: "")
            if (partner == null) page = NumbersPage.PARTNERS else AddYourNewNumberScreen(
                partner = partner,
                disclosure = catalog.disclosure,
                onSave = { number, label ->
                    book.recordPartner(number, partner.id, partner.name, System.currentTimeMillis() / 1000, label)
                    store.save(book); book = NumberOrderBook(book.orders)
                    addPartnerId = null; page = NumbersPage.HOME
                },
                onSkip = { addPartnerId = null; page = NumbersPage.HOME },
            )
        }
        NumbersPage.SATELLITE -> TSatelliteSetupScreen(onBack = { page = NumbersPage.HOME })
        NumbersPage.HOME -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-numbers-tab"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("A regular phone number is optional. KeyLine-to-KeyLine calls never need one.", color = KeylineColors.Muted)
            Text(PARTNER_NUMBERS_LINE, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag("kl-coverage-label"))
            AddNumberButton(hasNumbers = book.held.isNotEmpty(), onClick = openPartners)
            NumberOrdersCard(book.held, onBurn = { id -> if (book.burn(id)) { store.save(book); book = NumberOrderBook(book.orders) } }, onAdd = openPartners, onHelpInstall = { o -> addPartnerId = o.partnerId; esimContinueToAdd = false; page = NumbersPage.INSTALL_ESIM })
            BigCard(KeylineIcons.Globe, "T-Satellite eSIM", TSatelliteSetup.HEADLINE, "Set up", "kl-numbers-satellite") { page = NumbersPage.SATELLITE }
        }
    }
}

@Composable
fun NotPrivateBanner() = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Red.copy(alpha = 0.12f))
    .border(1.dp, KeylineColors.Red.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(14.dp).testTag("kl-numbers-banner"), verticalAlignment = Alignment.Top) {
    Icon(Icons.Default.Warning, null, tint = KeylineColors.Red); Spacer(Modifier.width(10.dp))
    Column {
        Text("NOT PRIVATE — PSTN calls are not end-to-end encrypted", color = KeylineColors.Red, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text("Calls and texts to normal phone numbers go through the phone network. Carriers can see and log them.", color = KeylineColors.Text, fontSize = 13.sp)
    }
}

@Composable
private fun BigCard(icon: ImageVector, title: String, line: String, pill: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
        .clickable(onClick = onClick).padding(18.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = KeylineColors.Accent) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f, fill = false)); Spacer(Modifier.width(8.dp)); RecommendedPill(pill, KeylineColors.Amber) }
            Text(line, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Dim)
    }
}

@Composable
fun PortInPreview(onBack: () -> Unit) = PortYourNumberScreen(onBack = onBack)

@Composable
fun PortYourNumberScreen(onBack: () -> Unit, store: MemoryPortStore? = null) {
    val portStore = store ?: remember { MemoryPortStore() }
    var stage by remember { mutableStateOf(PortStage.FORM) }
    var phone by remember { mutableStateOf("") }
    var carrier by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var loa by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(mapOf<String, String>()) }
    var record by remember { mutableStateOf<PortRecord?>(null) }
    fun draft() = PortDraft(phone, carrier, account, pin, name, address, loa)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-port-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Move a number", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
        NotPrivateBanner()
        if (stage != PortStage.CONFIRMATION) {
            Text("Usually 1 to 10 business days after a carrier connection is configured. Keep your current number active until the switch completes.", color = KeylineColors.Muted, fontSize = 13.sp)
            SectionCard("Steps", Icons.Default.Info) {
                PORT_TIMELINE.forEach { step ->
                    Column(Modifier.padding(top = 8.dp).testTag("kl-port-step-${step.id}")) {
                        Text(step.title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(step.detail, color = KeylineColors.Muted, fontSize = 13.sp)
                    }
                }
            }
        }
        if (stage == PortStage.FORM || stage == PortStage.REVIEW) {
            PortField("Existing number", phone, { phone = it }, "kl-port-phone", "e.g. +1 415 555 2671", errors["phoneNumber"])
            PortField("Current carrier", carrier, { carrier = it }, "kl-port-carrier", "The company that has the number now", errors["losingCarrier"])
            PortField("Account number", account, { account = it }, "kl-port-account", "From your carrier account or bill", errors["accountNumber"])
            PortField("Port-out PIN", pin, { pin = it }, "kl-port-pin", "4 to 15 digits from your carrier", errors["portOutPin"])
            PortField("Authorized name", name, { name = it }, "kl-port-name", "Name on the carrier account", errors["authorizedName"])
            PortField("Service address", address, { address = it }, "kl-port-address", "Address on the carrier account", errors["serviceAddress"])
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface).clickable { loa = !loa }.padding(12.dp).testTag("kl-port-loa"),
                verticalAlignment = Alignment.Top) {
                Checkbox(loa, { loa = it }, colors = CheckboxDefaults.colors(checkedColor = KeylineColors.Accent, checkmarkColor = KeylineColors.AccentInk), modifier = Modifier.testTag("kl-port-loa-box"))
                Column(Modifier.padding(start = 6.dp)) {
                    Text("I accept the letter of authorization", color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(LOA_STATEMENT, color = KeylineColors.Muted, fontSize = 12.sp)
                    errors["loaAccepted"]?.let { Text(it, color = KeylineColors.Red, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
        }
        if (stage == PortStage.FORM && errors.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Red.copy(alpha = 0.12f)).padding(10.dp).testTag("kl-port-errors")) {
                errors.forEach { (k, v) -> Text(v, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-port-error-$k")) }
            }
        }
        if (stage == PortStage.FORM) {
            Button({ val (ok, err) = validatePortDraft(draft()); errors = err; if (ok != null) stage = PortStage.REVIEW },
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-port-review"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) { Text("Review request", fontWeight = FontWeight.Bold) }
        }
        if (stage == PortStage.REVIEW) {
            Button({
                val (rec, err) = submitPort(draft(), portStore); errors = err; if (rec != null) { record = rec; stage = PortStage.CONFIRMATION }
            }, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-port-submit"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) { Text("Submit port request", fontWeight = FontWeight.Bold) }
            TextButton({ stage = PortStage.FORM }, modifier = Modifier.fillMaxWidth().testTag("kl-port-edit")) { Text("Edit details", color = KeylineColors.Muted) }
        }
        record?.let { rec ->
            if (stage == PortStage.CONFIRMATION) {
                Text("Request saved", color = KeylineColors.Accent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Reference", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(rec.reference, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.testTag("kl-port-reference"))
                Text("${rec.displayNumber} · ${rec.losingCarrier}", color = KeylineColors.Muted, fontSize = 14.sp)
                rec.nextSteps.forEach { Text("• $it", color = KeylineColors.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
                Button(onBack, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-port-done"), shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) { Text("Done", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun PortField(label: String, value: String, onValue: (String) -> Unit, tag: String, hint: String, error: String?) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp, start = 4.dp))
        BasicTextField(value, onValue, singleLine = true, textStyle = LocalTextStyle.current.copy(color = KeylineColors.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(KeylineColors.Accent),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh).padding(horizontal = 14.dp, vertical = 14.dp).testTag(tag),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, color = KeylineColors.Dim, fontSize = 15.sp); inner() } })
        if (error != null) Text(error, color = KeylineColors.Red, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, start = 4.dp).testTag("kl-port-error-$tag"))
    }
}

// ---------------- Settings ----------------

data class SettingsUi(val displayName: String, val handle: String, val plusStatus: String?, val notif: NotifChoice,
                      val relaysSummary: String, val version: String = "KeyLine 1.0.2", val showPreviews: Boolean = false,
                      val permanentLink: Boolean = false, val extraSecurityTor: Boolean = false,
                      /** 2.2.6: honest Tor status under Extra security: Tor (pc.security.TorRouteStatus.line); null = off. */
                      val extraTorStatus: String? = null,
                      /** 2.2.6: Settings hide-my-IP relay toggle. Off by default; maps to webrtcPolicyRelay. */
                      val hideIpRelay: Boolean = false,
                      /** App versionName (BuildConfig / PcBranding.VERSION_NAME). Profile shows it under the name. */
                      val versionName: String = "",
                      /** 2.2.12: build number (versionCode) shown after the version in Settings; empty hides it. */
                      val build: String = "",
                      /** Off / Every open / Once a day. Off by default. */
                      val bioUnlock: BioUnlockChoice = BioUnlockChoice.OFF,
                      /** False when the phone has no biometric or screen lock enrolled. */
                      val canUseSystemAuth: Boolean = true)

const val PERMANENT_LINK_OFF = "Off. A link anyone can use many times to ask to connect. One-time invites are more private."
const val PERMANENT_LINK_ON = "On. Anyone with this link can ask to connect, many times. Tap to copy. One-time invites are more private."

// Keyline 1.1.0 : Tor is opt-in. Copy pending Legal review (14.1).
const val EXTRA_TOR_TITLE = "Extra security: Tor"
/** Keyline 1.1.0 (11:31): "Your privacy" info sheet, opened from (i) on the Extra security row. Strings: Legal review. Names no VPN provider. */
const val YOUR_PRIVACY_TITLE = "Your privacy"
const val YOUR_PRIVACY_INFO_DESC = "About your privacy"
val YOUR_PRIVACY_LINES = listOf(
    // Legal 14.1: "always" dropped: a WebRTC call can run without the end-to-end layer (old System WebView, or the other
    // side's app can't do it; the user is warned "call not encrypted" and may continue). See NOTES.
    "Chats and private groups are end-to-end encrypted. Public groups are not: their relay servers can read posts. Calls are encrypted too, and KeyLine tells you whenever the extra layer is off.",
    "Without Tor or a VPN, the servers and relays KeyLine uses can see your IP address. If you use Faster call, the person you call can see it too.",
    "A trusted VPN hides your IP address for every app on your phone, with full call quality (recommended). The VPN company can see your IP address.",
    "No VPN? Turn on Extra security: Tor to hide your IP address in KeyLine for free. It uses more battery, and calls may sound slightly worse.",
    "If only one of you has Tor on, calls still connect, encrypted, through a relay that can see your IP address.",
)
const val YOUR_PRIVACY_CLOSE = "Got it"

/** Same bottom-sheet layout as [NeedKeylineNumberSheet] (scrim + Surface sheet + handle), in a full-width dialog so it can open from a row. */
@Composable
fun YourPrivacySheet(onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) { YourPrivacySheetContent(onDismiss) }
}

@Composable
fun YourPrivacySheetContent(onDismiss: () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-privacy-info-scrim"))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
                .navigationBarsPadding().padding(22.dp).testTag("kl-privacy-info-sheet"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline).align(Alignment.CenterHorizontally))
                Text(YOUR_PRIVACY_TITLE, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.testTag("kl-privacy-info-title"))
                YOUR_PRIVACY_LINES.forEachIndexed { i, line -> Text("• $line", color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-privacy-info-$i")) }
                TextButton(onDismiss, Modifier.align(Alignment.End).testTag("kl-privacy-info-close")) { Text(YOUR_PRIVACY_CLOSE, color = KeylineColors.Accent) }
            }
        }
}

/** 2.2.6: Legal subtitle, plus the live status line while Tor is on (so "on" never hides a Tor that isn't connected). */
fun extraTorSub(ui: SettingsUi): String =
    if (ui.extraSecurityTor && ui.extraTorStatus != null) EXTRA_TOR_SUB + "\n" + ui.extraTorStatus else EXTRA_TOR_SUB

const val EXTRA_TOR_SUB = "Sends KeyLine messages and calls through Tor to hide your IP address. If the person you call has it off, calls use an encrypted relay instead. Video calls never use Tor. Uses more battery, and calls may sound slightly worse."

// Off for 1.0.5 until panic wipe is proven on a real Android runtime.
// Keep in sync with chat.simplex.common.views.keyline.KeylinePrivacyFlags.SHOW_PANIC_WIPE_PIN.
private const val SHOW_PANIC_WIPE_PIN = false

const val RESTORE_ROW_TITLE = "Restore"
const val RESTORE_ROW_SUB = "Already have KeyLine? Open a backup file or transfer from your old phone"

class SettingsActions(
    val onProfile: () -> Unit = {}, val onPlus: () -> Unit = {}, val onNotifications: () -> Unit = {},
    val onNetwork: () -> Unit = {}, val onSatellite: () -> Unit = {}, val onPrivacy: () -> Unit = {}, val onAppearance: () -> Unit = {},
    val onAbout: () -> Unit = {}, val onLegal: () -> Unit = {}, val onDonate: () -> Unit = {},
    val onTransfer: () -> Unit = {}, val onBackup: () -> Unit = {}, val onRestore: () -> Unit = {}, val onShowPreviews: (Boolean) -> Unit = {},
    val onAplusSocial: (() -> Unit)? = null,
    val onPanicWipe: () -> Unit = {},
    val onDisappearingMessages: () -> Unit = {},
    /** 1.1.0: opt-in permanent (reusable) contact link, off by default. Null hides the row. */
    val onPermanentLink: ((Boolean) -> Unit)? = null,
    val onCopyPermanentLink: () -> Unit = {},
    val onExtraSecurityTor: (Boolean) -> Unit = {},
    val onGetConnected: () -> Unit = {},
    /** 2.1: Settings → Chat data (run/stop chats, export, import, delete). */
    val onChatData: () -> Unit = {},
    /** 2.2.6: hide-my-IP relay toggle (webrtcPolicyRelay). */
    val onHideIpRelay: (Boolean) -> Unit = {},
    /** When true, the first-use VPN prompt is shown over Settings (host owns persistence). */
    val showHideIpPrompt: Boolean = false,
    val onHideIpPromptRelay: () -> Unit = {},
    val onHideIpPromptUseVpn: () -> Unit = {},
    /** Manual "Check for updates" (under Version, below the profile card). Fetches latest.json once per tap; null = no in-app fetch, the row opens releases/latest. */
    val updateFetcher: LatestJsonFetcher? = null,
    /** Opens [KeylineUpdate.RELEASES_URL] in the browser (Download button, or the row when [updateFetcher] is null). */
    val onOpenReleases: () -> Unit = {},
    /** Biometric unlock three-way choice (SYSTEM lock). Off goes through the confirm dialog in the tab first. */
    val onBioUnlock: (BioUnlockChoice) -> Unit = {},
    /** 2.2.12: "Send feedback", the last row in Settings. Null hides the row. */
    val onSendFeedback: (() -> Unit)? = null,
    /** Options moved out of the removed "All settings" screen (SimpleX SettingsView). Same screens and behavior as before. */
    val onCallSettings: () -> Unit = {},
    val onMigrateFrom: () -> Unit = {},
    val onDeveloperTools: () -> Unit = {},
    val onShutdown: () -> Unit = {},
)

/** 2.2.12: WhatsApp-style Settings: a short menu, each topic on its own page. */
enum class SettingsPage(val title: String, val sub: String, val tag: String) {
    PRIVACY("Privacy & security", "App lock, contact link", "kl-set-page-privacy"),
    NOTIFICATIONS("Notifications", "Previews, Instant mode", "kl-set-page-notifications"),
    NETWORK("Network", "Tor, relays, satellite", "kl-set-page-network"),
    CHATS("Chats", "Disappearing messages", "kl-set-page-chats"),
    APPEARANCE("Appearance", "Theme", "kl-set-page-appearance"),
    BACKUP("Backup & transfer", "Back up, restore, move phones", "kl-set-page-backup"),
    HELP("Help & about", "About, legal, feedback", "kl-set-page-help"),
}

private fun SettingsPage.icon(): ImageVector = when (this) {
    SettingsPage.PRIVACY -> KeylineIcons.Shield
    SettingsPage.NOTIFICATIONS -> Icons.Default.Notifications
    SettingsPage.NETWORK -> KeylineIcons.Relay
    SettingsPage.CHATS -> KeylineIcons.Chat
    SettingsPage.APPEARANCE -> Icons.Default.Face
    SettingsPage.BACKUP -> Icons.Default.Lock
    SettingsPage.HELP -> Icons.Default.Info
}

/**
 * [paged] true (the app): profile, Version, Check for updates, then one row per topic; each topic opens its own page
 * with Back to the menu. [paged] false: every row on one page, in the same order (used by the screen tests).
 */
@Composable
fun KeylineSettingsTab(ui: SettingsUi, a: SettingsActions, paged: Boolean = false, initialPage: SettingsPage? = null) {
    var page by rememberSaveable { mutableStateOf(initialPage) }
    if (paged && page != null) BackHandler { page = null }
    fun show(p: SettingsPage) = !paged || page == p
    val flat = !paged
    val menu = paged && page == null
    var privacyInfo by rememberSaveable { mutableStateOf(false) }
    var confirmBioOff by rememberSaveable { mutableStateOf(false) }
    var confirmBioNoCred by rememberSaveable { mutableStateOf(false) }
    var showBioChoices by rememberSaveable { mutableStateOf(false) }
    var phoneLinkOpen by rememberSaveable { mutableStateOf(false) } // Phone Link (-Pkeyline.phonelink=true)
    var bridgesOpen by rememberSaveable { mutableStateOf(false) } // Bridges (-Pkeyline.bridges, default on)
    if (privacyInfo) YourPrivacySheet(onDismiss = { privacyInfo = false })
    if (a.showHideIpPrompt) HideIpVpnPrompt(ui.version, a.onHideIpPromptRelay, a.onHideIpPromptUseVpn)
    // 2.2.6: manual update check. Runs only from a tap on the row; never on open, never in the background.
    var update by remember { mutableStateOf<KeylineUpdate.State>(KeylineUpdate.State.Idle) }
    var updateJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val updateScope = rememberCoroutineScope()
    UpdateCheckDialog(update,
        onDownload = { update = KeylineUpdate.State.Idle; a.onOpenReleases() },
        onDismiss = { updateJob?.cancel(); updateJob = null; update = KeylineUpdate.State.Idle })
    val checkForUpdates: () -> Unit = {
        val f = a.updateFetcher
        if (f == null) a.onOpenReleases()
        else if (update !is KeylineUpdate.State.Checking) {
            update = KeylineUpdate.State.Checking
            updateJob = updateScope.launch { update = KeylineUpdate.check(ui.version, f) }
        }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp).testTag("kl-settings-tab"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 2.2.12 order: profile, then the settings people use most (privacy, notifications, network), then chats, look,
        // backup & data, and help & about last (with the version line). Same rows, same styling.
        val open = page
        if (paged && open != null) {
            Row(Modifier.fillMaxWidth().testTag("kl-set-page-header"), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ page = null }, Modifier.testTag("kl-set-page-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
                Text(open.title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
        }
        if (flat || menu) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).clickable(onClick = a.onProfile).padding(16.dp).testTag("kl-set-profile"), verticalAlignment = Alignment.CenterVertically) {
            Avatar(ui.displayName, null, 56.dp, ring = true); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(ui.displayName, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(ui.handle, color = KeylineColors.Muted, fontSize = 14.sp)
            }
            Icon(KeylineIcons.Qr, "My QR", tint = KeylineColors.Accent)
        }
        // Permanent contact link stays on Settings: Profile can create, copy and share the forever link,
        // but this switch is the only KeyLine control that turns it off / deletes it.
        // 2.2.12: Version and Check for updates sit just above Privacy & security (Check for updates opens the releases page in the browser)
        if (flat || menu) Group {
            SettingRow(Icons.Default.Info, "Version", if (ui.build.isNotEmpty()) "${ui.version} (${ui.build})" else ui.version, "kl-set-version")
            SettingRow(Icons.Default.Refresh, UpdateCopy.ROW_TITLE, null, UpdateCopy.ROW_TAG, onClick = checkForUpdates)
        }
        if (menu) Group {
            SettingsPage.entries.forEach { p -> SettingRow(p.icon(), p.title, p.sub, p.tag, onClick = { page = p }) }
        }
        if (show(SettingsPage.PRIVACY)) {
        if (flat) SectionHeader("Privacy & security")
        Group {
            BioUnlockChoiceRow(ui, onOpen = { showBioChoices = true })
            SettingRow(KeylineIcons.Shield, "Privacy & security", "App lock, screen protection, delivery receipts", "kl-set-privacy", onClick = a.onPrivacy)
            // Opt-in reusable contact link, off by default; one-time invites stay the default way to connect.
            a.onPermanentLink?.let { toggle ->
                SettingRow(KeylineIcons.Copy, "Permanent contact link",
                    if (ui.permanentLink) PERMANENT_LINK_ON else PERMANENT_LINK_OFF, "kl-set-permanent-link",
                    onClick = if (ui.permanentLink) a.onCopyPermanentLink else null, subMaxLines = 3,
                    trailing = { Switch(ui.permanentLink, { toggle(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent),
                        modifier = Modifier.testTag("kl-permanent-link-switch")) })
            }
            // Panic wipe PIN Settings row is behind KeylinePrivacyFlags.SHOW_PANIC_WIPE_PIN (keep in sync).
            if (SHOW_PANIC_WIPE_PIN) {
              SettingRow(Icons.Default.Delete, "Panic wipe PIN", "A second PIN that erases your chats, keys and files on this device.", "kl-set-panic-wipe", onClick = a.onPanicWipe)
            }
        }
        }
        if (show(SettingsPage.NOTIFICATIONS)) {
        if (flat) SectionHeader("Notifications")
        Group {
            SettingRow(Icons.Default.Notifications, "Show notification previews", "When off, the lock screen only shows New message or Incoming call", "kl-set-previews",
                trailing = { Switch(ui.showPreviews, { a.onShowPreviews(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent), modifier = Modifier.testTag("kl-previews-switch")) })
            SettingRow(KeylineIcons.Battery, "Notifications (Advanced)", ui.notif.title, "kl-set-notifications", onClick = a.onNotifications)
            // Was in All settings: call options, default ringtone and message sound.
            SettingRow(Icons.Default.Phone, "Calls", "Ringtone, message sound and call options", "kl-set-calls", onClick = a.onCallSettings)
        }
        }
        if (show(SettingsPage.NETWORK)) {
        if (flat) SectionHeader("Network & Tor")
        Group {
            // 2.2.11: the whole row toggles (like the hide-my-IP row below), not only the small switch
            SettingRow(KeylineIcons.Shield, EXTRA_TOR_TITLE, extraTorSub(ui), "kl-set-extra-tor", onClick = { a.onExtraSecurityTor(!ui.extraSecurityTor) }, subMaxLines = 10, // Legal 14.1 subtitle is 3 sentences: never truncate
                trailing = { Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ privacyInfo = true }, Modifier.testTag("kl-extra-tor-info")) { Icon(Icons.Default.Info, YOUR_PRIVACY_INFO_DESC, tint = KeylineColors.Muted) }
                    Switch(ui.extraSecurityTor, { a.onExtraSecurityTor(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent), modifier = Modifier.testTag("kl-extra-tor-switch")) } })
            // Placement only: hide-my-IP relay toggle stays directly below Extra security: Tor. Logic unchanged.
            HideIpRelayRow(ui.hideIpRelay, a.onHideIpRelay)
        }
        HideIpRecommendFooter()
        Group {
            SettingRow(KeylineIcons.Globe, GetConnectedCopy.TITLE, GetConnectedCopy.SETTINGS_SUB, "kl-set-get-connected", onClick = a.onGetConnected)
            SettingRow(KeylineIcons.Relay, "Network & Relays (Advanced)", ui.relaysSummary, "kl-set-network", onClick = a.onNetwork)
            SettingRow(KeylineIcons.Globe, "T-Satellite eSIM", "Set up Starlink Direct-to-Cell backup and return to KeyLine.", "kl-set-satellite", onClick = a.onSatellite)
        }
        if (pc.android.phonelinkentry.PhoneLinkEntry.AVAILABLE) {
            Group {
                SettingRow(Icons.Default.Phone, pc.android.phonelinkentry.PhoneLinkEntry.ROW_TITLE, pc.android.phonelinkentry.PhoneLinkEntry.ROW_SUB, "kl-set-phone-link", onClick = { phoneLinkOpen = true })
            }
        }
        }
        if (show(SettingsPage.CHATS)) {
        if (flat) SectionHeader("Chats & media")
        Group {
            SettingRow(Icons.Default.DateRange, "Disappearing messages", "Allow disappearing messages only if your contact allows them.", "kl-set-disappearing", onClick = a.onDisappearingMessages, subMaxLines = 3)
        }
        }
        if (show(SettingsPage.APPEARANCE)) {
        if (flat) SectionHeader("Appearance")
        Group {
            SettingRow(Icons.Default.Face, "Appearance", "Dark (obsidian)", "kl-set-appearance", onClick = a.onAppearance)
        }
        // 2.2.4: A+ Social moved to the More tab (Social, immediately right of Gear). No settings row.
        if (KeylineTeamApps.showSecureKeyboard()) SecureKeyboardCard() // hidden in 2.0.2 until the keyboard has its own page
        }
        if (show(SettingsPage.BACKUP)) {
        if (flat) SectionHeader("Backup & data")
        Group {
            SettingRow(Icons.Default.Lock, "Back up my account", "Save an encrypted copy of your account", "kl-set-backup", onClick = a.onBackup)
            SettingRow(Icons.Default.Phone, "Transfer from old phone", "Move your KeyLine account from another device", "kl-set-transfer", onClick = a.onTransfer)
            // Was in All settings: this phone sends the account to a new phone (asks to unlock first when App lock is on).
            SettingRow(Icons.Default.Share, "Move to a new phone", "Send your account from this phone to a new one", "kl-set-migrate-from", onClick = a.onMigrateFrom, subMaxLines = 3)
            SettingRow(Icons.Default.Lock, RESTORE_ROW_TITLE, RESTORE_ROW_SUB, "kl-set-restore", onClick = a.onRestore)
            SettingRow(KeylineIcons.Chat, "Chat data", "Turn chats on or off, export, import or delete your chats", "kl-set-chat-data", onClick = a.onChatData, subMaxLines = 3)
        }
        }
        if (show(SettingsPage.HELP)) {
        if (flat) SectionHeader("Help & about")
        Group {
            // Keyline 2.0 (Legal): support row copy stays "Support" / voluntary; only when this flavor has addresses (foss), never on google/Play.
            if (pc.support.Donations.available) {
                SettingRow(Icons.Default.Favorite, pc.support.Donations.TITLE, "Voluntary BTC or XMR support", "kl-set-donate", onClick = a.onDonate)
            }
            SettingRow(Icons.Default.Info, "About KeyLine", null, "kl-set-about", onClick = a.onAbout)
            SettingRow(Icons.Default.List, "Legal & open-source credits", "Licenses and attributions", "kl-set-legal", onClick = a.onLegal)
            // Was in All settings (under the version screen).
            SettingRow(Icons.Default.Build, "Developer tools", null, "kl-set-developer", onClick = a.onDeveloperTools)
            // Was in All settings. Asks to confirm first, same as before.
            SettingRow(Icons.Default.Close, "Shut down KeyLine", "Stops notifications until you open KeyLine again", "kl-set-shutdown", onClick = a.onShutdown, subMaxLines = 3)
        }
        // 2.2.12: Send feedback is the very last item in Settings
        a.onSendFeedback?.let { open ->
            Group {
                SettingRow(Icons.Default.Email, "Send feedback", null, "kl-set-feedback", onClick = open)
            }
        }
        }
        Spacer(Modifier.height(16.dp))
    }
    if (showBioChoices) BioUnlockChoiceDialog(
        current = ui.bioUnlock,
        onPick = { c ->
            showBioChoices = false
            when {
                c == ui.bioUnlock -> {}
                c == BioUnlockChoice.OFF -> confirmBioOff = true
                ui.bioUnlock == BioUnlockChoice.OFF && !ui.canUseSystemAuth -> confirmBioNoCred = true
                else -> a.onBioUnlock(c)
            }
        },
        onDismiss = { showBioChoices = false },
    )
    if (confirmBioOff) BioUnlockOffConfirmDialog(
        onTurnOff = { confirmBioOff = false; a.onBioUnlock(BioUnlockChoice.OFF) },
        onKeepOn = { confirmBioOff = false },
    )
    if (confirmBioNoCred) BioUnlockNoCredentialDialog(onOk = { confirmBioNoCred = false })
    if (phoneLinkOpen) pc.android.phonelinkentry.PhoneLinkEntry.Host(onBack = { phoneLinkOpen = false })
    if (bridgesOpen) pc.android.bridgesentry.BridgesEntry.Host(onBack = { bridgesOpen = false })
    }
}


@Composable
private fun BioUnlockChoiceRow(ui: SettingsUi, onOpen: () -> Unit) {
    SettingRow(
        Icons.Default.Lock,
        BioUnlockCopy.TOGGLE_LABEL,
        BioUnlockCopy.subtitle(ui.bioUnlock),
        BioUnlockCopy.ROW_TAG,
        onClick = onOpen,
        trailing = {
            Text(
                ui.bioUnlock.label,
                color = KeylineColors.Muted,
                fontSize = 14.sp,
                modifier = Modifier.testTag(BioUnlockCopy.VALUE_TAG),
            )
        },
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).padding(vertical = 4.dp), content = content)

@Composable
fun SettingRow(icon: ImageVector, title: String, sub: String?, tag: String, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, subMaxLines: Int = Int.MAX_VALUE) =
    SettingRow(icon = icon, painter = null, title = title, sub = sub, tag = tag, onClick = onClick, trailing = trailing, subMaxLines = subMaxLines)

@Composable
fun SettingRow(
    icon: ImageVector? = null,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    title: String,
    sub: String?,
    tag: String,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    iconContentDescription: String? = null,
    // 2.2.5: ignored. Subtitles wrap in full so 360dp / 1.3x font cannot cut a sentence.
    @Suppress("UNUSED_PARAMETER")
    subMaxLines: Int = Int.MAX_VALUE,
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.Top) {
        if (painter != null) {
            Image(painter, iconContentDescription, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
        } else {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                Icon(icon ?: Icons.Default.Info, null, tint = KeylineColors.Accent, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = KeylineColors.Text, fontSize = 16.sp)
            sub?.let { Text(it, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("$tag-sub")) }
        }
        if (trailing != null) trailing() else if (onClick != null) Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Dim, modifier = Modifier.testTag("$tag-chevron"))
    }
}

/** Settings sub-screen title: wraps in the remaining width beside the back button. */
@Composable
fun SettingsBackTitle(title: String, onBack: () -> Unit, backTag: String? = null, titleSize: androidx.compose.ui.unit.TextUnit = 22.sp) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, modifier = if (backTag != null) Modifier.testTag(backTag) else Modifier) {
            Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text)
        }
        Text(title, fontSize = titleSize, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.weight(1f))
    }
}

/** What Android currently allows for Keyline's notifications (read by the app; null in previews). */
/** Keyline 1.1.0: [fullScreenCallsAllowed] = Android 14+ NotificationManager.canUseFullScreenIntent() (true below 14). */
data class NotifDeliveryStatus(val notificationsAllowed: Boolean, val batteryUnrestricted: Boolean, val fullScreenCallsAllowed: Boolean = true)

const val NOTIF_BLOCKED_LINE = "Notifications are turned off for KeyLine in Android settings, so nothing can show."
const val NOTIF_BLOCKED_BUTTON = "Allow notifications"
const val NOTIF_BATTERY_LINE = "Battery is not set to Unrestricted, so Android may stop KeyLine in the background."
const val NOTIF_BATTERY_BUTTON = "Set battery to Unrestricted"
const val NOTIF_ALL_OK_LINE = "Notifications are allowed and battery is Unrestricted."
// Keyline 1.1.0 (Legal review): Android 14+ can switch off full-screen call alerts per app.
// 2.1 (owner): plain wording; Android's own name for this is "full-screen notifications".
const val NOTIF_FULLSCREEN_LINE = "Incoming calls can't ring on your lock screen yet. They only show as a small notification."
const val NOTIF_FULLSCREEN_BUTTON = "Let calls ring"

/**
 * Keyline 2.0 : one-tap fix on home when Instant or Battery saver can't work. SimplexService does not start
 * without POST_NOTIFICATIONS, and Android may stop an app whose battery is not Unrestricted; the setup prompt is asked once.
 * Notifications first (nothing can show without them), then battery. Null = nothing to fix (or notifications are Off).
 */
enum class HomeDeliveryFix { NOTIFICATIONS, BATTERY, FULL_SCREEN }
fun homeDeliveryFix(choice: NotifChoice, status: NotifDeliveryStatus): HomeDeliveryFix? = when {
    choice == NotifChoice.OFF -> null
    !status.notificationsAllowed -> HomeDeliveryFix.NOTIFICATIONS
    !status.batteryUnrestricted -> HomeDeliveryFix.BATTERY
    // 2.1 (owner): the call-ringing permission is no longer nagged on the chat list; it stays in Settings > Notifications.
    else -> null
}

/** KeyLine 2.0.1: chat list bar while the chat engine is not running (replaces the "Failed to load chat" alert). */
const val CHATS_PAUSED_LINE = "Chats are paused, tap to turn on"

/** KeyLine 2.0.1: the whole bar is the tap target; same surface, outline and text style as the home delivery row. */
@Composable
fun ChatsPausedRow(onTurnOn: () -> Unit) = Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("kl-chats-paused")) {
    Text(CHATS_PAUSED_LINE, color = KeylineColors.Text, fontSize = 14.sp, lineHeight = 19.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp)).clickable(onClick = onTurnOn).padding(12.dp)
            .testTag("kl-chats-paused-button"))
}

/** The home banner: the same status row as Settings → Notifications (no new colours or layout). */
@Composable
fun HomeDeliveryFixRow(fix: HomeDeliveryFix, onFix: () -> Unit) = Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("kl-home-delivery-fix")) {
    when (fix) {
        HomeDeliveryFix.NOTIFICATIONS -> NotifStatusRow(NOTIF_BLOCKED_LINE, NOTIF_BLOCKED_BUTTON, "kl-home-fix-notifications", onFix)
        HomeDeliveryFix.BATTERY -> NotifStatusRow(NOTIF_BATTERY_LINE, NOTIF_BATTERY_BUTTON, "kl-home-fix-battery", onFix)
        HomeDeliveryFix.FULL_SCREEN -> NotifStatusRow(NOTIF_FULLSCREEN_LINE, NOTIF_FULLSCREEN_BUTTON, "kl-home-fix-fullscreen", onFix)
    }
}

@Composable
private fun NotifStatusRow(line: String, button: String, tag: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp)).padding(12.dp).testTag(tag)) {
        Text(line, color = KeylineColors.Text, fontSize = 14.sp, lineHeight = 19.sp)
        TextButton(onClick, Modifier.testTag("$tag-button")) { Text(button, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
    }
}

/** Notifications choice with the trade-off in one line each (Settings → Notifications). */
@Composable
fun NotificationModeScreen(current: NotifChoice, onPick: (NotifChoice) -> Unit, onBack: () -> Unit,
                           status: NotifDeliveryStatus? = null, onAllowNotifications: () -> Unit = {}, onUnrestrictBattery: () -> Unit = {},
                           onAllowFullScreen: () -> Unit = {},
                           /** 2.2.12: "Keep KeyLine running" checklist (null = none). */
                           keepRunning: (@Composable () -> Unit)? = null,
                           /** 2.2.17: Delivery check (null = none). */
                           onDeliveryCheck: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-notif-screen"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsBackTitle("Notifications (Advanced)", onBack)
        Text(NOTIF_SETUP_INTRO, color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp).testTag("kl-notif-intro"))
        // 1.0.5: show why nothing arrives (Android blocked notifications, or battery optimization stops the background connection).
        if (status != null && current != NotifChoice.OFF) {
            if (!status.notificationsAllowed) NotifStatusRow(NOTIF_BLOCKED_LINE, NOTIF_BLOCKED_BUTTON, "kl-notif-blocked", onAllowNotifications)
            if (!status.batteryUnrestricted) NotifStatusRow(NOTIF_BATTERY_LINE, NOTIF_BATTERY_BUTTON, "kl-notif-battery", onUnrestrictBattery)
            if (status.notificationsAllowed && !status.fullScreenCallsAllowed) NotifStatusRow(NOTIF_FULLSCREEN_LINE, NOTIF_FULLSCREEN_BUTTON, "kl-notif-fullscreen", onAllowFullScreen)
            if (status.notificationsAllowed && status.batteryUnrestricted && status.fullScreenCallsAllowed)
                Text(NOTIF_ALL_OK_LINE, color = KeylineColors.Accent, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("kl-notif-ok"))
            keepRunning?.invoke()
        }
        if (onDeliveryCheck != null) NotifStatusRow(DELIVERY_ROW_LINE, DELIVERY_CHECK_TITLE, "kl-notif-delivery", onDeliveryCheck)
        NotifChoice.entries.forEach { NotifOption(it, it == current) { onPick(it) } }
        Text("Why not Google push? Push services learn when you get messages and from which servers. KeyLine never sends message content through push. " +
            "The battery saver checks the relays itself, so nothing goes through Google and it works the same on GrapheneOS.",
            color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

// ---------------- Profile & QR sheet ----------------

enum class ProfileSheetTab { MY_QR, SCAN, SETTINGS }

/** 2.2.11: the first tab is the profile (photo, name, ID, QR). Was "My QR". */
const val PROFILE_TAB_LABEL = "Profile"

/** A pending contact connection listed under Profile & QR / More > Link (never on home Chats). */
data class PendingInviteUi(val id: String, val title: String, val subtitle: String)

/** 2.2: Profile & QR link-kind copy. */
const val FOREVER_HINT = "Anyone with this link can reach you until you turn it off. Use One-time for people you meet once."
const val FOREVER_OFF_HINT = "A forever link keeps working for everyone you give it to, until you turn it off."

@Composable
fun ProfileQrSheet(me: MeUi, initialTab: ProfileSheetTab = ProfileSheetTab.MY_QR, onCopy: (label: String, value: String) -> Unit, onShare: (String) -> Unit,
                   onCreateLink: () -> Unit, onClose: () -> Unit,
                   creatingLink: Boolean = false,
                   settings: @Composable () -> Unit = {},
                   onSavedNumbers: (() -> Unit)? = null,
                   /** 2.1: edit your name and profile photo (null hides the button). */
                   onEditProfile: (() -> Unit)? = null,
                   /** 2.2: the forever (permanent) contact link, or null while it is off. */
                   foreverLink: String? = null,
                   /** 2.2: turn the forever link on (asks first). Null hides the One-time / Forever switch. */
                   onTurnOnForever: (() -> Unit)? = null,
                   /** Open already on the Forever contact-link option. */
                   initialForever: Boolean = false,
                   /** Called when the My QR tab is on screen. Must not create a new invite; may reuse one already made. */
                   onMyQrShown: () -> Unit = {},
                   /** Unaccepted invites, shown here instead of on home Chats. */
                   pendingInvites: List<PendingInviteUi> = emptyList(),
                   onDeletePending: (String) -> Unit = {},
                   /** 2.2.12: held by the caller so the tab survives a sub-screen opened over the sheet (Back returns to the same tab). */
                   tabState: MutableState<ProfileSheetTab>? = null,
                   onCompatibleLink: ((String) -> Unit)? = null,
                   /** Extra invite for SimpleX users: turns the shown link into the link the chat core made. Null hides it. */
                   simplexLinkOf: ((String) -> String)? = null,
                   scanner: @Composable () -> Unit) {
    // 2.2.11: always open on the tab asked for (Profile from the top-right picture). rememberSaveable could bring back a
    // saved tab (Settings) after Android recreated the app, so Settings showed first.
    // 2.2.12: a screen opened from Settings (Notifications, Privacy...) replaces this sheet while it is open, so the tab
    // lives in the caller's [tabState], created when the sheet is opened: Back from that screen is Settings again.
    val ownTab = remember(initialTab) { mutableStateOf(initialTab) }
    var tab by (tabState ?: ownTab)
    LaunchedEffect(tab) { if (tab == ProfileSheetTab.MY_QR) onMyQrShown() }
    var forever by rememberSaveable { mutableStateOf(initialForever) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag("kl-profile-sheet")) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline)) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Default.Close, "Close", tint = KeylineColors.Text) }
            Text("Profile & QR", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(44.dp).clip(CircleShape).background(KeylineColors.Surface).padding(4.dp)) {
            ProfileSheetTab.entries.forEach { t ->
                val sel = t == tab
                val label = when (t) { ProfileSheetTab.MY_QR -> PROFILE_TAB_LABEL; ProfileSheetTab.SCAN -> "Scan QR"; ProfileSheetTab.SETTINGS -> "Settings" }
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (sel) KeylineColors.Accent else Color.Transparent).clickable { tab = t }
                    .testTag("kl-sheet-tab-${t.name.lowercase()}"), contentAlignment = Alignment.Center) {
                    Text(label, color = if (sel) KeylineColors.AccentInk else KeylineColors.Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
        when (tab) {
            ProfileSheetTab.MY_QR -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.clip(CircleShape).then(if (onEditProfile != null) Modifier.clickable(onClick = onEditProfile) else Modifier).testTag("kl-profile-avatar")) {
                    Avatar(me.displayName, me.avatar, 72.dp, ring = true)
                }
                Text(me.displayName, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                if (me.versionName.isNotEmpty()) Text(me.versionName, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-profile-version"))
                if (onEditProfile != null) TextButton(onEditProfile, modifier = Modifier.testTag("kl-edit-profile")) {
                    Text(if (me.avatar == null) "Add photo / edit name" else "Change photo / edit name", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyChip("ID " + me.keylineId, "kl-copy-id") { onCopy("KeyLine ID", me.keylineId) }
                }
                // 2.2: One-time / Forever switch above the QR code
                if (onTurnOnForever != null) Row(Modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(4.dp).testTag("kl-link-kind")) {
                    listOf(false to "One-time", true to "Forever").forEach { (isForever, label) ->
                        val sel = forever == isForever
                        Box(Modifier.clip(CircleShape).background(if (sel) KeylineColors.Accent else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { forever = isForever }.padding(horizontal = 20.dp, vertical = 8.dp)
                            .testTag(if (isForever) "kl-link-forever" else "kl-link-onetime")) {
                            Text(label, color = if (sel) KeylineColors.AccentInk else KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
                if (forever && onTurnOnForever != null) {
                    if (foreverLink != null) {
                        QrCode(foreverLink, "My forever KeyLine QR code", 230.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton({ onCopy("Permanent contact link", foreverLink) }, shape = CircleShape, modifier = Modifier.testTag("kl-copy-forever")) {
                                Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                            Button({ onShare(foreverLink) }, shape = CircleShape, colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                                Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                        }
                        if (onCompatibleLink != null) {
                            OutlinedButton({ onCompatibleLink(foreverLink) }, shape = CircleShape, modifier = Modifier.testTag("kl-compatible-forever")) {
                                Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Compatible link") }
                        }
                        Text(FOREVER_HINT, color = KeylineColors.Muted, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.testTag("kl-forever-hint"))
                        if (simplexLinkOf != null) {
                            val simplexShown = simplexLinkOf(foreverLink)
                            if (simplexShown.isNotBlank() && !simplexShown.contains("keyline", ignoreCase = true)) {
                                var showSimplex by rememberSaveable(foreverLink) { mutableStateOf(false) }
                                OutlinedButton({ showSimplex = !showSimplex }, shape = CircleShape, modifier = Modifier.testTag("kl-simplex-forever")) {
                                    Text("For SimpleX") }
                                if (showSimplex) {
                                    QrCode(simplexShown, "QR code for SimpleX users", 230.dp)
                                    OutlinedButton({ onCopy("For SimpleX", simplexShown) }, shape = CircleShape, modifier = Modifier.testTag("kl-simplex-forever-copy")) {
                                        Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                                    Text("SimpleX users can scan or open this.", color = KeylineColors.Muted, fontSize = 13.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.testTag("kl-simplex-forever-hint"))
                                }
                            }
                        }
                    } else {
                        Text(FOREVER_OFF_HINT, color = KeylineColors.Muted, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Button(onTurnOnForever, shape = CircleShape, modifier = Modifier.testTag("kl-turn-on-forever"),
                            colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Turn on forever link") }
                    }
                } else if (me.link != null) {
                    QrCode(me.link, "My KeyLine QR code", 230.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton({ onCopy("Invite link", me.link) }, shape = CircleShape) { Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                        Button({ onShare(me.link) }, shape = CircleShape, colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                            Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                    }
                    if (onCompatibleLink != null) {
                        OutlinedButton({ onCompatibleLink(me.link) }, shape = CircleShape, modifier = Modifier.testTag("kl-compatible-link")) {
                            Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Compatible link") }
                    }
                    Text("This invite works once. Share again for someone new.", color = KeylineColors.Muted, fontSize = 13.sp,
                        modifier = Modifier.testTag("kl-onetime-hint"))
                    if (simplexLinkOf != null) {
                        val simplexShown = simplexLinkOf(me.link)
                        if (simplexShown.isNotBlank() && !simplexShown.contains("keyline", ignoreCase = true)) {
                            var showSimplex by rememberSaveable(me.link) { mutableStateOf(false) }
                            OutlinedButton({ showSimplex = !showSimplex }, shape = CircleShape, modifier = Modifier.testTag("kl-simplex-link")) {
                                Text("For SimpleX") }
                            if (showSimplex) {
                                QrCode(simplexShown, "QR code for SimpleX users", 230.dp)
                                OutlinedButton({ onCopy("For SimpleX", simplexShown) }, shape = CircleShape, modifier = Modifier.testTag("kl-simplex-link-copy")) {
                                    Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                                Text("SimpleX users can scan or open this.", color = KeylineColors.Muted, fontSize = 13.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.testTag("kl-simplex-link-hint"))
                            }
                        }
                    }
                } else Button(onCreateLink, enabled = !creatingLink, shape = CircleShape, modifier = Modifier.testTag("kl-create-link"),
                    colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                    Text(if (creatingLink) "Creating invite…" else "Create a one-time invite")
                }
                if (pendingInvites.isNotEmpty()) {
                    Text("Waiting to connect", color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("kl-pending-invites"))
                    Text("These one-time invites are not shown in Chats. They are removed after a day if nobody joins.",
                        color = KeylineColors.Muted, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    pendingInvites.forEach { p ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
                            .padding(horizontal = 14.dp, vertical = 10.dp).testTag("kl-pending-row-${p.id}"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(p.subtitle, color = KeylineColors.Muted, fontSize = 13.sp)
                            }
                            TextButton({ onDeletePending(p.id) }, modifier = Modifier.testTag("kl-pending-delete-${p.id}")) {
                                Text("Delete", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            ProfileSheetTab.SCAN -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Point your camera at someone's KeyLine QR code", color = KeylineColors.Muted)
                Box(Modifier.size(280.dp).clip(RoundedCornerShape(24.dp)).background(KeylineColors.Surface).border(2.dp, KeylineColors.Accent, RoundedCornerShape(24.dp)).testTag("kl-scan-frame"),
                    contentAlignment = Alignment.Center) { scanner() }
                Text("You'll see who it is before anything is sent.", color = KeylineColors.Dim, fontSize = 13.sp)
                // 1.0.1: phone-number QR codes (tel:, vCard, MECARD, +number) are saved to Keyline's own number list.
                if (onSavedNumbers != null) {
                    OutlinedButton(onSavedNumbers, shape = CircleShape, modifier = Modifier.testTag("kl-scan-saved-numbers")) {
                        Icon(Icons.Default.Phone, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Saved phone numbers") }
                }
            }
            ProfileSheetTab.SETTINGS -> Box(Modifier.fillMaxSize().testTag("kl-sheet-settings")) { settings() }
        }
    }
}

@Composable
private fun CopyChip(text: String, tag: String, onClick: () -> Unit) =
    Row(Modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = KeylineColors.Text, fontSize = 13.sp, maxLines = 1); Spacer(Modifier.width(6.dp)); Icon(KeylineIcons.Copy, "Copy", Modifier.size(14.dp), tint = KeylineColors.Muted)
    }

// ---------------- deep link confirmation ----------------

/** "Connect on Keyline" / "Join group" from a keyline:// or keyline.tech link. Nothing happens until the user taps. */
@Composable
fun DeepLinkConfirmSheet(link: KeylineLink, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val (title, who) = when (link) {
        is KeylineLink.Connect -> "Connect on KeyLine" to (link.handle ?: "KeyLine contact")
        is KeylineLink.Group -> "Join group" to (link.name ?: link.id ?: "KeyLine group")
        is KeylineLink.Plus -> "License" to "Open"
    }
    val src = link.source?.let { if (it.equals("aplussocial", true)) "A+ Social" else it }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-deeplink-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().padding(22.dp).testTag("kl-deeplink-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Avatar(who.removePrefix("@"), null, 64.dp, icon = if (link is KeylineLink.Group) KeylineIcons.Group else null)
            Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(who, color = KeylineColors.Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            src?.let { Text("From $it", color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-deeplink-source")) }
            if (!link.connectable) Text("This link has no KeyLine address in it, so it can't connect by itself. Ask them for their KeyLine QR code or invite link.",
                color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.testTag("kl-deeplink-noaddr"))
            Button(onConfirm, enabled = link.connectable, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-deeplink-confirm"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                Text(when { link is KeylineLink.Group -> "Join group"; else -> "Connect" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-deeplink-cancel")) { Text("Not now", color = KeylineColors.Muted) }
        }
    }
}

/** Shown when someone opens a one-time invite that was already used or has expired. */
@Composable
fun UsedInviteDialog(onDismiss: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-used-invite-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().padding(22.dp).testTag("kl-used-invite-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Text("This invite was already used", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.testTag("kl-used-invite-title"))
            Text("Ask them for a new one.", color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-used-invite-body"))
            TextButton(onDismiss, Modifier.testTag("kl-used-invite-ok")) { Text("OK", color = KeylineColors.Muted) }
        }
    }
}

// ---------------- Support ----------------

@Composable
fun SupportDonateScreen(wallets: List<pc.support.Donations.Wallet> = pc.support.Donations.wallets, onCopy: (label: String, value: String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-donate"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(pc.support.Donations.TITLE, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
        Text(pc.support.Donations.DISCLAIMER, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-donate-disclaimer"))
        wallets.forEach { w ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).padding(16.dp).testTag("kl-donate-${w.ticker.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(w.coin, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp); Spacer(Modifier.width(8.dp)); RecommendedPill(w.ticker, KeylineColors.Amber) }
                QrCode(w.uri, "${w.coin} support QR code", 200.dp)
                Text(w.address, color = KeylineColors.Text, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.testTag("kl-donate-address"))
                Button({ onCopy("${w.ticker} address", w.address) }, shape = CircleShape, modifier = Modifier.testTag("kl-donate-copy-${w.ticker.lowercase()}"),
                    colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy address") }
            }
        }
        Text("Always check the address after pasting. Transfers can't be refunded.", color = KeylineColors.Dim, fontSize = 12.sp)
    }
}

// ---------------- About (no upstream names) ----------------

/** Short, plain status lines for About KeyLine (never includes raw unlock codes). */
object AboutLicenseStatus {
    fun formatPlus(status: String?): String =
        if (status.isNullOrBlank()) "KeyLine Plus · Not unlocked" else "KeyLine Plus · $status"

    fun formatPhoneLink(activeUntilDate: String?, expiredDate: String? = null): String = when {
        !activeUntilDate.isNullOrBlank() -> "My Number · Active until $activeUntilDate"
        !expiredDate.isNullOrBlank() -> "My Number · Expired $expiredDate"
        else -> "My Number · Not unlocked"
    }
}

data class AboutLicenseUi(
    val plusStatus: String?,
    val phoneLinkStatus: String,
    val onEnterPlusKey: ((String) -> Pair<Boolean, String>)? = null,
)

@Composable
fun AboutKeylineScreen(version: String, onBack: () -> Unit, license: AboutLicenseUi? = null) {
    var plusStatus by remember(license?.plusStatus) { mutableStateOf(license?.plusStatus) }
    var entryOpen by remember { mutableStateOf(false) }
    var keyText by remember { mutableStateOf("") }
    var keyMsg by remember { mutableStateOf<String?>(null) }
    var keyOk by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-about"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsBackTitle("About KeyLine", onBack)
        Text(KeylineConsent.NOTICE, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().testTag("kl-about-notice")) // 2.0, plain text
        Spacer(Modifier.height(8.dp))
        Image(painterResource(R.drawable.keyline_logo), "KeyLine logo", Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
        Text(version, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text("Private calls and chats. No phone number. No account.", color = KeylineColors.Muted, fontSize = 15.sp)
        if (license != null) {
            Surface(
                color = KeylineColors.Surface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).testTag("kl-about-licenses"),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        AboutLicenseStatus.formatPlus(plusStatus),
                        color = if (!plusStatus.isNullOrBlank()) KeylineColors.Accent else KeylineColors.Muted,
                        fontSize = 14.sp,
                        fontWeight = if (!plusStatus.isNullOrBlank()) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.testTag("kl-about-plus-status"),
                    )
                    Text(
                        license.phoneLinkStatus,
                        color = if (license.phoneLinkStatus.contains("Active until")) KeylineColors.Accent else KeylineColors.Muted,
                        fontSize = 14.sp,
                        fontWeight = if (license.phoneLinkStatus.contains("Active until")) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.testTag("kl-about-phonelink-status"),
                    )
                    if (plusStatus.isNullOrBlank() && license.onEnterPlusKey != null) {
                        if (!entryOpen) {
                            TextButton({ entryOpen = true; keyMsg = null }, Modifier.testTag("kl-about-plus-toggle")) {
                                Text("Enter founder key", color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            OutlinedTextField(
                                value = keyText,
                                onValueChange = { keyText = it; keyMsg = null },
                                label = { Text("Founder key") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("kl-about-plus-input"),
                                shape = RoundedCornerShape(12.dp),
                            )
                            Button(
                                onClick = {
                                    if (keyText.isNotBlank()) {
                                        val (ok, msg) = license.onEnterPlusKey.invoke(keyText)
                                        keyOk = ok
                                        keyMsg = msg
                                        if (ok) {
                                            keyText = ""
                                            entryOpen = false
                                            plusStatus = msg.removePrefix("Unlocked: ").trim()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("kl-about-plus-unlock"),
                                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.Obsidian),
                            ) { Text("Unlock", fontWeight = FontWeight.Bold) }
                        }
                    }
                    if (!keyMsg.isNullOrBlank()) {
                        Text(
                            keyMsg!!,
                            color = if (keyOk) KeylineColors.Accent else KeylineColors.Red,
                            fontSize = 13.sp,
                            modifier = Modifier.testTag("kl-about-plus-msg"),
                        )
                    }
                }
            }
        }
        Text("Open-source credits and licences are in Settings → Legal.", color = KeylineColors.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

// ---------------- Legal & open-source credits (the only place upstream names appear) ----------------

/** Legal (27 Nov 2026): the one upstream attribution line, also in NOTICE.md and at the top of LICENSE. */
const val KEYLINE_UPSTREAM_ATTRIBUTION = "Based on SimpleX Chat, copyright SimpleX Chat Ltd, licensed AGPLv3. Not affiliated with or endorsed by SimpleX Chat Ltd."

/** Public source repo (one commit and one v<versionName>-source tag per released version). Keep KEYLINE_SOURCE_TAG equal to the app's versionName + "-source" (KeylineSourceLink2210Test checks it). */
const val KEYLINE_SOURCE_REPO = "github.com/zenv99/keyline-source"
const val KEYLINE_SOURCE_URL = "https://$KEYLINE_SOURCE_REPO"
const val KEYLINE_SOURCE_TAG = "v2.2.14-source"

val OPEN_SOURCE_CREDITS = listOf(
    Triple("SimpleX Chat", "© SimpleX Chat Ltd and contributors", "AGPL-3.0. KeyLine is a modified version of the SimpleX Chat app and its core. Complete source for this version: $KEYLINE_SOURCE_REPO (tag $KEYLINE_SOURCE_TAG)."),
    Triple("SimpleX relays (preset operator)", "Operated by SimpleX Chat Ltd", "Preset relays are used under their operator's published privacy policy and conditions of use."),
    Triple("Flux relays", "Operated by InFlux Technologies", "Used under Flux's published privacy policy and conditions of use."),
    Triple("Tor (tor-android)", "© The Tor Project, Guardian Project", "BSD-3-Clause"),
    Triple("WebRTC", "© The WebRTC project authors", "BSD-3-Clause"),
    Triple("Bouncy Castle", "© Legion of the Bouncy Castle", "MIT"),
    Triple("ZXing", "© ZXing authors", "Apache-2.0"),
    Triple("AndroidX, Jetpack Compose, CameraX, Material icons", "© Google LLC and AOSP", "Apache-2.0"),
    Triple("secp256k1-kmp", "© ACINQ", "Apache-2.0"),
    Triple("OkHttp, kotlinx", "© Square, JetBrains", "Apache-2.0"),
)

/**
 * Legal 14.1: tappable phrases inside a credits card (card name -> phrase -> operator's own page).
 * SimpleX: simplex.chat/privacy is the operators' "Privacy Policy and Conditions of Use"; the conditions text the core
 * embeds is PRIVACY.md. Flux: runonflux.com privacy policy and terms of service. Source link: the public repo.
 */
val LEGAL_CARD_LINKS: Map<String, List<Pair<String, String>>> = mapOf(
    "SimpleX Chat" to listOf(KEYLINE_SOURCE_REPO to KEYLINE_SOURCE_URL),
    "SimpleX relays (preset operator)" to listOf(
        "privacy policy" to "https://simplex.chat/privacy/",
        "conditions of use" to "https://github.com/simplex-chat/simplex-chat/blob/stable/PRIVACY.md"),
    "Flux relays" to listOf(
        "privacy policy" to "https://runonflux.com/privacy-policy/",
        "conditions of use" to "https://runonflux.com/terms-of-service/"),
)
const val VIEW_FULL_LICENSES = "View full licenses"
const val FULL_LICENSES_TITLE = "Open-source licenses"
/** Generated at build time from the Gradle runtime classpath, the core's cabal plan and the bundled native libraries. */
const val FULL_LICENSES_ASSET = "keyline-licenses.txt"

/** Card text with its [LEGAL_CARD_LINKS] phrases as links (opened by the system, like any other link in the app). */
fun legalCardText(name: String, text: String, linkColor: Color): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        append(text)
        LEGAL_CARD_LINKS[name].orEmpty().forEach { (phrase, url) ->
            val i = text.indexOf(phrase)
            if (i >= 0) addLink(androidx.compose.ui.text.LinkAnnotation.Url(url,
                androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(color = linkColor))), i, i + phrase.length)
        }
    }

@Composable
fun FullLicensesScreen(onBack: () -> Unit, text: String? = null) {
    val ctx = LocalContext.current
    val body = remember(text) { text ?: runCatching { ctx.assets.open(FULL_LICENSES_ASSET).bufferedReader().use { it.readText() } }.getOrDefault("") }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(16.dp).testTag("kl-licenses"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(FULL_LICENSES_TITLE, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text) }
        // One Text per paragraph in a lazy list: the file is long (full license texts), a single Text would be slow.
        val paras = remember(body) { body.split("\n\n") }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().testTag("kl-licenses-list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(paras.size) { i -> Text(paras[i], color = KeylineColors.Muted, fontSize = 12.sp) }
        }
    }
}

/** Settings > Legal "Contact KeyLine" (address approved by the owner, 27 Nov 2026). The release gate fails if this is ever set back to a PLACEHOLDER. */
const val CONTACT_URI = "mailto:privacy@keyline.tech"
const val CONTACT_LABEL = "Contact KeyLine"

@Composable
fun LegalCreditsScreen(onBack: () -> Unit, onFullLicense: (() -> Unit)? = null, version: String = "KeyLine 1.0.2",
                       consentRecord: KeylineConsent.Record? = null,
                       /** Date and time of the consent record; the app passes its Time format setting (default: the phone's own format). */
                       formatDateTime: (Long) -> String = { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)) }) {
    var licenses by rememberSaveable { mutableStateOf(false) }
    var doc by rememberSaveable { mutableStateOf<KeylineConsent.Doc?>(null) }
    if (licenses) { FullLicensesScreen(onBack = { licenses = false }); return }
    doc?.let { d -> KeylineLegalDocScreen(d, onBack = { doc = null }); return }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-legal"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsBackTitle("Legal & open-source credits", onBack, titleSize = 20.sp)
        Text(KeylineConsent.NOTICE, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-legal-notice")) // 2.0, plain text, no logo
        Text("$version is free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License version 3. It comes with no warranty.",
            color = KeylineColors.Muted, fontSize = 13.sp)
        Text(KEYLINE_UPSTREAM_ATTRIBUTION, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-legal-attribution"))
        OPEN_SOURCE_CREDITS.forEach { (name, who, lic) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface).padding(14.dp)) {
                Text(name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold); Text(who, color = KeylineColors.Muted, fontSize = 13.sp)
                Text(legalCardText(name, lic, KeylineColors.Blue), color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        onFullLicense?.let { TextButton(it) { Text("Read the full AGPL-3.0 licence", color = KeylineColors.Blue) } }
        TextButton({ licenses = true }, modifier = Modifier.testTag("kl-legal-full-licenses")) { Text(VIEW_FULL_LICENSES, color = KeylineColors.Blue) }
        // 2.0 (14.1 vc419 check): the core-provided "Preset relay operators' conditions of use" row was a duplicate of the bundled
        // "Relay operators' Conditions of Use" below (same PRIVACY.md, "Updated November 1, 2026"), so it was removed.
        // KeyLine 2.0: the three documents accepted on the consent screen (bundled copies) and the on-device record
        KeylineConsent.Doc.values().forEach { d ->
            TextButton({ doc = d }, modifier = Modifier.testTag("kl-legal-doc-${d.name.lowercase()}")) { Text(d.shortLabel, color = KeylineColors.Blue) }
        }
        // KeyLine 2.0: contact row (same TextButton style as the rows above). CONTACT_URI is the approved contact address.
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        TextButton({ runCatching { uri.openUri(CONTACT_URI) } }, modifier = Modifier.testTag("kl-legal-contact")) { Text(CONTACT_LABEL, color = KeylineColors.Blue) }
        consentRecord?.let { r ->
            val date = formatDateTime(r.acceptedAtMs)
            Text("Accepted on this phone: Terms of Use ${r.termsVersion}, Privacy Policy ${r.privacyVersion}, relay operators' conditions #${r.conditionsId}, $date.",
                color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-legal-consent-record"))
        }
    }
}


@Composable
fun TSatelliteSetupScreen(onBack: () -> Unit, onOpenEnrollment: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val open = onOpenEnrollment ?: { TSatelliteSetup.openEnrollment(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-satellite-setup"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsBackTitle(TSatelliteSetup.TITLE, onBack)
        Text(TSatelliteSetup.HEADLINE, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.testTag("kl-satellite-headline"))
        Text(TSatelliteSetup.EXPLAINER, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-satellite-explainer"))
        SectionCard("How to set it up", KeylineIcons.Globe) {
            TSatelliteSetup.STEPS.forEachIndexed { i, step ->
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                    Text("${i + 1}.", color = KeylineColors.Accent, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
                    Text(step, color = KeylineColors.Text, fontSize = 14.sp)
                }
            }
        }
        Button(open, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-satellite-open"), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) {
            Text("Open T-Satellite setup", fontWeight = FontWeight.Bold)
        }
        Text("Opens T-Mobile's official enrollment page. When you finish, just return to KeyLine — detection is automatic.", color = KeylineColors.Dim, fontSize = 13.sp)
    }
}


/** 1.0.2: small dismissible recommendation for our Secure Keyboard, in the existing settings row style. */
@Composable
fun SecureKeyboardCard() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("keyline_ui", android.content.Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean(KeylineTeamApps.KEYBOARD_DISMISSED_PREF, false)) }
    if (dismissed) return
    Group {
        SettingRow(
            icon = null,
            painter = painterResource(R.drawable.ic_secure_keyboard), // real Secure Keyboard launcher icon (repo mipmap)
            iconContentDescription = "Secure Keyboard",
            title = KeylineTeamApps.KEYBOARD_TITLE,
            sub = KeylineTeamApps.keyboardSubtitle(),
            tag = "kl-set-secure-keyboard",
            subMaxLines = 4,
            onClick = { AffiliateLinks.openInCustomTab(ctx, KeylineTeamApps.KEYBOARD_URL); Unit },
            trailing = {
                IconButton({ prefs.edit().putBoolean(KeylineTeamApps.KEYBOARD_DISMISSED_PREF, true).apply(); dismissed = true },
                    Modifier.size(48.dp).testTag("kl-secure-keyboard-dismiss")) {
                    Icon(Icons.Default.Close, "Dismiss", tint = KeylineColors.Muted)
                }
            },
        )
    }
}
