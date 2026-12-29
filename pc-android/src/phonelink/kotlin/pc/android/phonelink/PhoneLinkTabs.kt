package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.Avatar
import pc.android.home.ChatRow
import pc.android.home.ChatRowUi
import pc.android.home.KeylineColors
import pc.android.home.KeylineIcons
import pc.android.home.KeylineSearchBarWith
import pc.android.home.SectionHeader
import pc.android.home.badgeText
import pc.android.phonelink.jmp.JmpAddress
import pc.android.phonelink.jmp.JmpCallEntry
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpText
import pc.android.phonelink.jmp.JmpUnread

/** 2.2.38: the three tabs across the top of the Phone Link page. */
enum class PhoneTab { CALLS, TEXTS, SETUP }

/**
 * Which tab Phone Link opens on. Decided from the saved line / number state only (never from the JMP connection), so a slow
 * or offline JMP never sends a paid user back to Setup. KeyLine's own home screen opens on Chats, its texts tab, so a set-up
 * line opens on Texts; a line with no working number opens on Setup.
 */
object PhoneLinkLanding {
    fun initialTab(hasNumberLine: Boolean): PhoneTab = if (hasNumberLine) PhoneTab.TEXTS else PhoneTab.SETUP

    /** A saved number order that is not just "picking": unfinished, or finished but its finish screen was never closed. */
    fun hasPendingOrder(p: GetNumberProgress): Boolean = p.hasNumber && p.step != GetNumberStep.PICK

    /**
     * The first screen of Phone Link (10 = the get-a-number flow, 0 = the tabs). A working line always opens the tabs; a pending order is then
     * reached from a row on Setup and is never dropped. With no working line a pending order resumes in the flow, as before.
     */
    fun startScreen(unlocked: Boolean, hasWorkingLine: Boolean, pendingOrder: Boolean): Int =
        if (!unlocked) 10 else if (pendingOrder && !hasWorkingLine) 10 else 0
}

/** One saved line in the line picker (shown only when more than one line is saved). */
data class PhoneLineChip(val id: String, val label: String, val selected: Boolean, val badge: Int = 0)

/** Unread texts of one thread: received after the first-run baseline and after the thread was last opened. */
fun threadUnread(texts: List<JmpText>, marks: Map<String, Long>, thread: String): Int {
    val cutoff = maxOf(marks[JmpUnread.ALL] ?: 0L, marks[thread] ?: 0L)
    return texts.count { t -> t.thread == thread && !t.out && t.state == JmpText.State.RECEIVED && t.atMs > cutoff }
}

/** Precomputed row data for one text thread so scrolling and tapping never re-scan all messages. */
data class ThreadRowSummary(val thread: String, val last: JmpText, val preview: String, val unread: Int)

/** Computes sorted thread summaries (last message, preview snippet, unread count) in one pass over [texts]. */
fun summarizeThreads(texts: List<JmpText>, marks: Map<String, Long>): List<ThreadRowSummary> {
    if (texts.isEmpty()) return emptyList()
    val grouped = texts.groupBy { it.thread }
    val hiddenCaptions = hiddenCaptionIds(texts)
    val outById = if (hiddenCaptions.isEmpty()) emptyMap() else texts.filter { it.out }.associateBy { it.id }
    val base = marks[JmpUnread.ALL] ?: 0L
    return grouped.entries.map { (thread, list) ->
        val last = list.maxBy { it.atMs }
        val snippet = if (last.id in hiddenCaptions) {
            val m = outById[last.id.removeSuffix(JMP_CAPTION_SUFFIX)]
            if (m != null && m.body.isBlank()) m.previewSnippet() else last.previewSnippet()
        } else {
            last.previewSnippet()
        }
        val preview = (if (last.out) "You: " else "") + snippet
        val cutoff = maxOf(base, marks[thread] ?: 0L)
        val unread = list.count { t -> !t.out && t.state == JmpText.State.RECEIVED && t.atMs > cutoff }
        ThreadRowSummary(thread = thread, last = last, preview = preview, unread = unread)
    }.sortedByDescending { it.last.atMs }
}

/** The number typed in the search box, if it is a number we can call or text. */
fun typedNumber(query: String): String? = if (query.count { it.isDigit() } >= 7) JmpAddress.normalize(query) else null

private fun callTime(ms: Long): String =
    java.text.SimpleDateFormat(if (System.currentTimeMillis() - ms < 86_400_000L) "HH:mm" else "MMM d", java.util.Locale.US).format(java.util.Date(ms))

