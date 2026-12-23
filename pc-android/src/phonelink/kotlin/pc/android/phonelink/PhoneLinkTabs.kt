package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
fun threadUnread(texts: List<JmpText>, marks: Map<String, Long>, thread: String): Int =
    JmpUnread.count(texts.filter { it.thread == thread }, marks)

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
) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag("kl-pt-screen")) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("kl-pt-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text(PhoneLinkCopy.PHONE_LINK_TITLE, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            jmpStatusText(status)?.let { Text(it, color = KeylineColors.Amber, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("kl-pt-status")) }
        }
        if (lines.size > 1) LineChips(lines, onSelectLine)
        TabRow(tab, onTab, badgeCalls, badgeTexts)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                PhoneTab.CALLS -> {
                    val shownLine = lines.firstOrNull { it.selected }?.id
                    LaunchedEffect(shownLine) { onCallsViewed(shownLine) }
                    CallsPane(calls, lineLabel, noNumber, onPickNumber, onCall, chooseContact)
                }
                PhoneTab.TEXTS -> TextsPane(texts, readMarks, lineLabel, noNumber, onPickNumber, onOpenThread, chooseContact)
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
        if (noNumber) NeedNumberBanner(onPickNumber)
        Text(PhoneLinkCopy.NOT_PRIVATE_SHORT, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("$tagPrefix-not-private"))
    }
}

@Composable
private fun CallsPane(calls: List<JmpCallEntry>, lineLabel: String?, noNumber: Boolean, onPickNumber: (() -> Unit)?, onCall: (String) -> Unit,
                      chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?) {
    val names = LocalContactNames.current
    var query by rememberSaveable { mutableStateOf("") }
    val typed = typedNumber(query)
    val q = query.trim().lowercase(); val qd = query.filter { it.isDigit() }
    val rows = calls.sortedByDescending { it.atMs }.filter { c -> q.isEmpty() || JmpContacts.title(c.thread, names).lowercase().contains(q) || (qd.isNotEmpty() && c.thread.contains(qd)) }
    Column(Modifier.fillMaxSize().testTag("kl-pt-calls")) {
        KeylineSearchBarWith(query, { query = it }, PhoneLinkCopy.SEARCH_HINT)
        LineNotes(lineLabel, noNumber, onPickNumber, "kl-pt-calls")
        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { No911Notice() }
        if (typed != null && !noNumber) PhoneActionRow(PhoneLinkCopy.CALL + " " + JmpAddress.pretty(typed), "kl-pt-call-number") { query = ""; onCall(typed) }
        chooseContact?.let { Box(Modifier.padding(horizontal = 16.dp)) { it { picked -> query = picked } } }
        LazyColumn(Modifier.fillMaxSize().testTag("kl-pt-calls-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SectionHeader(PhoneLinkCopy.RECENT) }
            if (rows.isEmpty()) item { Text(PhoneLinkCopy.NO_CALLS, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-pt-calls-empty")) }
            items(rows, key = { it.id }) { c ->
                val missed = c.dir == JmpCallEntry.Dir.MISSED
                val title = JmpContacts.title(c.thread, names)
                Row(Modifier.fillMaxWidth().clickable(enabled = !noNumber) { onCall(c.thread) }.padding(horizontal = 16.dp, vertical = 9.dp).testTag("kl-pt-call-row"), verticalAlignment = Alignment.CenterVertically) {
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
                    if (!noNumber) IconButton({ onCall(c.thread) }, Modifier.size(48.dp).testTag("kl-pt-call-again")) { Icon(Icons.Default.Call, PhoneLinkCopy.CALL, tint = KeylineColors.Accent) }
                }
            }
        }
    }
}

@Composable
private fun TextsPane(texts: List<JmpText>, marks: Map<String, Long>, lineLabel: String?, noNumber: Boolean, onPickNumber: (() -> Unit)?, onOpen: (String) -> Unit,
                      chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)?) {
    val names = LocalContactNames.current
    var query by rememberSaveable { mutableStateOf("") }
    val typed = typedNumber(query)
    val threads = remember(texts) { texts.groupBy { it.thread }.map { (k, v) -> k to v.maxBy { it.atMs } }.sortedByDescending { it.second.atMs } }
    val q = query.trim().lowercase(); val qd = query.filter { it.isDigit() }
    val shown = threads.filter { (t, last) -> q.isEmpty() || JmpContacts.title(t, names).lowercase().contains(q) || last.body.lowercase().contains(q) || (qd.isNotEmpty() && t.contains(qd)) }
    Column(Modifier.fillMaxSize().testTag("kl-pt-texts")) {
        KeylineSearchBarWith(query, { query = it }, PhoneLinkCopy.SEARCH_HINT)
        LineNotes(lineLabel, noNumber, onPickNumber, "kl-pt-texts")
        if (typed != null) PhoneActionRow(PhoneLinkCopy.TEXT_PREFIX + " " + JmpAddress.pretty(typed), "kl-pt-text-number") { query = ""; onOpen(typed) }
        chooseContact?.let { Box(Modifier.padding(horizontal = 16.dp)) { it { picked -> query = picked } } }
        if (threads.isEmpty()) Text(PhoneLinkCopy.NO_TEXTS, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("kl-pt-texts-empty"))
        LazyColumn(Modifier.fillMaxSize().testTag("kl-pt-texts-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.first }) { (t, last) ->
                Box(Modifier.testTag("kl-jmp-thread-$t")) {
                    ChatRow(ChatRowUi(id = t, title = JmpContacts.title(t, names), preview = (if (last.out) "You: " else "") + last.body, time = callTime(last.atMs), unread = threadUnread(texts, marks, t)), onClick = { onOpen(t) })
                }
            }
        }
    }
}
