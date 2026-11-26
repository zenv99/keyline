package chat.simplex.common.views.keyline

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.*
import chat.simplex.common.views.chat.startChatCall
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.AppLock
import androidx.compose.foundation.background
import chat.simplex.common.views.chatlist.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.database.exportChatArchive
import chat.simplex.common.views.database.saveArchiveFromURI
import chat.simplex.common.views.database.showArchiveImportedWithErrorsAlert
import chat.simplex.common.views.database.stopChatRunBlockStartChat
import chat.simplex.common.views.helpers.DatabaseUtils
import chat.simplex.common.views.helpers.defaultMigrationConfirmation
import chat.simplex.common.views.migration.MigrateToDeviceView
import chat.simplex.common.views.newchat.*
import chat.simplex.common.views.onboarding.*
import chat.simplex.common.views.usersettings.*
import java.net.URI
import chat.simplex.common.views.usersettings.networkAndServers.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.*
import pc.android.IdentityRepository
import chat.simplex.common.KeylineBrand
import chat.simplex.common.KeylineLinks
import pc.android.PrivateNumberActivity
import pc.android.UsernameSync
import pc.android.home.*
import pc.android.ui.QrScannerView
import pc.identity.NumberFormat
import pc.links.KeylineLink
import pc.security.BadgeState
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Installs the Keyline screens into the SimpleX app shell (welcome, one-step setup, WhatsApp-style home, legal). */
object KeylineAppUi {
  fun install() {
    if (!chat.simplex.common.PcBranding.KEYLINE) return
    // Message fade-in is off while the system "Remove animations" setting is on (animator duration scale 0).
    chat.simplex.common.KeylineMessageFadeIn.systemAnimationsOff = {
      runCatching { android.provider.Settings.Global.getFloat(androidAppContext.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
    PcUiHooks.welcome = { WelcomeHost() }
    PcUiHooks.setup = { SetupHost() }
    PcUiHooks.home = { picker, stopped -> HomeHost(picker, stopped) }
    PcUiHooks.legal = { close -> KeylineTheme { LegalCreditsScreen(close, onFullLicense = ::openAgplLicence, version = chat.simplex.common.PcBranding.DISPLAY_NAME, onRelayConditions = ::openRelayConditions) } }
    PcUiHooks.secureWindow = { on ->
      mainActivity.get()?.window?.let { w ->
        if (on) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else if (!appPrefs.privacyProtectScreen.get()) w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
      }
    }
  }
}

// ---------------- small local stores ----------------

private val prefs get() = androidAppContext.getSharedPreferences("keyline_ui", Context.MODE_PRIVATE)

object KeylineVisibility {
  fun get(): ProfileVisibility = runCatching { ProfileVisibility.valueOf(prefs.getString("visibility", null) ?: "ANONYMOUS") }.getOrDefault(ProfileVisibility.ANONYMOUS)
  fun set(v: ProfileVisibility) = prefs.edit().putString("visibility", v.name).apply()
}

/** Last security badge per contact (recorded by the call screen) for the Calls tab. Local only. */
object KeylineCallLog {
  fun record(contactId: Long, b: BadgeState) { prefs.edit().putString("badge.$contactId", b.name).apply() }
  fun badge(contactId: Long): BadgeState? = prefs.getString("badge.$contactId", null)?.let { runCatching { BadgeState.valueOf(it) }.getOrNull() }
}

private fun NotifChoice.mode() = when (this) { NotifChoice.BATTERY_SAVER -> NotificationsMode.PERIODIC; NotifChoice.INSTANT -> NotificationsMode.SERVICE; NotifChoice.OFF -> NotificationsMode.OFF }
private fun NotificationsMode.choice() = when (this) { NotificationsMode.PERIODIC -> NotifChoice.BATTERY_SAVER; NotificationsMode.SERVICE -> NotifChoice.INSTANT; NotificationsMode.OFF -> NotifChoice.OFF }

// ---------------- welcome + setup ----------------

@Composable
private fun WelcomeHost() {
  var screen by rememberSaveable { mutableStateOf("welcome") }
  var importUri by remember { mutableStateOf<URI?>(null) }
  var unlockPass by rememberSaveable { mutableStateOf("") }
  var unlockError by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  val importLauncher = rememberFileChooserLauncher(true) { to: URI? ->
    if (to != null) { importUri = to; unlockPass = ""; unlockError = null; screen = "unlock" }
  }
  // System back: unlock → restore → welcome (same as the on-screen Back); the welcome screen itself lets the app close.
  BackHandler(enabled = screen == "restore" || screen == "unlock") { screen = if (screen == "unlock") "restore" else "welcome" }
  KeylineTheme {
    when (screen) {
      "restore" -> KeylineRestoreScreen(
        onTransfer = { ModalManager.fullscreen.showCustomModal { close -> MigrateToDeviceView(close) } },
        onOpenBackup = { withLongRunningApi { importLauncher.launch("application/zip") } },
        onBack = { screen = "welcome" })
      "unlock" -> KeylineUnlockBackupScreen(
        passphrase = unlockPass, onPassphrase = { unlockPass = it; unlockError = null },
        onUnlock = {
          val uri = importUri
          if (uri == null) { unlockError = "Pick a backup file first."; return@KeylineUnlockBackupScreen }
          importKeylineBackupAndStart(uri, unlockPass, { busy = it }, { err -> unlockError = err }, { screen = "welcome" })
        },
        onBack = { screen = "restore" }, busy = busy, error = unlockError)
      else -> KeylineWelcomeScreen(
        onGetStarted = { appPrefs.onboardingStage.set(if (chatModel.currentUser.value == null) OnboardingStage.Step2_CreateProfile else OnboardingStage.OnboardingComplete) },
        onRestore = { screen = "restore" },
        versionLabel = chat.simplex.common.PcBranding.DISPLAY_NAME)
    }
  }
}

private fun relayLine(op: ServerOperator) = when (op.operatorTag) {
  OperatorTag.SimpleX -> "Default network relays, fast and well-tested"
  OperatorTag.Flux -> "Independent decentralized cloud, adds operator diversity"
  null -> op.info.description.firstOrNull() ?: ""
}

@Composable
private fun SetupHost() {
  LaunchedEffect(Unit) { prepareChatBeforeFinishingOnboarding() }
  KeylineSetupPermissions()
  val ops = chatModel.conditions.value.serverOperators
  // Always-on background is on automatically. No choice on this screen.
  var notif by rememberSaveable { mutableStateOf(NotifChoice.INSTANT) }
  var busy by remember { mutableStateOf(false) }
  LaunchedEffect(busy) { if (busy) { delay(10_000); busy = false } }
  val selected = ops.filter { it.enabled }.ifEmpty { ops }.map { it.operatorId }.toSet()
  fun finish() {
    if (selected.isEmpty()) return
    busy = true
    if (chat.simplex.common.PcBranding.KEYLINE) {
      appPrefs.notificationPreviewMode.set(NotificationPreviewMode.HIDDEN.name)
    }
    changeNotificationsMode(NotifChoice.INSTANT.mode(), chatModel)
    acceptConditions(selected) // sets the recommended operators and completes onboarding
  }
  KeylineTheme {
    KeylineSetupScreen(
      relays = ops.map { RelayPresetUi(it.operatorId, it.displayName, relayLine(it), it.recommended, it.operatorId in selected) },
      notif = notif, onNotif = { notif = it },
      onConditions = { ModalManager.fullscreen.showModal(endButtons = { ConditionsLinkButton() }) { SimpleConditionsView(rhId = null) { ModalManager.fullscreen.closeModal(); finish() } } },
      onContinue = ::finish, busy = busy || selected.isEmpty())
  }
}

@SuppressLint("BatteryLife")
@Composable
private fun KeylineSetupPermissions() {
  SetNotificationsModeAdditions()
  LaunchedEffect(Unit) {
    delay(800)
    val pm = androidAppContext.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
    if (!pm.isIgnoringBatteryOptimizations(androidAppContext.packageName)) {
      val i = android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = android.net.Uri.parse("package:${androidAppContext.packageName}")
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching { androidAppContext.startActivity(i) }
    }
  }
}

// ---------------- home ----------------

private fun previewOf(chat: Chat): String {
  val ci = chat.chatItems.lastOrNull() ?: return when (chat.chatInfo) {
    is ChatInfo.ContactRequest -> "Wants to connect"; is ChatInfo.ContactConnection -> "Waiting for them to connect"; else -> ""
  }
  return when (val mc = ci.content.msgContent) {
    is MsgContent.MCImage -> "📷 " + mc.text.ifEmpty { "Photo" }
    is MsgContent.MCVideo -> "🎥 " + mc.text.ifEmpty { "Video" }
    is MsgContent.MCVoice -> "🎤 Voice message"
    is MsgContent.MCFile -> "📄 " + (ci.file?.fileName ?: mc.text)
    else -> when (val c = ci.content) {
      is CIContent.SndCall -> "📞 " + if (c.status == CICallStatus.Missed) "Missed call" else "Call"
      is CIContent.RcvCall -> "📞 " + if (c.status == CICallStatus.Missed) "Missed call" else "Call"
      // core-generated item text (features, e2e info, events) goes through the display-name layer; messages only lose raw relay links
      else -> if (ci.content.msgContent == null) KeylineBrand.text(ci.text) else KeylineBrand.messagePreview(ci.text)
    }
  }.let { if (ci.meta.itemTimed != null) "⏱ $it" else it }
}

private fun timeOf(t: Instant?): String {
  t ?: return ""
  val tz = TimeZone.currentSystemDefault(); val d = t.toLocalDateTime(tz); val today = Clock.System.now().toLocalDateTime(tz).date
  return when {
    d.date == today -> "%02d:%02d".format(d.hour, d.minute)
    d.date.toEpochDays() == today.toEpochDays() - 1 -> "Yesterday"
    today.toEpochDays() - d.date.toEpochDays() < 7 -> d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
    else -> d.date.toJavaLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT))
  }
}

private val avatarCache = mutableMapOf<String, ImageBitmap?>()
private fun avatar(img: String?): ImageBitmap? = img?.let { avatarCache.getOrPut(it) { runCatching { base64ToBitmap(it) }.getOrNull() } }

fun rowOf(chat: Chat): ChatRowUi {
  val info = chat.chatInfo
  val kind = when (info) {
    is ChatInfo.Group -> if (info.groupInfo.useRelays || info.groupInfo.groupProfile.publicGroup != null) ChatKind.PUBLIC_GROUP else ChatKind.PRIVATE_GROUP
    is ChatInfo.Local -> ChatKind.NOTES
    is ChatInfo.ContactRequest -> ChatKind.REQUEST
    is ChatInfo.ContactConnection -> ChatKind.PENDING
    else -> ChatKind.DIRECT
  }
  return ChatRowUi(chat.id, info.chatViewName.ifEmpty { if (kind == ChatKind.PENDING) "Pending contact" else "…" }, previewOf(chat),
    timeOf(chat.chatItems.lastOrNull()?.meta?.itemTs ?: info.chatTs), chat.chatStats.unreadCount, kind, avatar = avatar(info.image))
}

private fun open(chat: Chat, scope: CoroutineScope) {
  if (chatModel.chatId.value == chat.id) return
  when (val info = chat.chatInfo) {
    is ChatInfo.Direct -> scope.launch { directChatAction(chat.remoteHostId, info.contact, chatModel) }
    is ChatInfo.Group -> scope.launch { groupChatAction(chat.remoteHostId, info.groupInfo, chatModel) }
    is ChatInfo.Local -> scope.launch { noteFolderChatAction(chat.remoteHostId, info.noteFolder) }
    is ChatInfo.ContactRequest -> contactRequestAlertDialog(chat.remoteHostId, info, chatModel)
    else -> chatModel.chatId.value = chat.id
  }
}

/** Full AGPL-3.0 text (the licence the app ships under) in the browser. */
private fun openAgplLicence() {
  runCatching { androidAppContext.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.gnu.org/licenses/agpl-3.0.html"))
    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun searchAction(q: String) {
  val rh = chatModel.remoteHostId()
  when {
    KeylineLinks.isKeylineConnLink(q) -> withBGApi { planAndConnect(rh, q, close = null) }
    KeylineLinks.isIncompleteConnLink(q) -> AlertManager.shared.showAlertMsg("This link is incomplete", "Part of the invite link is missing. Ask them to send it again, or scan their QR code.")
    KeylineLink.isKeylineLink(q) -> PcUiHooks.pendingLink.value = q
    q.startsWith("simplex:", true) || q.startsWith("https://", true) -> withBGApi { planAndConnect(rh, q, close = null) }
    isDirectoryQuery(q) -> openDirectorySearch(q)
  }
}

/** Search-to-connect: @username / Keyline ID lookup in the public directory, then Message or Call over the published contact link. */
private fun openDirectorySearch(q: String) = ModalManager.fullscreen.showCustomModal { close ->
  KeylineScreen { Box(Modifier.systemBarsPadding()) {
    KeylineSearchScreen(q,
      runSearch = { text -> KeylineIdentity.search(androidAppContext, text) },
      onMessage = { p -> close(); connectFromSearch(p, call = false) },
      onCall = { p -> close(); connectFromSearch(p, call = true) },
      onClose = close)
  } }
}

/**
 * Uses the normal connect flow for the person's contact link. Already a contact: open the chat (Message) or start a voice
 * call when the contact is ready (Call). New: the usual connect confirmation; calling works once they accept.
 */
private fun connectFromSearch(p: pc.discovery.KeylineSearch.Person, call: Boolean) {
  val link = p.contactLink
  if (link.isNullOrBlank()) {
    // Keyline 1.3.8: never a silent no-op. The listing had no usable contact link (withdrawn, not yet published, or unreadable).
    val who = p.username?.let { "@$it" } ?: "This person"
    AlertManager.shared.showAlertMsg("Can't connect yet", "$who hasn't shared a way to connect. Ask them for their QR code or invite link.")
    return
  }
  val rh = chatModel.remoteHostId()
  val name = p.username?.let { "@$it" } ?: "them"
  withBGApi {
    planAndConnect(rh, link, close = null, cleanup = { if (call) showToast("You can call $name once they accept your request.") }, filterKnownContact = { contact ->
      val chat = chatModel.getContactChat(contact.contactId)
      when {
        call && contact.ready && contact.active && chat != null -> startChatCall(chat.remoteHostId, chat.chatInfo, CallMediaType.Audio)
        else -> {
          if (call) showToast("You can call $name once they accept your request.")
          withBGApi { directChatAction(rh, contact, chatModel) }
        }
      }
    })
  }
}

private fun newAction(a: NewAction) {
  val rh = chatModel.currentRemoteHost.value
  val closeAll = { ModalManager.start.closeModals() }
  when (a) {
    NewAction.NEW_CHAT -> showNewChatSheet(appPrefs.oneHandUI.state)
    NewAction.SCAN_QR -> ModalManager.start.showModalCloseable { _ -> NewChatView(rh, NewChatOption.CONNECT, showQRCodeScanner = true, close = closeAll) }
    NewAction.PRIVATE_GROUP -> ModalManager.start.showCustomModal { close -> AddGroupView(chatModel, rh, close, closeAll) }
    NewAction.PUBLIC_GROUP -> ModalManager.start.showCustomModal { close -> AddChannelView(chatModel, rh, close, closeAll) }
    NewAction.GET_NUMBER -> { } // switched to the Numbers tab + picker by HomeHost
  }
}

private object KeylineIdentity {
  @Volatile var id: String? = null
  /** After a restore: re-read the identity and @username from disk on the next load. */
  fun forget() { id = null; repoInstance = null }
  /** Claimed @username (observable so the profile and Settings update right after a change). */
  var username by mutableStateOf<String?>(null)
  @Volatile private var repoInstance: IdentityRepository? = null
  fun repo(ctx: Context): IdentityRepository = repoInstance ?: IdentityRepository(File(ctx.noBackupFilesDir, "pc-identity"), PrivateNumberActivity.wrapperFactory(ctx)).also { repoInstance = it }
  suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
    if (id != null) return@withContext
    runCatching {
      val repo = repo(ctx)
      val s = repo.load() ?: repo.create()
      id = NumberFormat.displayHint(s.hint)
      val u = repo.settings().username?.username
      withContext(Dispatchers.Main) { username = u }
    }.onFailure { Log.e(TAG, "keyline id: ${it.message}") }
  }

  /** Messaging Tor: SimpleX's SOCKS proxy setting. Only a proxy on this phone is used; null = Tor off. */
  fun torSocksPort(): Int? {
    if (!appPrefs.networkUseSocksProxy.get()) return null
    val p = appPrefs.networkProxy.get()
    return if (p.host.trim('[', ']') in setOf("localhost", "127.0.0.1", "::1")) p.port else -1 // -1 = remote proxy: not supported, don't publish
  }

  /** App open / visibility change: Tor route, outbox retry, first claim of the shown handle, monthly renewal. Never throws, never on the UI thread. */
  suspend fun syncDirectory(ctx: Context, publicProfile: Boolean, handle: String?, contactLink: String? = null) = withContext(Dispatchers.IO) {
    runCatching {
      val repo = repo(ctx); val port = torSocksPort()
      if (port == -1) {
        // Tor points at a proxy on another machine: the directory is never contacted through it. Say so instead of skipping silently.
        UsernameSync.status.value = if (!publicProfile) UsernameSync.Status.Anonymous else UsernameSync.Status.Failed(repo.settings().username?.username,
          "Your username isn't listed: Tor is set to a proxy on another device, and Keyline only publishes through Tor running on this phone. " +
            "In Network & servers, use Tor on this phone (or turn the remote proxy off), then tap Retry.")
        return@runCatching
      }
      UsernameSync.setSocksPort(repo, port)
      UsernameSync.onAppOpen(ctx, repo, publicProfile, handle, contactLink = contactLink)
      val u = repo.settings().username?.username
      withContext(Dispatchers.Main) { username = u }
    }.onFailure { Log.e(TAG, "keyline directory sync: ${it.message}") }
  }

  /** Directory search (blocking network, run off the UI thread). Same relays and Tor route as the username directory. */
  suspend fun search(ctx: Context, text: String): pc.discovery.KeylineSearch.Result = withContext(Dispatchers.IO) {
    val repo = repo(ctx); val port = torSocksPort()
    if (port == -1) return@withContext pc.discovery.KeylineSearch.Result.Invalid("Search can only use a Tor proxy on this phone. Turn the proxy off, or point it at this phone, and try again.")
    UsernameSync.setSocksPort(repo, port)
    UsernameSync.search(repo).search(text, System.currentTimeMillis() / 1000)
  }

  /** Settings -> Username. Returns null on success, or the message to show. */
  suspend fun changeUsername(ctx: Context, name: String, publicProfile: Boolean): Pair<String?, String?> = withContext(Dispatchers.IO) {
    runCatching {
      val repo = repo(ctx); val s = repo.load() ?: return@runCatching "Your Keyline account isn't ready yet. Try again in a moment." to null
      val port = torSocksPort()
      if (publicProfile && port == -1) return@runCatching "Keyline can only use a Tor proxy on this phone for the directory. Your username didn't change." to null
      if (publicProfile) UsernameSync.setSocksPort(repo, port)
      when (val r = repo.changeUsername(s, name, if (publicProfile) UsernameSync.directory(repo) else null)) {
        is IdentityRepository.UsernameChange.Failed -> r.why to null
        is IdentityRepository.UsernameChange.Changed -> {
          if (r.queued) UsernameSync.scheduleRetry(ctx)
          withContext(Dispatchers.Main) { username = r.claim.username }
          null to when {
            !r.published -> "Saved on this phone as @${r.claim.username}."
            r.oldReleased == false -> "You're now @${r.claim.username}. Releasing your old name will be retried automatically."
            else -> "You're now @${r.claim.username}."
          }
        }
      }
    }.getOrElse { Log.e(TAG, "keyline username: ${it.message}"); "Something went wrong. Your username didn't change." to null }
  }
}

private fun derivedHandle(displayName: String) = displayName.lowercase().replace(Regex("[^a-z0-9_.]"), "")

/**
 * Reusable contact address in the core's own format, used only for the @username directory listing.
 * This is never shown, copied, shared or put in a QR: every user-facing link is a one-time invite.
 */
private fun myCoreLink(): String? = chatModel.userAddress.value?.connLinkContact?.coreUri(short = true)

/** Create the reusable address if needed so Public profiles can be found by @username. Never shown in the UI. */
private fun ensureUserAddress(then: (() -> Unit)? = null) {
  if (chatModel.userAddress.value != null) { then?.invoke(); return }
  withBGApi {
    val link = chatModel.controller.apiCreateUserAddress(chatModel.remoteHostId()) ?: return@withBGApi
    val sl = link.connShortLink != null
    chatModel.userAddress.value = UserContactLinkRec(link, shortLinkDataSet = sl, shortLinkLargeDataSet = sl,
      addressSettings = AddressSettings(businessAddress = false, autoAccept = null, autoReply = null))
    then?.let { cb -> withContext(Dispatchers.Main) { cb() } }
  }
}

/** The link of [conn] if it is still an unused pending one-time invite in this profile, else null. */
private fun keylineStillPendingInvite(conn: PendingContactConnection): String? {
  val live = chatModel.chats.value.firstOrNull { it.id == conn.id }?.chatInfo as? ChatInfo.ContactConnection ?: return null
  val c = live.contactConnection
  if (c.viaContactUri || c.pccConnStatus != ConnStatus.New) return null
  return c.connLinkInv?.simplexChatUri(short = true) ?: conn.connLinkInv?.simplexChatUri(short = true)
}

private suspend fun dropUnusedInvite(conn: PendingContactConnection?) {
  if (conn == null) return
  runCatching {
    chatModel.controller.deleteChat(Chat(remoteHostId = chatModel.remoteHostId(), chatInfo = ChatInfo.ContactConnection(conn), chatItems = listOf()))
  }.onFailure { Log.e(TAG, "drop unused invite: ${it.message}") }
}

/**
 * A fresh one-time invitation (Keyline-branded keyline.tech / keyline:// link). Replaces [previous] if it was unused,
 * so the chat list does not fill with leftover pending invites.
 */
private fun createOneTimeInvite(previous: PendingContactConnection? = null, then: (String, PendingContactConnection) -> Unit) {
  withBGApi {
    dropUnusedInvite(previous)
    val (r, alert) = chatModel.controller.apiAddContact(chatModel.remoteHostId(), incognito = chatModel.controller.appPrefs.incognito.get())
    if (r != null) {
      withContext(Dispatchers.Main) {
        chatModel.chatsContext.updateContactConnection(chatModel.remoteHostId(), r.second)
        then(r.first.simplexChatUri(short = true), r.second)
      }
    } else {
      withContext(Dispatchers.Main) { alert?.invoke() }
    }
  }
}

private fun setVisibility(v: ProfileVisibility, state: MutableState<ProfileVisibility>) {
  KeylineVisibility.set(v); state.value = v
  if (v == ProfileVisibility.PUBLIC) ensureUserAddress() // directory needs a reachable address, kept internal
}

@Composable
private fun HomeHost(userPickerState: MutableStateFlow<AnimatedViewState>, stopped: Boolean) {
  val ctx = androidAppContext
  val scope = rememberCoroutineScope()
  val clipboard = LocalClipboardManager.current
  var tab by rememberSaveable { mutableStateOf(HomeTab.CHATS) }
  var numberPickerRequest by remember { mutableStateOf(0) }
  val openNumberPicker: () -> Unit = { tab = HomeTab.NUMBERS; numberPickerRequest++ }
  var query by rememberSaveable { mutableStateOf("") }
  val visibility = remember { mutableStateOf(KeylineVisibility.get()) }
  var keylineId by remember { mutableStateOf(KeylineIdentity.id) }
  LaunchedEffect(Unit) { KeylineIdentity.load(ctx); keylineId = KeylineIdentity.id }
  if (chatModel.chatRunning.value == true) SetNotificationsModeAdditions()

  val user = chatModel.currentUser.value
  val name = user?.displayName ?: "Me"
  val handle = "@" + (KeylineIdentity.username ?: derivedHandle(name))
  // Directory: publish/renew the @username only while the profile is Public (Anonymous = unlisted). Off the UI thread.
  val ownLink = myCoreLink()
  LaunchedEffect(keylineId, visibility.value) {
    if (keylineId != null && visibility.value == ProfileVisibility.PUBLIC && ownLink == null) ensureUserAddress()
  }
  LaunchedEffect(keylineId, visibility.value, name, ownLink) {
    if (keylineId != null) KeylineIdentity.syncDirectory(ctx, visibility.value == ProfileVisibility.PUBLIC, derivedHandle(name), ownLink)
  }
  val me = MeUi(name, handle, keylineId ?: "…", null, visibility.value, avatar(user?.image))
  val chats = chatModel.chats.value.filter { !it.chatInfo.chatDeleted && !isUpstreamTeamPresetCard(it) }
  val rows = remember(chats) { chats.map(::rowOf) }
  val byId = remember(chats) { chats.associateBy { it.id } }
  val copy: (String, String) -> Unit = { label, v -> clipboard.setText(AnnotatedString(v)); showToast("$label copied") }
  var lastInvite by remember { mutableStateOf<PendingContactConnection?>(null) }
  // 1.3.7: an invite that was copied or shared is never dropped (its recipient may open it later). Only an invite that
  // was just shown and then replaced is cleaned up.
  var lastInviteHandedOut by remember { mutableStateOf(false) }

  fun settingsModal(c: @Composable (ChatModel) -> Unit) = ModalManager.start.showModal(settings = true, cardScreen = true) { c(chatModel) }
  val showSettingsModal: (@Composable (ChatModel) -> Unit) -> (() -> Unit) = { v -> { settingsModal(v) } }
  var openProfile: (ProfileSheetTab) -> Unit = {}
  val backupProgress = remember { mutableStateOf(false) }
  val chatArchiveFile = remember { mutableStateOf<String?>(null) }
  val chatLastStart = remember { mutableStateOf(appPrefs.chatLastStart.get()) }
  val saveBackupLauncher = rememberFileChooserLauncher(false) { to: URI? ->
    val archive = chatArchiveFile.value
    if (archive != null && to != null) copyFileToFile(File(archive), to) {}
    if (archive != null) { File(archive).delete(); chatArchiveFile.value = null }
  }
  // Plus unlock UI is kept in src/plus and is not compiled into the customer APK.
  val plusStatus = remember { mutableStateOf<String?>(null) }.value
  fun openPlus(initialCode: String = "") { /* re-enable via KeylineFeatures.PLUS_ENABLED + src/plus */ }

  fun openUsername() = ModalManager.fullscreen.showCustomModal { close ->
    var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }; var done by remember { mutableStateOf<String?>(null) }
    val publicProfile = visibility.value == ProfileVisibility.PUBLIC
    KeylineTheme {
      KeylineUsernameScreen(KeylineIdentity.username, publishing = publicProfile, busy = busy, error = err, done = done,
        onSave = { n -> busy = true; err = null; done = null
          scope.launch { val (e, ok) = KeylineIdentity.changeUsername(ctx, n, publicProfile); err = e; done = ok; busy = false } },
        onBack = close)
    }
  }

  @Composable
  fun HomeSettings() {
    val notif = remember { appPrefs.notificationsMode.state }.value.choice()
    val previewHidden = remember { appPrefs.notificationPreviewMode.state }.value == NotificationPreviewMode.HIDDEN.name
    val ops = chatModel.conditions.value.serverOperators
    KeylineSettingsTab(SettingsUi(name, handle, visibility.value, plusStatus, notif,
      if (ops.isEmpty()) "Relays" else "${ops.count { it.enabled }} of ${ops.size} relay operators on" + if (ops.all { it.enabled }) " (recommended)" else "",
      chat.simplex.common.PcBranding.DISPLAY_NAME, showPreviews = !previewHidden),
      SettingsActions(
        onProfile = { openProfile(ProfileSheetTab.MY_QR) },
        onVisibility = { setVisibility(it, visibility) },
        onPlus = { openPlus() },
        onNotifications = { ModalManager.fullscreen.showCustomModal { close ->
          val cur = remember { appPrefs.notificationsMode.state }
          KeylineTheme { NotificationModeScreen(cur.value.choice(), onPick = { changeNotificationsMode(it.mode(), chatModel) }, onBack = close) }
        } },
        onNetwork = { ModalManager.start.showCustomModal { close -> NetworkAndServersView(close) } },
        onSatellite = { ModalManager.fullscreen.showCustomModal { close -> KeylineScreen { Box(Modifier.systemBarsPadding()) { TSatelliteSetupScreen(onBack = close) } } } },
        onPrivacy = { settingsModal { PrivacySettingsView(it, showSettingsModal, AppLock::setPerformLA) } },
        onAppearance = { settingsModal { AppearanceView(it) } },
        onAllSettings = { ModalManager.start.showModalCloseable { close -> SettingsView(chatModel, AppLock::setPerformLA, close) } },
        onAbout = { ModalManager.fullscreen.showCustomModal { close -> KeylineTheme { AboutKeylineScreen(chat.simplex.common.PcBranding.DISPLAY_NAME, close) } } },
        onLegal = { ModalManager.fullscreen.showCustomModal { close -> KeylineTheme { LegalCreditsScreen(close, onFullLicense = ::openAgplLicence, version = chat.simplex.common.PcBranding.DISPLAY_NAME, onRelayConditions = ::openRelayConditions) } } },
        onDonate = { ModalManager.fullscreen.showCustomModal { close -> KeylineTheme { SupportDonateScreen(onCopy = copy, onBack = close) } } },
        onTransfer = { ModalManager.fullscreen.showCustomModal { close -> MigrateToDeviceView(close) } },
        onBackup = { ModalManager.fullscreen.showCustomModal { close ->
          var pass by rememberSaveable { mutableStateOf("") }
          var confirm by rememberSaveable { mutableStateOf("") }
          var err by remember { mutableStateOf<String?>(null) }
          val busy = backupProgress.value
          KeylineTheme {
            KeylineBackupScreen(pass, confirm, { pass = it; err = null }, { confirm = it; err = null },
              onSave = { exportKeylineBackup(pass, backupProgress, chatArchiveFile, chatLastStart, saveBackupLauncher) { err = it } },
              onBack = close, busy = busy, error = err)
          }
        } },
        onShowPreviews = { on -> appPrefs.notificationPreviewMode.set(if (on) NotificationPreviewMode.MESSAGE.name else NotificationPreviewMode.HIDDEN.name) },
        onUsername = { openUsername() },
      ))
  }

  // 1.0.1: phone numbers saved from a scanned phone-number QR code (Keyline's own encrypted list, no contacts permission).
  val phoneStore = remember { PhoneBookStore.forContext(ctx) }
  fun openSavedNumbers() = ModalManager.fullscreen.showCustomModal { close ->
    var book by remember { mutableStateOf(phoneStore.load()) }
    var needNumber by remember { mutableStateOf(false) }
    // A Keyline number = a number on the user's Numbers list (partner eSIM). Calls go out on it through the phone's dialer.
    val hasNumber = remember { NumberOrderStore.forContext(ctx).load().held.isNotEmpty() }
    KeylineTheme {
      Box(Modifier.fillMaxSize()) {
        SavedNumbersScreen(book.entries, hasNumber,
          onCall = { e -> if (!dialThroughKeylineNumber(ctx, e.e164)) showToast("No phone app to place the call") },
          onNeedNumber = { needNumber = true },
          onRemove = { e -> val b = phoneStore.load(); b.remove(e.id); phoneStore.save(b); book = b },
          onBack = close)
        if (needNumber) NeedKeylineNumberSheet(onGetNumber = { needNumber = false; close(); openNumberPicker() }, onDismiss = { needNumber = false })
      }
    }
  }
  fun showPhoneSave(r: pc.phonebook.PhoneQr.Result) = ModalManager.fullscreen.showCustomModal { close ->
    KeylineTheme {
      PhoneQrSaveSheet(r, onSave = { name ->
        runCatching { val b = phoneStore.load(); b.add(name, r.e164, System.currentTimeMillis() / 1000); phoneStore.save(b) }
          .onSuccess { close(); showToast("Number saved"); openSavedNumbers() }
          .onFailure { showToast("Couldn't save the number") }
      }, onDismiss = close)
    }
  }

  fun showProfile(t: ProfileSheetTab = ProfileSheetTab.MY_QR) = ModalManager.fullscreen.showCustomModal { close ->
    val vis = remember { visibility }
    var inviteLink by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    fun issueInvite(then: ((String) -> Unit)? = null) {
      if (creating) return
      // Keyline 1.0.2 connect fix: the invite on screen (or just copied) is reused, never deleted and replaced. Before,
      // every opening of this sheet DELETED the previous QR invite (dropUnusedInvite) whenever it had only been shown,
      // not copied: the usual in-person case. If the other person had scanned it but their join had not reached this
      // phone yet (app in background, offline, slow relay), the pending connection was deleted and the connection
      // could never complete. Now a still-pending invite is shown again; a new one is made only when the last one was
      // used or was handed out by copy/share (one-time links must not go to two people).
      val reusable = lastInvite?.let { keylineStillPendingInvite(it) }
      if (reusable != null && (then != null || !lastInviteHandedOut)) {
        inviteLink = reusable
        if (then != null) lastInviteHandedOut = true
        then?.invoke(reusable)
        return
      }
      creating = true
      createOneTimeInvite(null) { link, conn ->
        lastInvite = conn; lastInviteHandedOut = then != null
        inviteLink = link
        creating = false
        then?.invoke(link)
      }
    }
    LaunchedEffect(Unit) { issueInvite() }
    KeylineTheme {
      ProfileQrSheet(me.copy(link = inviteLink, visibility = vis.value), t, onCopy = { label, v ->
        if (label == "Invite link") issueInvite { link -> copy("Invite link", link) } else copy(label, v)
      }, onShare = { issueInvite { link -> clipboard.shareText(link) } },
        onVisibility = { setVisibility(it, vis) }, onCreateLink = { issueInvite() }, onClose = close,
        creatingLink = creating, settings = { HomeSettings() }, onSavedNumbers = { openSavedNumbers() }) {
        QrScannerView(onResult = { code -> close()
          val phone = if (KeylineLink.isKeylineLink(code)) null else pc.phonebook.PhoneQr.parse(code)
          if (phone != null) showPhoneSave(phone)
          else if (KeylineLink.isKeylineLink(code)) PcUiHooks.pendingLink.value = code
          else withBGApi { planAndConnect(chatModel.remoteHostId(), code, close = null) } })
      }
    }
  }
  openProfile = { showProfile(it) }

  // System back on the home tabs: Calls / Numbers / Contacts → Chats. Root Chats is not intercepted, so back leaves the app.
  // Modals, open chats and Numbers sub-pages register their own handlers later, so they are consumed first.
  BackHandler(enabled = homeBackTarget(tab) != null) { tab = homeBackTarget(tab) ?: HomeTab.CHATS }
  Box(Modifier.fillMaxSize()) {
    KeylineTheme {
      KeylineHomeScreen(me, tab, { tab = it }, query, { query = it }, onProfile = { openProfile(ProfileSheetTab.MY_QR) },
        onNewAction = { a -> if (a == NewAction.GET_NUMBER) openNumberPicker() else newAction(a) },
        onAddNumber = openNumberPicker,
        unreadChats = chats.count { it.chatStats.unreadCount > 0 },
        missedCalls = chats.count { ch -> ch.chatInfo is ChatInfo.Direct && ch.chatStats.unreadCount > 0 &&
          (ch.chatItems.lastOrNull()?.content as? CIContent.RcvCall)?.status == CICallStatus.Missed },
        chats = { q ->
          ChatRowsList(rows, q, onOpen = { r -> byId[r.id]?.let { open(it, scope) } }, onSearchAction = ::searchAction)
        },
        calls = { q ->
          val direct = chats.mapNotNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.let { c -> it to c } }
          val recent = direct.mapNotNull { (chat, c) ->
            val ci = chat.chatItems.lastOrNull() ?: return@mapNotNull null
            val (dir, missed) = when (val cc = ci.content) {
              is CIContent.SndCall -> CallDir.OUT to false
              is CIContent.RcvCall -> (if (cc.status == CICallStatus.Missed) CallDir.MISSED else CallDir.IN) to (cc.status == CICallStatus.Missed)
              else -> return@mapNotNull null
            }
            CallRowUi(chat.id, c.contactId, c.chatViewName, timeOf(ci.meta.itemTs), dir, false, KeylineCallLog.badge(c.contactId) ?: if (missed) BadgeState.CHECKING else BadgeState.PARTIAL)
          }
          CallsTab(recent, direct.filter { it.second.ready && it.second.active }.map { ContactUi(it.second.contactId, it.second.chatViewName) }, q, onSearchAction = ::searchAction) { id, video ->
            direct.firstOrNull { it.second.contactId == id }?.let { (chat, _) ->
              startChatCall(chat.remoteHostId, chat.chatInfo, if (video) CallMediaType.Video else CallMediaType.Audio)
            }
          }
        },
        numbers = { NumbersTab(pickerRequest = numberPickerRequest) },
        contacts = { q ->
          val people = chats.mapNotNull { (it.chatInfo as? ChatInfo.Direct)?.contact }
            .filter { it.ready && it.active }
            .map { ContactUi(it.contactId, it.chatViewName) }
          ContactsTab(people, q,
            onOpen = { ct -> chats.firstOrNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.contactId == ct.key }?.let { open(it, scope) } },
            onCall = { id, video ->
              chats.firstOrNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.contactId == id }?.let {
                startChatCall(it.remoteHostId, it.chatInfo, if (video) CallMediaType.Video else CallMediaType.Audio)
              }
            },
            onScanQr = { openProfile(ProfileSheetTab.SCAN) },
            onAddUsername = { openDirectorySearch(query.takeIf { isDirectoryQuery(it) } ?: "") },
            onSearchAction = ::searchAction,
            // Each tap makes a fresh one-time invite and copies the Keyline link.
            onInviteLink = {
              // 1.0.2: reuse the shown-but-not-handed-out invite instead of deleting it (see issueInvite in showProfile).
              val reusable = lastInvite?.let { keylineStillPendingInvite(it) }?.takeIf { !lastInviteHandedOut }
              if (reusable != null) { lastInviteHandedOut = true; copy("Invite link", reusable) }
              else createOneTimeInvite(null) { link, conn -> lastInvite = conn; lastInviteHandedOut = true; copy("Invite link", link) }
            },
          )
        },
        settings = { HomeSettings() })
    }
    // keyline:// and keyline.tech links: nothing is connected or unlocked without a confirm tap. Plus keys are never logged.
    val pending = PcUiHooks.pendingLink.value
    val link = remember(pending) { pending?.let { KeylineLink.parse(it) } }
    if (pending != null && link == null) LaunchedEffect(pending) {
      PcUiHooks.pendingLink.value = null
      AlertManager.shared.showAlertMsg("Can't open this link", "It isn't a valid Keyline link.")
    }
    if (link is KeylineLink.Plus) {
      LaunchedEffect(pending) {
        PcUiHooks.pendingLink.value = null
        // Plus is dropped; ignore license deep links in the customer app.
      }
    } else if (link != null) KeylineTheme {
      BackHandler { PcUiHooks.pendingLink.value = null }
      DeepLinkConfirmSheet(link, onConfirm = {
        PcUiHooks.pendingLink.value = null
        val l = link.link
        when {
          l != null -> withBGApi { planAndConnect(chatModel.remoteHostId(), l, close = null) }
          // Link carries only a @username or key: look them up in the directory, then Message / Call from there.
          link is KeylineLink.Connect && !link.handle.isNullOrBlank() -> openDirectorySearch("@" + link.handle!!.removePrefix("@"))
          link is KeylineLink.Connect && !link.pubkey.isNullOrBlank() -> openDirectorySearch(link.pubkey!!)
          else -> AlertManager.shared.showAlertMsg("Can't open this link", "It doesn't include a way to connect. Ask for their Keyline QR code or invite link.")
        }
      }, onDismiss = { PcUiHooks.pendingLink.value = null })
    }
    if (PcUiHooks.usedInvite.value) KeylineTheme {
      UsedInviteDialog(
        onDismiss = { PcUiHooks.usedInvite.value = false },
        onSearchUsername = { PcUiHooks.usedInvite.value = false; openDirectorySearch("") }
      )
    }
  }
}


