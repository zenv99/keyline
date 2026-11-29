package pc.android

import androidx.compose.runtime.*
import pc.android.home.*
import pc.security.BadgeState

/** Example data for tests and renders only (fictional people). */
object KeylineSamples {
    /** Tab badge: unread on visible home rows only (not pending invites / requests). */
    fun visibleUnread(rows: List<ChatRowUi>): Int =
        rows.filter { it.kind != ChatKind.PENDING && it.kind != ChatKind.REQUEST }.sumOf { it.unread }

    val me = MeUi("Ada", "ID +0 4821 7730 1964 2205", "+0 4821 7730 1964 2205", "https://keyline.tech/i/example-only")
    val chats = listOf(
        ChatRowUi("1", "Maya Chen", "Voice message (0:42)", "09:12", unread = 2),
        ChatRowUi("2", "Night Owls", "Leo: see you at 8 🦉", "08:57", unread = 5, kind = ChatKind.PRIVATE_GROUP),
        ChatRowUi("3", "KeyLine Builders", "New release notes posted", "08:30", kind = ChatKind.PUBLIC_GROUP),
        ChatRowUi("4", "Omar Haddad", "📷 Photo", "Yesterday"),
        ChatRowUi("5", "Sofia R.", "Missed voice call", "Yesterday", unread = 1),
        ChatRowUi("6", "Family", "Mum: 🎉🎉", "Mon", kind = ChatKind.PRIVATE_GROUP, muted = true, unread = 12),
        ChatRowUi("7", "Priya", "📄 lease-draft.pdf", "Sun"),
        ChatRowUi("8", "Private notes", "Wi-Fi code for the studio", "Sat", kind = ChatKind.NOTES, deletable = false),
    )
    val calls = listOf(
        CallRowUi("c1", 1, "Maya Chen", "Today 09:05 · 12:31", CallDir.OUT, false, BadgeState.SECURE, CallRoute.TOR),
        CallRowUi("c2", 5, "Sofia R.", "Yesterday 21:40", CallDir.MISSED, false, BadgeState.CHECKING),
        CallRowUi("c3", 4, "Omar Haddad", "Yesterday 18:02 · 4:10", CallDir.IN, true, BadgeState.PARTIAL, CallRoute.DIRECT),
    )
    val contacts = listOf(ContactUi(1, "Maya Chen"), ContactUi(4, "Omar Haddad"), ContactUi(7, "Priya"), ContactUi(5, "Sofia R."))
    val settings = SettingsUi("Ada", "ID +0 4821 7730 1964 2205", null, NotifChoice.INSTANT, "Recommended: 2 relay operators")

    @Composable
    fun Home(initialTab: HomeTab = HomeTab.CHATS, showGetANumber: Boolean = pc.android.KeylineFeatures.getANumber(), fabOpen: Boolean = false, onNewAction: (NewAction) -> Unit = {}, onProfile: () -> Unit = {}, openSettings: Boolean = false, transport: pc.android.net.ConnectionTransport = pc.android.net.ConnectionTransport.WIFI, deliveryFix: HomeDeliveryFix? = null, chatRows: List<ChatRowUi> = chats, meUi: MeUi = me, privacyChip: (@Composable () -> Unit)? = null) = KeylineTheme {
        var tab by remember { mutableStateOf(initialTab) }; var q by remember { mutableStateOf("") }
        KeylineHomeScreen(meUi, tab, { tab = it }, q, { q = it }, onProfile = onProfile, onNewAction = onNewAction, unreadChats = visibleUnread(chatRows), missedCalls = 1,
            chats = { query -> ChatRowsList(chatRows, query, {}, onSearchAction = {}, deliveryFix = deliveryFix) },
            calls = { query -> CallsTab(calls, contacts, query) { _, _ -> } },
            numbers = { NumbersTab() },
            contacts = { query -> ContactsTab(contacts, query) },
            settings = {
                var sat by remember { mutableStateOf(false) }
                if (sat) TSatelliteSetupScreen(onBack = { sat = false }, onOpenEnrollment = {})
                else KeylineSettingsTab(settings, SettingsActions(onSatellite = { sat = true }))
            },
            fabExpandedInitially = fabOpen, settingsOpenInitially = openSettings, transport = transport, showGetANumber = showGetANumber, privacyChip = privacyChip)
    }
}