/**
 * The Phone Link page as tabs across the top, in KeyLine home's style: Calls, Texts, Setup. [setup] is the old page (lines,
 * getting / moving a number, sharing, lock, payment, referral, 911 and legal), unchanged.
 */
@Composable
fun PhoneLinkTabsScreen(
    tab: PhoneTab,
    onTab: (PhoneTab) -> Unit,
    onBack: () -> Unit,
    status: JmpClient.Status,
    lines: List<PhoneLineChip>,
    onSelectLine: (String) -> Unit,
    lineLabel: String?,
    noNumber: Boolean,
    onPickNumber: (() -> Unit)?,
    texts: List<JmpText>,
    readMarks: Map<String, Long>,
    calls: List<JmpCallEntry>,
    badgeCalls: Int,
    badgeTexts: Int,
    onOpenThread: (String) -> Unit,
    onCall: (String) -> Unit,
    /** The Calls tab is showing this line's calls (null: no line chosen yet). Called again when the shown line changes. */
    onCallsViewed: (String?) -> Unit,
    chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?,
    setup: @Composable () -> Unit,
    swipePreview: androidx.compose.material3.SwipeToDismissBoxValue? = null,
    onDeleteThread: ((pc.android.phonelink.jmp.ThreadDeleteSnapshot) -> Unit)? = null,
    onDeleteCall: ((String) -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag("kl-pt-screen")) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-pt-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(PhoneLinkCopy.PHONE_LINK_TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            jmpStatusText(status)?.let { Text(it, color = jmpStatusColor(status), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("kl-pt-status")) }
        }
        if (lines.size > 1) LineChips(lines, onSelectLine)
        TabRow(tab, onTab, badgeCalls, badgeTexts)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                PhoneTab.CALLS -> {
                    val shownLine = lines.firstOrNull { it.selected }?.id
                    LaunchedEffect(shownLine) { onCallsViewed(shownLine) }
                    CallsPane(calls, lineLabel, noNumber, onPickNumber, onCall, onOpenThread, chooseContact, onDeleteCall, swipePreview)
                }
                PhoneTab.TEXTS -> TextsPane(texts, readMarks, lineLabel, noNumber, onPickNumber, onOpenThread, onCall, chooseContact, onDeleteThread, swipePreview)
                PhoneTab.SETUP -> setup()
            }
        }
    }
}

@Composable
private fun LineChips(lines: List<PhoneLineChip>, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp).testTag("kl-pt-lines"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.forEach { l ->
            Row(
                Modifier.heightIn(min = 48.dp).clip(CircleShape)
                    .background(if (l.selected) KeylineColors.Accent else KeylineColors.SurfaceHigh)
                    .clickable { onSelect(l.id) }
                    .semantics { selected = l.selected; role = Role.Tab; contentDescription = l.label + (badgeText(l.badge)?.let { ", $it new" } ?: "") }
                    .padding(horizontal = 16.dp).testTag("kl-pt-line-" + l.id),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(l.label, color = if (l.selected) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                badgeText(l.badge)?.let { b ->
                    Text(b, color = if (l.selected) KeylineColors.Accent else KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(CircleShape).background(if (l.selected) KeylineColors.AccentInk else KeylineColors.Accent).padding(horizontal = 7.dp, vertical = 1.dp).testTag("kl-pt-line-badge-" + l.id))
                }
            }
        }
    }
}

@Composable
private fun TabRow(tab: PhoneTab, onTab: (PhoneTab) -> Unit, badgeCalls: Int, badgeTexts: Int) {
    Row(Modifier.fillMaxWidth().testTag("kl-pt-tabs")) {
        listOf(
            Triple(PhoneTab.CALLS, PhoneLinkCopy.TAB_CALLS, badgeCalls),
            Triple(PhoneTab.TEXTS, PhoneLinkCopy.TAB_TEXTS, badgeTexts),
            Triple(PhoneTab.SETUP, PhoneLinkCopy.TAB_SETUP, 0),
        ).forEach { (t, label, badge) ->
            val on = t == tab
            Column(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable { onTab(t) }
                    .semantics { selected = on; role = Role.Tab; contentDescription = label + (badgeText(badge)?.let { ", $it new" } ?: "") }
                    .testTag("kl-pt-tab-" + t.name.lowercase()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 45.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    Text(label, color = if (on) KeylineColors.Text else KeylineColors.Muted, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    badgeText(badge)?.let { b ->
                        Text(b, color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(CircleShape).background(KeylineColors.Accent).padding(horizontal = 7.dp, vertical = 1.dp).testTag("kl-pt-badge-" + t.name.lowercase()))
                    }
                }
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (on) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.4f)))
            }
        }
    }
}

