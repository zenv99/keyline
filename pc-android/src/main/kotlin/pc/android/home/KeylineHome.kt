package pc.android.home

import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.R
import pc.android.net.ConnectionTransport
import pc.security.BadgeState

const val SEARCH_PLACEHOLDER = "Search contacts and groups"

enum class HomeTab(val label: String) { CALLS("Calls"), NUMBERS("Numbers"), CHATS("Chats"), CONTACTS("More") } // KeyLine 2.1: the Contacts tab is now "More" (Contacts + Mesh network); enum name kept for tags/tests
enum class ChatKind { DIRECT, PRIVATE_GROUP, PUBLIC_GROUP, NOTES, REQUEST, PENDING }
data class ChatRowUi(val id: String, val title: String, val preview: String, val time: String, val unread: Int = 0,
                     val kind: ChatKind = ChatKind.DIRECT, val muted: Boolean = false, val avatar: ImageBitmap? = null,
                     val deletable: Boolean = true, val replyable: Boolean = true,
                     /** 2.2.47: platform label on a bridged chat (WhatsApp, Signal, iMessage). Empty for KeyLine. */
                     val platformLabel: String = "",
                     /** 2.2.47: last activity, used only to order the combined chat list. */
                     val sortMs: Long = 0L)
data class MeUi(val displayName: String, val handle: String, val keylineId: String, val link: String?, val avatar: ImageBitmap? = null, val versionName: String = "")
enum class NewAction { NEW_CHAT, SCAN_QR, PRIVATE_GROUP, PUBLIC_GROUP, GET_NUMBER }
enum class CallDir { IN, OUT, MISSED }
/** Keyline 1.1.0: how the last call actually went (null = not recorded, e.g. missed or before 1.1.0). */
enum class CallRoute { TOR, RELAY, DIRECT }
data class CallRowUi(val id: String, val contactKey: Long, val name: String, val time: String, val dir: CallDir, val video: Boolean, val badge: BadgeState,
    val route: CallRoute? = null, val historyKey: String? = null)
/** Keyline 1.1.0 (Legal 14.1): a call row's pill names exactly Tor, Relay or Direct; no pill when the route isn't known. */
fun callRoutePill(c: CallRowUi): Pair<String, Color>? {
    if (c.badge == BadgeState.NOT_SECURE) return badgeLabel(c.badge) to badgeColor(c.badge)
    val r = c.route ?: if (c.badge == BadgeState.SECURE) CallRoute.TOR else null // pre-1.1.0 record: SECURE was only ever Tor
    return when (r) { CallRoute.TOR -> CALL_ROUTE_TOR to KeylineColors.Accent; CallRoute.RELAY -> CALL_ROUTE_RELAY to KeylineColors.Amber
        CallRoute.DIRECT -> CALL_ROUTE_DIRECT to KeylineColors.Amber; null -> null }
}
const val CALL_ROUTE_TOR = "Tor"
const val CALL_ROUTE_RELAY = "Relay"
const val CALL_ROUTE_DIRECT = "Direct"

const val SECURE_CALL_LABEL = "Secure call"
const val HIDE_IP_FLASH = "Turn on a VPN or relay to hide your IP."
const val MOVED_TO_RELAY_FLASH = "Call moved to relay"

