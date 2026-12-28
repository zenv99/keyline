package chat.simplex.common.views.chat

import SectionItemView
import SectionItemViewSpaceBetween
import SectionDividerSpaced
import SectionView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.chatModel
import chat.simplex.common.platform.base64ToBitmap
import chat.simplex.common.platform.getLoadedFilePath
import chat.simplex.common.ui.theme.DEFAULT_PADDING
import chat.simplex.common.views.chat.item.ViewOnceMediaPlaceholder
import chat.simplex.common.views.chat.item.ImageFullScreenView
import chat.simplex.common.views.chatlist.toggleChatFavorite
import chat.simplex.common.views.chatlist.toggleNotifications
import chat.simplex.common.views.chatlist.updateChatSettings
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.helpers.openProfilePhoto
import chat.simplex.res.*
import dev.icerock.moko.resources.compose.painterResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class KeylineMediaTab { MEDIA, LINKS, DOCS }

fun ChatItem.isKeylineLink(): Boolean {
  val t = content.text.ifBlank { text }
  return t.contains("https://") || t.contains("http://")
}

fun ChatItem.keylineMediaPreview(): String? = when (val mc = content.msgContent) {
  is MsgContent.MCImage -> mc.image
  is MsgContent.MCVideo -> mc.image
  else -> null
}

fun ChatItem.isKeylineMedia(): Boolean =
  content.msgContent is MsgContent.MCImage || content.msgContent is MsgContent.MCVideo

