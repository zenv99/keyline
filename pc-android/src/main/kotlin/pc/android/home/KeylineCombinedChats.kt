package pc.android.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 2.2.47: chats from other apps shown on the main Chats screen. */
const val CONNECT_OTHER_APPS = "Connect other apps"
const val CONNECT_APP = "Connect"
const val BRIDGES_ROW = "Bridges"
const val MANAGE_APPS = "Manage apps"
const val FILTER_ALL = "All"
const val OTHER_APPS_NOTE = "Other apps are not as secure."
const val BRIDGE_ROW_PREFIX = "bridge:"
const val MESH_ROW_PREFIX = "mesh:"
const val MESHTASTIC_LABEL = "Meshtastic"

enum class ChatFilter(val label: String) {
    ALL("All"),
    KEYLINE("KeyLine"),
    WHATSAPP("WhatsApp"),
    SIGNAL("Signal"),
    IMESSAGE("iMessage"),
    MESHTASTIC("Meshtastic"),
    TELEGRAM("Telegram"),
    MESSENGER("Messenger"),
    INSTAGRAM("Instagram"),
    GOOGLE_MESSAGES("Google Messages"),
    SLACK("Slack"),
    MESHCORE("MeshCore"),
}

data class BridgeChatSummary(
    val platform: AddContactPlatform,
    val accountId: String,
    val chatId: String,
    val title: String,
    val preview: String,
    val lastMessageAtMs: Long,
    val unread: Int,
)

fun bridgeRowId(platform: AddContactPlatform, accountId: String, chatId: String): String =
    BRIDGE_ROW_PREFIX + platform.name + ":" + accountId + ":" + chatId

fun isBridgeRow(id: String): Boolean = id.startsWith(BRIDGE_ROW_PREFIX)
fun isMeshRow(id: String): Boolean = id.startsWith(MESH_ROW_PREFIX)
fun meshRowId(chatId: String): String = MESH_ROW_PREFIX + chatId
fun parseMeshRowId(id: String): String? = if (isMeshRow(id)) id.removePrefix(MESH_ROW_PREFIX).ifEmpty { null } else null

fun parseBridgeRowId(id: String): Triple<AddContactPlatform, String, String>? {
    if (!isBridgeRow(id)) return null
    val parts = id.removePrefix(BRIDGE_ROW_PREFIX).split(":", limit = 3)
    if (parts.size != 3) return null
    val platform = AddContactPlatform.entries.firstOrNull { it.name == parts[0] } ?: return null
    return Triple(platform, parts[1], parts[2])
}

fun platformLabel(p: AddContactPlatform): String = when (p) {
    AddContactPlatform.WHATSAPP -> "WhatsApp"
    AddContactPlatform.SIGNAL -> "Signal"
    AddContactPlatform.IMESSAGE -> "iMessage"
    AddContactPlatform.TELEGRAM -> "Telegram"
    AddContactPlatform.MESSENGER -> "Messenger"
    AddContactPlatform.INSTAGRAM -> "Instagram"
    AddContactPlatform.GOOGLE_MESSAGES -> "Google Messages"
    AddContactPlatform.SLACK -> "Slack"
    AddContactPlatform.MESHCORE -> "MeshCore"
    else -> "KeyLine"
}

fun filterFor(p: AddContactPlatform): ChatFilter = when (p) {
    AddContactPlatform.WHATSAPP -> ChatFilter.WHATSAPP
    AddContactPlatform.SIGNAL -> ChatFilter.SIGNAL
    AddContactPlatform.IMESSAGE -> ChatFilter.IMESSAGE
    AddContactPlatform.TELEGRAM -> ChatFilter.TELEGRAM
    AddContactPlatform.MESSENGER -> ChatFilter.MESSENGER
    AddContactPlatform.INSTAGRAM -> ChatFilter.INSTAGRAM
    AddContactPlatform.GOOGLE_MESSAGES -> ChatFilter.GOOGLE_MESSAGES
    AddContactPlatform.SLACK -> ChatFilter.SLACK
    AddContactPlatform.MESHCORE -> ChatFilter.MESHCORE
    else -> ChatFilter.KEYLINE
}

