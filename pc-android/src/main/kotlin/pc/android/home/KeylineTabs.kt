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
            Text("A regular phone number is optional. Keyline-to-Keyline calls never need one.", color = KeylineColors.Muted)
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
            Text("Port your number", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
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

data class SettingsUi(val displayName: String, val handle: String, val visibility: ProfileVisibility, val plusStatus: String?, val notif: NotifChoice,
                      val relaysSummary: String, val version: String = "Keyline 1.0.2", val showPreviews: Boolean = false)

class SettingsActions(
    val onProfile: () -> Unit = {}, val onVisibility: (ProfileVisibility) -> Unit = {}, val onPlus: () -> Unit = {}, val onNotifications: () -> Unit = {},
    val onNetwork: () -> Unit = {}, val onSatellite: () -> Unit = {}, val onPrivacy: () -> Unit = {}, val onAppearance: () -> Unit = {}, val onAllSettings: () -> Unit = {},
    val onAbout: () -> Unit = {}, val onLegal: () -> Unit = {}, val onDonate: () -> Unit = {},
    val onTransfer: () -> Unit = {}, val onBackup: () -> Unit = {}, val onShowPreviews: (Boolean) -> Unit = {},
    val onUsername: (() -> Unit)? = null,
    val onAplusSocial: (() -> Unit)? = null,
)

@Composable
fun KeylineSettingsTab(ui: SettingsUi, a: SettingsActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp).testTag("kl-settings-tab"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).clickable(onClick = a.onProfile).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(ui.displayName, null, 56.dp, ring = true); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(ui.displayName, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("${ui.handle} · ${ui.visibility.title}", color = KeylineColors.Muted, fontSize = 14.sp)
            }
            Icon(KeylineIcons.Qr, "My QR", tint = KeylineColors.Accent)
        }
        Group {
            SettingRow(if (ui.visibility == ProfileVisibility.PUBLIC) KeylineIcons.Globe else KeylineIcons.Incognito, "Public profile", ui.visibility.line, "kl-set-visibility",
                trailing = { Switch(ui.visibility == ProfileVisibility.PUBLIC, { a.onVisibility(if (it) ProfileVisibility.PUBLIC else ProfileVisibility.ANONYMOUS) },
                    colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent), modifier = Modifier.testTag("kl-visibility-switch")) })
            a.onUsername?.let { SettingRow(Icons.Default.Person, "Edit username", ui.handle, "kl-set-username", onClick = it) }
            if (pc.android.KeylineFeatures.PLUS_ENABLED) {
                // Re-enable: restore the Settings Plus row from src/plus. No Plus copy ships in the customer APK.
            }
        }
        Group {
            SettingRow(Icons.Default.Phone, "Transfer from old phone", "Move your Keyline account from another device", "kl-set-transfer", onClick = a.onTransfer)
            SettingRow(Icons.Default.Lock, "Back up my account", "Save an encrypted copy of your account", "kl-set-backup", onClick = a.onBackup)
            SettingRow(Icons.Default.Notifications, "Show notification previews", "When off, the lock screen only shows New message or Incoming call", "kl-set-previews",
                trailing = { Switch(ui.showPreviews, { a.onShowPreviews(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = KeylineColors.AccentInk, checkedTrackColor = KeylineColors.Accent), modifier = Modifier.testTag("kl-previews-switch")) })
            SettingRow(KeylineIcons.Battery, "Notifications (Advanced)", ui.notif.title, "kl-set-notifications", onClick = a.onNotifications)
            SettingRow(KeylineIcons.Relay, "Network & Relays (Advanced)", ui.relaysSummary, "kl-set-network", onClick = a.onNetwork)
            SettingRow(KeylineIcons.Globe, "T-Satellite eSIM", "Set up Starlink Direct-to-Cell backup and return to Keyline.", "kl-set-satellite", onClick = a.onSatellite)
            SettingRow(KeylineIcons.Shield, "Privacy & security", "App lock, screen protection, delivery receipts", "kl-set-privacy", onClick = a.onPrivacy)
            SettingRow(Icons.Default.Face, "Appearance", "Dark (obsidian)", "kl-set-appearance", onClick = a.onAppearance)
            SettingRow(Icons.Default.Build, "All settings", "Database, profiles, chat preferences", "kl-set-all", onClick = a.onAllSettings)
        }
        Group {
            SettingRow(Icons.Default.Favorite, "Support / Donate", "Voluntary BTC or XMR donation, never required", "kl-set-donate", onClick = a.onDonate)
            SettingRow(Icons.Default.Info, "About Keyline", ui.version, "kl-set-about", onClick = a.onAbout)
        }
        val ctx = LocalContext.current
        val openAplus: () -> Unit = a.onAplusSocial ?: { AffiliateLinks.openInCustomTab(ctx, KeylineTeamApps.APLUS_URL); Unit }
        Text(
            KeylineTeamApps.SECTION_TITLE,
            color = KeylineColors.Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp, bottom = 0.dp).testTag("kl-set-team-apps"),
        )
        Group {
            SettingRow(
                icon = null,
                painter = painterResource(R.drawable.ic_aplus_social),
                title = KeylineTeamApps.APLUS_TITLE,
                sub = KeylineTeamApps.aplusSubtitle(),
                tag = "kl-set-aplus-social",
                subMaxLines = 4,
                onClick = openAplus,
                iconContentDescription = KeylineTeamApps.APLUS_TITLE,
            )
        }
        SecureKeyboardCard()
        Group {
            SettingRow(Icons.Default.List, "Legal & open-source credits", "Licenses and attributions", "kl-set-legal", onClick = a.onLegal)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).padding(vertical = 4.dp), content = content)