@Composable
fun SecureCallPill(call: CallRowUi) {
    Row(
        Modifier.clip(CircleShape).background(Color(0xFF6DD58C).copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp).testTag("kl-secure-call"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(SECURE_CALL_LABEL, color = Color(0xFF6DD58C), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** [place], [ref] and [detail]: More > Contacts rows from other platforms (see KeylineAllContacts.kt). KeyLine rows keep the defaults. */
data class ContactUi(val key: Long, val name: String, val place: ContactPlace = ContactPlace.KEYLINE, val ref: String = "", val detail: String = "")

fun badgeLabel(b: BadgeState) = when (b) {
    BadgeState.SECURE -> "Private · Tor"; BadgeState.PARTIAL -> "Relay"; BadgeState.NOT_SECURE -> "Not secure"; BadgeState.CHECKING -> "Checking"
}
fun badgeColor(b: BadgeState) = when (b) {
    BadgeState.SECURE -> KeylineColors.Accent; BadgeState.PARTIAL -> KeylineColors.Amber; BadgeState.NOT_SECURE -> KeylineColors.Red; BadgeState.CHECKING -> KeylineColors.Muted
}

// ---------------- scaffold ----------------

/**
 * Main screen after setup: top bar (logo + wordmark, profile avatar → Profile & QR), search, 4-tab bottom navigation.
 * Content is slotted so the app can plug in its live chat list while tests render sample rows.
 */
@Composable
fun KeylineHomeScreen(
    me: MeUi, tab: HomeTab, onTab: (HomeTab) -> Unit, query: String, onQuery: (String) -> Unit,
    onProfile: () -> Unit, onNewAction: (NewAction) -> Unit, unreadChats: Int = 0, missedCalls: Int = 0,
    chats: @Composable (query: String) -> Unit, calls: @Composable (query: String) -> Unit,
    numbers: @Composable () -> Unit, contacts: @Composable (query: String) -> Unit, settings: @Composable () -> Unit,
    fabExpandedInitially: Boolean = false, settingsOpenInitially: Boolean = false, onAddNumber: () -> Unit = {},
    initialCommMode: CommMode = CommMode.DEFAULT, carrierNumberActive: Boolean = false, onCommModeChange: (CommMode) -> Unit = {},
    transport: ConnectionTransport = ConnectionTransport.WIFI,
    showGetANumber: Boolean = pc.android.KeylineFeatures.GET_A_NUMBER,
    /** Keyline 2.0: the existing privacy-status chip (quiet lock, or the amber/red chip), shown on the Chats top bar. */
    privacyChip: (@Composable () -> Unit)? = null,
    /** KeyLine 2.1: the Mesh network section of the More tab (offline screen; see KeylineMesh.kt). */
    mesh: @Composable () -> Unit = { MeshNetworkScreenForApp() },
    /** KeyLine 2.1: the Gear section of the More tab (offline screen; see KeylineGear.kt). Its argument switches to Mesh network. */
    gear: (@Composable (openMesh: () -> Unit) -> Unit)? = null,
    initialMoreSection: MoreSection = MoreSection.CONTACTS,
    /** 2.2.18: My Number tab on the bottom bar, left of Calls. Only when Phone Link is in the build. */
    showMyNumber: Boolean = pc.android.phonelinkentry.PhoneLinkEntry.AVAILABLE,
    /** 2.2.41 Add contact: platforms in the picker (tests pass their own list). */
    addContactPlatforms: List<AddContactPlatform> = addContactPlatforms(),
    /** Unread My Number texts for its badge; null = read them from Phone Link (renders and tests pass a number). */
    myNumberUnread: Int? = null,
) {
    // 2.2.18 (owner, Dec 17, 2026: "i want my number, on the bottom left menu/tab on the home screen. not hiddin in the 3 dots up top."):
    // My Number moved from the top-left menu to the bottom bar, left of Calls. The top menu is gone.
    var myNumberOpen by rememberSaveable { mutableStateOf(false) }
    var myNumberOpenSeq by rememberSaveable { mutableStateOf(0) }
    // Return-to-app unlock link (after paying KeyLine): open My Number, which finishes the unlock.
    if (showMyNumber) {
        val openReq by pc.android.phonelinkentry.PhoneLinkEntry.openRequest.collectAsState()
        // 2.2.39: counts fresh opens of My Number (saved across rotation), so My Number can start on Texts again after Setup was viewed.
        LaunchedEffect(openReq) { if (openReq) { if (!myNumberOpen) myNumberOpenSeq++; myNumberOpen = true; pc.android.phonelinkentry.PhoneLinkEntry.openRequest.value = false } }
    }
    val myNumber = if (showMyNumber) MyNumberTab(myNumberUnread ?: pc.android.phonelinkentry.PhoneLinkEntry.phoneBadge()) { if (!myNumberOpen) myNumberOpenSeq++; myNumberOpen = true } else null
    // 2.2.39: on the Calls / Texts / Setup page the bottom tabs stay visible under My Number.
    var myNumberTabsPage by remember { mutableStateOf(false) }
    val barUnderMyNumber = showMyNumber && myNumberOpen && myNumberTabsPage
    // 2.2.41 Add contact: the picker sits over home; it hides while My Number (setup) is open on top of it.
    var addContactOpen by rememberSaveable { mutableStateOf(false) }
    val otherAppsCover = remember { OtherAppsCoverState() }
    CompositionLocalProvider(LocalOtherAppsCover provides otherAppsCover) {
    Box(Modifier.fillMaxSize()) {
        KeylineHomeScaffold(me, tab, onTab, query, onQuery, onProfile, onNewAction, unreadChats, missedCalls, chats, calls, numbers, contacts, settings,
            fabExpandedInitially, settingsOpenInitially, onAddNumber, initialCommMode, carrierNumberActive, onCommModeChange, transport, showGetANumber,
            privacyChip, mesh, gear, initialMoreSection, onMenu = null, myNumber = myNumber, onAddContact = { addContactOpen = true })
        if (addContactOpen && !(showMyNumber && myNumberOpen)) AddContactFlow(
            onClose = { addContactOpen = false },
            onKeyline = { onNewAction(NewAction.NEW_CHAT) },
            platforms = addContactPlatforms,
        )
        if (showMyNumber && myNumberOpen) Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().then(if (barUnderMyNumber) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                pc.android.phonelinkentry.PhoneLinkEntry.Host(onBack = { myNumberOpen = false }, onTabsPage = { myNumberTabsPage = it }, openSeq = myNumberOpenSeq)
            }
            if (barUnderMyNumber) KeylineBottomBar(tab, { myNumberOpen = false; onTab(it) }, unreadChats, missedCalls, showNumbers = showGetANumber,
                myNumber = myNumber, myNumberSelected = true)
        }
        val coverScreen = otherAppsCover.screen
        if (otherAppsCover.visible && coverScreen != null && tab == HomeTab.CHATS && !(showMyNumber && myNumberOpen) && !addContactOpen) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            Box(
                Modifier.fillMaxSize().padding(bottom = with(density) { otherAppsCover.bottomBarPx.toDp() }),
            ) { coverScreen() }
        }
    }
    }
}

/** 2.2.18 My Number bottom-bar tab: its unread count and what a tap does. */
class MyNumberTab(val unread: Int, val onOpen: () -> Unit)

const val MY_NUMBER_TAB_LABEL = "My Number"

/** Badge text for a bottom-bar icon: none at 0, the count up to 99, then "99+". */
fun badgeText(count: Int): String? = when { count <= 0 -> null; count > 99 -> "99+"; else -> count.toString() }

/** Bottom-bar labels, left to right. My Number (when shown) is first: bottom-left, directly left of Calls. */
fun bottomBarLabels(showNumbers: Boolean, showMyNumber: Boolean): List<String> =
    (if (showMyNumber) listOf(MY_NUMBER_TAB_LABEL) else emptyList()) + HomeTab.entries.filter { it != HomeTab.NUMBERS || showNumbers }.map { it.label }

@Composable
private fun KeylineHomeScaffold(
    me: MeUi, tab: HomeTab, onTab: (HomeTab) -> Unit, query: String, onQuery: (String) -> Unit,
    onProfile: () -> Unit, onNewAction: (NewAction) -> Unit, unreadChats: Int, missedCalls: Int,
    chats: @Composable (query: String) -> Unit, calls: @Composable (query: String) -> Unit,
    numbers: @Composable () -> Unit, contacts: @Composable (query: String) -> Unit, settings: @Composable () -> Unit,
    fabExpandedInitially: Boolean, settingsOpenInitially: Boolean, onAddNumber: () -> Unit,
    initialCommMode: CommMode, carrierNumberActive: Boolean, onCommModeChange: (CommMode) -> Unit,
    transport: ConnectionTransport,
    showGetANumber: Boolean,
    privacyChip: (@Composable () -> Unit)?,
    mesh: @Composable () -> Unit,
    gear: (@Composable (openMesh: () -> Unit) -> Unit)?,
    initialMoreSection: MoreSection,
    onMenu: (() -> Unit)?,
    myNumber: MyNumberTab? = null,
    onAddContact: () -> Unit = {},
) {
    var fabOpen by remember { mutableStateOf(fabExpandedInitially) }
    var moreSection by rememberSaveable { mutableStateOf(initialMoreSection) }
    var commMode by rememberSaveable { mutableStateOf(initialCommMode) }
    val goTab: (HomeTab) -> Unit = { fabOpen = false; onTab(it) }
    Scaffold(
        containerColor = KeylineColors.Obsidian,
        topBar = { KeylineTopBar(me, tab, onProfile = onProfile, privacyChip = privacyChip, onScanQr = { fabOpen = false; onNewAction(NewAction.SCAN_QR) }, onMenu = onMenu) },
        bottomBar = {
            val cover = LocalOtherAppsCover.current
            Box(Modifier.onGloballyPositioned { if (cover != null) cover.bottomBarPx = it.size.height }) {
                KeylineBottomBar(tab, goTab, unreadChats, missedCalls, showNumbers = showGetANumber, myNumber = myNumber?.let { m -> MyNumberTab(m.unread) { fabOpen = false; m.onOpen() } })
            }
        },
        floatingActionButton = {
            when (tab) {
                HomeTab.CHATS -> NewActionFab(fabOpen, { fabOpen = it }, showGetANumber = showGetANumber, onAddContact = onAddContact) { fabOpen = false; onNewAction(it) }
                HomeTab.NUMBERS -> if (showGetANumber) FloatingActionButton(onAddNumber, containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk, shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.testTag("kl-fab-add-number")) { Icon(Icons.Default.Add, "Add number") }
                else -> {}
            }
        },
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (tab == HomeTab.CHATS || tab == HomeTab.CALLS || (tab == HomeTab.CONTACTS && moreSection == MoreSection.CONTACTS)) {
                KeylineSearchBar(query, onQuery)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { CompositionLocalProvider(LocalCommMode provides commMode, LocalConnectionTransport provides transport) {
                when (tab) {
                    HomeTab.CHATS -> chats(query); HomeTab.CALLS -> calls(query); HomeTab.NUMBERS -> if (showGetANumber) numbers() else chats(query); HomeTab.CONTACTS -> MoreTab(moreSection, { moreSection = it }, contacts = { contacts(query) }, mesh = mesh,
                        gear = { val open = { moreSection = MoreSection.MESH }; if (gear != null) gear(open) else GearScreenForApp(onOpenMesh = open) })
                }
            } }
        }
    }
}

/** KeyLine 2.0 (owner: option C, keep Public group and label it). 14.1 option-3 wording, approved 27 Nov 2026. */
const val PUBLIC_GROUP_FAB_LABEL = "Not end-to-end encrypted"

/** Home top-bar title (27 Nov 2026: "everything changes to KeyLine"). */
const val HOME_TITLE = "KeyLine"

@Composable
fun KeylineTopBar(me: MeUi, tab: HomeTab, onProfile: () -> Unit, privacyChip: (@Composable () -> Unit)? = null, onScanQr: (() -> Unit)? = null, onMenu: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(KeylineColors.Obsidian).statusBarsPadding().padding(start = if (onMenu != null) 4.dp else 16.dp, end = 10.dp, top = 8.dp, bottom = 6.dp).testTag("kl-topbar"),
        verticalAlignment = Alignment.CenterVertically) {
        // Left side menu button (only with Phone Link in the build).
        if (onMenu != null) {
            IconButton(onMenu, Modifier.size(40.dp).testTag("kl-menu-button")) { Icon(Icons.Default.Menu, "Menu", tint = KeylineColors.Text) }
            Spacer(Modifier.width(4.dp))
        }
        Image(painterResource(R.drawable.keyline_logo), "KeyLine", Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(10.dp))
        if (onMenu != null) {
            // With the menu button the title has less room: keep it on one line and shrink it only as far as needed (never above 24sp).
            TopBarTitleFit(if (tab == HomeTab.CHATS) HOME_TITLE else tab.label, Modifier.weight(1f))
        } else
        Text(if (tab == HomeTab.CHATS) HOME_TITLE else tab.label, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.weight(1f).testTag("kl-home-title"))
        // 2.2.12: camera on the Chats top bar opens the QR scanner (like WhatsApp)
        if (tab == HomeTab.CHATS && onScanQr != null) IconButton(onScanQr, Modifier.size(42.dp).testTag("kl-top-scan")) { Icon(KeylineIcons.Camera, "Scan QR code", tint = KeylineColors.Text) }
        if (tab == HomeTab.CHATS && privacyChip != null) { privacyChip(); Spacer(Modifier.width(6.dp)) }
        Box(Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onProfile).testTag("kl-profile-button"), contentAlignment = Alignment.Center) {
            Avatar(me.displayName, me.avatar, 36.dp, ring = true)
            Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(KeylineColors.Obsidian), contentAlignment = Alignment.Center) {
                Icon(KeylineIcons.Qr, "Profile", Modifier.size(11.dp), tint = KeylineColors.Accent)
            }
        }
    }
}