private fun exportKeylineBackup(
  passphrase: String,
  progress: MutableState<Boolean>,
  chatArchiveFile: MutableState<String?>,
  chatLastStart: MutableState<kotlinx.datetime.Instant?>,
  saveLauncher: FileChooserLauncher,
  onError: (String) -> Unit,
) {
  if (!BackupPassphrase.canExport(passphrase, passphrase)) {
    onError("Choose a stronger password and type it twice.")
    return
  }
  val stopped = chatModel.chatRunning.value == false
  stopChatRunBlockStartChat(stopped, chatLastStart, progress) {
    try {
      val current = DatabaseUtils.ksDatabasePassword.get() ?: ""
      val initialRandom = appPrefs.initialRandomDBPassphrase.get()
      if (initialRandom || current != passphrase) {
        if (current.isEmpty() && !initialRandom) {
          onError("Keyline couldn't find your current account password on this phone, so it can't lock a new backup password. Try again after unlocking Keyline.")
          return@stopChatRunBlockStartChat true
        }
        val err = chatModel.controller.apiStorageEncryption(current, passphrase)
        if (err != null) {
          onError("Couldn't set the backup password. ${err.string}")
          return@stopChatRunBlockStartChat true
        }
        DatabaseUtils.ksDatabasePassword.set(passphrase)
        appPrefs.storeDBPassphrase.set(true)
        appPrefs.initialRandomDBPassphrase.set(false)
      }
      val (archiveFile, archiveErrors) = exportChatArchive(chatModel, null, chatArchiveFile)
      // 1.3.7: the same file also carries the Keyline identity and @username (BackupCodec, same password).
      val identityAdded = runCatching {
        val blob = KeylineFullBackup.identityBlob(KeylineIdentity.repo(androidAppContext), passphrase.toCharArray())
        if (blob != null) KeylineFullBackup.addIdentityInPlace(File(archiveFile), blob)
        blob != null
      }.onFailure { Log.e(TAG, "keyline backup identity: ${it.message}") }.getOrDefault(false)
      if (!identityAdded) Log.w(TAG, "keyline backup: no Keyline identity entry")
      chatArchiveFile.value = archiveFile
      if (archiveErrors.isNotEmpty()) {
        AlertManager.shared.showAlertMsg(
          "Backup is ready, with warnings",
          "Some attachments could not be included. You can still save the file. Your account stays encrypted."
        )
      }
      withLongRunningApi { saveLauncher.launch(archiveFile.substringAfterLast(File.separator)) }
    } catch (e: Throwable) {
      onError(e.message ?: "Couldn't export the backup.")
    }
    true
  }
}