/** KeyLine rows keep their order. Bridged chats are placed by last activity. */
fun combineChatRows(keyline: List<ChatRowUi>, bridges: List<ChatRowUi>, labelKeyline: Boolean): List<ChatRowUi> {
    val left = if (labelKeyline) keyline.map { if (it.platformLabel.isEmpty()) it.copy(platformLabel = "KeyLine") else it } else keyline
    if (bridges.isEmpty()) return left
    val merged = ArrayList<ChatRowUi>(left.size + bridges.size)
    merged.addAll(left)
    merged.addAll(bridges)
    return merged.sortedByDescending { it.sortMs }
}

fun filterCombined(rows: List<ChatRowUi>, filter: ChatFilter): List<ChatRowUi> = when (filter) {
    ChatFilter.ALL -> rows
    ChatFilter.KEYLINE -> rows.filter { !isBridgeRow(it.id) && !isMeshRow(it.id) }
    ChatFilter.MESHTASTIC -> rows.filter { isMeshRow(it.id) }
    else -> rows.filter { it.platformLabel == filter.label }
}

fun unreadTotal(rows: List<ChatRowUi>): Int = rows.sumOf { it.unread.coerceAtLeast(0) }

/**
 * Read marks for bridged chats. Only chat ids and times, in app-private storage.
 * A chat first seen is treated as read, so older history does not all show as unread.
 * Opening that chat moves its mark forward. Looking at the list does not.
 */
object BridgeReadMarks {
    private const val PREFS = "kl_bridge_reads"

    private fun key(accountId: String, chatId: String) = accountId + "\n" + chatId

    fun unread(ctx: Context, accountId: String, chatId: String, incomingTimes: List<Long>): Int {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key(accountId, chatId)
        if (!prefs.contains(k)) {
            val baseline = incomingTimes.maxOrNull() ?: 0L
            prefs.edit().putLong(k, baseline).apply()
            return 0
        }
        val mark = prefs.getLong(k, 0L)
        return incomingTimes.count { it > mark }
    }

    fun markRead(ctx: Context, accountId: String, chatId: String, latestIncomingMs: Long) {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key(accountId, chatId)
        val next = maxOf(prefs.getLong(k, 0L), latestIncomingMs, System.currentTimeMillis())
        prefs.edit().putLong(k, next).apply()
    }
}

@Composable
fun ConnectOtherAppsCard(
    platforms: List<AddContactPlatform>,
    onConnect: (AddContactPlatform) -> Unit,
    showMeshtastic: Boolean = true,
    onConnectMeshtastic: () -> Unit = {},
) {
    Column(
        Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(18.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("kl-connect-other-apps"),
    ) {
        Text(CONNECT_OTHER_APPS, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(OTHER_APPS_NOTE, color = KeylineColors.Muted, fontSize = 13.sp)
        platforms.forEach { p ->
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp).testTag("kl-connect-" + p.name.lowercase()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(platformLabel(p), color = KeylineColors.Text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(
                    CONNECT_APP,
                    color = KeylineColors.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onConnect(p) }
                        .padding(horizontal = 8.dp, vertical = 6.dp).testTag("kl-connect-btn-" + p.name.lowercase()),
                )
            }
        }
        if (showMeshtastic) {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp).testTag("kl-connect-meshtastic"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(MESHTASTIC_LABEL, color = KeylineColors.Text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(
                    CONNECT_APP,
                    color = KeylineColors.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onConnectMeshtastic)
                        .padding(horizontal = 8.dp, vertical = 6.dp).testTag("kl-connect-btn-meshtastic"),
                )
            }
        }
    }
}

