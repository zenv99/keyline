package pc.android.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import pc.android.R

class OtherAppsCoverState {
    var visible by androidx.compose.runtime.mutableStateOf(false)
    var screen by androidx.compose.runtime.mutableStateOf<(@Composable () -> Unit)?>(null)
    var bottomBarPx by androidx.compose.runtime.mutableStateOf(0)
}

val LocalOtherAppsCover = androidx.compose.runtime.staticCompositionLocalOf<OtherAppsCoverState?> { null }

/** 2.2.47: chats from other apps shown on the main Chats screen. */
const val CONNECT_OTHER_APPS = "Connect other apps"
const val CONNECT_APP = "Connect"
const val BRIDGES_ROW = "Bridges"
const val MANAGE_APPS = "Manage apps"
const val FILTER_ALL = "All"
const val OTHER_APPS = "Other apps"
const val OTHER_APPS_NOTE = "Other apps are not as secure as KeyLine."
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
    X("X"),
    DISCORD("Discord"),
    LINKEDIN("LinkedIn"),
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
    AddContactPlatform.X -> "X"
    AddContactPlatform.DISCORD -> "Discord"
    AddContactPlatform.LINKEDIN -> "LinkedIn"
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
    AddContactPlatform.X -> ChatFilter.X
    AddContactPlatform.DISCORD -> ChatFilter.DISCORD
    AddContactPlatform.LINKEDIN -> ChatFilter.LINKEDIN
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

data class OtherAppLine(
    val key: String,
    val title: String,
    val preview: String,
    val unread: Int,
    val linked: Boolean,
)

fun latestPreview(title: String, preview: String): String = when {
    preview.isBlank() -> ""
    title.isBlank() -> preview
    preview.startsWith(title) -> preview
    else -> "$title: $preview"
}