@Composable
private fun PhoneActionRow(label: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(KeylineColors.Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Call, null, tint = KeylineColors.Accent)
        }
        Spacer(Modifier.width(14.dp)); Text(label, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
private fun LineNotes(lineLabel: String?, noNumber: Boolean, onPickNumber: (() -> Unit)?, tagPrefix: String) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!lineLabel.isNullOrBlank()) Text(PhoneLinkCopy.FROM_LINE + " " + lineLabel, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-pt-line-label"))
        if (noNumber) NeedNumberBanner(onPickNumber, PhoneLinkCopy.NO_NUMBER_YET)
        Text(PhoneLinkCopy.NOT_PRIVATE_SHORT, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("$tagPrefix-not-private"))
    }
}

/** 2.2.39: one lookup for both tabs. */
private class Lookup(
    val state: PhoneContactsState,
    val query: String,
    val browseAll: Boolean,
    val recent: List<RecentPerson>,
    val contacts: List<PhoneContact>,
    val az: List<Pair<Char, List<PhoneContact>>>,
)

data class RecentPerson(val thread: String, val title: String)

@Composable
private fun rememberLookup(query: String, browseAll: Boolean, recentThreads: List<String>): Lookup {
    val st = rememberPhoneContacts()
    val names = LocalContactNames.current
    val recent = remember(recentThreads, query, names) {
        val q = query.trim(); val f = ContactLookup.fold(q); val d = q.filter { it.isDigit() }
        val seen = HashSet<String>()
        recentThreads.filter { it != JmpAddress.SERVICE_THREAD || q.isEmpty() }.filter { t ->
            q.isEmpty() || ContactLookup.fold(JmpContacts.title(t, names)).contains(f) || (d.isNotEmpty() && t.filter { it.isDigit() }.contains(d))
        }.filter { seen.add(it) }.map { RecentPerson(it, JmpContacts.title(it, names)) }
    }
    // 2.2.39: with the search box empty, the page lists every contact A to Z under the recents (like browse all).
    val listAll = browseAll || query.isBlank()
    val contacts = remember(st.contacts, query, recent, browseAll) {
        run {
            val recentKeys = if (browseAll) emptySet() else recent.filter { it.thread != JmpAddress.SERVICE_THREAD }.map { PhoneNumbers.key(it.thread) }.toSet()
            ContactLookup.withoutRecent(ContactLookup.search(st.contacts, if (listAll) "" else query), recentKeys)
        }
    }
    val az = remember(contacts, listAll) {
        if (!listAll) emptyList() else contacts.groupBy { pc.android.home.contactIndexLetter(it.name) }.toList()
            .sortedWith(compareBy({ it.first == '#' }, { it.first }))
    }
    return Lookup(st, query, browseAll, recent, contacts, az)
}

/** The typed number is already a contact or recent row: don't repeat it. */
private fun typedIsShown(l: Lookup): Boolean {
    val n = (PhoneNumbers.check(l.query) as? NumberCheck.Ok)?.e164 ?: return false
    val k = PhoneNumbers.key(n)
    return l.contacts.any { it.key == k } || l.recent.any { PhoneNumbers.key(it.thread) == k }
}

@Composable
private fun LookupContactsHeader() = SectionHeader(PhoneLinkCopy.CONTACTS)