private fun importKeylineBackupAndStart(
  uri: URI,
  passphrase: String,
  setBusy: (Boolean) -> Unit,
  onError: (String) -> Unit,
  onDone: () -> Unit,
) {
  withLongRunningApi {
    setBusy(true)
    var archivePath: String? = null
    try {
      archivePath = saveArchiveFromURI(uri)
      if (archivePath == null) {
        onError("The file couldn't be copied. Try picking it again.")
        return@withLongRunningApi
      }
      if (!ChatController.hasChatCtrl()) {
        chatInitControllerRemovingDatabases()
      }
      chatModel.controller.apiDeleteStorage()
      wallpapersDir.mkdirs()
      val config = ArchiveConfig(archivePath, parentTempDirectory = databaseExportDir.toString())
      val archiveErrors = chatModel.controller.apiImportArchive(config)
      DatabaseUtils.ksDatabasePassword.set(passphrase)
      appPrefs.storeDBPassphrase.set(true)
      appPrefs.initialRandomDBPassphrase.set(false)
      appPrefs.shouldImportAppSettings.set(true)
      initChatController(useKey = passphrase, confirmMigrations = defaultMigrationConfirmation(appPrefs)) { CompletableDeferred(false) }
      val user = chatModel.currentUser.value
      if (user != null) {
        chatModel.controller.startChat(user)
      }
      // 1.3.7: Keyline identity + @username from the same backup file (older backups have no identity entry).
      runCatching {
        val r = KeylineFullBackup.restoreIdentity(KeylineIdentity.repo(androidAppContext), File(archivePath), passphrase.toCharArray())
        KeylineIdentity.forget()
        Log.d(TAG, "keyline restore: identity=${r.identity} username=${r.username != null}")
      }.onFailure { Log.e(TAG, "keyline restore identity: ${it.message}") }
      platform.androidChatStartedAfterBeingOff()
      appPrefs.onboardingStage.set(OnboardingStage.OnboardingComplete)
      if (archiveErrors.isNotEmpty()) {
        showArchiveImportedWithErrorsAlert(archiveErrors)
      } else {
        AlertManager.shared.showAlertMsg("Account restored", "Your Keyline account is on this phone.")
      }
      onDone()
    } catch (e: Exception) {
      onError("Check the password and try again.")
      Log.e(TAG, "importKeylineBackup: ${e.stackTraceToString()}")
    } finally {
      archivePath?.let { File(it).delete() }
      setBusy(false)
    }
  }
}

/** Settings → Legal only: the preset relay operators' full conditions of use, as the core publishes them. */
private fun openRelayConditions() {
  ModalManager.fullscreen.showModal { Column(Modifier.fillMaxSize().padding(16.dp)) { chat.simplex.common.views.usersettings.networkAndServers.UpstreamConditionsTextView(chatModel.remoteHostId()) } }
}