@Composable
fun KeylineSearchBar(query: String, onQuery: (String) -> Unit) = KeylineSearchBarWith(query, onQuery, SEARCH_PLACEHOLDER)

/** Same search bar with its own hint text (2.2.38: the Phone Link tabs). */
@Composable
fun KeylineSearchBarWith(query: String, onQuery: (String) -> Unit, placeholder: String, focusRequester: androidx.compose.ui.focus.FocusRequester? = null) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh)
        .padding(horizontal = 14.dp).testTag("kl-search"), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Search, null, tint = KeylineColors.Muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(placeholder, color = KeylineColors.Dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(query, onQuery, singleLine = true, textStyle = LocalTextStyle.current.copy(color = KeylineColors.Text, fontSize = 15.sp),
                cursorBrush = SolidColor(KeylineColors.Accent), modifier = Modifier.fillMaxWidth().then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier).testTag("kl-search-input"))
        }
        if (query.isNotEmpty()) IconButton({ onQuery("") }, Modifier.size(32.dp)) { Icon(Icons.Default.Clear, "Clear", tint = KeylineColors.Muted) }
    }
}

@Composable
fun KeylineBottomBar(tab: HomeTab, onTab: (HomeTab) -> Unit, unreadChats: Int, missedCalls: Int, showNumbers: Boolean = pc.android.KeylineFeatures.GET_A_NUMBER,
                     myNumber: MyNumberTab? = null, myNumberSelected: Boolean = false) {
    val itemColors = NavigationBarItemDefaults.colors(selectedIconColor = KeylineColors.AccentInk, indicatorColor = KeylineColors.Accent,
        selectedTextColor = KeylineColors.Text, unselectedIconColor = KeylineColors.Muted, unselectedTextColor = KeylineColors.Muted)
    NavigationBar(containerColor = KeylineColors.Surface, tonalElevation = 0.dp, modifier = Modifier.testTag("kl-bottom-nav")) {
        // 2.2.18: My Number first (bottom-left), directly left of Calls. It opens the My Number screens on top of home.
        if (myNumber != null) NavigationBarItem(selected = myNumberSelected, onClick = myNumber.onOpen, modifier = Modifier.testTag("kl-tab-my-number"),
            icon = { TabBadge(myNumber.unread, "kl-badge-my-number", selected = myNumberSelected) { Icon(KeylineIcons.Dialpad, null) } },
            label = { Text(MY_NUMBER_TAB_LABEL, maxLines = 1, softWrap = false) },
            colors = itemColors)
        HomeTab.entries.filter { it != HomeTab.NUMBERS || showNumbers }.forEach { t ->
            val icon: ImageVector = when (t) { HomeTab.CHATS -> KeylineIcons.Chat; HomeTab.CALLS -> Icons.Default.Call; HomeTab.NUMBERS -> KeylineIcons.Dialpad; HomeTab.CONTACTS -> MoreIcons.More }
            val badge = when (t) { HomeTab.CHATS -> unreadChats; HomeTab.CALLS -> missedCalls; else -> 0 }
            val sel = t == tab && !myNumberSelected
            NavigationBarItem(selected = sel, onClick = { onTab(t) }, modifier = Modifier.testTag("kl-tab-${t.name.lowercase()}"),
                icon = { TabBadge(badge, "kl-badge-${t.name.lowercase()}", selected = sel) { Icon(icon, null) } },
                label = { Text(t.label, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = KeylineColors.AccentInk, indicatorColor = KeylineColors.Accent,
                    selectedTextColor = KeylineColors.Text, unselectedIconColor = KeylineColors.Muted, unselectedTextColor = KeylineColors.Muted))
        }
    }
}

/** 2.2.18 unread badge above a bottom-bar icon (Material3 BadgedBox, existing accent colours). Nothing at 0; "99+" above 99. */
@Composable
fun TabBadge(count: Int, tag: String, selected: Boolean = false, icon: @Composable () -> Unit) {
    val text = badgeText(count)
    // On the selected (accent) tab the colours swap so the badge stays visible.
    BadgedBox(badge = { if (text != null) Badge(containerColor = if (selected) KeylineColors.AccentInk else KeylineColors.Accent,
        contentColor = if (selected) KeylineColors.Accent else KeylineColors.AccentInk, modifier = Modifier.testTag(tag)) { Text(text) } }) { icon() }
}

@Composable
fun NewActionFab(open: Boolean, onOpen: (Boolean) -> Unit, showGetANumber: Boolean = pc.android.KeylineFeatures.GET_A_NUMBER, onAddContact: () -> Unit = {}, onAction: (NewAction) -> Unit) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AnimatedVisibility(open) {
            Column(Modifier.width(260.dp).clip(RoundedCornerShape(20.dp)).background(KeylineColors.SurfaceHigh).border(1.dp, KeylineColors.Outline, RoundedCornerShape(20.dp))
                .padding(vertical = 6.dp).testTag("kl-new-menu")) {
                FabItem(KeylineIcons.PersonAdd, ADD_CONTACT_LABEL, null, "kl-new-add-contact") { onOpen(false); onAddContact() }
                FabItem(Icons.Default.Person, "New chat", null, "kl-new-chat") { onAction(NewAction.NEW_CHAT) }
                FabItem(KeylineIcons.Qr, "Scan QR code", null, "kl-new-scan") { onAction(NewAction.SCAN_QR) }
                FabItem(Icons.Default.Lock, "New private group", "Private" to KeylineColors.Blue, "kl-new-private-group") { onAction(NewAction.PRIVATE_GROUP) }
                FabItem(KeylineIcons.Globe, "New public group", "Public" to KeylineColors.Amber, "kl-new-public-group", sub = PUBLIC_GROUP_FAB_LABEL) { onAction(NewAction.PUBLIC_GROUP) }
                if (showGetANumber) FabItem(KeylineIcons.Dialpad, "Get a number", null, "kl-new-number") { onAction(NewAction.GET_NUMBER) }
            }
        }
        FloatingActionButton({ onOpen(!open) }, containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.testTag("kl-fab")) { Icon(if (open) Icons.Default.Close else Icons.Default.Add, "New") }
    }
}