@Composable
fun SettingRow(icon: ImageVector, title: String, sub: String?, tag: String, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) =
    SettingRow(icon = icon, painter = null, title = title, sub = sub, tag = tag, onClick = onClick, trailing = trailing)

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
    subMaxLines: Int = 2,
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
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
            sub?.let { Text(it, color = KeylineColors.Muted, fontSize = 13.sp, maxLines = subMaxLines) }
        }
        if (trailing != null) trailing() else if (onClick != null) Icon(Icons.Default.KeyboardArrowRight, null, tint = KeylineColors.Dim, modifier = Modifier.testTag("$tag-chevron"))
    }
}

/** Notifications choice with the trade-off in one line each (Settings → Notifications). */
@Composable
fun NotificationModeScreen(current: NotifChoice, onPick: (NotifChoice) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-notif-screen"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Notifications (Advanced)", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text) }
        NotifChoice.entries.forEach { NotifOption(it, it == current) { onPick(it) } }
        Text("Why not Google push? Push services learn when you get messages and from which servers. Keyline never sends message content through push. " +
            "The battery saver checks the relays itself, so nothing goes through Google and it works the same on GrapheneOS.",
            color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

// ---------------- Profile & QR sheet ----------------

enum class ProfileSheetTab { MY_QR, SCAN, SETTINGS }

@Composable
fun ProfileQrSheet(me: MeUi, initialTab: ProfileSheetTab = ProfileSheetTab.MY_QR, onCopy: (label: String, value: String) -> Unit, onShare: (String) -> Unit,
                   onVisibility: (ProfileVisibility) -> Unit, onCreateLink: () -> Unit, onClose: () -> Unit,
                   creatingLink: Boolean = false,
                   settings: @Composable () -> Unit = {},
                   onSavedNumbers: (() -> Unit)? = null,
                   scanner: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag("kl-profile-sheet")) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline)) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Default.Close, "Close", tint = KeylineColors.Text) }
            Text("Profile & QR", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(44.dp).clip(CircleShape).background(KeylineColors.Surface).padding(4.dp)) {
            ProfileSheetTab.entries.forEach { t ->
                val sel = t == tab
                val label = when (t) { ProfileSheetTab.MY_QR -> "My QR"; ProfileSheetTab.SCAN -> "Scan QR"; ProfileSheetTab.SETTINGS -> "Settings" }
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(if (sel) KeylineColors.Accent else Color.Transparent).clickable { tab = t }
                    .testTag("kl-sheet-tab-${t.name.lowercase()}"), contentAlignment = Alignment.Center) {
                    Text(label, color = if (sel) KeylineColors.AccentInk else KeylineColors.Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
        when (tab) {
            ProfileSheetTab.MY_QR -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(me.displayName, me.avatar, 72.dp, ring = true)
                Text(me.displayName, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyChip(me.handle, "kl-copy-handle") { onCopy("Username", me.handle) }
                    CopyChip("ID " + me.keylineId, "kl-copy-id") { onCopy("Keyline ID", me.keylineId) }
                }
                if (me.link != null) {
                    QrCode(me.link, "My Keyline QR code", 230.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton({ onCopy("Invite link", me.link) }, shape = CircleShape) { Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link") }
                        Button({ onShare(me.link) }, shape = CircleShape, colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                            Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                    }
                    Text("This invite works once. Share again for someone new.", color = KeylineColors.Muted, fontSize = 13.sp,
                        modifier = Modifier.testTag("kl-onetime-hint"))
                } else Button(onCreateLink, enabled = !creatingLink, shape = CircleShape, modifier = Modifier.testTag("kl-create-link"),
                    colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                    Text(if (creatingLink) "Creating invite…" else "Create a one-time invite")
                }
                VisibilityCard(me.visibility, onVisibility)
            }
            ProfileSheetTab.SCAN -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Point your camera at someone's Keyline QR code", color = KeylineColors.Muted)
                Box(Modifier.size(280.dp).clip(RoundedCornerShape(24.dp)).background(KeylineColors.Surface).border(2.dp, KeylineColors.Accent, RoundedCornerShape(24.dp)).testTag("kl-scan-frame"),
                    contentAlignment = Alignment.Center) { scanner() }
                Text("You'll see who it is before anything is sent.", color = KeylineColors.Dim, fontSize = 13.sp)
                // 1.0.1: phone-number QR codes (tel:, vCard, MECARD, +number) are saved to Keyline's own number list.
                if (onSavedNumbers != null) {
                    Text(PHONE_QR_SCAN_HINT, color = KeylineColors.Dim, fontSize = 13.sp, modifier = Modifier.testTag("kl-scan-phone-hint"))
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

@Composable
fun VisibilityCard(v: ProfileVisibility, onVisibility: (ProfileVisibility) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).padding(14.dp).testTag("kl-visibility")) {
        Text("Profile visibility", color = KeylineColors.Text, fontWeight = FontWeight.Bold)
        Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileVisibility.entries.forEach { o ->
                val sel = o == v
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (sel) KeylineColors.SurfaceHigh else Color.Transparent)
                    .border(1.dp, if (sel) KeylineColors.Accent else KeylineColors.Outline, RoundedCornerShape(14.dp)).clickable { onVisibility(o) }.padding(12.dp)
                    .testTag("kl-visibility-${o.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (o == ProfileVisibility.PUBLIC) KeylineIcons.Globe else KeylineIcons.Incognito, null, tint = if (sel) KeylineColors.Accent else KeylineColors.Muted, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp)); Text(o.title, color = KeylineColors.Text, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                                    }
            }
        }
        Text(v.line, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).testTag("kl-visibility-line"))
    }
}

// ---------------- deep link confirmation ----------------

/** "Connect on Keyline" / "Join group" from a keyline:// or keyline.tech link. Nothing happens until the user taps. */
@Composable
fun DeepLinkConfirmSheet(link: KeylineLink, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val (title, who) = when (link) {
        is KeylineLink.Connect -> "Connect on Keyline" to (link.handle ?: "Keyline contact")
        is KeylineLink.Group -> "Join group" to (link.name ?: link.id ?: "Keyline group")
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
            // A connect link with only a @username or key is looked up in the public directory (verified on the phone).
            val lookUp = !link.connectable && link is KeylineLink.Connect && (!link.handle.isNullOrBlank() || !link.pubkey.isNullOrBlank())
            if (lookUp) Text("This link has no address in it. Keyline will look them up in the public directory first.",
                color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-deeplink-lookup"))
            else if (!link.connectable) Text("This link has no Keyline address in it, so it can't connect by itself. Ask them for their Keyline QR code or invite link.",
                color = KeylineColors.Amber, fontSize = 13.sp, modifier = Modifier.testTag("kl-deeplink-noaddr"))
            Button(onConfirm, enabled = link.connectable || lookUp, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-deeplink-confirm"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) {
                Text(when { link is KeylineLink.Group -> "Join group"; lookUp -> "Find in directory"; else -> "Connect" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-deeplink-cancel")) { Text("Not now", color = KeylineColors.Muted) }
        }
    }
}

/** Shown when someone opens a one-time invite that was already used or has expired. */
@Composable
fun UsedInviteDialog(onDismiss: () -> Unit, onSearchUsername: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onDismiss).testTag("kl-used-invite-scrim"))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(KeylineColors.Surface)
            .navigationBarsPadding().padding(22.dp).testTag("kl-used-invite-sheet"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(KeylineColors.Outline))
            Text("This invite was already used", color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.testTag("kl-used-invite-title"))
            Text("Ask for a new one or search their @username.", color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-used-invite-body"))
            if (onSearchUsername != null) Button(onSearchUsername, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-used-invite-search"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Text("Search @username", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton(onDismiss, Modifier.testTag("kl-used-invite-ok")) { Text("OK", color = KeylineColors.Muted) }
        }
    }
}

// ---------------- Support / Donate ----------------

@Composable
fun SupportDonateScreen(wallets: List<pc.support.Donations.Wallet> = pc.support.Donations.wallets, onCopy: (label: String, value: String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-donate"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Support / Donate", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
        Text(pc.support.Donations.DISCLAIMER, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-donate-disclaimer"))
        wallets.forEach { w ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).padding(16.dp).testTag("kl-donate-${w.ticker.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(w.coin, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp); Spacer(Modifier.width(8.dp)); RecommendedPill(w.ticker, KeylineColors.Amber) }
                QrCode(w.uri, "${w.coin} donation QR code", 200.dp)
                Text(w.address, color = KeylineColors.Text, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.testTag("kl-donate-address"))
                Button({ onCopy("${w.ticker} address", w.address) }, shape = CircleShape, modifier = Modifier.testTag("kl-donate-copy-${w.ticker.lowercase()}"),
                    colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk)) { Icon(KeylineIcons.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy address") }
            }
        }
        Text("Always check the address after pasting. Donations can't be refunded.", color = KeylineColors.Dim, fontSize = 12.sp)
    }
}

// ---------------- About (no upstream names) ----------------

@Composable
fun AboutKeylineScreen(version: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(16.dp).testTag("kl-about"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("About Keyline", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
        Spacer(Modifier.height(12.dp))
        Image(painterResource(R.drawable.keyline_logo), "Keyline logo", Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)))
        Text(version, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text("Private calls and chats. No phone number. No account.", color = KeylineColors.Muted, fontSize = 15.sp)
        Text("Open-source credits and licences are in Settings → Legal.", color = KeylineColors.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

// ---------------- Legal & open-source credits (the only place upstream names appear) ----------------

val OPEN_SOURCE_CREDITS = listOf(
    Triple("SimpleX Chat", "© SimpleX Chat Ltd and contributors", "AGPL-3.0. Keyline is a modified version of the SimpleX Chat app and its core. As AGPL §13 requires, the complete source of this modified version is available from the Keyline team on request."),
    Triple("SimpleX relays (preset operator)", "Operated by SimpleX Chat Ltd", "Preset relays are used under their operator's published privacy policy and conditions of use."),
    Triple("Flux relays", "Operated by InFlux Technologies", "Used under Flux's published conditions of use."),
    Triple("Tor (tor-android)", "© The Tor Project, Guardian Project", "BSD-3-Clause"),
    Triple("WebRTC", "© The WebRTC project authors", "BSD-3-Clause"),
    Triple("Bouncy Castle", "© Legion of the Bouncy Castle", "MIT"),
    Triple("ZXing", "© ZXing authors", "Apache-2.0"),
    Triple("AndroidX, Jetpack Compose, CameraX, Material icons", "© Google LLC and AOSP", "Apache-2.0"),
    Triple("secp256k1-kmp", "© ACINQ", "Apache-2.0"),
    Triple("OkHttp, kotlinx", "© Square, JetBrains", "Apache-2.0"),
)

@Composable
fun LegalCreditsScreen(onBack: () -> Unit, onFullLicense: (() -> Unit)? = null, version: String = "Keyline 1.0.2", onRelayConditions: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-legal"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Legal & open-source credits", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text) }
        Text("$version is free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License version 3. It comes with no warranty.",
            color = KeylineColors.Muted, fontSize = 13.sp)
        OPEN_SOURCE_CREDITS.forEach { (name, who, lic) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface).padding(14.dp)) {
                Text(name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold); Text(who, color = KeylineColors.Muted, fontSize = 13.sp)
                Text(lic, color = KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        onFullLicense?.let { TextButton(it) { Text("Read the full AGPL-3.0 licence", color = KeylineColors.Blue) } }
        onRelayConditions?.let { TextButton(it, modifier = Modifier.testTag("kl-legal-relay-conditions")) { Text("Preset relay operators' conditions of use", color = KeylineColors.Blue) } }
    }
}


@Composable
fun TSatelliteSetupScreen(onBack: () -> Unit, onOpenEnrollment: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val open = onOpenEnrollment ?: { TSatelliteSetup.openEnrollment(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-satellite-setup"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(TSatelliteSetup.TITLE, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
        }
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
        Text("Opens T-Mobile's official enrollment page. When you finish, just return to Keyline — detection is automatic.", color = KeylineColors.Dim, fontSize = 13.sp)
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
            painter = painterResource(R.drawable.ic_secure_keyboard), // real Secure Keyboard launcher icon (repo mipmap / archonaerospace.com/software)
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