@Composable
private fun UnreadBadge(count: Int, tag: String) {
    if (count <= 0) return
    Box(
        Modifier.padding(start = 8.dp).defaultMinSize(22.dp, 22.dp).clip(CircleShape)
            .background(KeylineColors.Accent).padding(horizontal = 6.dp).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else count.toString(), color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun OtherAppsHomeRow(unread: Int, onOpen: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("kl-other-apps-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(2) {
                        Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(KeylineColors.Accent))
                    }
                }
            }
        }
        Text(OTHER_APPS, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        UnreadBadge(unread, "kl-other-apps-unread")
        Text("›", color = KeylineColors.Muted, fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Drawable resource for each row on Other apps, matching BridgeLogos.kt. */
internal fun otherAppLogoResource(key: String): Int? = when (key.lowercase()) {
    "imessage" -> R.drawable.kl_bridge_neutral_chat
    "whatsapp" -> R.drawable.kl_bridge_whatsapp
    "signal" -> R.drawable.kl_bridge_signal
    "telegram" -> R.drawable.kl_bridge_telegram
    "messenger" -> R.drawable.kl_bridge_messenger
    "instagram" -> R.drawable.kl_bridge_instagram
    "google_messages" -> R.drawable.kl_bridge_neutral_chat
    "meshcore" -> R.drawable.kl_bridge_meshcore
    "x" -> if (KeylineColors.Surface.luminance() < 0.5f) R.drawable.kl_bridge_x_white else R.drawable.kl_bridge_x
    "discord" -> R.drawable.kl_bridge_discord
    else -> null
}

@Composable
internal fun OtherAppLogo(key: String, title: String) {
    val resource = otherAppLogoResource(key)
    val logoTag = "kl-other-app-logo-" + key
    Box(
        Modifier.size(42.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (resource != null) {
            Image(
                painter = painterResource(resource),
                contentDescription = null,
                modifier = Modifier.size(26.dp).testTag(logoTag),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                title.take(1),
                color = KeylineColors.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag(logoTag).clearAndSetSemantics {},
            )
        }
    }
}

@Composable
fun OtherAppsScreen(
    lines: List<OtherAppLine>,
    onBack: () -> Unit,
    onOpen: (OtherAppLine) -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    KeylineTheme {
            Column(
                Modifier.fillMaxSize().background(KeylineColors.Obsidian)
                    .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                    .verticalScroll(rememberScrollState())
                    .testTag("kl-other-apps-screen"),
            ) {
                SettingsBackTitle(OTHER_APPS, onBack = onBack, backTag = "kl-other-apps-back")
                lines.forEach { line ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(line) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("kl-other-app-" + line.key),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OtherAppLogo(line.key, line.title)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(line.title, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            if (line.preview.isNotBlank()) {
                                Text(line.preview, color = KeylineColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                        UnreadBadge(line.unread, "kl-other-app-unread-" + line.key)
                        Text("›", color = KeylineColors.Muted, fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Text(
                    OTHER_APPS_NOTE,
                    color = KeylineColors.Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp).testTag("kl-other-apps-note"),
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
    sampleOtherApps: List<OtherAppLine>? = null,
) {
    val bridgesOn = pc.android.bridgesentry.BridgesEntry.AVAILABLE
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var summaries by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<BridgeChatSummary>()) }
    var linkedPlatforms by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptySet<AddContactPlatform>()) }
    var meshRows by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<ChatRowUi>()) }
    var reload by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    var otherOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var host by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var meshHost by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    val platforms = androidx.compose.runtime.remember {
        addContactPlatforms().filter { it != AddContactPlatform.KEYLINE && it != AddContactPlatform.MY_NUMBER }
    }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) reload++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    androidx.compose.runtime.LaunchedEffect(reload, host, meshHost, otherOpen) {
        while (true) {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val chats = if (!bridgesOn) emptyList() else pc.android.bridgesentry.BridgesEntry.listHomeChats(ctx)
                val linked = if (!bridgesOn) emptySet() else platforms.filter { pc.android.bridgesentry.BridgesEntry.isLinked(ctx, it) }.toSet()
                Triple(chats, linked, loadMeshHome(ctx))
            }
            summaries = loaded.first
            linkedPlatforms = loaded.second
            meshRows = loaded.third.second
            kotlinx.coroutines.delay(3000)
        }
    }
    val lines = buildList {
        platforms.forEach { p ->
            val chats = summaries.filter { it.platform == p }
            val latest = chats.maxByOrNull { it.lastMessageAtMs }
            add(
                OtherAppLine(
                    key = p.name.lowercase(),
                    title = platformLabel(p),
                    preview = latest?.let { latestPreview(it.title, it.preview) }.orEmpty(),
                    unread = chats.sumOf { it.unread.coerceAtLeast(0) },
                    linked = p in linkedPlatforms,
                ),
            )
        }
        val latestMesh = meshRows.maxByOrNull { it.sortMs }
        add(
            OtherAppLine(
                key = "meshtastic",
                title = MESHTASTIC_LABEL,
                preview = latestMesh?.let { latestPreview(it.title, it.preview) }.orEmpty(),
                unread = meshRows.sumOf { it.unread.coerceAtLeast(0) },
                linked = true,
            ),
        )
    }
    val shownLines = sampleOtherApps ?: lines
    val otherUnread = shownLines.sumOf { it.unread }
    val cover = LocalOtherAppsCover.current
    val showOther = otherOpen && host.isEmpty() && meshHost.isEmpty()
    androidx.compose.runtime.SideEffect {
        if (cover != null) {
            cover.visible = showOther
            cover.screen = if (!showOther) null else {
                {
                    OtherAppsScreen(
                        lines = shownLines,
                        onBack = { otherOpen = false },
                        onOpen = { line ->
                            if (line.key == "meshtastic") meshHost = "manage"
                            else host = "connect:" + line.key.uppercase()
                        },
                    )
                }
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(cover) {
        onDispose {
            cover?.visible = false
            cover?.screen = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (query.isBlank()) OtherAppsHomeRow(otherUnread) { otherOpen = true }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                ChatRowsList(
                    keylineRows, query,
                    onOpen = onOpenKeyline,
                    onSearchAction = onSearchAction,
                    onDelete = onDelete,
                    onReply = onReply,
                    optionsMenu = optionsMenu,
                    onGetConnected = onGetConnected,
                    deliveryFix = deliveryFix, onDeliveryFix = onDeliveryFix, keepRunning = keepRunning,
                    chatsPaused = chatsPaused, onTurnOnChats = onTurnOnChats,
                )
            }
        }
        if (cover == null && showOther) {
            OtherAppsScreen(
                lines = shownLines,
                onBack = { otherOpen = false },
                onOpen = { line ->
                    if (line.key == "meshtastic") meshHost = "manage"
                    else host = "connect:" + line.key.uppercase()
                },
            )
        }
        if (meshHost.isNotEmpty()) {
            pc.android.mesh.MeshChatScreenForApp(onBack = { meshHost = ""; reload++ })
        }
        if (host.isNotEmpty()) {
            val startPlatform = AddContactPlatform.entries.firstOrNull { it.name == host.removePrefix("connect:") }
            pc.android.bridgesentry.BridgesEntry.Host(
                onBack = { host = ""; reload++ },
                startPlatform = startPlatform,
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