@Composable
private fun FabItem(icon: ImageVector, label: String, badge: Pair<String, Color>?, tag: String, sub: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = KeylineColors.Accent, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(14.dp))
        if (sub == null) Text(label, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        else Column(Modifier.weight(1f)) {
            Text(label, color = KeylineColors.Text, fontSize = 15.sp)
            Text(sub, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("$tag-label")) // same muted subtitle as Settings rows (SettingRow)
        }
        badge?.let { (t, c) -> RecommendedPill(t, c) }
    }
}

// ---------------- rows ----------------

private val avatarPalette = listOf(Color(0xFF2B6CB0), Color(0xFF2F855A), Color(0xFF9F7AEA), Color(0xFFDD6B20), Color(0xFFD53F8C), Color(0xFF319795), Color(0xFF805AD5))

@Composable
fun Avatar(name: String, img: ImageBitmap?, size: androidx.compose.ui.unit.Dp, ring: Boolean = false, icon: ImageVector? = null) {
    val m = Modifier.size(size).clip(CircleShape).then(if (ring) Modifier.border(1.5.dp, KeylineColors.Accent, CircleShape) else Modifier)
    if (img != null) Image(img, name, m, contentScale = ContentScale.Crop)
    else Box(m.background(avatarPalette[(name.hashCode() and 0x7fffffff) % avatarPalette.size]), contentAlignment = Alignment.Center) {
        if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.5f))
        else Text(name.trim().split(Regex("\\s+")).take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifEmpty { "?" },
            color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.38f).sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatRow(r: ChatRowUi, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel).padding(horizontal = 16.dp, vertical = 10.dp).testTag("kl-chat-row"),
        verticalAlignment = Alignment.CenterVertically) {
        Avatar(r.title, r.avatar, 52.dp, icon = when (r.kind) { ChatKind.PRIVATE_GROUP, ChatKind.PUBLIC_GROUP -> KeylineIcons.Group; ChatKind.NOTES -> Icons.Default.Edit; else -> null })
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (r.platformLabel.isNotEmpty()) { Spacer(Modifier.width(6.dp)); RecommendedPill(r.platformLabel, KeylineColors.Blue) }
                when (r.kind) {
                    ChatKind.PUBLIC_GROUP -> { Spacer(Modifier.width(6.dp)); RecommendedPill("Public", KeylineColors.Amber) }
                    ChatKind.PRIVATE_GROUP -> { Spacer(Modifier.width(6.dp)); RecommendedPill("Private", KeylineColors.Blue) }
                    ChatKind.REQUEST -> { Spacer(Modifier.width(6.dp)); RecommendedPill("Request", KeylineColors.Accent) }
                    else -> {}
                }
                Spacer(Modifier.weight(1f, fill = r.kind == ChatKind.DIRECT || r.kind == ChatKind.NOTES || r.kind == ChatKind.PENDING))
                Text(r.time, color = if (r.unread > 0) KeylineColors.Accent else KeylineColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                Text(r.preview, color = KeylineColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (r.unread > 0) Box(Modifier.padding(start = 8.dp).defaultMinSize(22.dp, 22.dp).clip(CircleShape).background(if (r.muted) KeylineColors.Dim else KeylineColors.Accent).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center) { Text(if (r.unread > 99) "99+" else "${r.unread}", color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/**
 * Home-list swipe directions use Material 3 start/end, not physical left/right.
 *
 * LTR: swipe right (StartToEnd) = Reply; swipe left (EndToStart) = Delete.
 * RTL: those physical directions swap so Delete stays on the trailing/end edge
 * (Gmail / Material convention): swipe left = Reply, swipe right = Delete.
 */
fun chatListSwipeIsDelete(value: SwipeToDismissBoxValue): Boolean =
    value == SwipeToDismissBoxValue.EndToStart

fun chatListSwipeIsReply(value: SwipeToDismissBoxValue): Boolean =
    value == SwipeToDismissBoxValue.StartToEnd

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRowsList(
    rows: List<ChatRowUi>,
    query: String,
    onOpen: (ChatRowUi) -> Unit,
    onSearchAction: ((String) -> Unit)? = null,
    onDelete: ((ChatRowUi) -> Unit)? = null,
    onReply: ((ChatRowUi) -> Unit)? = null,
    onGetConnected: (() -> Unit)? = null,
    optionsMenu: (@Composable (ChatRowUi, MutableState<Boolean>) -> Unit)? = null,
    deliveryFix: HomeDeliveryFix? = null, onDeliveryFix: () -> Unit = {},
    chatsPaused: Boolean = false, onTurnOnChats: () -> Unit = {},
    /** 2.2.12: the one-time "Keep KeyLine running" checklist (null = not shown). */
    keepRunning: (@Composable () -> Unit)? = null,
) {
    val shown = remember(rows, query) { filterRows(rows, query) }
    LazyColumn(Modifier.fillMaxSize().testTag("kl-chats-list"), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (chatsPaused) item(key = "kl-chats-paused") { ChatsPausedRow(onTurnOnChats) } // 2.0.1
        if (deliveryFix != null && query.isBlank()) item(key = "kl-delivery-fix") { HomeDeliveryFixRow(deliveryFix, onDeliveryFix) }
        if (keepRunning != null && query.isBlank()) item(key = "kl-keep-running") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { keepRunning() } }
        if (query.isNotBlank() && onSearchAction != null) item { SearchActionRow(query, onSearchAction) }
        items(shown, key = { it.id }) { row ->
            val showMenu = remember { mutableStateOf(false) }
            Box {
                ChatRowSwipe(
                    row,
                    onOpen = { onOpen(row) },
                    onDelete = onDelete?.let { cb -> { cb(row) } },
                    onReply = onReply?.let { cb -> { cb(row) } },
                    onLongClick = if (optionsMenu != null) ({ showMenu.value = true }) else null,
                )
                optionsMenu?.invoke(row, showMenu)
            }
        }
        if (shown.isEmpty() && query.isBlank()) item { EmptyChats(onGetConnected) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRowSwipe(
    row: ChatRowUi,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    initialReveal: SwipeToDismissBoxValue = SwipeToDismissBoxValue.Settled,
    snapBackOnAction: Boolean = true,
) {
    val enableDelete = onDelete != null && row.deletable
    val enableReply = onReply != null && row.replyable
    if (!enableDelete && !enableReply) {
        ChatRow(row, onOpen, onLongClick)
        return
    }
    val swipe = rememberKeylineSwipe(
        initialValue = initialReveal,
        confirmValueChange = { value ->
            when {
                chatListSwipeIsDelete(value) && enableDelete -> { onDelete!!.invoke(); !snapBackOnAction }
                chatListSwipeIsReply(value) && enableReply -> { onReply!!.invoke(); !snapBackOnAction }
                value == SwipeToDismissBoxValue.Settled -> true
                else -> false
            }
        },
    )
    val state = swipe.state
    SwipeToDismissBox(
        state = state,
        modifier = Modifier
            .then(swipe.modifier)
            .testTag("kl-chat-swipe")
            .semantics {
                val actions = buildList {
                    if (enableReply) add(CustomAccessibilityAction("Reply") { onReply!!.invoke(); true })
                    if (enableDelete) add(CustomAccessibilityAction("Delete") { onDelete!!.invoke(); true })
                }
                if (actions.isNotEmpty()) customActions = actions
            },
        enableDismissFromStartToEnd = enableReply,
        enableDismissFromEndToStart = enableDelete,
        backgroundContent = { ChatRowSwipeBackground(state.dismissDirection) },
    ) {
        ChatRow(row, onOpen, onLongClick)
    }
}

@Composable
fun ChatRowSwipeBackground(direction: SwipeToDismissBoxValue) {
    val delete = chatListSwipeIsDelete(direction)
    val reply = chatListSwipeIsReply(direction)
    val color = when {
        delete -> KeylineColors.Red
        reply -> KeylineColors.Accent
        else -> Color.Transparent
    }
    val alignment = when {
        delete -> Alignment.CenterEnd
        reply -> Alignment.CenterStart
        else -> Alignment.Center
    }
    Box(Modifier.fillMaxSize().background(color).testTag("kl-chat-swipe-bg"), contentAlignment = alignment) {
        when {
            delete -> Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.White, modifier = Modifier.padding(horizontal = 24.dp).testTag("kl-chat-swipe-delete-icon"))
            reply -> Icon(KeylineIcons.Reply, contentDescription = "Reply", tint = KeylineColors.AccentInk, modifier = Modifier.padding(horizontal = 24.dp).testTag("kl-chat-swipe-reply-icon"))
        }
    }
}

/** Mid-swipe look for SIMULATED screenshot renders (full dismiss would slide the row off-screen). */
@Composable
fun ChatRowSwipeReveal(row: ChatRowUi, reveal: SwipeToDismissBoxValue, offsetDp: Int = 96) {
    // Size to the row (matchParentSize), not the whole screen — fillMaxSize in the background
    // would otherwise expand this preview to the remaining home content height.
    Box(Modifier.fillMaxWidth().testTag("kl-chat-swipe-reveal")) {
        Box(Modifier.matchParentSize()) { ChatRowSwipeBackground(reveal) }
        Box(Modifier.offset(x = (if (chatListSwipeIsDelete(reveal)) -offsetDp else offsetDp).dp).background(KeylineColors.Obsidian)) {
            ChatRow(row, {})
        }
    }
}

fun filterRows(rows: List<ChatRowUi>, query: String): List<ChatRowUi> {
    val q = query.trim().removePrefix("@").lowercase(); if (q.isEmpty()) return rows
    return rows.filter { it.title.lowercase().contains(q) || it.preview.lowercase().contains(q) }
}

/** What the search box can do beyond filtering: connect via a pasted link. */
fun searchActionLabel(query: String): String? {
    val q = query.trim()
    return when {
        q.startsWith("simplex:", true) || q.startsWith("https://", true) || q.startsWith("keyline://", true) -> "Connect via this link"
        else -> null
    }
}

@Composable
fun SearchActionRow(query: String, onAction: (String) -> Unit) {
    val label = searchActionLabel(query) ?: return
    Row(Modifier.fillMaxWidth().clickable { onAction(query.trim()) }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("kl-search-action"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(KeylineColors.Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Add, null, tint = KeylineColors.Accent)
        }
        Spacer(Modifier.width(14.dp)); Text(label, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun EmptyChats(onGetConnected: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().testTag("kl-empty-chats"),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(KeylineIcons.Chat, null, tint = KeylineColors.Dim, modifier = Modifier.padding(top = 36.dp).size(48.dp))
    Text("No chats yet", color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    Text("Tap + to start a chat, or share your QR from the top-right.", color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 36.dp, vertical = 4.dp))
    if (onGetConnected != null) GetConnectedHomeRow(onGetConnected, Modifier.padding(top = 16.dp, bottom = 8.dp))
}

// ---------------- calls ----------------

@Composable
fun CallsTab(recent: List<CallRowUi>, contacts: List<ContactUi>, query: String, onSearchAction: ((String) -> Unit)? = null, onGetConnected: (() -> Unit)? = null, onDelete: ((CallRowUi) -> Unit)? = null, onReply: ((CallRowUi) -> Unit)? = null, onCall: (contactKey: Long, video: Boolean) -> Unit) {
    var pendingDelete by remember { mutableStateOf<CallRowUi?>(null) }
    val mode = LocalCommMode.current
    val q = query.trim().removePrefix("@").lowercase()
    val r = recent.filter { q.isEmpty() || it.name.lowercase().contains(q) }
    val c = contacts.filter { q.isEmpty() || it.name.lowercase().contains(q) }
    LazyColumn(Modifier.fillMaxSize().testTag("kl-calls-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (query.isNotBlank() && onSearchAction != null) item { SearchActionRow(query, onSearchAction) }
        item { Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionHeader("Recent") }
            Text(mode.callCta, color = mode.color, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp).testTag("kl-call-cta-label"))
        } }
        if (r.isEmpty()) item {
            Column {
                Text("No calls yet.", color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-calls-empty"))
                if (onGetConnected != null) GetConnectedHomeRow(onGetConnected)
            }
        }
        items(r, key = { it.id }) { call ->
            CallRowSwipe(
                onDelete = if (onDelete != null) ({ pendingDelete = call }) else null,
                onReply = if (onReply != null) ({ onReply(call) }) else null,
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp).testTag("kl-call-row"), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(call.name, null, 48.dp); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(call.name, color = if (call.dir == CallDir.MISSED) KeylineColors.Red else KeylineColors.Text, fontWeight = FontWeight.SemiBold)
                        val dirIcon = when (call.dir) { CallDir.IN -> KeylineIcons.CallReceived; CallDir.OUT -> KeylineIcons.CallMade; CallDir.MISSED -> KeylineIcons.CallMissed }
                        val dirTint = if (call.dir == CallDir.MISSED) KeylineColors.Red else KeylineColors.Accent
                        // 2.2.6: no "video" word (the row's video icon already says it). The time fills and gives way (ellipsis) so the
                        // Secure call pill keeps one line and lines up at the same end x on every row, just before the call button.
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(dirIcon, null, tint = dirTint, modifier = Modifier.size(15.dp))
                            Text(" ${call.time}", color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).testTag("kl-call-time"))
                            if (call.dir != CallDir.MISSED) {
                                Spacer(Modifier.width(8.dp))
                                SecureCallPill(call)
                            }
                        }
                    }
                    IconButton({ onCall(call.contactKey, call.video) }, Modifier.testTag("kl-call-again")) { Icon(if (call.video) KeylineIcons.Video else Icons.Default.Call, mode.callCta, tint = mode.color) }
                }
            }
        }
        item { SectionHeader("Contacts") }
        if (c.isEmpty()) item { Text("Your contacts appear here.", color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        items(c, key = { "contact-" + it.key }) { ct ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(ct.name, null, 44.dp); Spacer(Modifier.width(14.dp))
                Text(ct.name, color = KeylineColors.Text, modifier = Modifier.weight(1f))
                IconButton({ onCall(ct.key, false) }, Modifier.testTag("kl-voice-call")) { Icon(Icons.Default.Call, "${mode.callCta} (voice)", tint = mode.color) }
                IconButton({ onCall(ct.key, true) }, Modifier.testTag("kl-video-call")) { Icon(KeylineIcons.Video, "${mode.callCta} (video)", tint = mode.color) }
            }
        }
    }
    pendingDelete?.let { call ->
        CallDeleteConfirm(
            onConfirm = { onDelete?.invoke(call); pendingDelete = null },
            onCancel = { pendingDelete = null },
        )
    }
}

@Composable
fun SectionHeader(t: String) = Text(t.uppercase(), color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
    modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun ContactsTab(contacts: List<ContactUi>, query: String, onOpen: (ContactUi) -> Unit = {}, onCall: (contactKey: Long, video: Boolean) -> Unit = { _, _ -> },
                onScanQr: () -> Unit = {},
                onSearchAction: ((String) -> Unit)? = null,
                optionsMenu: (@Composable (ContactUi, MutableState<Boolean>) -> Unit)? = null,
                /** More > Contacts shows every platform: "Show phone contacts" chip while the phone's contacts aren't allowed yet. */
                onShowPhoneContacts: (() -> Unit)? = null) {
    val mode = LocalCommMode.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val q = query.trim().removePrefix("@").lowercase()
    val c = contacts.filter { contactMatchesQuery(it, query) }
    val groups = remember(c) { groupContactsByLetter(c) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showIndex = q.isEmpty() && c.isNotEmpty()
    // Label KeyLine rows only when other platforms are in the list, so a KeyLine-only list looks as before.
    val mixed = remember(contacts) { contacts.any { it.place != ContactPlace.KEYLINE } }
    // Items before the first letter header: optional search-action row, then the Scan QR chip.
    val prefixItems = (if (query.isNotBlank() && onSearchAction != null) 1 else 0) + 1
    val headerIndex = remember(groups, prefixItems) { contactLetterToIndex(groups, prefixItems) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp, end = if (showIndex) 36.dp else 0.dp),
            modifier = Modifier.fillMaxSize().imePadding().testTag("kl-contacts-list"),
        ) {
            if (query.isNotBlank() && onSearchAction != null) item { SearchActionRow(query, onSearchAction) }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AddContactChip(Icons.Default.Add, "Scan QR", "kl-contact-add-qr", onScanQr)
                    if (onShowPhoneContacts != null) AddContactChip(Icons.Default.Person, "Show phone contacts", "kl-contact-show-phone", onShowPhoneContacts)
                }
            }
            if (c.isEmpty()) {
                item { SectionHeader("Contacts") }
                item { Text(if (query.isBlank()) "No contacts yet. Scan a QR code or share your invite link." else "No contacts found.", color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-contacts-empty")) }
            } else {
                groups.forEach { group ->
                    item(key = "letter-${group.letter}") {
                        Box(Modifier.testTag("kl-contact-letter-${group.letter}")) { SectionHeader(group.letter.toString()) }
                    }
                    items(group.contacts, key = { it.rowId() }) { ct ->
                        val showMenu = remember { mutableStateOf(false) }
                        val copyNumber = remember(ct) { ContactNumberCopy.number(ct) }
                        Box {
                            Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(ct) },
                                onLongClickLabel = if (copyNumber != null) "Copy number" else null,
                                onLongClick = { if (copyNumber != null) ContactNumberCopy.copy(ctx, copyNumber) else if (optionsMenu != null) showMenu.value = true }).padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-contact-row"), verticalAlignment = Alignment.CenterVertically) {
                                Avatar(ct.name, null, 48.dp); Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(ct.name, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (ct.place != ContactPlace.KEYLINE || mixed) Text(
                                        if (ct.detail.isNotBlank() && ct.detail != ct.name) ct.place.label + " · " + ct.detail else ct.place.label,
                                        color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("kl-contact-place-" + ct.place.name.lowercase()),
                                    )
                                }
                                // Call buttons are KeyLine calls: only on KeyLine contacts, never on another platform's row.
                                if (ct.place == ContactPlace.KEYLINE) {
                                    IconButton({ onCall(ct.key, false) }, Modifier.testTag("kl-contact-voice")) { Icon(Icons.Default.Call, "${mode.callCta} (voice)", tint = mode.color) }
                                    IconButton({ onCall(ct.key, true) }, Modifier.testTag("kl-contact-video")) { Icon(KeylineIcons.Video, "Video call ${ct.name}", tint = mode.color) }
                                }
                            }
                            if (ct.place == ContactPlace.KEYLINE) optionsMenu?.invoke(ct, showMenu)
                        }
                    }
                }
            }
        }
        if (showIndex) AlphabetIndex(
            available = groups.map { it.letter }.toSet(),
            letters = CONTACT_INDEX_LETTERS,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
            fillHeight = true,
            hapticOnChange = true,
            stripDescription = "Alphabet index. Jump to contacts by first letter.",
            letterDescription = { ch, has ->
                val label = if (ch == '#') "a number or symbol" else ch.toString()
                if (has) "Jump to contacts starting with $label"
                else "No contacts start with $label; jumps to the next letter"
            },
        ) { ch ->
            resolveContactLetter(ch, headerIndex.keys)?.let { target ->
                headerIndex[target]?.let { idx -> scope.launch { listState.scrollToItem(idx) } }
            }
        }
    }
}

@Composable
private fun AddContactChip(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline, RoundedCornerShape(20.dp))
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = KeylineColors.Accent, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
        Text(label, color = KeylineColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** System back on the Keyline home: Calls, Numbers and Contacts go back to Chats; Chats is the root and lets the app close. */
fun homeBackTarget(tab: HomeTab): HomeTab? = if (tab == HomeTab.CHATS) null else HomeTab.CHATS

/** Top bar title beside the menu button: one line, scaled down only when it would not fit (large font, narrow phone). */
@Composable
private fun TopBarTitleFit(text: String, modifier: Modifier) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val base = LocalTextStyle.current.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text)
    androidx.compose.ui.layout.Layout(
        modifier = modifier.testTag("kl-home-title"),
        content = { Text(text, style = base, maxLines = 1, softWrap = false) },
    ) { measurables, constraints ->
        val full = measurer.measure(text, base, maxLines = 1, softWrap = false).size.width
        val avail = if (constraints.hasBoundedWidth) constraints.maxWidth else full
        // Lay the text out at full width, then draw it scaled down to fit.
        val scale = if (full > avail && full > 0) avail.toFloat() / full else 1f
        val p = measurables[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = maxOf(full, avail)))
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else p.width
        layout(w, p.height) {
            p.placeWithLayer(0, 0) { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
        }
    }
}
