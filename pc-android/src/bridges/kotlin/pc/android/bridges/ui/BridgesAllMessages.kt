package pc.android.bridges.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeKind
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 2.2.55: short plain copy for the All messages screen. */
object BridgesAllMessagesCopy {
    const val TITLE = "All messages"
    const val ENTRY_SUB = "Chats from all your bridges in one list"
    const val ALL = "All"
    const val EMPTY_NONE = "No bridges connected. Connect one below."
    const val EMPTY_NO_CHATS = "No messages yet."
    const val PRIVACY = BridgesCopy.HUB_PRIVACY_NOTE
}

/** Bridges whose chats belong in All messages: linked and not disconnected. Same order as the Bridges page. */
fun connectedBridgeKindsOf(state: BridgesUiState): List<BridgeKind> = buildList {
    if (state.account != null) add(BridgeKind.IMESSAGE_BLUEBUBBLES)
    if (state.whatsappAccount != null) add(BridgeKind.WHATSAPP)
    if (state.signalAccount != null) add(BridgeKind.SIGNAL)
    state.extraBridges.values
        .filter { it.available && it.account != null }
        .sortedBy { it.kind.ordinal }
        .forEach { add(it.kind) }
}

fun chatsOfBridge(state: BridgesUiState, kind: BridgeKind): List<BridgeChat> = when (kind) {
    BridgeKind.WHATSAPP -> state.whatsappChats
    BridgeKind.SIGNAL -> state.signalChats
    BridgeKind.IMESSAGE_BLUEBUBBLES -> state.chats
    else -> state.extraBridges[kind]?.chats.orEmpty()
}

/**
 * Chats from every connected bridge (or only [filter]), newest message first.
 * Chats with no time yet go last. Same time: by name, so the order stays steady.
 */
fun mergedBridgeChats(state: BridgesUiState, filter: BridgeKind? = null): List<BridgeChat> {
    val kinds = connectedBridgeKindsOf(state).filter { filter == null || it == filter }
    return kinds.flatMap { chatsOfBridge(state, it) }
        .sortedWith(compareByDescending<BridgeChat> { it.lastMessageAtMs }.thenBy { it.title.lowercase() })
}

/** Short time for a chat row: clock time today, weekday this week, else the date. */
fun bridgeChatTimeLabel(atMs: Long, nowMs: Long = System.currentTimeMillis(), locale: Locale = Locale.getDefault()): String {
    if (atMs <= 0L) return ""
    val now = Calendar.getInstance().apply { timeInMillis = nowMs }
    val then = Calendar.getInstance().apply { timeInMillis = atMs }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val pattern = when {
        sameDay -> "h:mm a"
        nowMs - atMs in 0 until 6L * 24 * 60 * 60 * 1000 -> "EEE"
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> "MMM d"
        else -> "MMM d, yyyy"
    }
    return SimpleDateFormat(pattern, locale).format(Date(atMs))
}

/** Entry at the top of the Bridges page that opens All messages. */
@Composable
fun AllMessagesEntry(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("kl-bridges-all-messages-entry"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(BridgesAllMessagesCopy.TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(BridgesAllMessagesCopy.ENTRY_SUB, color = KeylineColors.Muted, fontSize = 13.sp)
        }
        Text("›", color = KeylineColors.Accent, fontSize = 24.sp)
    }
}

@Composable
private fun FilterChip(label: String, kind: BridgeKind?, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) KeylineColors.Accent.copy(alpha = 0.18f) else KeylineColors.Surface)
            .border(1.dp, if (selected) KeylineColors.Accent else KeylineColors.Outline, RoundedCornerShape(20.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("kl-bridges-all-filter-" + (kind?.id ?: "all")),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (kind != null) BridgeLogo(kind)
        Text(label, color = if (selected) KeylineColors.Accent else KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AllMessagesRow(chat: BridgeChat, nowMs: Long, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeylineColors.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("kl-bridges-all-chat-${chat.kind.id}-${chat.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(KeylineColors.Blue.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(chat.title.firstOrNull()?.uppercase() ?: "?", color = KeylineColors.Blue, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.title,
                    color = KeylineColors.Text,
                    fontSize = 15.sp,
                    fontWeight = if (chat.unreadCount > 0) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val time = bridgeChatTimeLabel(chat.lastMessageAtMs, nowMs)
                if (time.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(time, color = KeylineColors.Muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("kl-bridges-all-time-${chat.kind.id}-${chat.id}"))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.lastMessagePreview,
                    color = KeylineColors.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (chat.unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(CircleShape).background(KeylineColors.Accent).padding(horizontal = 7.dp, vertical = 1.dp)
                            .testTag("kl-bridges-all-unread-${chat.kind.id}-${chat.id}"),
                    ) {
                        Text(if (chat.unreadCount > 99) "99+" else chat.unreadCount.toString(), color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("kl-bridges-all-platform-${chat.kind.id}-${chat.id}"),
            ) {
                Box(Modifier.size(18.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.requiredSize(28.dp).scale(18f / 28f), contentAlignment = Alignment.Center) {
                        BridgeLogo(chat.kind)
                    }
                }
                Text(chat.kind.badgeLabel, color = KeylineColors.Muted, fontSize = 12.sp, maxLines = 1)
                if (chat.isGroup) Text("· Group", color = KeylineColors.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** 2.2.55: one list of chats from every connected bridge, newest first, with a filter per bridge. */
@Composable
fun BridgesAllMessagesScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onFilter: (BridgeKind?) -> Unit,
    onOpenChat: (BridgeKind, String) -> Unit,
    nowMs: Long = System.currentTimeMillis(),
) {
    val connected = connectedBridgeKindsOf(state)
    val filter = state.allMessagesFilter?.takeIf { it in connected }
    val chats = mergedBridgeChats(state, filter)
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp).testTag("kl-bridges-all-messages"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("kl-bridges-all-back")) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = KeylineColors.Text)
            }
            Text(BridgesAllMessagesCopy.TITLE, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag("kl-bridges-all-title"))
            IconButton(onClick = onRefresh, modifier = Modifier.testTag("kl-bridges-all-refresh")) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = KeylineColors.Muted)
            }
        }
        Text(BridgesAllMessagesCopy.PRIVACY, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-bridges-all-privacy-note"))
        if (connected.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("kl-bridges-all-filters"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(BridgesAllMessagesCopy.ALL, null, filter == null) { onFilter(null) }
                connected.forEach { k -> FilterChip(k.badgeLabel, k, filter == k) { onFilter(k) } }
            }
        }
        if (chats.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (connected.isEmpty()) BridgesAllMessagesCopy.EMPTY_NONE else BridgesAllMessagesCopy.EMPTY_NO_CHATS,
                    color = KeylineColors.Muted,
                    fontSize = 15.sp,
                    modifier = Modifier.testTag("kl-bridges-all-empty"),
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chats, key = { it.kind.id + ":" + it.id }) { chat ->
                    AllMessagesRow(chat, nowMs) { onOpenChat(chat.kind, chat.id) }
                }
            }
        }
    }
}