private fun androidx.compose.foundation.lazy.LazyListScope.lookupItems(
    l: Lookup, textsTab: Boolean, noNumber: Boolean, onText: (String) -> Unit, onCall: (String) -> Unit,
    chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?, onPicked: (String) -> Unit,
) {
    val searching = l.query.isNotBlank()
    if ((searching || l.browseAll) && !typedIsShown(l)) item(key = "typed") { TypedNumberRow(l.query, noNumber, textsTab, onText, onCall) }
    if (l.browseAll) {
        if (!l.state.granted) {
            item(key = "show") { ShowContactsRow(l.state.ask) }
        } else if (l.state.loaded && l.contacts.isEmpty()) {
            item(key = "none") { LookupNote(PhoneLinkCopy.NO_CONTACTS_SHOWN, "kl-lookup-empty") }
        }
        l.az.forEach { (letter, list) ->
            item(key = "letter-$letter") { SectionHeader(letter.toString()) }
            itemsIndexed(list, key = { i, c -> "c-" + i + "-" + c.contactId + "-" + c.key + "-" + c.raw }) { _, c -> ContactResultRow(c, textsTab, noNumber, onText, onCall) }
        }
    } else if (searching) {
        if (!l.state.granted) item(key = "show") { ShowContactsRow(l.state.ask) }
        if (l.contacts.isNotEmpty()) {
            item(key = "contacts-h") { LookupContactsHeader() }
            itemsIndexed(l.contacts, key = { i, c -> "c-" + i + "-" + c.contactId + "-" + c.key + "-" + c.raw }) { _, c -> ContactResultRow(c, textsTab, noNumber, onText, onCall) }
        } else if (l.state.granted && l.state.loaded && l.recent.isEmpty() && PhoneNumbers.check(l.query) is NumberCheck.NotANumber) {
            item(key = "nomatch") { LookupNote(if (l.state.contacts.isEmpty()) PhoneLinkCopy.NO_CONTACTS_SHOWN else PhoneLinkCopy.NO_MATCHES, "kl-lookup-nomatch") }
        }
    } else if (!l.state.granted) {
        item(key = "show") { ShowContactsRow(l.state.ask) }
    }
    // Android's own picker stays as the fallback when contacts can't be listed in the app.
    if (!l.state.granted || (l.state.loaded && l.state.contacts.isEmpty())) {
        chooseContact?.let { cc -> item(key = "picker") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { cc(onPicked) } } }
    }
}

/** 2.2.39: under the recents on Calls and Texts (search box empty, contacts allowed): CONTACTS, then every contact A to Z. */
private fun androidx.compose.foundation.lazy.LazyListScope.homeContacts(
    l: Lookup, textsTab: Boolean, noNumber: Boolean, onText: (String) -> Unit, onCall: (String) -> Unit,
) {
    if (l.state.loaded && l.contacts.isEmpty()) return
    if (l.contacts.isEmpty()) return
    item(key = "contacts-h") { LookupContactsHeader() }
    l.az.forEach { (letter, list) ->
        item(key = "letter-$letter") { SectionHeader(letter.toString()) }
        itemsIndexed(list, key = { i, c -> "c-" + i + "-" + c.contactId + "-" + c.key + "-" + c.raw }) { _, c -> ContactResultRow(c, textsTab, noNumber, onText, onCall) }
    }
}