fun ChatItem.isKeylineDoc(): Boolean = content.msgContent is MsgContent.MCFile

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeylineWhatsAppContactRows(
  chat: Chat,
  contact: Contact,
  close: () -> Unit,
  verifyClicked: () -> Unit,
  connectionCode: String?,
) {
  KeylineNotes.revision
  KeylineStarred.revision
  KeylineRingtones.revision
  KeylineBlocked.revision

  // 2.2.6: read from the chat database (see KeylineContactMedia). chat.chatItems is only the chat-list preview,
  // so after a restart or update the old list showed nothing but the last message.
  val inMemory = KeylineContactMedia.inMemory(chat)
  val memoryKey = inMemory.lastOrNull()?.id to inMemory.size
  var sets by remember(chat.id) { mutableStateOf(KeylineContactMedia.cached(chat) ?: KeylineContactMedia.fromMemory(inMemory)) }
  LaunchedEffect(chat.id, memoryKey, chatModel.chatRunning.value) {
    sets = withContext(Dispatchers.IO) { KeylineContactMedia.load(chat) }
  }
  val media = sets.media
  val links = sets.links
  val docs = sets.docs
  val note = KeylineNotes.get(chat.id)
  val starCount = KeylineStarred.count(chat.id)
  var muted by remember(contact.contactId, contact.chatSettings.enableNtfs) { mutableStateOf(contact.chatSettings.enableNtfs == MsgFilter.None) }
  val favorite = contact.chatSettings.favorite
  val ringtone = KeylineRingtones.resolved(contact.contactId)
  val blurOn = appPrefs.privacyMediaBlurRadius.state.value > 0

  KeylineTrustedRow(chat)
  SectionDividerSpaced()

  SectionView {
    Column(Modifier.fillMaxWidth()) {
      SectionItemView {
        Icon(painterResource(MR.images.ic_edit_note), "Notes", tint = MaterialTheme.colors.secondary)
        // 2.2.40: "Notes" in the normal row text, "Private on device" beside it in smaller gray. Wraps when the screen is narrow or text is large.
        FlowRow(Modifier.padding(start = 8.dp).weight(1f), verticalArrangement = Arrangement.Center) {
          Text("Notes", Modifier.align(Alignment.CenterVertically))
          Text(
            "Private on device",
            Modifier.padding(start = 8.dp).align(Alignment.CenterVertically).testTag("kl-profile-notes-private"),
            color = MaterialTheme.colors.secondary,
            style = MaterialTheme.typography.body2,
          )
        }
      }
      // 2.2.40: the note is typed right here. The text being typed is kept per contact (chat.id) and saved on every change,
      // so spaces and line breaks stay as typed and the cursor does not jump when the saved note is read again.
      var noteField by remember(chat.id) { mutableStateOf(TextFieldValue(note, TextRange(note.length))) }
      OutlinedTextField(
        value = noteField,
        onValueChange = {
          noteField = it
          KeylineNotes.set(chat.id, it.text)
        },
        modifier = Modifier.fillMaxWidth().padding(start = DEFAULT_PADDING, end = DEFAULT_PADDING, bottom = 12.dp)
          .heightIn(min = 96.dp).testTag("kl-profile-notes")
          // Empty box stays blank. Screen readers still hear "Notes" (not shown).
          .semantics { contentDescription = "Notes" },
      )
    }
  }
  SectionDividerSpaced()

  SectionView {
    SectionItemViewSpaceBetween({
      ModalManager.end.showModalCloseable { _ ->
        KeylineMediaTabs(chat, media, links, docs)
      }
    }) {
      Icon(painterResource(MR.images.ic_photo_library), "Media", tint = MaterialTheme.colors.secondary)
      Text("Media, links and docs", Modifier.padding(start = 8.dp).weight(1f))
      Text("${media.size} / ${links.size} / ${docs.size}", color = MaterialTheme.colors.secondary)
    }
    if (media.isNotEmpty()) {
      LazyRow(
        Modifier.padding(horizontal = DEFAULT_PADDING, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        items(media.take(24), key = { it.id }) { ci ->
          KeylineMediaThumb(ci, chat, media)
        }
      }
    }
  }
  SectionDividerSpaced()

  SectionView {
    val setMuted: (Boolean) -> Unit = { wantMute ->
      muted = wantMute
      val next = if (wantMute) MsgFilter.None else MsgFilter.All
      toggleNotifications(chat.remoteHostId, (chatModel.getChat(chat.id) ?: chat).chatInfo, next, chatModel)
    }
    SectionItemViewSpaceBetween({ setMuted(!muted) }) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
        Icon(
          painterResource(if (muted) MR.images.ic_notifications_off else MR.images.ic_notifications),
          "Mute notifications",
          tint = if (muted) MaterialTheme.colors.primary else MaterialTheme.colors.secondary
        )
        Column(Modifier.padding(start = 8.dp)) {
          Text("Mute notifications")
          Text(if (muted) "Muted" else "Off", color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2)
        }
      }
      DefaultSwitch(
        checked = muted,
        onCheckedChange = setMuted,
        modifier = Modifier.testTag("kl-profile-mute-switch"),
      )
    }
    SectionItemView({
      ModalManager.end.showModalCloseable { c ->
        KeylineRingtonePicker(contact.contactId, c)
      }
    }) {
      Icon(painterResource(MR.images.ic_music_note), "Ringtone", tint = MaterialTheme.colors.secondary)
      Column(Modifier.padding(start = 8.dp).weight(1f)) {
        Text("Ringtone")
        Text(ringtone.label, color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    SectionItemView({
      val next = if (blurOn) 0 else 16
      appPrefs.privacyMediaBlurRadius.set(next)
    }) {
      Icon(painterResource(if (blurOn) MR.images.ic_visibility else MR.images.ic_visibility_off), "Media visibility", tint = MaterialTheme.colors.secondary)
      Column(Modifier.padding(start = 8.dp).weight(1f)) {
        Text("Media visibility")
        Text(if (blurOn) "Blurred in all chats" else "Shown", color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2)
      }
    }
    SectionItemViewSpaceBetween({
      ModalManager.end.showModalCloseable { _ ->
        KeylineStarredMessagesView(chat)
      }
    }) {
      Icon(painterResource(MR.images.ic_star), "Starred messages", tint = MaterialTheme.colors.secondary)
      Text("Starred messages", Modifier.padding(start = 8.dp).weight(1f))
      Text("$starCount", color = MaterialTheme.colors.secondary)
    }
    if (connectionCode != null) {
      SectionItemView(verifyClicked) {
        Icon(painterResource(MR.images.ic_lock), "Verify", tint = MaterialTheme.colors.secondary)
        Text(if (contact.verified) "Verified security code" else "Verify security code", Modifier.padding(start = 8.dp))
      }
    }
  }
  SectionDividerSpaced()

  KeylineGroupsInCommon(contact)
  KeylineAddToGroup(contact)

  SectionView {
    SectionItemView({
      toggleChatFavorite(chat.remoteHostId, (chatModel.getChat(chat.id) ?: chat).chatInfo, !favorite, chatModel)
    }) {
      Icon(painterResource(if (favorite) MR.images.ic_star_filled else MR.images.ic_star), "Favorite", tint = MaterialTheme.colors.secondary)
      Text(if (favorite) "Favorite" else "Add to Favorites", Modifier.padding(start = 8.dp))
    }
  }
  SectionDividerSpaced()
}

internal const val KEYLINE_MIN_THUMB_EDGE = 24

fun ImageBitmap.isUsableKeylineThumb(): Boolean =
  width >= KEYLINE_MIN_THUMB_EDGE && height >= KEYLINE_MIN_THUMB_EDGE

internal expect fun decodePreviewOrNull(preview: String): ImageBitmap?

fun decodeKeylinePreviewBitmap(preview: String?): ImageBitmap? {
  if (preview.isNullOrBlank()) return null
  return try {
    // Decode ourselves. Do not use base64ToBitmap: it substitutes a 64x64
    // checker errorBitmap when the payload is invalid, which looks like a broken tile.
    decodePreviewOrNull(preview)?.takeIf { it.isUsableKeylineThumb() }
  } catch (_: Throwable) {
    null
  }
}

internal expect fun decodeThumbFromPath(path: String, maxEdge: Int = 256): ImageBitmap?

suspend fun loadKeylineMediaThumb(ci: ChatItem): ImageBitmap? {
  val path = getLoadedFilePath(ci.file)
  if (path != null) {
    when (ci.content.msgContent) {
      is MsgContent.MCImage -> decodeThumbFromPath(path)?.let { return it }
      is MsgContent.MCVideo -> {
        try {
          val res = getBitmapFromVideo(File(path).toURI(), timestamp = 0, random = false, withAlertOnException = false)
          res.preview?.takeIf { it.isUsableKeylineThumb() }?.let { return it }
        } catch (_: Throwable) { }
      }
      else -> {}
    }
  }
  return decodeKeylinePreviewBitmap(ci.keylineMediaPreview())
}

fun initialKeylineMediaThumb(ci: ChatItem): ImageBitmap? {
  val path = getLoadedFilePath(ci.file)
  if (path != null && ci.content.msgContent is MsgContent.MCImage) {
    decodeThumbFromPath(path)?.let { return it }
  }
  return decodeKeylinePreviewBitmap(ci.keylineMediaPreview())
}

/**
 * Legal-final Block / Unblock copy (14.1). Messages received while blocked stay in the hidden chat
 * and are visible again after unblock, so Unblock says "you'll see their messages again"
 * (not "their new messages").
 */
object KeylineBlockCopy {
  fun whatItDoes(name: String) =
    "Calls from $name are declined and their messages are hidden on this phone. KeyLine doesn't notify them."
  fun unblockWhatItDoes(name: String) =
    "$name can call you again and you'll see their messages again. KeyLine doesn't notify them."
  fun label(blocked: Boolean, name: String) = if (blocked) "Unblock $name" else "Block $name"
  fun confirmTitle(blocked: Boolean, name: String) = if (blocked) "Unblock $name?" else "Block $name?"
  fun confirmBody(blocked: Boolean, name: String) = if (blocked) unblockWhatItDoes(name) else whatItDoes(name)
  fun confirmAction(blocked: Boolean) = if (blocked) "Unblock" else "Block"
}

@Composable
fun KeylineBlockContactRow(chat: Chat, contact: Contact) {
  KeylineBlocked.revision
  val blocked = KeylineBlocked.isBlocked(chat.id)
  val name = contact.displayName
  fun applyBlock(nowBlocked: Boolean) {
    KeylineBlocked.setBlocked(chat.id, nowBlocked)
    val info = (chatModel.getChat(chat.id) ?: chat).chatInfo
    // Mute + hide notifications, and stop delivery/read receipts to this contact while blocked
    // (upstream per-contact sendRcpts). Restore receipts to the user default on unblock.
    val settings = (info.chatSettings ?: ChatSettings.defaults).copy(
      enableNtfs = if (nowBlocked) MsgFilter.None else MsgFilter.All,
      sendRcpts = if (nowBlocked) false else null,
    )
    updateChatSettings(chat.remoteHostId, info, settings, chatModel)
  }
  SectionItemView({
    AlertManager.shared.showAlertDialog(
      title = KeylineBlockCopy.confirmTitle(blocked, name),
      text = KeylineBlockCopy.confirmBody(blocked, name),
      confirmText = KeylineBlockCopy.confirmAction(blocked),
      onConfirm = { applyBlock(!blocked) },
      destructive = !blocked,
      parseHtml = false,
    )
  }) {
    Icon(painterResource(MR.images.ic_person_off), KeylineBlockCopy.label(blocked, name), tint = if (blocked) MaterialTheme.colors.primary else Color(0xFFD32F2F))
    Column(Modifier.padding(start = 8.dp).weight(1f).testTag("kl-block-row")) {
      Text(KeylineBlockCopy.label(blocked, name))
      Text(KeylineBlockCopy.confirmBody(blocked, name), color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2)
    }
  }
}

/**
 * 2.2.12: a tapped photo or video opens the received file in the same full-screen gallery as a tap in the chat
 * (upstream ImageFullScreenView + providerForGallery: real resolution, pinch zoom, swipe between items, video plays).
 * 2.2.4-2.2.11 opened the small preview that travels inside the message (about 14 KB), so photos looked small and blurry.
 * [media] is the grid order, newest first, and the gallery keeps that order: swipe left (page + 1) goes to the next item in the
 * grid, which is the next older one. (2.2.12 first sorted it oldest first like the chat, so from the first thumbnail the swipe
 * that looked right did nothing and the reverse swipe was needed.) The chat's own gallery is oldest first, like its list: swipe
 * left is the next, newer message. View once media never joins the gallery.
 */
fun keylineGalleryItems(media: List<ChatItem>): List<ChatItem> =
  media.filter { !it.isViewOnceLocked() }.sortedByDescending { it.meta.itemTs }

fun ChatItem.keylineCanOpenFullSize(): Boolean =
  !isViewOnceLocked() && isKeylineMedia() && file?.loaded == true && getLoadedFilePath(file) != null

fun openKeylineMediaFullSize(ci: ChatItem, chat: Chat, media: List<ChatItem>): Boolean {
  if (!ci.keylineCanOpenFullSize()) return false
  val items = keylineGalleryItems(media)
  ModalManager.fullscreen.showCustomModal(animated = false) { close ->
    ImageFullScreenView({ providerForGallery(items, ci.id, chat) {} }, close) { item, show -> KeylineMediaActionItems(item, chat, show) }
  }
  return true
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeylineMediaThumb(ci: ChatItem, chat: Chat, media: List<ChatItem>, grid: Boolean = false) {
  // Grid cells are squares that fill their column; the profile row keeps its 64 dp thumbnails.
  val cell = if (grid) Modifier.fillMaxWidth().aspectRatio(1f) else Modifier.size(64.dp)
  val corner = if (grid) RoundedCornerShape(0.dp) else RoundedCornerShape(8.dp)
  if (ci.isViewOnceLocked()) {
    if (grid) {
      Box(cell.background(Color(0xFF1A1F2B)).testTag("kl-media-thumb-${ci.id}"), contentAlignment = Alignment.Center) {
        ViewOnceMediaPlaceholder(smallView = true, opened = ci.isViewOnceOpenedState(), label = ci.viewOnceLabel()) {}
      }
    } else {
      ViewOnceMediaPlaceholder(smallView = true, opened = ci.isViewOnceOpenedState(), label = ci.viewOnceLabel()) {}
    }
    return
  }
  var bmp by remember(ci.id, ci.file?.fileStatus, ci.keylineMediaPreview()) {
    mutableStateOf(initialKeylineMediaThumb(ci))
  }
  LaunchedEffect(ci.id, ci.file?.fileStatus) {
    val loaded = withContext(Dispatchers.IO) { loadKeylineMediaThumb(ci) }
    if (loaded != null) bmp = loaded
  }
  val preview = ci.keylineMediaPreview()
  val canOpen = decodeKeylinePreviewBitmap(preview) != null
  val showMenu = remember { mutableStateOf(false) } // 2.2.12: long-press = Copy / Save / Share / Forward
  Box(
    cell.clip(corner).background(Color(0xFF1A1F2B)).combinedClickable(
      onClick = {
        // Full-size file when it is on the phone; the message preview only while the file has not arrived yet.
        if (!openKeylineMediaFullSize(ci, chat, media) && canOpen && preview != null) openProfilePhoto(preview)
      },
      onLongClick = { if (ci.keylineMediaActions().isNotEmpty()) showMenu.value = true }
    ).testTag("kl-media-thumb-${ci.id}"),
    contentAlignment = Alignment.Center
  ) {
    DefaultDropdownMenu(showMenu) { KeylineMediaActionItems(ci, chat, showMenu) }
    val shown = bmp
    if (shown != null) {
      Image(
        shown,
        "media",
        Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop
      )
    } else {
      Icon(painterResource(MR.images.ic_photo_library), "media", tint = Color.White)
    }
    if (ci.content.msgContent is MsgContent.MCVideo && shown != null) {
      Icon(
        painterResource(MR.images.ic_play_arrow_filled),
        "video",
        tint = Color.White,
        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(16.dp)
      )
    }
  }
}

@Composable
fun KeylineMediaTabs(chat: Chat, media: List<ChatItem>, links: List<ChatItem>, docs: List<ChatItem>) {
  var tab by remember { mutableStateOf(KeylineMediaTab.MEDIA) }
  Column(Modifier.fillMaxSize()) {
    // Keep the title and tabs below the status bar and the back arrow, as ScrollableColumn does on other screens.
    Spacer(Modifier.statusBarsPadding().padding(top = AppBarHeight * fontSizeSqrtMultiplier))
    AppBarTitle("Media, links and docs")
    TabRow(selectedTabIndex = tab.ordinal) {
      Tab(selected = tab == KeylineMediaTab.MEDIA, onClick = { tab = KeylineMediaTab.MEDIA }, text = { Text("Media (${media.size})") })
      Tab(selected = tab == KeylineMediaTab.LINKS, onClick = { tab = KeylineMediaTab.LINKS }, text = { Text("Links (${links.size})") })
      Tab(selected = tab == KeylineMediaTab.DOCS, onClick = { tab = KeylineMediaTab.DOCS }, text = { Text("Docs (${docs.size})") })
    }
    val list = when (tab) {
      KeylineMediaTab.MEDIA -> media
      KeylineMediaTab.LINKS -> links
      KeylineMediaTab.DOCS -> docs
    }
    if (list.isEmpty()) {
      Text("Nothing here yet.", Modifier.padding(DEFAULT_PADDING), color = MaterialTheme.colors.secondary)
    } else if (tab == KeylineMediaTab.MEDIA) {
      // Media gallery: square thumbnails in 3 columns across the phone, scrolling down.
      val sizeText = remember(media) { keylineMediaSizeText(keylineMediaTotalBytes(media)) }
      Text(
        sizeText,
        Modifier.padding(horizontal = DEFAULT_PADDING, vertical = 8.dp).testTag("kl-media-total-size"),
        color = MaterialTheme.colors.secondary,
      )
      LazyVerticalGrid(
        columns = GridCells.Fixed(KEYLINE_MEDIA_GRID_COLUMNS),
        modifier = Modifier.fillMaxWidth().weight(1f).testTag("kl-media-grid"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        items(list, key = { it.id }) { KeylineMediaThumb(it, chat, media, grid = true) }
      }
    } else {
      list.forEach { ci ->
        SectionItemView({}) {
          Text((ci.content.text.ifBlank { ci.text }).ifBlank { "File" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun KeylineGroupsInCommon(contact: Contact) {
  var groups by remember { mutableStateOf<List<GroupInfo>>(emptyList()) }
  var loading by remember { mutableStateOf(true) }
  LaunchedEffect(contact.contactId) {
    loading = true
    groups = withContext(Dispatchers.Default) { keylineGroupsInCommon(contact) }
    loading = false
  }
  SectionView {
    SectionItemView({}) {
      Icon(painterResource(MR.images.ic_group), "Groups in common", tint = MaterialTheme.colors.secondary)
      Text(
        when {
          loading -> "Groups in common"
          groups.isEmpty() -> "No groups in common"
          else -> "Groups in common (${groups.size})"
        },
        Modifier.padding(start = 8.dp)
      )
    }
    groups.take(8).forEach { g ->
      SectionItemView({}) { Text(g.displayName, Modifier.padding(start = 32.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
  }
  SectionDividerSpaced()
}

@Composable
private fun KeylineAddToGroup(contact: Contact) {
  val addable = remember {
    chatModel.chats.value.mapNotNull { c ->
      val info = c.chatInfo as? ChatInfo.Group ?: return@mapNotNull null
      info.groupInfo.takeIf { it.canAddMembers }
    }
  }
  if (addable.isEmpty()) return
  SectionView {
    SectionItemView({
      ModalManager.end.showModalCloseable { close ->
        Column {
          AppBarTitle("Add to group")
          addable.forEach { g ->
            SectionItemView({
              withBGApi {
                chatModel.controller.apiAddMember(null, g.groupId, contact.contactId, GroupMemberRole.Member)
              }
              close()
            }) { Text(g.displayName) }
          }
        }
      }
    }) {
      Icon(painterResource(MR.images.ic_person_add), "Add to group", tint = MaterialTheme.colors.secondary)
      Text("Add to group", Modifier.padding(start = 8.dp))
    }
  }
  SectionDividerSpaced()
}

suspend fun keylineGroupsInCommon(contact: Contact): List<GroupInfo> {
  val out = mutableListOf<GroupInfo>()
  chatModel.chats.value.forEach { c ->
    val info = c.chatInfo as? ChatInfo.Group ?: return@forEach
    val g = info.groupInfo
    if (!g.membership.memberCurrent) return@forEach
    try {
      val r = chatModel.controller.sendCmd(c.remoteHostId, CC.ApiListMembers(g.groupId))
      val members = if (r is API.Result && r.res is CR.GroupMembers) r.res.group.members else return@forEach
      if (members.any { it.memberContactId == contact.contactId }) out.add(g)
    } catch (_: Exception) {}
  }
  return out
}


/** KeyLine 2.2.10: per-contact Trusted switch (same stored value as the call-screen chip). */
@Composable
fun KeylineTrustedRow(chat: Chat) {
  KeylineTrusted.revision
  val trusted = KeylineTrusted.isTrusted(chat.id)
  SectionView {
    SectionItemViewSpaceBetween({ KeylineTrusted.toggle(chat.id, !trusted, chat.remoteHostId) }) {
      Icon(painterResource(MR.images.ic_verified_user), KeylineTrustedCopy.LABEL, tint = if (trusted) MaterialTheme.colors.primary else MaterialTheme.colors.secondary)
      Column(Modifier.padding(start = 8.dp).weight(1f).testTag("kl-trusted-row")) {
        Text(KeylineTrustedCopy.LABEL)
        Text(KeylineTrustedCopy.SUBTITLE, color = MaterialTheme.colors.secondary, style = MaterialTheme.typography.body2)
      }
      DefaultSwitch(
        checked = trusted,
        onCheckedChange = { KeylineTrusted.toggle(chat.id, it, chat.remoteHostId) },
        modifier = Modifier.testTag("kl-trusted-switch"),
      )
    }
  }
}

const val KEYLINE_MEDIA_GRID_COLUMNS = 3

/**
 * Bytes of one media item. The message's file size is the real size of the photo or video; the file on the phone can be
 * larger when it is stored encrypted, so it is only used when the message has no size.
 */
fun keylineMediaBytes(ci: ChatItem, onDisk: (String) -> Long = { p -> File(p).length() }): Long {
  val declared = ci.file?.fileSize ?: 0L
  if (declared > 0L) return declared
  val path = getLoadedFilePath(ci.file) ?: return 0L
  return try { onDisk(path).coerceAtLeast(0L) } catch (_: Throwable) { 0L }
}

/** Total bytes of a contact's photos and videos. Only sizes are read; view once media is never opened for this. */
fun keylineMediaTotalBytes(media: List<ChatItem>, onDisk: (String) -> Long = { p -> File(p).length() }): Long =
  media.filter { it.isKeylineMedia() }.distinctBy { it.id }.sumOf { keylineMediaBytes(it, onDisk) }

/** Plain size text: "812 KB", "12.4 MB", "1.2 GB". */
fun keylineMediaSizeText(bytes: Long): String {
  val b = bytes.coerceAtLeast(0L)
  fun one(v: Double, unit: String): String {
    val r = kotlin.math.round(v * 10.0) / 10.0
    val t = if (r >= 100.0 || r == r.toLong().toDouble()) r.toLong().toString() else String.format(java.util.Locale.US, "%.1f", r)
    return "$t $unit"
  }
  val kb = 1024.0
  return when {
    b < 1024L -> "$b B"
    b < 1024L * 1024L -> one(b / kb, "KB")
    b < 1024L * 1024L * 1024L -> one(b / (kb * kb), "MB")
    else -> one(b / (kb * kb * kb), "GB")
  }
}