@Composable
fun MeshtasticHomeRow(connected: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("kl-meshtastic-home"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(MESHTASTIC_LABEL, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(if (connected) "Manage ›" else CONNECT_APP, color = KeylineColors.Accent, fontSize = 15.sp)
    }
}

@Composable
fun BridgesManageRow(onManage: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
            .clickable(onClick = onManage)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("kl-bridges-manage"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(BRIDGES_ROW, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(MANAGE_APPS + " ›", color = KeylineColors.Accent, fontSize = 15.sp)
    }
}

@Composable
fun ChatFilterRow(selected: ChatFilter, allUnread: Int, filters: List<ChatFilter>, onSelect: (ChatFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)
            .testTag("kl-chat-filters"),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        filters.forEach { f ->
            val on = f == selected
            val label = if (f == ChatFilter.ALL && allUnread > 0) FILTER_ALL + "  " + (if (allUnread > 99) "99+" else allUnread.toString()) else f.label
            Text(
                label,
                color = if (on) KeylineColors.AccentInk else KeylineColors.Text,
                fontSize = 14.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.clip(CircleShape)
                    .background(if (on) KeylineColors.Accent else KeylineColors.SurfaceHigh)
                    .clickable { onSelect(f) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("kl-chat-filter-" + f.name.lowercase()),
            )
        }
    }
}

@Composable
fun CombinedHomeChats(
    keylineRows: List<ChatRowUi>,
    query: String,
    onOpenKeyline: (ChatRowUi) -> Unit,
    onSearchAction: ((String) -> Unit)? = null,
    onDelete: ((ChatRowUi) -> Unit)? = null,
    onReply: ((ChatRowUi) -> Unit)? = null,
    optionsMenu: (@Composable (ChatRowUi, androidx.compose.runtime.MutableState<Boolean>) -> Unit)? = null,
    onGetConnected: (() -> Unit)? = null,
    deliveryFix: HomeDeliveryFix? = null,
    onDeliveryFix: () -> Unit = {},
    keepRunning: (@Composable () -> Unit)? = null,
    chatsPaused: Boolean = false,
    onTurnOnChats: () -> Unit = {},
) {
    val bridgesOn = pc.android.bridgesentry.BridgesEntry.AVAILABLE
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var summaries by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<BridgeChatSummary>()) }
    var linked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var meshRows by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<ChatRowUi>()) }
    var meshLinked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var meshHost by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var reload by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    var filter by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(ChatFilter.ALL.name) }
    var host by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    val platforms = androidx.compose.runtime.remember { addContactPlatforms().filter { it != AddContactPlatform.KEYLINE && it != AddContactPlatform.MY_NUMBER } }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) reload++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    androidx.compose.runtime.LaunchedEffect(reload, host) {
        while (true) {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (!bridgesOn) false to emptyList()
                else pc.android.bridgesentry.BridgesEntry.anyLinked(ctx) to pc.android.bridgesentry.BridgesEntry.listHomeChats(ctx)
            }
            linked = loaded.first
            summaries = loaded.second
            val mesh = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadMeshHome(ctx) }
            meshLinked = mesh.first
            meshRows = mesh.second
            kotlinx.coroutines.delay(3000)
        }
    }
    val bridgeRows = summaries.map { s ->
        ChatRowUi(
            id = bridgeRowId(s.platform, s.accountId, s.chatId),
            title = s.title.ifBlank { platformLabel(s.platform) },
            preview = s.preview,
            time = bridgeTime(s.lastMessageAtMs),
            unread = s.unread,
            deletable = false,
            replyable = false,
            platformLabel = platformLabel(s.platform),
            sortMs = s.lastMessageAtMs,
        )
    }
    val combined = combineChatRows(keylineRows, bridgeRows + meshRows, labelKeyline = true)
    val anyLinked = linked || meshLinked
    val selected = ChatFilter.entries.firstOrNull { it.name == filter } ?: ChatFilter.ALL
    val shownFilter = if (anyLinked) selected else ChatFilter.ALL
    val visible = filterCombined(combined, shownFilter)
    val filters = buildList {
        add(ChatFilter.ALL)
        add(ChatFilter.KEYLINE)
        platforms.forEach { add(filterFor(it)) }
        add(ChatFilter.MESHTASTIC)
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (query.isBlank()) {
                if (!anyLinked) ConnectOtherAppsCard(platforms, onConnect = { p -> host = "connect:" + p.name }, onConnectMeshtastic = { meshHost = "manage" })
                else {
                    if (bridgesOn) BridgesManageRow { host = "manage" }
                    MeshtasticHomeRow(meshLinked) { meshHost = "manage" }
                    ChatFilterRow(selected, unreadTotal(combined), filters) { filter = it.name }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                ChatRowsList(
                    visible, query,
                    onOpen = { r ->
                        val meshId = parseMeshRowId(r.id)
                        val parsed = parseBridgeRowId(r.id)
                        if (meshId != null) meshHost = "chat:" + meshId
                        else if (parsed == null) onOpenKeyline(r)
                        else host = "chat:" + parsed.first.name + "\n" + parsed.third
                    },
                    onSearchAction = onSearchAction,
                    onDelete = onDelete?.let { cb -> { r -> if (!isBridgeRow(r.id) && !isMeshRow(r.id)) cb(r) } },
                    onReply = onReply?.let { cb -> { r -> if (!isBridgeRow(r.id) && !isMeshRow(r.id)) cb(r) } },
                    optionsMenu = optionsMenu?.let { menu -> { r, show -> if (!isBridgeRow(r.id) && !isMeshRow(r.id)) menu(r, show) } },
                    onGetConnected = onGetConnected,
                    deliveryFix = deliveryFix, onDeliveryFix = onDeliveryFix, keepRunning = keepRunning,
                    chatsPaused = chatsPaused, onTurnOnChats = onTurnOnChats,
                )
            }
        }
        if (meshHost.isNotEmpty()) {
            val start = if (meshHost.startsWith("chat:")) meshHost.removePrefix("chat:").ifEmpty { null } else null
            pc.android.mesh.MeshChatScreenForApp(
                onBack = { meshHost = ""; reload++ },
                startConversationId = start,
            )
        }
        if (host.isNotEmpty()) {
            val startPlatform = when {
                host == "manage" -> null
                host.startsWith("connect:") -> AddContactPlatform.entries.firstOrNull { it.name == host.removePrefix("connect:") }
                host.startsWith("chat:") -> AddContactPlatform.entries.firstOrNull { it.name == host.removePrefix("chat:").substringBefore("\n") }
                else -> null
            }
            val startChat = if (host.startsWith("chat:")) host.substringAfter("\n", "").ifEmpty { null } else null
            pc.android.bridgesentry.BridgesEntry.Host(
                onBack = { host = ""; reload++ },
                startPlatform = startPlatform,
                startChatId = startChat,
            )
        }
    }
}