/** Round "new" button, bottom right, in KeyLine home's style. */
@Composable
private fun BoxScope.LookupFab(onClick: () -> Unit) {
    androidx.compose.material3.FloatingActionButton(onClick, containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk,
        shape = RoundedCornerShape(18.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("kl-lookup-fab")) {
        Icon(Icons.Default.Add, PhoneLinkCopy.NEW_LOOKUP)
    }
}

@Composable
private fun CallsPane(calls: List<JmpCallEntry>, lineLabel: String?, noNumber: Boolean, onPickNumber: (() -> Unit)?, onCall: (String) -> Unit,
                      onText: (String) -> Unit, chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?, onDeleteCall: ((String) -> Unit)? = null, swipePreview: androidx.compose.material3.SwipeToDismissBoxValue? = null) {
    var pendingCall by remember { mutableStateOf<JmpCallEntry?>(null) }
    val names = LocalContactNames.current
    var query by rememberSaveable { mutableStateOf("") }
    var browseAll by rememberSaveable { mutableStateOf(false) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val sorted = remember(calls) { calls.sortedByDescending { it.atMs } }
    val l = rememberLookup(query, browseAll, remember(sorted) { sorted.map { it.thread } })
    val shownCalls = remember(sorted, l.recent) { val keep = l.recent.map { it.thread }.toSet(); sorted.filter { it.thread in keep } }
    CompositionLocalProvider(LocalCopyNumber provides rememberCopyNumber()) {
    Box(Modifier.fillMaxSize().testTag("kl-pt-calls")) {
        Column(Modifier.fillMaxSize()) {
            KeylineSearchBarWith(query, { query = it; if (it.isNotEmpty()) browseAll = false }, PhoneLinkCopy.SEARCH_HINT, focus)
            LineNotes(lineLabel, noNumber, onPickNumber, "kl-pt-calls")
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { No911Notice() }
            LazyColumn(Modifier.fillMaxSize().testTag("kl-pt-calls-list"), contentPadding = PaddingValues(bottom = 96.dp)) {
                if (!l.browseAll) {
                    if (l.query.isNotBlank() && !typedIsShown(l)) item(key = "typed") { TypedNumberRow(l.query, noNumber, false, onText, onCall) }
                    item(key = "recent-h") { SectionHeader(PhoneLinkCopy.RECENT) }
                    if (shownCalls.isEmpty()) item(key = "recent-e") { Text(PhoneLinkCopy.NO_CALLS, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-pt-calls-empty")) }
                    itemsIndexed(shownCalls, key = { i, c -> "r-" + i + "-" + c.id }) { _, c ->
                        val missed = c.dir == JmpCallEntry.Dir.MISSED
                        val title = JmpContacts.title(c.thread, names)
                        val service = c.thread == JmpAddress.SERVICE_THREAD
                        PhoneHistorySwipe(
                            enabled = onDeleteCall != null,
                            onDelete = { pendingCall = c },
                            onReply = { onText(c.thread) },
                            initialReveal = swipePreview ?: androidx.compose.material3.SwipeToDismissBoxValue.Settled,
                        ) {
                        Row(Modifier.fillMaxWidth().background(KeylineColors.Obsidian).holdToCopyNumber(c.thread, onTap = { onCall(c.thread) }, tapEnabled = !noNumber && !service)
                            .padding(horizontal = 16.dp, vertical = 9.dp).testTag("kl-pt-call-row"), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(title, null, 48.dp); Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(title, color = if (missed) KeylineColors.Red else KeylineColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val icon = when (c.dir) { JmpCallEntry.Dir.IN -> KeylineIcons.CallReceived; JmpCallEntry.Dir.OUT -> KeylineIcons.CallMade; JmpCallEntry.Dir.MISSED -> KeylineIcons.CallMissed }
                                val word = when (c.dir) { JmpCallEntry.Dir.IN -> PhoneLinkCopy.CALL_INCOMING_WORD; JmpCallEntry.Dir.OUT -> PhoneLinkCopy.CALL_OUTGOING_WORD; JmpCallEntry.Dir.MISSED -> PhoneLinkCopy.CALL_MISSED_WORD }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(icon, null, tint = if (missed) KeylineColors.Red else KeylineColors.Accent, modifier = Modifier.size(15.dp))
                                    Text(" " + word + " · " + callTime(c.atMs), color = KeylineColors.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!service && !noNumber) LookupAction(true, title, "kl-pt-call-text") { onText(c.thread) }
                            if (!noNumber && !service) IconButton({ onCall(c.thread) }, Modifier.size(48.dp).testTag("kl-pt-call-again")) { Icon(Icons.Default.Call, PhoneLinkCopy.CALL, tint = KeylineColors.Accent) }
                        }
                        }
                    }
                    if (l.query.isNotBlank()) {
                        if (!l.state.granted) item(key = "show") { ShowContactsRow(l.state.ask) }
                        if (l.contacts.isNotEmpty()) {
                            item(key = "contacts-h") { LookupContactsHeader() }
                            itemsIndexed(l.contacts, key = { i, c -> "c-" + i + "-" + c.contactId + "-" + c.key + "-" + c.raw }) { _, c -> ContactResultRow(c, false, noNumber, onText, onCall) }
                        } else if (l.state.granted && l.state.loaded && l.recent.isEmpty() && PhoneNumbers.check(l.query) is NumberCheck.NotANumber) {
                            item(key = "nomatch") { LookupNote(if (l.state.contacts.isEmpty()) PhoneLinkCopy.NO_CONTACTS_SHOWN else PhoneLinkCopy.NO_MATCHES, "kl-lookup-nomatch") }
                        }
                        if (!l.state.granted || (l.state.loaded && l.state.contacts.isEmpty())) chooseContact?.let { cc -> item(key = "picker") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { cc { picked -> query = picked } } } }
                    } else if (!l.state.granted) {
                        item(key = "show") { ShowContactsRow(l.state.ask) }
                        chooseContact?.let { cc -> item(key = "picker") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { cc { picked -> query = picked } } } }
                    } else {
                        homeContacts(l, false, noNumber, onText, onCall)
                    }
                } else {
                    lookupItems(l, false, noNumber, onText, onCall, chooseContact) { picked -> query = picked; browseAll = false }
                }
            }
        }
        LookupFab { browseAll = true; query = ""; runCatching { focus.requestFocus() }; kb?.show() }
        pendingCall?.let { c ->
            PhoneDeleteConfirm("Delete this call?", onConfirm = { onDeleteCall?.invoke(c.id); pendingCall = null }, onCancel = { pendingCall = null })
        }
    }
    }
}

@Composable
private fun TextsPane(texts: List<JmpText>, marks: Map<String, Long>, lineLabel: String?, noNumber: Boolean, onPickNumber: (() -> Unit)?, onOpen: (String) -> Unit,
                      onCall: (String) -> Unit, chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?, onDeleteThread: ((pc.android.phonelink.jmp.ThreadDeleteSnapshot) -> Unit)? = null, swipePreview: androidx.compose.material3.SwipeToDismissBoxValue? = null) {
    var pendingThread by remember { mutableStateOf<pc.android.phonelink.jmp.ThreadDeleteSnapshot?>(null) }
    val names = LocalContactNames.current
    var query by rememberSaveable { mutableStateOf("") }
    var browseAll by rememberSaveable { mutableStateOf(false) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val summaries = remember(texts, marks) { summarizeThreads(texts, marks) }
    val l = rememberLookup(query, browseAll, remember(summaries) { summaries.map { it.thread } })
    val summaryOf = remember(summaries) { summaries.associateBy { it.thread } }
    CompositionLocalProvider(LocalCopyNumber provides rememberCopyNumber()) {
    Box(Modifier.fillMaxSize().testTag("kl-pt-texts")) {
        Column(Modifier.fillMaxSize()) {
            KeylineSearchBarWith(query, { query = it; if (it.isNotEmpty()) browseAll = false }, PhoneLinkCopy.SEARCH_HINT, focus)
            LineNotes(lineLabel, noNumber, onPickNumber, "kl-pt-texts")
            LazyColumn(Modifier.fillMaxSize().testTag("kl-pt-texts-list"), contentPadding = PaddingValues(bottom = 96.dp)) {
                if (!l.browseAll) {
                    if (l.query.isNotBlank() && !typedIsShown(l)) item(key = "typed") { TypedNumberRow(l.query, noNumber, true, onOpen, onCall) }
                    if (summaries.isEmpty() && l.query.isBlank()) item(key = "empty") { Text(PhoneLinkCopy.NO_TEXTS, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-pt-texts-empty")) }
                    items(l.recent, key = { "t-" + it.thread }) { p ->
                        val t = p.thread; val s = summaryOf[t] ?: return@items
                        val copyNumber = LocalCopyNumber.current
                        Box(Modifier.testTag("kl-jmp-thread-$t")) {
                            val row = ChatRowUi(id = t, title = if (pc.android.phonelink.jmp.JmpGroupThread.isGroup(t)) pc.android.phonelink.jmp.JmpGroupThread.displayTitle(t) else JmpContacts.title(t, names), preview = s.preview, time = callTime(s.last.atMs), unread = s.unread)
                            if (onDeleteThread == null) {
                                ChatRow(row, onClick = { onOpen(t) }, onLongClick = if (t == JmpAddress.SERVICE_THREAD) null else ({ copyNumber(t) }),
                                    onLongClickLabel = if (t == JmpAddress.SERVICE_THREAD) null else PhoneTextClip.COPY_NUMBER)
                            } else if (swipePreview != null && swipePreview != androidx.compose.material3.SwipeToDismissBoxValue.Settled) {
                                pc.android.home.ChatRowSwipeReveal(row, swipePreview, offsetDp = 56)
                            } else {
                                pc.android.home.ChatRowSwipe(
                                    row,
                                    onOpen = { onOpen(t) },
                                    onDelete = { pendingThread = snapshotThread(texts, t) },
                                    onReply = { onOpen(t) },
                                    onLongClick = if (t == JmpAddress.SERVICE_THREAD) null else ({ copyNumber(t) }),
                                )
                            }
                        }
                    }
                    if (l.query.isNotBlank()) {
                        if (!l.state.granted) item(key = "show") { ShowContactsRow(l.state.ask) }
                        if (l.contacts.isNotEmpty()) {
                            item(key = "contacts-h") { LookupContactsHeader() }
                            itemsIndexed(l.contacts, key = { i, c -> "c-" + i + "-" + c.contactId + "-" + c.key + "-" + c.raw }) { _, c -> ContactResultRow(c, true, noNumber, onOpen, onCall) }
                        } else if (l.state.granted && l.state.loaded && l.recent.isEmpty() && PhoneNumbers.check(l.query) is NumberCheck.NotANumber) {
                            item(key = "nomatch") { LookupNote(if (l.state.contacts.isEmpty()) PhoneLinkCopy.NO_CONTACTS_SHOWN else PhoneLinkCopy.NO_MATCHES, "kl-lookup-nomatch") }
                        }
                        if (!l.state.granted || (l.state.loaded && l.state.contacts.isEmpty())) chooseContact?.let { cc -> item(key = "picker") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { cc { picked -> query = picked } } } }
                    } else if (!l.state.granted) {
                        item(key = "show") { ShowContactsRow(l.state.ask) }
                        chooseContact?.let { cc -> item(key = "picker") { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { cc { picked -> query = picked } } } }
                    } else {
                        homeContacts(l, true, noNumber, onOpen, onCall)
                    }
                } else {
                    lookupItems(l, true, noNumber, onOpen, onCall, chooseContact) { picked -> query = picked; browseAll = false }
                }
            }
        }
        LookupFab { browseAll = true; query = ""; runCatching { focus.requestFocus() }; kb?.show() }
        pendingThread?.let { th ->
            PhoneDeleteConfirm("Delete this conversation?", onConfirm = { onDeleteThread?.invoke(th); pendingThread = null }, onCancel = { pendingThread = null })
        }
    }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneHistorySwipe(
    enabled: Boolean,
    onDelete: () -> Unit,
    onReply: () -> Unit,
    initialReveal: androidx.compose.material3.SwipeToDismissBoxValue = androidx.compose.material3.SwipeToDismissBoxValue.Settled,
    content: @Composable () -> Unit,
) {
    if (!enabled) { content(); return }
    if (initialReveal != androidx.compose.material3.SwipeToDismissBoxValue.Settled) {
        Box(Modifier.fillMaxWidth().testTag("kl-phone-history-swipe")) {
            Box(Modifier.matchParentSize()) { pc.android.home.ChatRowSwipeBackground(initialReveal) }
            Box(
                Modifier.offset(x = (if (pc.android.home.chatListSwipeIsDelete(initialReveal)) -72 else 72).dp)
                    .background(KeylineColors.Obsidian),
            ) { content() }
        }
        return
    }
    val swipe = pc.android.home.rememberKeylineSwipe(
        initialValue = initialReveal,
        confirmValueChange = { value ->
            when {
                pc.android.home.chatListSwipeIsDelete(value) -> { onDelete(); false }
                pc.android.home.chatListSwipeIsReply(value) -> { onReply(); false }
                value == androidx.compose.material3.SwipeToDismissBoxValue.Settled -> true
                else -> false
            }
        },
    )
    val state = swipe.state
    androidx.compose.material3.SwipeToDismissBox(
        state = state,
        modifier = Modifier.then(swipe.modifier).testTag("kl-phone-history-swipe").semantics {
            customActions = listOf(
                CustomAccessibilityAction("Reply") { onReply(); true },
                CustomAccessibilityAction("Delete") { onDelete(); true },
            )
        },
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = true,
        backgroundContent = { pc.android.home.ChatRowSwipeBackground(state.dismissDirection) },
    ) { content() }
}

@Composable
internal fun PhoneDeleteConfirm(title: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title, color = KeylineColors.Text) },
        text = { Text("This removes it from this phone only.", color = KeylineColors.Muted) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm, modifier = Modifier.testTag("kl-phone-delete-confirm")) {
                Text("Delete", color = KeylineColors.Red)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onCancel, modifier = Modifier.testTag("kl-phone-delete-cancel")) {
                Text("Cancel", color = KeylineColors.Accent)
            }
        },
    )
}


private fun snapshotThread(texts: List<JmpText>, thread: String): pc.android.phonelink.jmp.ThreadDeleteSnapshot {
    val mine = texts.filter { it.thread == thread }
    return pc.android.phonelink.jmp.ThreadDeleteSnapshot(
        thread,
        mine.map { pc.android.phonelink.jmp.TextDeleteKey(it.id, it.thread, it.out) },
        mine.maxOfOrNull { it.atMs } ?: System.currentTimeMillis(),
    )
}