private fun bridgeTime(ms: Long): String {
    if (ms <= 0L) return ""
    val zone = java.time.ZoneId.systemDefault()
    val d = java.time.Instant.ofEpochMilli(ms).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    return when {
        d.toLocalDate() == today -> String.format("%d:%02d", d.hour, d.minute)
        d.toLocalDate() == today.minusDays(1) -> "Yesterday"
        else -> d.toLocalDate().toString()
    }
}


/** Read mesh chats from the encrypted store. Does not start Bluetooth or write mesh data. */
internal fun loadMeshHome(ctx: android.content.Context): Pair<Boolean, List<ChatRowUi>> = runCatching {
    val saved = pc.android.mesh.EncryptedMeshStore.forContext(ctx).load()
    val linked = saved.savedRadio != null || saved.conversations.isNotEmpty()
    val rows = saved.conversations.map { c ->
        ChatRowUi(
            id = meshRowId(c.id),
            title = c.title.ifBlank { MESHTASTIC_LABEL },
            preview = c.lastMessagePreview,
            time = bridgeTime(c.lastMessageAtMs),
            unread = c.unreadCount.coerceAtLeast(0),
            deletable = false,
            replyable = false,
            platformLabel = MESHTASTIC_LABEL,
            sortMs = c.lastMessageAtMs,
        )
    }
    linked to rows
}.getOrDefault(false to emptyList())
