package chat.simplex.common.views.keyline

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import chat.simplex.common.helpers.requiresIgnoringBattery
import android.content.Context
import androidx.work.WorkManager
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
import chat.simplex.common.views.chat.deleteContactDialog
import chat.simplex.common.views.chat.group.deleteGroupDialog
import chat.simplex.common.views.call.CallMediaType
import chat.simplex.common.views.call.KeylineNoVpnPrompt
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
import chat.simplex.common.views.migration.MigrateFromDeviceView
import chat.simplex.common.views.migration.MigrateToDeviceView
import chat.simplex.common.views.newchat.*
import chat.simplex.common.views.onboarding.*
import chat.simplex.common.views.usersettings.*
import java.net.URI
import androidx.compose.ui.platform.testTag
import chat.simplex.res.*
import chat.simplex.common.views.createProfileOnboarding
import chat.simplex.common.views.usersettings.networkAndServers.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.*
import pc.android.IdentityRepository
import chat.simplex.common.KeylineBrand
import chat.simplex.common.KeylineLinks
import pc.android.PrivateNumberActivity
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
    // Time format > Phone setting follows the phone's own 24-hour switch (Settings > System > Date & time). Cached for 3 s: it is read per timestamp.
    var phone24At = 0L; var phone24 = false
    chat.simplex.common.KeylineTimeFormat.phoneIs24Hour = {
      val now = System.nanoTime()
      if (now - phone24At > 3_000_000_000L || phone24At == 0L) { phone24 = runCatching { android.text.format.DateFormat.is24HourFormat(androidAppContext) }.getOrDefault(false); phone24At = now }
      phone24
    }
    PcUiHooks.welcome = { WelcomeHost() }
    PcUiHooks.setup = { SetupHost() }
    PcUiHooks.home = { picker, stopped -> HomeHost(picker, stopped) }
    PcUiHooks.legal = { close -> KeylineTheme { LegalCreditsScreen(close, onFullLicense = ::openAgplLicence, version = chat.simplex.common.PcBranding.DISPLAY_NAME, consentRecord = KeylineConsentStore.record(), formatDateTime = chat.simplex.common.KeylineTimeFormat::dateTimeShort) } }
    PcUiHooks.privacyTitle = { PrivacyStatusTitleControl() }
    // Keyline 2.0: VPN state for the no-VPN call prompt (TRANSPORT_VPN; unknown = null, never treated as a VPN)
    chat.simplex.common.views.call.PcCallHooks.relayStatusLine = {
      val row = rememberPrivacySnapshot().now.first { it.id == pc.security.PrivacyStatus.RowId.VPN }
      pc.android.ui.PrivacyStatusLine(row)
    }
    chat.simplex.common.views.call.PcCallHooks.vpnOn = { when (detectVpn()) { pc.security.PrivacyStatus.Vpn.ON -> true; pc.security.PrivacyStatus.Vpn.OFF -> false; else -> null } }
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


/** Last security badge per contact (recorded by the call screen) for the Calls tab. Local only. */
object KeylineCallLog {
  fun record(contactId: Long, b: BadgeState) { prefs.edit().putString("badge.$contactId", b.name).apply() }
  fun badge(contactId: Long): BadgeState? = prefs.getString("badge.$contactId", null)?.let { runCatching { BadgeState.valueOf(it) }.getOrNull() }
  /** Keyline 1.1.0: route of the last connected call (Tor / relay / direct), so the Calls list names it exactly. */
  fun recordRoute(contactId: Long, r: pc.android.home.CallRoute?) { prefs.edit().apply { if (r == null) remove("route.$contactId") else putString("route.$contactId", r.name) }.apply() }
  fun route(contactId: Long): pc.android.home.CallRoute? = prefs.getString("route.$contactId", null)?.let { runCatching { pc.android.home.CallRoute.valueOf(it) }.getOrNull() }

  /** 2.2.4: persist recent calls so the Calls tab is not empty after the last chat item is a text. */
  fun recordRecent(row: pc.android.home.CallRowUi) {
    val list = recentCalls().toMutableList()
    list.removeAll { it.id == row.id || (it.contactKey == row.contactKey && it.time == row.time) }
    list.add(0, row)
    prefs.edit().putString("call.log.v1", list.take(50).joinToString("\n") {
      listOf(it.id, it.contactKey, it.name.replace("|", " "), it.time.replace("|", " "), it.dir.name, it.video, (it.badge.name), it.route?.name ?: "").joinToString("|")
    }).apply()
  }
  fun recordFromCall(call: chat.simplex.common.views.call.Call, outgoing: Boolean) {
    val c = call.contact
    val instant = call.connectedAt ?: kotlinx.datetime.Clock.System.now()
    val id = call.callUUID?.ifBlank { null } ?: "call:${c.contactId}:${instant.toEpochMilliseconds()}"
    val dir = if (outgoing) pc.android.home.CallDir.OUT else pc.android.home.CallDir.IN
    recordRecent(
      pc.android.home.CallRowUi(
        id, c.contactId, c.chatViewName, timeOf(instant), dir, call.hasVideo,
        badge(c.contactId) ?: pc.security.BadgeState.CHECKING, route(c.contactId)
      )
    )
  }

  fun clearForTest() { prefs.edit().remove("call.log.v1").remove("call.deleted.v1").apply() }

  private fun serialize(list: List<pc.android.home.CallRowUi>): String = list.joinToString("\n") {
    listOf(it.id, it.contactKey, it.name.replace("|", " "), it.time.replace("|", " "), it.dir.name, it.video, (it.badge.name), it.route?.name ?: "").joinToString("|")
  }

  fun deletedCalls(): Set<String> = prefs.getStringSet("call.deleted.v1", emptySet())?.toSet() ?: emptySet()

  fun visibleCalls(fromChats: List<pc.android.home.CallRowUi>): List<pc.android.home.CallRowUi> =
    pc.android.home.KeylineCallHistory.visible(recentCalls(), fromChats, deletedCalls())

  /** Remove only the Calls-tab entry. The conversation and its messages stay unchanged. */
  fun deleteCall(row: pc.android.home.CallRowUi, fromChats: List<pc.android.home.CallRowUi>) {
    val logged = recentCalls()
    val remove = pc.android.home.KeylineCallHistory.deletionKeys(row, logged, fromChats)
    val keep = logged.filterNot { pc.android.home.KeylineCallHistory.key(it) in remove }
    prefs.edit()
      .putString("call.log.v1", serialize(keep))
      .putStringSet("call.deleted.v1", deletedCalls() + remove)
      .apply()
  }

  fun recentCalls(): List<pc.android.home.CallRowUi> {
    val raw = prefs.getString("call.log.v1", "") ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    return raw.lineSequence().mapNotNull { line ->
      val p = line.split("|")
      if (p.size < 7) return@mapNotNull null
      runCatching {
        pc.android.home.CallRowUi(
          p[0], p[1].toLong(), p[2], p[3],
          pc.android.home.CallDir.valueOf(p[4]), p[5].toBoolean(),
          runCatching { pc.security.BadgeState.valueOf(p[6]) }.getOrDefault(pc.security.BadgeState.CHECKING),
          route = p.getOrNull(7)?.ifBlank { null }?.let { runCatching { pc.android.home.CallRoute.valueOf(it) }.getOrNull() },
        )
      }.getOrNull()
    }.toList()
  }
}

private fun NotifChoice.mode() = when (this) { NotifChoice.BATTERY_SAVER -> NotificationsMode.PERIODIC; NotifChoice.INSTANT -> NotificationsMode.SERVICE; NotifChoice.OFF -> NotificationsMode.OFF }
private fun NotificationsMode.choice() = when (this) { NotificationsMode.PERIODIC -> NotifChoice.BATTERY_SAVER; NotificationsMode.SERVICE -> NotifChoice.INSTANT; NotificationsMode.OFF -> NotifChoice.OFF }

// ---------------- welcome + setup ----------------

/** Keyline 2.0: first-run flags (local UI prefs). AUTO = this launch's profile was created by [KeylineFirstRun]. */
private const val FIRST_RUN_AUTO_KEY = "first_run_auto_20"
private const val FIRST_RUN_FAILED_KEY = "first_run_failed_20"

// ---------------- 2.0 consent (the owner: "one tap agree to enter") ----------------

/** KeyLine 2.0 consent record, on this device only (appPrefs KeylineConsent20): conditions id, doc versions, timestamp. */
internal object KeylineConsentStore {
  var changes by mutableStateOf(0) // recomposes the gates after Agree
    private set
  fun record(): KeylineConsent.Record? = KeylineConsent.Record.decode(appPrefs.keylineConsentRecord.get())
  fun save(conditionsId: Long) {
    appPrefs.keylineConsentRecord.set(KeylineConsent.current(conditionsId, System.currentTimeMillis()).encode())
    changes++
  }
  /** After upstream acceptConditions has run, fill in the conditions id that was accepted (fresh installs only know it then). */
  fun updateConditionsId(id: Long) { val r = record() ?: return; if (id > 0 && r.conditionsId != id) appPrefs.keylineConsentRecord.set(r.copy(conditionsId = id).encode()) }
  fun operatorsUpdatedConditions(): Boolean = chatModel.conditions.value.conditionsAction?.shouldShowNotice == true
  fun variant(): KeylineConsent.Variant? {
    changes
    return KeylineConsent.variant(record(), hasProfile = chatModel.currentUser.value != null || chatModel.users.isNotEmpty(),
      operatorsUpdatedConditions = operatorsUpdatedConditions())
  }
}

/** The consent screen with its three bundled documents. "Close app" / "Not now (close app)" saves nothing and exits. */
@Composable
private fun ConsentHost(variant: KeylineConsent.Variant, onAgreed: suspend () -> Unit) {
  var doc by rememberSaveable { mutableStateOf<KeylineConsent.Doc?>(null) }
  var busy by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  KeylineTheme {
    val d = doc
    if (d != null) KeylineLegalDocScreen(d, onBack = { doc = null })
    else KeylineConsentScreen(variant,
      onAgree = { busy = true; scope.launch { try { onAgreed() } finally { busy = false } } },
      onDecline = { mainActivity.get()?.finishAffinity() },
      onOpen = { doc = it }, busy = busy,
      upstreamConditionsLink = generalGetString(MR.strings.view_updated_conditions))
  }
}

/**
 * 1.x sheet (B) or updated terms (C): Agree accepts the current relay-operator conditions through upstream acceptConditions,
 * stores the record, then starts the engine if it was waiting for consent (Core.kt keylineConsentBlocksStart).
 */
private suspend fun keylineAgreeExisting() {
  val c = chatModel.conditions.value
  val action = c.conditionsAction
  val currentId = c.currentConditions.conditionsId
  if (action is UsageConditionsAction.Review) {
    val ids = action.operators.filter { it.enabled }.map { it.operatorId }.ifEmpty { c.serverOperators.filter { it.enabled }.map { it.operatorId } }
    if (ids.isNotEmpty()) chatController.acceptConditions(chatModel.remoteHostId(), currentId, ids)?.let { chatModel.conditions.value = it }
  }
  KeylineConsentStore.save(chatModel.conditions.value.currentConditions.conditionsId)
  keylineStartAfterConsent()
}

@Composable
private fun WelcomeHost() {
  // Keyline 2.0: consent first. No profile exists yet, so the chat engine has not started and no preset server
  // (SMP/XFTP/TURN) has been contacted; Agree is what lets the profile be created (and the engine start).
  // (record only here: updated operator conditions are handled on home, after the engine has accepted the current ones)
  val consent = KeylineConsentStore.variant().takeIf { KeylineConsentStore.record() == null }
  if (consent != null && chatModel.migrationState.value == null) {
    ConsentHost(consent, onAgreed = { KeylineConsentStore.save(chatModel.conditions.value.currentConditions.conditionsId) })
    return
  }
  var screen by rememberSaveable { mutableStateOf("welcome") }
  // Keyline 2.0 (vc419): no welcome screen on first launch. A local profile with a neutral random name is created
  // through the same upstream call "Create my account" led to (createProfileOnboarding), then setup runs and home opens.
  var autoFailed by remember { mutableStateOf(prefs.getBoolean(FIRST_RUN_FAILED_KEY, false)) }
  val autoCreate = screen == "welcome" && KeylineFirstRun.shouldAutoCreate(
    hasAnyUser = chatModel.currentUser.value != null || chatModel.users.isNotEmpty(),
    transferInProgress = chatModel.migrationState.value != null, failed = autoFailed)
  if (autoCreate) {
    LaunchedEffect(Unit) {
      prefs.edit().putBoolean(FIRST_RUN_AUTO_KEY, true).apply()
      createProfileOnboarding(chatModel, KeylineFirstRun.neutralDisplayName()) {}
      // createProfileOnboarding runs in the background and moves on to setup; if it failed (alert shown), show the welcome screen
      delay(15_000)
      if (chatModel.currentUser.value == null) {
        prefs.edit().putBoolean(FIRST_RUN_AUTO_KEY, false).putBoolean(FIRST_RUN_FAILED_KEY, true).apply()
        autoFailed = true
      }
    }
    KeylineTheme { Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-first-run")) }
    return
  }
  // Fallback only (auto-create failed): the 1.1.0 welcome screen with Restore.
  KeylineTheme {
    if (screen == "restore") KeylineRestoreFlow(onClose = { screen = "welcome" })
    else KeylineWelcomeScreen(
      onGetStarted = { appPrefs.onboardingStage.set(if (chatModel.currentUser.value == null) OnboardingStage.Step2_CreateProfile else OnboardingStage.OnboardingComplete) },
      onRestore = { screen = "restore" },
      versionLabel = chat.simplex.common.PcBranding.DISPLAY_NAME)
  }
}

/**
 * Restore (transfer from old phone, or open a backup file): from Settings → "Already have Keyline? Restore", and from the
 * fallback welcome screen. When an account is already on this phone, the backup replaces it after a confirmation.
 */
@Composable
private fun KeylineRestoreFlow(onClose: () -> Unit) {
  var screen by rememberSaveable { mutableStateOf("restore") }
  var importUri by remember { mutableStateOf<URI?>(null) }
  var unlockPass by rememberSaveable { mutableStateOf("") }
  var unlockError by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  val importLauncher = rememberFileChooserLauncher(true) { to: URI? ->
    if (to != null) { importUri = to; unlockPass = ""; unlockError = null; screen = "unlock" }
  }
  // System back: unlock → restore → close (same as the on-screen Back).
  BackHandler { if (screen == "unlock") screen = "restore" else onClose() }
  KeylineTheme {
    when (screen) {
      "unlock" -> KeylineUnlockBackupScreen(
        passphrase = unlockPass, onPassphrase = { unlockPass = it; unlockError = null },
        onUnlock = {
          val uri = importUri
          if (uri == null) { unlockError = "Pick a backup file first."; return@KeylineUnlockBackupScreen }
          val run = { importKeylineBackupAndStart(uri, unlockPass, { busy = it }, { err -> unlockError = err }, onClose) }
          if (chatModel.currentUser.value != null) AlertManager.shared.showAlertDialog(
            title = generalGetString(MR.strings.import_database_question),
            text = generalGetString(MR.strings.your_current_chat_database_will_be_deleted_and_replaced_with_the_imported_one),
            confirmText = generalGetString(MR.strings.import_database_confirmation),
            onConfirm = { run() }, destructive = true)
          else run()
        },
        onBack = { screen = "restore" }, busy = busy, error = unlockError)
      else -> KeylineRestoreScreen(
        onTransfer = { ModalManager.fullscreen.showCustomModal { close -> MigrateToDeviceView(close) } },
        onOpenBackup = { withLongRunningApi { importLauncher.launch("application/zip") } },
        onBack = onClose)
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
  // Keyline 2.0: after the first-run profile, this setup runs without its screen, with the same defaults and prompts
  // (Instant, notification permission, battery Unrestricted, recommended relays). Upgrades and half-done setups still see the screen.
  val autoSetup = remember { KeylineFirstRun.shouldAutoSetup(prefs.getBoolean(FIRST_RUN_AUTO_KEY, false)) }
  var autoStarted by rememberSaveable { mutableStateOf(false) }
  val ops = chatModel.conditions.value.serverOperators
  // 1.0.5: Instant is preselected and recommended (upstream onboarding pattern); the user's pick is what gets saved.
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
    // The battery question was just asked on this screen: skip the upstream "Instant notifications!" info notice.
    // If battery is still optimized, androidNotificationsModeChanged re-arms the upstream "Allow" notice once.
    appPrefs.backgroundServiceNoticeShown.set(true)
    // Keyline 1.1.0: the battery question is asked once, here. Afterwards its state is a row (Notifications screen, privacy sheet).
    if (notif.mode().requiresIgnoringBattery) appPrefs.backgroundServiceBatteryNoticeShown.set(true)
    prefs.edit().putBoolean(NOTIF_CHECK_KEY, true).apply()
    changeNotificationsMode(notif.mode(), chatModel)
    acceptConditions(selected) // sets the recommended operators and completes onboarding
    // Keyline 2.0: the consent record gets the conditions id accepted here (upstream acceptConditions, after Agree)
    KeylineConsentStore.updateConditionsId(chatModel.conditions.value.currentConditions.conditionsId)
    // if this fails, the setup screen shows next time instead of running silently again
    prefs.edit().putBoolean(FIRST_RUN_AUTO_KEY, false).apply()
  }
  // 1.0.5 fix: one system prompt at a time, in order, from the Continue tap (developer.android.com "request in context"):
  // 1) POST_NOTIFICATIONS (Android 13+), 2) ignore battery optimizations (= battery "Unrestricted"), 3) save + finish.
  // Before, the battery prompt fired 800 ms after the notification prompt on screen entry and covered it.
  val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish() }
  fun askBatteryThenFinish() {
    if (notif.mode().requiresIgnoringBattery && !keylineBatteryUnrestricted()) {
      runCatching { batteryLauncher.launch(keylineBatteryIntent()) }.onFailure { finish() }
    } else finish()
  }
  val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) {
      appPrefs.canAskToEnableNotifications.set(true)
      ntfManager.androidCreateNtfChannelsMaybeShowAlert()
    }
    askBatteryThenFinish()
  }
  fun onContinue() {
    if (selected.isEmpty() || busy) return
    busy = true
    if (notif != NotifChoice.OFF && Build.VERSION.SDK_INT >= 33 && !keylineNotificationsAllowed()) {
      runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }.onFailure { askBatteryThenFinish() }
    } else askBatteryThenFinish()
  }
  if (autoSetup) {
    LaunchedEffect(selected) { if (!autoStarted && selected.isNotEmpty()) { autoStarted = true; onContinue() } }
    KeylineTheme { Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-first-run-setup")) }
    return
  }
  KeylineTheme {
    KeylineSetupScreen(
      relays = ops.map { RelayPresetUi(it.operatorId, it.displayName, relayLine(it), it.recommended, it.operatorId in selected) },
      notif = notif, onNotif = { notif = it },
      onConditions = { ModalManager.fullscreen.showModal(endButtons = { ConditionsLinkButton() }) { SimpleConditionsView(rhId = null) { ModalManager.fullscreen.closeModal(); onContinue() } } },
      onContinue = ::onContinue, busy = busy || selected.isEmpty())
  }
}

// ---------------- notification delivery (1.0.5) ----------------

/** One-time check for installs that finished setup before 1.0.5 (some ended with notifications blocked or Off). */
private const val NOTIF_CHECK_KEY = "notif_check_105"

internal fun keylineNotificationsAllowed(): Boolean = NotificationManagerCompat.from(androidAppContext).areNotificationsEnabled()

internal fun keylineBatteryUnrestricted(): Boolean =
  (androidAppContext.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(androidAppContext.packageName)

/** Keyline 1.1.0: Android 14+ lets users (and some OEMs by default) switch off full-screen intents, which incoming calls use. */
internal fun keylineFullScreenCallsAllowed(): Boolean =
  if (Build.VERSION.SDK_INT >= 34) runCatching {
    (androidAppContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).canUseFullScreenIntent()
  }.getOrDefault(true) else true

internal fun keylineDeliveryStatus() = NotifDeliveryStatus(keylineNotificationsAllowed(), keylineBatteryUnrestricted(), keylineFullScreenCallsAllowed())

private fun openFullScreenIntentSettings() = openKeylineSystemSettings(
  if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${androidAppContext.packageName}"))
  else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, androidAppContext.packageName))

private fun keylineNeedsNotifCheck(): Boolean {
  val mode = appPrefs.notificationsMode.get()
  return mode == NotificationsMode.OFF || !keylineNotificationsAllowed() || (mode.requiresIgnoringBattery && !keylineBatteryUnrestricted())
}

@SuppressLint("BatteryLife")
private fun keylineBatteryIntent() = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
  data = Uri.parse("package:${androidAppContext.packageName}")
}

// ---------------- keep KeyLine running (2.2.12) ----------------

/** Set once the checklist has shown by itself on the chat list; it never shows by itself again.
 *  2.2.16/2.2.17: new key each time, so phones that already saw it see it once more after a delivery fix. */
private const val KEEP_RUNNING_SHOWN_KEY = "keep_running_shown_2217"

internal val keylinePhoneMaker: PhoneMaker by lazy { phoneMakerOf(Build.MANUFACTURER, Build.BRAND) }

private fun keepRunningIntent(t: KeepRunningTarget): Intent? = when (t) {
  is KeepRunningTarget.Maker -> Intent().setComponent(ComponentName(t.pkg, t.cls))
  KeepRunningTarget.BatteryRequest -> keylineBatteryIntent()
  KeepRunningTarget.AppDetails -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${androidAppContext.packageName}"))
  KeepRunningTarget.TextOnly -> null
}?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Maker screens must resolve first (names vary by OS version); Android's own screens are just tried. */
private fun canOpenKeepRunning(t: KeepRunningTarget): Boolean = when (t) {
  is KeepRunningTarget.Maker -> runCatching { keepRunningIntent(t)?.let { androidAppContext.packageManager.resolveActivity(it, 0) } != null }.getOrDefault(false)
  KeepRunningTarget.TextOnly -> false
  else -> true
}

private fun openKeepRunning(targets: List<KeepRunningTarget>): KeepRunningTarget =
  openFirstKeepRunning(targets, ::canOpenKeepRunning) { t -> keepRunningIntent(t)?.let { i -> runCatching { androidAppContext.startActivity(i) }.isSuccess } ?: false }

@Composable
private fun KeylineKeepRunning(batteryUnrestricted: Boolean, onDone: (() -> Unit)?) =
  KeepRunningChecklist(keylinePhoneMaker, batteryUnrestricted,
    onBattery = { openKeepRunning(batteryStepTargets) },
    onMaker = { openKeepRunning(makerStepTargets(keylinePhoneMaker, batteryUnrestricted)) },
    onDone = onDone)

private fun openKeylineSystemSettings(intent: Intent) {
  intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  runCatching { androidAppContext.startActivity(intent) }.onFailure {
    // fallback: the app's own page in Android settings
    runCatching { androidAppContext.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${androidAppContext.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
  }
}

private fun openNotificationSettings() = openKeylineSystemSettings(
  Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, androidAppContext.packageName))

/** Settings → Notifications (Advanced), with Android's current notification + battery state and one-tap fixes. */
private fun openKeylineNotificationsScreen() = ModalManager.fullscreen.showCustomModal { close ->
  val cur = remember { appPrefs.notificationsMode.state }
  var status by remember { mutableStateOf(keylineDeliveryStatus()) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) status = keylineDeliveryStatus() }
    lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
  }
  KeylineTheme {
    NotificationModeScreen(cur.value.choice(), onPick = { changeNotificationsMode(it.mode(), chatModel) }, onBack = close,
      status = status,
      onAllowNotifications = ::openNotificationSettings,
      onUnrestrictBattery = { openKeylineSystemSettings(keylineBatteryIntent()) },
      onAllowFullScreen = ::openFullScreenIntentSettings,
      keepRunning = if (keylinePhoneMaker != PhoneMaker.OTHER) ({ KeylineKeepRunning(status.batteryUnrestricted, null) }) else null,
      onDeliveryCheck = { openKeylineDeliveryCheck() })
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
    d.date == today -> chat.simplex.common.KeylineTimeFormat.time(d.toJavaLocalDateTime()) // Settings > Appearance > Time format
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
  val deletable = when (info) {
    is ChatInfo.Direct -> true
    is ChatInfo.Group -> info.groupInfo.canDelete
    is ChatInfo.ContactConnection -> true
    else -> false
  }
  val replyable = when (info) {
    is ChatInfo.Direct, is ChatInfo.Group, is ChatInfo.Local -> true
    else -> false
  }
  val ts = chat.chatItems.lastOrNull()?.meta?.itemTs ?: info.chatTs
  return ChatRowUi(chat.id, info.chatViewName.ifEmpty { if (kind == ChatKind.PENDING) "Pending contact" else "…" }, previewOf(chat),
    timeOf(ts), chat.chatStats.unreadCount, kind, avatar = avatar(info.image),
    deletable = deletable, replyable = replyable, sortMs = ts.toEpochMilliseconds())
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


/**
 * Long-press options on a Keyline home or Contacts row. Reuses the existing upstream
 * chat-list menu items and their confirm dialogs (Delete, mute, favorite, mark read,
 * clear, etc.). No new actions and no upstream product name in the labels.
 */
@Composable
private fun KeylineChatListMenu(chat: Chat, showMenu: MutableState<Boolean>) {
  val showMarkRead = chat.chatStats.unreadCount > 0 || chat.chatStats.unreadChat
  val inProgress = remember { mutableStateOf(false) }
  DefaultDropdownMenu(showMenu) {
    when (val info = chat.chatInfo) {
      is ChatInfo.Direct -> ContactMenuItems(chat, info.contact, chatModel, showMenu, showMarkRead)
      is ChatInfo.Group -> GroupMenuItems(chat, info.groupInfo, chatModel, showMenu, inProgress, showMarkRead)
      is ChatInfo.Local -> NoteFolderMenuItems(chat, showMenu, showMarkRead)
      is ChatInfo.ContactRequest -> ContactRequestMenuItems(chat.remoteHostId, contactRequestId = info.apiId, chatModel, showMenu)
      is ChatInfo.ContactConnection -> ContactConnectionMenuItems(chat.remoteHostId, info, chatModel, showMenu)
      else -> {}
    }
  }
}

/**
 * Home-list swipe-to-delete uses the same confirm dialogs and API path as the
 * upstream long-press "Delete contact" / "Delete chat" actions.
 */
private fun requestDeleteChat(chat: Chat) {
  when (val info = chat.chatInfo) {
    is ChatInfo.Direct -> deleteContactDialog(chat, chatModel)
    is ChatInfo.Group -> if (info.groupInfo.canDelete) deleteGroupDialog(chat, info.groupInfo, chatModel)
    is ChatInfo.ContactConnection -> deleteContactConnectionAlert(chat.remoteHostId, info.contactConnection, chatModel) {}
    else -> {}
  }
}

/** Profile & QR "Waiting to connect" Delete: core delete (relay queue), then the list refreshes from chatModel. */
private fun deletePendingInviteById(id: String) {
  val live = chatModel.chats.value.firstOrNull { it.id == id }
  val conn = (live?.chatInfo as? ChatInfo.ContactConnection)?.contactConnection
  if (conn != null) {
    deleteContactConnectionAlert(live.remoteHostId, conn, chatModel) {}
    return
  }
  val apiId = chat.simplex.common.KeylinePendingDelete.apiIdFromChatId(id) ?: return
  deleteContactConnectionAlert(
    chatModel.remoteHostId(),
    PendingContactConnection(
      pccConnId = apiId,
      pccAgentConnId = "",
      pccConnStatus = ConnStatus.New,
      viaContactUri = false,
      localAlias = "",
      createdAt = kotlinx.datetime.Clock.System.now(),
      updatedAt = kotlinx.datetime.Clock.System.now(),
    ),
    chatModel,
  ) {}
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
  /** After a restore: re-read the identity from disk on the next load. */
  fun forget() { id = null; repoInstance = null }
  @Volatile private var repoInstance: IdentityRepository? = null
  fun repo(ctx: Context): IdentityRepository = repoInstance ?: IdentityRepository(File(ctx.noBackupFilesDir, "pc-identity"), PrivateNumberActivity.wrapperFactory(ctx)).also { repoInstance = it }
  suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
    if (id != null) return@withContext
    runCatching { WorkManager.getInstance(ctx).cancelUniqueWork("pc-heartbeat") }
    runCatching {
      val repo = repo(ctx)
      val s = repo.load() ?: repo.create()
      id = NumberFormat.displayHint(s.hint)
    }.onFailure { Log.e(TAG, "keyline id: ${it.message}") }
  }
}

/** 1.1.0: the opt-in permanent (reusable) contact link as a Keyline link, or null when it is off. */
private fun permanentLinkText(): String? = chatModel.userAddress.value?.connLinkContact?.simplexChatUri(short = true)

/**
 * 1.1.0: turn the permanent (reusable) contact link on or off. Off by default; an address made by an earlier version is kept
 * and shows as On. Turning it off deletes the link (people already connected stay connected).
 */
private fun setPermanentLink(on: Boolean, onCreated: (String) -> Unit) {
  val rh = chatModel.remoteHostId()
  if (on) {
    if (chatModel.userAddress.value != null) return
    AlertManager.shared.showAlertDialog(
      title = "Turn on permanent contact link?",
      text = "This link can be used many times by anyone who has it to ask to connect with you. One-time invites are more private: each works once. You can turn it off at any time.",
      confirmText = "Turn on",
      parseHtml = false,
      onConfirm = {
        withBGApi {
          val link = chatModel.controller.apiCreateUserAddress(rh) ?: return@withBGApi
          val sl = link.connShortLink != null
          withContext(Dispatchers.Main) {
            chatModel.userAddress.value = UserContactLinkRec(link, shortLinkDataSet = sl, shortLinkLargeDataSet = sl,
              addressSettings = AddressSettings(businessAddress = false, autoAccept = null, autoReply = null))
            permanentLinkText()?.let(onCreated)
          }
        }
      })
  } else {
    if (chatModel.userAddress.value == null) return
    AlertManager.shared.showAlertDialog(
      title = "Turn off permanent contact link?",
      text = "The link will stop working. People already connected with you stay connected.",
      confirmText = "Turn off",
      destructive = true,
      parseHtml = false,
      onConfirm = {
        withBGApi {
          val u = chatModel.controller.apiDeleteUserAddress(rh) ?: return@withBGApi
          withContext(Dispatchers.Main) { chatModel.userAddress.value = null; chatModel.updateUser(u) }
        }
      })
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
    chatModel.controller.deletePendingContactConnection(chatModel.remoteHostId(), conn.apiId, conn.id)
  }.onFailure { Log.e(TAG, "drop unused invite: ${it.message}") }
}

/** Pending connections listed under Profile & QR / More > Link — never on home Chats. */
private fun pendingInviteUiOf(chat: Chat): pc.android.home.PendingInviteUi? {
  val c = (chat.chatInfo as? ChatInfo.ContactConnection)?.contactConnection ?: return null
  val title = when {
    c.viaContactUri && c.groupLinkId != null -> "Group link"
    c.viaContactUri -> "Address request"
    else -> "One-time invite"
  }
  return pc.android.home.PendingInviteUi(chat.id, title, "Waiting for them to connect")
}

/** Creates the pending one-time invitation (Keyline-branded keyline.tech / keyline:// link) and adds it to the chat list. */
private suspend fun createInviteNow(): PendingContactConnection? {
  val (r, alert) = chatModel.controller.apiAddContact(chatModel.remoteHostId(), incognito = chatModel.controller.appPrefs.incognito.get())
  return withContext(Dispatchers.Main) {
    if (r != null) { chatModel.chatsContext.updateContactConnection(chatModel.remoteHostId(), r.second); r.second }
    else { alert?.invoke(); null }
  }
}

/**
 * 2.2.42 "Invite to KeyLine" in bridged chats: the user's permanent (reusable) KeyLine address as
 * https://keyline.tech/c#F/<payload>, the full form, which carries the connection data itself.
 * An existing address is reused as it is (its settings, including auto-accept, are never changed). If there is none,
 * it is made with the same call as the "Permanent contact link" switch, which turns the permanent link on; a new
 * address has auto-accept off by default. Never deletes or replaces an address. Link is null on failure. Never logged.
 */
private val keylinePermanentInviteMutex = kotlinx.coroutines.sync.Mutex()

/** Result of [keylineFindPermanentAddress]: the address record and whether this call made it. */
class KeylinePermanentAddress<T>(val rec: T?, val made: Boolean)

/**
 * Picks the permanent address for an invite. Reads only, unless there is no address at all; then it makes one.
 * [create] returns null if the core refused (for example another screen made one meanwhile); then it reads again.
 * There is no delete or replace step.
 */
suspend fun <T> keylineFindPermanentAddress(
  cached: T?,
  read: suspend () -> T?,
  create: suspend () -> T?,
): KeylinePermanentAddress<T> {
  if (cached != null) return KeylinePermanentAddress(cached, false)
  val existing = read()
  if (existing != null) return KeylinePermanentAddress(existing, false)
  val made = create()
  if (made != null) return KeylinePermanentAddress(made, true)
  return KeylinePermanentAddress(read(), false)
}

/** The full keyline.tech/c#F/ form of a core link, or null if it does not decode back to exactly [core]. */
fun keylineFullInviteLink(core: String?): String? {
  if (core.isNullOrBlank()) return null
  val c = core.trim()
  val full = KeylineLinks.WEB_PREFIX + "F/" + KeylineLinks.b64urlEncode(c.encodeToByteArray())
  return full.takeIf { KeylineLinks.toCore(it) == c }
}

suspend fun keylinePermanentInviteLink(): pc.android.bridgesentry.BridgeInviteLink = keylinePermanentInviteMutex.withLock {
  val none = pc.android.bridgesentry.BridgeInviteLink(null)
  runCatching {
    if (chatModel.currentUser.value == null) return@runCatching none
    val rh = chatModel.remoteHostId()
    val pick = keylineFindPermanentAddress<UserContactLinkRec>(
      cached = chatModel.userAddress.value,
      read = { chatModel.controller.apiReadUserAddress(rh) },
      create = {
        chatModel.controller.apiCreateUserAddress(rh)?.let { link ->
          val sl = link.connShortLink != null
          UserContactLinkRec(link, shortLinkDataSet = sl, shortLinkLargeDataSet = sl,
            addressSettings = AddressSettings(businessAddress = false, autoAccept = null, autoReply = null))
        }
      },
    )
    val found = pick.rec ?: return@runCatching none
    withContext(Dispatchers.Main) { if (chatModel.userAddress.value == null) chatModel.userAddress.value = found }
    val share = keylineFullInviteLink(found.connLinkContact.coreUri(short = false)) ?: return@runCatching none
    pc.android.bridgesentry.BridgeInviteLink(share, autoAcceptOn = found.addressSettings.autoAccept != null,
      madePermanentLink = pick.made)
  }.getOrDefault(none)
}

/**
 * The ONE gate for one-time invitations. 2.2.4: a pending connection is created only when the user taps Create, Copy
 * or Share ([createIfNeeded]); opening My QR never creates one. See [KeylineInviteSession]. Every screen that needs
 * an invite link (profile QR, More > Invite link chip, More > Link sheet) must go through [keylineIssueInvite];
 * nothing else may call apiAddContact.
 */
private val keylineInviteSession = KeylineInviteSession<PendingContactConnection>(
  create = ::createInviteNow,
  stillPending = { keylineStillPendingInvite(it) != null },
  delete = ::dropUnusedInvite,
)

/** [handOut] = the user is copying / sharing the link now. [createIfNeeded] defaults to [handOut]. [onDone] runs on the main thread; null if it failed. */
private fun keylineIssueInvite(handOut: Boolean, createIfNeeded: Boolean = handOut, onDone: (String?) -> Unit) {
  withBGApi {
    val conn = keylineInviteSession.obtain(handOut, createIfNeeded)
    val link = conn?.let { keylineStillPendingInvite(it) }
    withContext(Dispatchers.Main) { onDone(link) }
  }
}

@Composable
private fun HomeHost(userPickerState: MutableStateFlow<AnimatedViewState>, stopped: Boolean) {
  // Keyline 2.0: existing 1.x installs see the consent screen once (and again for updated operator conditions).
  val consent = KeylineConsentStore.variant()
  if (consent != null) { ConsentHost(consent, onAgreed = { keylineAgreeExisting() }); return }
  HomeHostContent(userPickerState, stopped)
}

@Composable
private fun HomeHostContent(userPickerState: MutableStateFlow<AnimatedViewState>, stopped: Boolean) {
  val ctx = androidAppContext
  val scope = rememberCoroutineScope()
  val clipboard = LocalClipboardManager.current
  var tab by rememberSaveable { mutableStateOf(HomeTab.CHATS) }
  var numberPickerRequest by remember { mutableStateOf(0) }
  // Keyline 2.0 (Legal): Get a number is hidden (KeylineFeatures.GET_A_NUMBER off), so this does nothing in customer builds.
  val openNumberPicker: () -> Unit = { if (pc.android.KeylineFeatures.GET_A_NUMBER) { tab = HomeTab.NUMBERS; numberPickerRequest++ } }
  var query by rememberSaveable { mutableStateOf("") }
  var keylineId by remember { mutableStateOf(KeylineIdentity.id) }
  // Keyline 2.0 : one-tap delivery fix on home (homeDeliveryFix). Re-checked on every resume, so it clears
  // as soon as notifications are allowed and battery is Unrestricted.
  val notifMode = remember { appPrefs.notificationsMode.state }
  var delivery by remember { mutableStateOf(keylineDeliveryStatus()) }
  val homeLifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(homeLifecycle) {
    val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) delivery = keylineDeliveryStatus() }
    homeLifecycle.addObserver(obs); onDispose { homeLifecycle.removeObserver(obs) }
  }
  val homeNotifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) { appPrefs.canAskToEnableNotifications.set(true); ntfManager.androidCreateNtfChannelsMaybeShowAlert() }
    else openNotificationSettings() // denied for good: Android no longer shows the prompt, so open the app's notification settings
    delivery = keylineDeliveryStatus()
  }
  val homeBatteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { delivery = keylineDeliveryStatus() }
  val deliveryFix = homeDeliveryFix(notifMode.value.choice(), delivery)
  val onDeliveryFix: () -> Unit = {
    when (deliveryFix) {
      HomeDeliveryFix.NOTIFICATIONS ->
        if (Build.VERSION.SDK_INT >= 33) runCatching { homeNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }.onFailure { openNotificationSettings() }
        else openNotificationSettings()
      HomeDeliveryFix.BATTERY -> runCatching { homeBatteryLauncher.launch(keylineBatteryIntent()) }.onFailure { openKeylineSystemSettings(keylineBatteryIntent()) }
      HomeDeliveryFix.FULL_SCREEN -> openFullScreenIntentSettings() // re-checked on resume
      null -> {}
    }
  }
  // 2.2.12: "Keep KeyLine running" shows by itself once (known maker, notifications on, no other fix showing); Done hides it.
  var keepRunningShownNow by remember { mutableStateOf(false) }
  var keepRunningDone by remember { mutableStateOf(false) }
  val showKeepRunning = !keepRunningDone && (keepRunningShownNow ||
    showKeepRunningOnHome(prefs.getBoolean(KEEP_RUNNING_SHOWN_KEY, false), notifMode.value == NotificationsMode.OFF, keylinePhoneMaker, deliveryFix != null))
  LaunchedEffect(showKeepRunning) {
    if (showKeepRunning && !keepRunningShownNow) { keepRunningShownNow = true; prefs.edit().putBoolean(KEEP_RUNNING_SHOWN_KEY, true).apply() }
  }
  LaunchedEffect(Unit) { KeylineIdentity.load(ctx); keylineId = KeylineIdentity.id }
  // 2.2.6: one-time "Do you use a VPN?" prompt on first open after the update (and before the first call, via KeylineNoVpnPrompt.gate).
  var hideIpPrompt by remember { mutableStateOf(false) }
  var hideIpOnRelay by remember { mutableStateOf({}) }
  var hideIpOnVpn by remember { mutableStateOf({}) }
  fun openHideIpPrompt(onRelay: () -> Unit, onUseVpn: () -> Unit) {
    hideIpOnRelay = onRelay
    hideIpOnVpn = onUseVpn
    hideIpPrompt = true
  }
  DisposableEffect(Unit) {
    KeylineNoVpnPrompt.ui = KeylineNoVpnPrompt.Ui { onRelay, onUseVpn -> openHideIpPrompt(onRelay, onUseVpn) }
    onDispose { KeylineNoVpnPrompt.ui = null }
  }
  LaunchedEffect(Unit) {
    if (chat.simplex.common.PcBranding.KEYLINE &&
        !appPrefs.keylineHideIpVpnPromptShown.get() &&
        !appPrefs.webrtcPolicyRelay.get()) {
      openHideIpPrompt(
        onRelay = { KeylineNoVpnPrompt.turnOnRelay(); appPrefs.keylineHideIpVpnPromptShown.set(true); hideIpPrompt = false },
        onUseVpn = { appPrefs.keylineHideIpVpnPromptShown.set(true); hideIpPrompt = false },
      )
    }
  }
  if (chatModel.chatRunning.value == true) SetNotificationsModeAdditions()
  // 1.0.5: installs set up before this fix may have notifications blocked, Off, or battery-optimized. Show the fix screen once.
  LaunchedEffect(Unit) {
    if (!prefs.getBoolean(NOTIF_CHECK_KEY, false)) {
      prefs.edit().putBoolean(NOTIF_CHECK_KEY, true).apply()
      if (keylineNeedsNotifCheck()) { delay(1500); openKeylineNotificationsScreen() }
    }
  }

  val user = chatModel.currentUser.value
  val name = user?.displayName ?: "Me"
  // 1.1.0 (27 Nov 2026): no usernames. The profile shows the Keyline ID; contacts are added by one-time invite link or QR only.
  val handle = "ID " + (keylineId ?: "…")
  val me = MeUi(name, handle, keylineId ?: "…", null, avatar(user?.image), versionName = chat.simplex.common.PcBranding.VERSION_NAME)
  val allChats = chatModel.chats.value.filter { !it.chatInfo.chatDeleted && !isUpstreamTeamPresetCard(it) }
  // 2.2.4: pending contact connections stay off home Chats (reachable under Profile & QR / More > Link).
  val chats = allChats.filter { !chat.simplex.common.KeylinePhantomInvites.hideFromHome(it.chatInfo) }
  val rows = remember(chats) { chats.map(::rowOf) }
  val byId = remember(chats) { chats.associateBy { it.id } }
  val copy: (String, String) -> Unit = { label, v -> clipboard.setText(AnnotatedString(v)); showToast("$label copied") }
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
    // Saved or cancelled: the backup is over.
    backupProgress.value = false
    pc.android.home.KeylineBackupRun.finish()
  }
  // Plus unlock UI is kept in src/plus and is not compiled into the customer APK.
  val plusStatus = remember { mutableStateOf<String?>(null) }.value
  fun openPlus(initialCode: String = "") { /* re-enable via KeylineFeatures.PLUS_ENABLED + src/plus */ }

  fun openGetConnected() = ModalManager.fullscreen.showCustomModal { close ->
    KeylineTheme { GetConnectedScreen(onBack = close) }
  }

  @Composable
  fun HomeSettings() {
    val notif = remember { appPrefs.notificationsMode.state }.value.choice()
    val previewHidden = remember { appPrefs.notificationPreviewMode.state }.value == NotificationPreviewMode.HIDDEN.name
    val ops = chatModel.conditions.value.serverOperators
    // 2.2.11: a tap is held until it has been applied, so the 1 s re-read below can't flip the switch back (pc.android.home.ExtraTorToggle)
    var extraTorState by remember { mutableStateOf(pc.android.home.ExtraTorToggle(KeylineTor.extraSecurityOn(ctx))) }
    val extraTor = extraTorState.shown
    // 2.2.6: the switch and status follow what messaging really uses (the core's SOCKS proxy), refreshed while shown.
    var extraTorStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
      while (true) {
        // off the main thread: the embedded-Tor ready check talks to Tor's local control port
        val (on, line) = withContext(Dispatchers.IO) {
          KeylineTor.extraSecurityOn(ctx) to pc.security.TorRouteStatus.line(KeylineTor.routeInputs(ctx))
        }
        extraTorState = extraTorState.poll(on, System.currentTimeMillis()); extraTorStatus = line
        delay(1_000)
      }
    }
    val hideIpRelay = remember { appPrefs.webrtcPolicyRelay.state }.value
    KeylineSettingsTab(SettingsUi(name, handle, plusStatus, notif,
      if (ops.isEmpty()) "Relays" else "${ops.count { it.enabled }} of ${ops.size} relay operators on" + if (ops.all { it.enabled }) " (recommended)" else "",
      chat.simplex.common.PcBranding.DISPLAY_NAME, showPreviews = !previewHidden,
      permanentLink = chatModel.userAddress.value != null, extraSecurityTor = extraTor, extraTorStatus = extraTorStatus,
      hideIpRelay = hideIpRelay,
      versionName = chat.simplex.common.PcBranding.VERSION_NAME,
      build = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toString() }.getOrDefault(""),
      bioUnlock = BioUnlockPolicy.fromPrefs(
        remember { appPrefs.performLA.state }.value,
        remember { appPrefs.laLockDelay.state }.value,
      ),
      canUseSystemAuth = canUseSystemUnlock()),
      SettingsActions(
        onBioUnlock = { choice ->
          appPrefs.laNoticeShown.set(true)
          when (choice) {
            BioUnlockChoice.OFF -> AppLock.setPerformLA(false)
            BioUnlockChoice.EVERY_OPEN, BioUnlockChoice.ONCE_A_DAY -> {
              BioUnlockPolicy.delaySec(choice)?.let { appPrefs.laLockDelay.set(it) }
              appPrefs.laMode.set(LAMode.SYSTEM)
              if (appPrefs.performLA.get()) {
                if (choice == BioUnlockChoice.ONCE_A_DAY) AppLock.markUnlocked()
              } else {
                AppLock.setPerformLA(true)
              }
            }
          }
        },
        onHideIpRelay = { on -> if (on) KeylineNoVpnPrompt.turnOnRelay() else KeylineNoVpnPrompt.turnOffRelay() },
        // 2.2.12: Check for updates opens the releases page in the browser; no in-app fetch, no network call from the app
        onOpenReleases = { pc.android.net.AffiliateLinks.openInSystemBrowser(ctx, pc.android.home.KeylineUpdate.RELEASES_URL) },
        // 2.2.12: Send feedback opens the feedback form in the system browser, with the app version only
        onSendFeedback = { pc.android.net.AffiliateLinks.openInSystemBrowser(ctx, "https://admin.archonaerospace.com/feedback?app=keyline&version=" + chat.simplex.common.PcBranding.VERSION_NAME) },
        onProfile = { openProfile(ProfileSheetTab.MY_QR) },
        onPlus = { openPlus() },
        onNotifications = { openKeylineNotificationsScreen() },
        onNetwork = { ModalManager.start.showCustomModal { close -> NetworkAndServersView(close) } },
        onSatellite = { ModalManager.fullscreen.showCustomModal { close -> KeylineScreen { Box(Modifier.systemBarsPadding()) { TSatelliteSetupScreen(onBack = close) } } } },
        onPrivacy = { settingsModal { PrivacySettingsView(it, showSettingsModal, AppLock::setPerformLA) } },
        onPanicWipe = { settingsModal { SimplexLockView(it, it.controller.appPrefs.laMode, AppLock::setPerformLA) } },
        onDisappearingMessages = {
          val user = chatModel.currentUser.value
          if (user != null) {
            ModalManager.start.showCustomModal { close -> PreferencesView(chatModel, user, close) }
          }
        },
        onAppearance = { settingsModal { AppearanceView(it) } },
        onChatData = { settingsModal { chat.simplex.common.views.database.DatabaseView() } }, // 2.1: top-level Settings row
        // The All settings screen is gone; its options that had no other home are wired below, each opening the same screen as before.
        onCallSettings = { settingsModal { CallSettingsView(it, showSettingsModal) } },
        onMigrateFrom = { doWithAuth(generalGetString(MR.strings.auth_open_migration_to_another_device), generalGetString(MR.strings.auth_log_in_using_credential)) { ModalManager.fullscreen.showCustomModal { close -> MigrateFromDeviceView(close) } } },
        onDeveloperTools = { settingsModal { DeveloperView(::doWithAuth) } },
        onShutdown = { keylineShutdownAppAlert() },
        onAbout = { ModalManager.fullscreen.showCustomModal { close ->
          val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
          val plusStore = remember { pc.android.PlusLicenseStore(java.io.File(appCtx.noBackupFilesDir, "pc-plus"), pc.android.PrivateNumberActivity.plusWrapperFactory(appCtx)) }
          var plusSt by remember { mutableStateOf(runCatching { plusStore.status() }.getOrNull()) }
          val plSt = remember { runCatching { pc.android.phonelinkentry.PhoneLinkEntry.licenseStatus(appCtx) }.getOrDefault(AboutLicenseStatus.formatPhoneLink(null)) }
          val licUi = AboutLicenseUi(
            plusStatus = plusSt,
            phoneLinkStatus = plSt,
            onEnterPlusKey = { raw ->
              val r = plusStore.unlock(raw)
              val ok = r is pc.license.PremiumLicense.Result.Valid
              if (ok) plusSt = runCatching { plusStore.status() }.getOrNull()
              ok to pc.android.PlusLicenseStore.message(r, System.currentTimeMillis() / 1000L)
            },
          )
          KeylineTheme { AboutKeylineScreen(chat.simplex.common.PcBranding.DISPLAY_NAME, close, licUi) }
        } },
        onLegal = { ModalManager.fullscreen.showCustomModal { close -> KeylineTheme { LegalCreditsScreen(close, onFullLicense = ::openAgplLicence, version = chat.simplex.common.PcBranding.DISPLAY_NAME, consentRecord = KeylineConsentStore.record(), formatDateTime = chat.simplex.common.KeylineTimeFormat::dateTimeShort) } } },
        onDonate = { ModalManager.fullscreen.showCustomModal { close -> KeylineTheme { SupportDonateScreen(onCopy = copy, onBack = close) } } },
        onTransfer = { ModalManager.fullscreen.showCustomModal { close -> MigrateToDeviceView(close) } },
        onRestore = { ModalManager.fullscreen.showCustomModal { close -> KeylineRestoreFlow(onClose = close) } },
        onBackup = { ModalManager.fullscreen.showCustomModal { close ->
          var pass by rememberSaveable { mutableStateOf("") }
          var confirm by rememberSaveable { mutableStateOf("") }
          var err by remember { mutableStateOf<String?>(null) }
          val busy = backupProgress.value
          // 2.2.48: local backup log, shown here so it can be viewed and copied, also after a restart.
          pc.android.home.KeylineBackupLog.bind(androidAppContext)
          val logText = remember(err, busy) { pc.android.home.KeylineBackupLog.read() }
          KeylineTheme {
            KeylineBackupScreen(pass, confirm, { pass = it; err = null }, { confirm = it; err = null },
              onSave = { exportKeylineBackup(pass, backupProgress, chatArchiveFile, chatLastStart, saveBackupLauncher) { err = it } },
              onBack = close, busy = busy, error = err, logText = logText)
          }
        } },
        onShowPreviews = { on -> appPrefs.notificationPreviewMode.set(if (on) NotificationPreviewMode.MESSAGE.name else NotificationPreviewMode.HIDDEN.name) },
        onPermanentLink = { on -> setPermanentLink(on) { link -> copy("Permanent contact link", link) } },
        onCopyPermanentLink = { permanentLinkText()?.let { copy("Permanent contact link", it) } },
        // Keyline 1.1.0: one switch for Tor on messages + calls (off by default). Applied like upstream's "Use SOCKS proxy" switch.
        // 2.2.11: own coroutine (not the shared one-at-a-time background queue, which can be busy), applied in tap order
        onExtraSecurityTor = { on ->
          extraTorState = extraTorState.tap(on, System.currentTimeMillis())
          chat.simplex.common.views.helpers.withLongRunningApi {
            KeylineTor.setExtraSecurityOrdered(ctx, on)
            val now = KeylineTor.extraSecurityOn(ctx)
            withContext(Dispatchers.Main) { if (extraTorState.pending == on) extraTorState = extraTorState.applied(now) }
          }
        }, // app scope, not the screen
        onGetConnected = { openGetConnected() },
      ), paged = true)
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
  fun showPhoneSave(r: pc.phonebook.PhoneQr.Result, withoutCountryCode: String? = null) = ModalManager.fullscreen.showCustomModal { close ->
    KeylineTheme {
      PhoneQrSaveSheet(r, onSave = { name, e164 ->
        runCatching { val b = phoneStore.load(); b.add(name, e164, System.currentTimeMillis() / 1000); phoneStore.save(b) }
          .onSuccess { close(); showToast(pc.android.home.phoneSavedToast(e164)); openSavedNumbers() }
          .onFailure { showToast("Couldn't save the number") }
      }, onDismiss = close, scannedWithoutCountryCode = withoutCountryCode)
    }
  }

  // 1.1.0: what a scanned QR code that is not a Keyline/SimpleX link means. Used by both scanners (the Scan QR tab and the
  // "Scan QR code" screen from the + button). Returns false for anything else (the caller shows its own error).
  // 2.2.6: a number without a country code (what most contacts apps put in their QR codes) no longer stops at an alert:
  // the save sheet opens with the number in an editable field, prefilled for this phone's country, for the user to check.
  fun handleScannedNonLink(code: String): Boolean {
    pc.phonebook.PhoneQr.parse(code)?.let { showPhoneSave(it); return true }
    pc.phonebook.PhoneQr.localIn(code)?.let { l ->
      val guess = pc.android.home.guessE164(l.number, pc.android.home.deviceCountryIsos(ctx))
      showPhoneSave(pc.phonebook.PhoneQr.Result(guess ?: "", l.name), withoutCountryCode = l.number)
      return true
    }
    return false
  }
  PcUiHooks.scannedNonLink = { code ->
    val handled = pc.phonebook.PhoneQr.parse(code) != null || pc.phonebook.PhoneQr.localIn(code) != null
    if (handled) { ModalManager.start.closeModals(); handleScannedNonLink(code) } else false
  }

  fun showProfile(t: ProfileSheetTab = ProfileSheetTab.MY_QR, initialForever: Boolean = false) {
    // 2.2.12: one tab state per opening of the sheet, outside the modal lambda: it is composed again after a screen opened from Settings closes
    val sheetTab = mutableStateOf(t)
    ModalManager.fullscreen.showCustomModal { close ->
    var inviteLink by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    // 2.2.4: My QR on screen may reuse an existing pending invite, but must not create one. Create / Copy / Share do.
    // (1.0.2: an invite that is on screen is never deleted and replaced, so a scan that is still on its way can finish.)
    fun issueInvite(createIfNeeded: Boolean = true, then: ((String) -> Unit)? = null) {
      if (then == null && (creating || inviteLink != null)) return
      creating = true
      keylineIssueInvite(handOut = then != null, createIfNeeded = createIfNeeded) { link ->
        creating = false
        if (link != null) { inviteLink = link; then?.invoke(link) }
      }
    }
    // Read the live chat list inside this modal. showCustomModal stores this lambda
    // when the sheet opens, so a snapshot from HomeHost would stay stale after delete.
    val pendingInvites = remember(chatModel.chats.value) {
      chatModel.chats.value
        .filter { !it.chatInfo.chatDeleted && !isUpstreamTeamPresetCard(it) }
        .mapNotNull(::pendingInviteUiOf)
    }
    KeylineTheme {
      ProfileQrSheet(me.copy(link = inviteLink), t, onCopy = { label, v ->
        if (label == "Invite link") issueInvite { link -> copy("Invite link", link) } else copy(label, v)
      }, onShare = { issueInvite { link -> clipboard.shareText(link) } },
        onCreateLink = { issueInvite(createIfNeeded = true) }, onClose = close,
        onMyQrShown = { issueInvite(createIfNeeded = false) },
        creatingLink = creating, settings = { HomeSettings() }, onSavedNumbers = { openSavedNumbers() },
        pendingInvites = pendingInvites, onDeletePending = { id -> deletePendingInviteById(id) },
        // 2.1: name and profile photo, through the existing profile editor (photo picker, crop, size limit)
        onEditProfile = { close(); ModalManager.fullscreen.showCustomModal { c -> chat.simplex.common.views.usersettings.UserProfileView(chatModel, c) } },
        // 2.2: One-time / Forever switch; the forever link is the opt-in permanent contact link (same as Settings)
        foreverLink = permanentLinkText(), onTurnOnForever = { setPermanentLink(true) { } }, initialForever = initialForever, tabState = sheetTab,
        onCompatibleLink = { link ->
          if (link == permanentLinkText()) {
            val compat = KeylineLinks.toCore(link)
            copy("Compatible link", compat)
            clipboard.shareText(compat)
          } else {
            issueInvite { issued ->
              val compat = KeylineLinks.toCore(issued)
              copy("Compatible link", compat)
              clipboard.shareText(compat)
            }
          }
        },
        // Extra invite for SimpleX users: the same shown invite, as the chat core made it. Creates nothing new.
        simplexLinkOf = { link -> KeylineLinks.toCore(link) }) {
        QrScannerView(onResult = { code -> close()
          if (KeylineLink.isKeylineLink(code)) PcUiHooks.pendingLink.value = code
          else if (!handleScannedNonLink(code)) withBGApi { planAndConnect(chatModel.remoteHostId(), code, close = null) } })
      }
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
        privacyChip = { PrivacyStatusTitleControl() }, // Keyline 2.0: the existing privacy chip, now on the Keyline home top bar
        onNewAction = { a -> if (a == NewAction.GET_NUMBER) openNumberPicker() else newAction(a) },
        onAddNumber = openNumberPicker,
        unreadChats = chat.simplex.common.KeylinePhantomInvites.unreadHomeBadge(allChats),
        missedCalls = chats.count { ch -> ch.chatInfo is ChatInfo.Direct && ch.chatStats.unreadCount > 0 &&
          (ch.chatItems.lastOrNull()?.content as? CIContent.RcvCall)?.status == CICallStatus.Missed },
        chats = { q ->
          // Reply uses the same open() path; Keyline already focuses the composer (keyboard up) when a chat opens.
          CombinedHomeChats(
            keylineRows = rows,
            query = q,
            onOpenKeyline = { r -> byId[r.id]?.let { open(it, scope) } },
            onSearchAction = ::searchAction,
            onDelete = { r -> byId[r.id]?.let { requestDeleteChat(it) } },
            onReply = { r -> byId[r.id]?.let { open(it, scope) } },
            optionsMenu = { r, showMenu -> byId[r.id]?.let { KeylineChatListMenu(it, showMenu) } },
            onGetConnected = { openGetConnected() },
            deliveryFix = deliveryFix, onDeliveryFix = onDeliveryFix,
            keepRunning = if (showKeepRunning) ({ KeylineKeepRunning(delivery.batteryUnrestricted) { keepRunningDone = true } }) else null,
            chatsPaused = chatModel.chatRunning.value == false, onTurnOnChats = { chat.simplex.common.platform.keylineTurnOnChats() },
          )
        },
        calls = { q ->
          val direct = chats.mapNotNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.let { c -> it to c } }
          // 2.2.4: a later text message used to hide the call (only lastOrNull was checked). Scan call items
          // and merge the local call log so a finished call still appears.
          val fromItems = direct.mapNotNull { (chat, c) ->
            val ci = chat.chatItems.lastOrNull { it.content is CIContent.SndCall || it.content is CIContent.RcvCall } ?: return@mapNotNull null
            val (dir, missed) = when (val cc = ci.content) {
              is CIContent.SndCall -> CallDir.OUT to false
              is CIContent.RcvCall -> (if (cc.status == CICallStatus.Missed) CallDir.MISSED else CallDir.IN) to (cc.status == CICallStatus.Missed)
              else -> return@mapNotNull null
            }
            CallRowUi(chat.id, c.contactId, c.chatViewName, timeOf(ci.meta.itemTs), dir, false, (if (missed) null else KeylineCallLog.badge(c.contactId)) ?: BadgeState.CHECKING, route = if (missed) null else KeylineCallLog.route(c.contactId), historyKey = "chat:" + chat.id + ":" + ci.id + ":" + ci.meta.itemTs.toEpochMilliseconds())
          }
          var callLogVersion by remember { mutableIntStateOf(0) }
          val recent = if (callLogVersion >= 0) KeylineCallLog.visibleCalls(fromItems) else emptyList()
          val missedIds = recent.filter { it.dir == pc.android.home.CallDir.MISSED }.map { it.id }
          val callsLocked = chat.simplex.common.AppLock.userAuthorized.value == false
          val callsLifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
          DisposableEffect(callsLifecycle, missedIds, callsLocked, chats.map { it.chatStats.unreadCount }) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
              if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && !callsLocked && missedIds.isNotEmpty()) {
                runCatching { ntfManager.cancelMissedCallNotifications(missedIds) }
              }
            }
            callsLifecycle.addObserver(observer)
            onDispose { callsLifecycle.removeObserver(observer) }
          }
          CallsTab(recent, direct.filter { it.second.ready && it.second.active }.map { ContactUi(it.second.contactId, it.second.chatViewName) }, q, onSearchAction = ::searchAction, onGetConnected = { openGetConnected() },
            onDelete = { call -> KeylineCallLog.deleteCall(call, fromItems); callLogVersion++ },
            onReply = { call ->
              val target = direct.firstOrNull { it.second.contactId == call.contactKey }
              if (target != null) open(target.first, scope)
            }) { id, video ->
            direct.firstOrNull { it.second.contactId == id }?.let { (chat, _) ->
              startChatCall(chat.remoteHostId, chat.chatInfo, if (video) CallMediaType.Video else CallMediaType.Audio)
            }
          }
        },
        numbers = { if (pc.android.KeylineFeatures.GET_A_NUMBER) NumbersTab(pickerRequest = numberPickerRequest) },
        contacts = { q ->
          val people = chats.mapNotNull { (it.chatInfo as? ChatInfo.Direct)?.contact }
            .filter { it.ready && it.active }
            .map { ContactUi(it.contactId, it.chatViewName) }
          // More > Contacts: all contacts (KeyLine, phone address book, saved numbers, connected platforms), read on this phone only.
          var extras by remember { mutableStateOf(emptyList<ContactUi>()) }
          var phoneGranted by remember { mutableStateOf(AllContacts.phoneContactsGranted(ctx)) }
          var reload by remember { mutableStateOf(0) }
          var phoneExplainer by remember { mutableStateOf(false) }
          var phoneActions by remember { mutableStateOf<ContactUi?>(null) }
          var bridgeOpen by remember { mutableStateOf<Pair<AddContactPlatform, String>?>(null) }
          val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> phoneGranted = ok; reload++ }
          val lifecycleOwner = LocalLifecycleOwner.current
          DisposableEffect(lifecycleOwner) {
            val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { phoneGranted = AllContacts.phoneContactsGranted(ctx); reload++ } }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
          }
          LaunchedEffect(reload, phoneGranted) {
            extras = withContext(Dispatchers.IO) {
              val phone = if (phoneGranted) AllContacts.loadPhoneContacts(ctx) else emptyList()
              val saved = runCatching { AllContacts.savedNumbers(phoneStore.load().entries) }.getOrDefault(emptyList())
              val bridges = AllContacts.loadBridgeContacts(ctx)
              AllContacts.merge(emptyList(), phone, saved, bridges)
            }
          }
          val all = remember(people, extras) { people + extras }
          Box(Modifier.fillMaxSize()) {
          ContactsTab(all, q,
            onOpen = { ct ->
              // Each row opens only its own platform (contactOpenTarget), never another platform's chat.
              when (val t = contactOpenTarget(ct)) {
                is ContactOpen.KeylineChat -> chats.firstOrNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.contactId == t.contactKey }?.let { open(it, scope) }
                is ContactOpen.PhoneActions -> phoneActions = t.contact
                is ContactOpen.EmailContact -> scope.launch {
                  val id = withContext(Dispatchers.IO) { pc.android.bridgesentry.BridgesEntry.chatForAddress(ctx, AddContactPlatform.IMESSAGE, t.contact.detail) }
                  if (id != null) bridgeOpen = AddContactPlatform.IMESSAGE to id else phoneActions = t.contact
                }
                is ContactOpen.BridgeChat -> bridgeOpen = t.platform to t.chatId
              }
            },
            onCall = { id, video ->
              chats.firstOrNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.contactId == id }?.let {
                startChatCall(it.remoteHostId, it.chatInfo, if (video) CallMediaType.Video else CallMediaType.Audio)
              }
            },
            onScanQr = { openProfile(ProfileSheetTab.SCAN) },
            onSearchAction = ::searchAction,
            optionsMenu = { ct, showMenu ->
              chats.firstOrNull { (it.chatInfo as? ChatInfo.Direct)?.contact?.contactId == ct.key }?.let { KeylineChatListMenu(it, showMenu) }
            },
            onShowPhoneContacts = if (phoneGranted) null else ({ phoneExplainer = true }),
          )
          phoneActions?.let { ct ->
            PhoneContactActionsSheet(
              name = ct.name, number = ct.detail, place = ct.place,
              onText = if (pc.android.phonelinkentry.PhoneLinkEntry.AVAILABLE && addContactPhone(ct.detail) != null)
                ({ phoneActions = null; pc.android.phonelinkentry.PhoneLinkEntry.openThread(ctx, addContactPhone(ct.detail) ?: ct.detail) }) else null,
              onCall = { phoneActions = null; if (ct.detail.isNotBlank() && !ct.detail.contains("@")) { if (!dialThroughKeylineNumber(ctx, ct.detail)) showToast("No phone app to place the call") } },
              onClose = { phoneActions = null },
            )
            BackHandler { phoneActions = null }
          }
          if (phoneExplainer) ShowPhoneContactsExplainer(
            onAllow = { phoneExplainer = false; runCatching { askPhone.launch(android.Manifest.permission.READ_CONTACTS) } },
            onNotNow = { phoneExplainer = false },
          )
          bridgeOpen?.let { (p, id) ->
            pc.android.bridgesentry.BridgesEntry.Host(onBack = { bridgeOpen = null; reload++ }, startPlatform = p, startChatId = id)
          }
          }
        },
        settings = { HomeSettings() })
    }
    // keyline:// and keyline.tech links: nothing is connected or unlocked without a confirm tap. Plus keys are never logged.
    val pending = PcUiHooks.pendingLink.value
    val link = remember(pending) { pending?.let { KeylineLink.parse(it) } }
    if (pending != null && link == null) LaunchedEffect(pending) {
      PcUiHooks.pendingLink.value = null
      AlertManager.shared.showAlertMsg("Can't open this link", "It isn't a valid KeyLine link.")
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
          else -> AlertManager.shared.showAlertMsg("Can't open this link", "It doesn't include a way to connect. Ask for their KeyLine QR code or invite link.")
        }
      }, onDismiss = { PcUiHooks.pendingLink.value = null })
    }
    if (PcUiHooks.usedInvite.value) KeylineTheme {
      UsedInviteDialog(onDismiss = { PcUiHooks.usedInvite.value = false })
    }
    // One-time App lock question at the end of setup (fresh installs only). Never shown again once answered.
    val appLockAsk = remember { appPrefs.keylineAppLockSetupAsk.state }.value
    var appLockSetupNoCredential by rememberSaveable { mutableStateOf(false) }
    val setupDone = remember { appPrefs.onboardingStage.state }.value == OnboardingStage.OnboardingComplete
    if (!hideIpPrompt && pc.android.home.AppLockSetupAsk.shouldShow(appLockAsk, setupDone)) KeylineTheme {
      fun answered() { appPrefs.keylineAppLockSetupAsk.set(pc.android.home.AppLockSetupAsk.DONE) }
      pc.android.home.AppLockSetupAskScreen(
        onTurnOn = {
          answered()
          if (!appPrefs.performLA.get()) {
            if (canUseSystemUnlock()) {
              appPrefs.laNoticeShown.set(true)
              appPrefs.laMode.set(LAMode.SYSTEM)
              // Dec 1, 2026: Once a day is the default delay when App lock is turned on.
              appPrefs.laLockDelay.set(BioUnlockCopy.ONCE_A_DAY_SEC)
              AppLock.setPerformLA(true)
            } else {
              // No screen lock on this phone: say so instead of silently leaving App lock off.
              appLockSetupNoCredential = true
            }
          }
        },
        onSkip = { answered() },
      )
    }
    if (appLockSetupNoCredential) KeylineTheme {
      pc.android.home.BioUnlockNoCredentialDialog(onOk = { appLockSetupNoCredential = false })
    }
    if (hideIpPrompt) KeylineTheme {
      HideIpVpnPrompt(
        version = chat.simplex.common.PcBranding.DISPLAY_NAME,
        onTurnOnRelay = { hideIpOnRelay() },
        onUseVpn = { hideIpOnVpn() },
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
    onError("Use at least 8 characters and type it twice.")
    return
  }
  // Next release: show "Saving…" right away and ignore more taps until this backup ends.
  if (!pc.android.home.KeylineBackupRun.tryStart()) return
  progress.value = true
  pc.android.home.KeylineBackupRun.watch(progress)
  val report: (String) -> Unit = { msg ->
    progress.value = false
    pc.android.home.KeylineBackupRun.finish()
    onError(msg)
  }
  val stopped = chatModel.chatRunning.value == false
  // A separate indicator: stopping and starting chat clears the one it is given, which hid "Saving…".
  stopChatRunBlockStartChat(stopped, chatLastStart, mutableStateOf(false)) {
    try {
      pc.android.home.KeylineBackupLog.bind(androidAppContext)
      pc.android.home.KeylineBackupLog.step("backup", "start", true)
      val current = DatabaseUtils.ksDatabasePassword.get() ?: ""
      val initialRandom = appPrefs.initialRandomDBPassphrase.get()
      if (initialRandom || current != passphrase) {
        if (current.isEmpty() && !initialRandom) {
          pc.android.home.KeylineBackupLog.step("backup", "password", false, "chats")
          report("KeyLine couldn't find your current account password on this phone, so it can't lock a new backup password. Try again after unlocking KeyLine.")
          return@stopChatRunBlockStartChat true
        }
        // Save the current settings into the database before the password change closes it. After the change the
        // export skips saving settings, so without this the backup could miss or hold old network proxy and privacy settings.
        val settingsSaved = pc.android.home.KeylineBackupSettings.saveBeforePasswordChange(chatModel.chatDbChanged.value) {
          chatModel.controller.apiSaveAppSettings(AppSettings.current.prepareForExport())
        }
        if (!settingsSaved) {
          Log.e(TAG, "keyline backup: settings not saved")
          pc.android.home.KeylineBackupLog.step("backup", "settings", false, "chats")
          report("Couldn't save the backup. Try again.")
          return@stopChatRunBlockStartChat true
        }
        val err = try {
          chatModel.controller.apiStorageEncryption(current, passphrase)
        } finally {
          // Changing the database password closes the chat database. Mark it changed so the export does not
          // write settings into the closed database and chat reopens it afterward (also when the change failed).
          chatModel.chatDbChanged.value = true
        }
        if (err != null) {
          pc.android.home.KeylineBackupLog.step("backup", "password", false, "chats")
          report("Couldn't set the backup password. ${err.string}")
          if (stopped) reopenChatDatabaseIfChanged()
          return@stopChatRunBlockStartChat true
        }
        DatabaseUtils.ksDatabasePassword.set(passphrase)
        appPrefs.storeDBPassphrase.set(true)
        appPrefs.initialRandomDBPassphrase.set(false)
      }
      val (archiveFile, archiveErrors) = exportChatArchive(chatModel, null, chatArchiveFile)
      // 1.3.7: the same file also carries the Keyline identity (BackupCodec, same password).
      // 2.2.47: and My Number, Phone Link unlock, Meshtastic and bridge links. If any of it can't be saved, stop and say so.
      val problem = pc.android.home.KeylineBackupCheck.exportProblem(
        identityExpected = KeylineIdentity.repo(androidAppContext).load() != null,
        identity = { KeylineFullBackup.identityBlob(KeylineIdentity.repo(androidAppContext), passphrase.toCharArray()) },
        data = {
          pc.android.home.keylineFlushBeforeBackup(androidAppContext)
          pc.android.home.keylineCompleteBackupFor(androidAppContext).exportBlob(passphrase.toCharArray()).blob
        },
        write = { extra -> KeylineFullBackup.addEntriesInPlace(File(archiveFile), extra) },
        readBack = { name -> KeylineFullBackup.readEntry(File(archiveFile), name) },
      )
      if (problem != null) {
        Log.e(TAG, "keyline backup incomplete")
        pc.android.home.KeylineBackupLog.note("backup", "write", pc.android.home.KeylineFullBackup.zipSummary(File(archiveFile)))
        report(problem)
        return@stopChatRunBlockStartChat true
      }
      // 2.2.49 (HOSS): the finished file must pass the same password check restore uses, or it is not offered.
      val finished = pc.android.home.KeylineBackupPasswordCheck.check(File(archiveFile), passphrase.toCharArray())
      if (finished != pc.android.home.KeylineBackupPasswordCheck.Result.OK) {
        pc.android.home.KeylineBackupLog.step("backup", "check", false, "chats")
        pc.android.home.KeylineBackupLog.note("backup", "check", finished.name.lowercase().replace('_', '-') + " " + pc.android.home.KeylineFullBackup.zipSummary(File(archiveFile)))
        report(pc.android.home.KeylineBackupCheck.EXPORT_FAILED)
        return@stopChatRunBlockStartChat true
      }
      pc.android.home.KeylineBackupLog.step("backup", "check", true, "chats")
      chatArchiveFile.value = archiveFile
      if (archiveErrors.isNotEmpty()) {
        AlertManager.shared.showAlertMsg(
          "Backup is ready, with warnings",
          "Some attachments are missing. Do not uninstall KeyLine."
        )
      }
      withLongRunningApi { saveLauncher.launch(archiveFile.substringAfterLast(File.separator)) }
    } catch (e: Throwable) {
      pc.android.home.KeylineBackupLog.fail("backup", "archive", e, "chats")
      report(e.message ?: "Couldn't export the backup.")
    } finally {
      // If chat was already stopped, nothing starts it again here, so reopen the database now.
      if (stopped) reopenChatDatabaseIfChanged()
    }
    true
  }
}

/** Reopens the chat database after a backup changed its password while chat was already stopped. Chat stays stopped. */
private suspend fun reopenChatDatabaseIfChanged() {
  if (!chatModel.chatDbChanged.value) return
  runCatching { initChatController() }
    .onSuccess { chatModel.chatDbChanged.value = false }
    .onFailure { Log.e(TAG, "keyline backup: reopen database: ${it.javaClass.simpleName}") }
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
    var journal: pc.android.home.KeylineRestoreJournal? = null
    var wasRunning = false
    var oldKey: String? = null
    var swapped = false
    // 2.2.47: remembers once, before the stop, whether chat was running; later checks must not change it.
    val chatWas = pc.android.home.KeylineRestoreWasRunning()
    try {
      pc.android.home.KeylineBackupLog.bind(androidAppContext)
      pc.android.home.KeylineBackupLog.step("restore", "start", true)
      archivePath = saveArchiveFromURI(uri)
      if (archivePath == null) {
        pc.android.home.KeylineBackupLog.step("restore", "copy-file", false)
        onError("The file couldn't be copied. Try picking it again.")
        return@withLongRunningApi
      }
      // 2.2.47: check the password and read the whole backup before stopping chat or deleting anything on this phone.
      val archive = File(archivePath)
      val pre = pc.android.home.KeylineRestoreGuard.checkBackup(archive, passphrase.toCharArray(), KeylineIdentity.repo(androidAppContext))
      if (pre != null) {
        pc.android.home.KeylineBackupLog.step("restore", "check", false, "chats")
        onError(pre)
        return@withLongRunningApi
      }
      val stagedData = try {
        pc.android.home.keylineCompleteBackupFor(androidAppContext).stage(archive, passphrase.toCharArray())
      } catch (e: Exception) {
        pc.android.home.KeylineBackupLog.fail("restore", "stage", e, "My Number")
        onError("Check the password and try again.")
        return@withLongRunningApi
      }
      pc.android.home.KeylineBackupLog.step("restore", "stage", true, "My Number")
      oldKey = DatabaseUtils.ksDatabasePassword.get()
      journal = pc.android.home.keylineRestoreJournalFor(androidAppContext, File(dataDir, "kl-restore-journal"))
      // 2.2.47: stop chat completely and wait before the rollback copy, so the copy cannot catch a write in progress.
      val result = pc.android.home.KeylineRestoreOrder.run(
        verifyBackup = { true },
        stage = { true },
        chatRunning = { chatWas.observe(chatModel.chatRunning.value == true) },
        stopChatAndWait = {
          chat.simplex.common.views.database.stopChatAsync(chatModel)
          platform.androidChatStopped()
        },
        makeRollbackCopy = { journal!!.prepare() },
        dropRollbackCopy = {
          runCatching { journal?.discard() }
          pc.android.home.keylineCompleteBackupFor(androidAppContext).dropStaged()
        },
        dropStaged = { pc.android.home.keylineCompleteBackupFor(androidAppContext).dropStaged() },
        replaceData = {
          pc.android.home.KeylineRestoreHold.ownStart {
            if (!ChatController.hasChatCtrl()) {
              chatInitControllerRemovingDatabases()
            }
            journal!!.markSwapping()
            swapped = true
            if (chatModel.chatRunning.value == true) {
              chat.simplex.common.views.database.stopChatAsync(chatModel)
              platform.androidChatStopped()
            }
            chatModel.controller.apiDeleteStorage()
            wallpapersDir.mkdirs()
            val config = ArchiveConfig(archivePath!!, parentTempDirectory = databaseExportDir.toString())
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
            // 1.3.7: Keyline identity from the same backup file (older backups have no identity entry). Checked before, so this should not fail.
            val identityOk = runCatching {
              val r = KeylineFullBackup.restoreIdentity(KeylineIdentity.repo(androidAppContext), File(archivePath!!), passphrase.toCharArray())
              KeylineIdentity.forget()
              Log.d(TAG, "keyline restore: identity=${r.identity}")
              r.identity || KeylineFullBackup.readIdentity(File(archivePath!!)) == null
            }.onFailure { Log.e(TAG, "keyline restore identity: ${it.javaClass.simpleName}") }.getOrDefault(false)
            if (!identityOk) throw Exception("identity restore failed")
            // 2.2.47: My Number, Phone Link unlock, Meshtastic and bridge links, re-locked with this phone's keys. Older backups have none.
            pc.android.home.keylineCompleteBackupFor(androidAppContext).commitStagedAndInvalidate(stagedData)
            // Next release: My Number lines already loaded in memory re-read the restored texts and calls.
            runCatching { pc.android.phonelink.jmp.JmpRuntime.reloadAfterRestore() }
            val restoreNote = pc.android.home.KeylineBackupCheck.restoreNote(true, stagedData.present, 0)
            journal!!.markDone()
            journal!!.discard()
            platform.androidChatStartedAfterBeingOff()
            appPrefs.onboardingStage.set(OnboardingStage.OnboardingComplete)
            if (restoreNote != null) {
              AlertManager.shared.showAlertMsg("Restored with a problem", restoreNote)
            } else if (archiveErrors.isNotEmpty()) {
              showArchiveImportedWithErrorsAlert(archiveErrors)
            } else {
              AlertManager.shared.showAlertMsg("Account restored", "Your KeyLine account is on this phone.")
            }
            onDone()
          }
        },
        rollback = { was ->
          wasRunning = was
          if (journal?.finished() == true) {
            // The restore had fully finished; keep the restored data and the chat it started.
            journal?.rollback()
          } else if (journal?.pending() == true) {
            if (chatModel.chatRunning.value == true) { chat.simplex.common.views.database.stopChatAsync(chatModel); platform.androidChatStopped() }
            journal?.rollback()
            runCatching { pc.android.phonelink.jmp.JmpRuntime.reloadAfterRestore() }
            pc.android.home.keylineCompleteBackupFor(androidAppContext).dropStaged()
            KeylineIdentity.forget()
            runCatching { chatModel.controller.getChatCtrl()?.let { if (it != -1L) chat.simplex.common.platform.chatCloseStore(it) } }
            if (oldKey != null) DatabaseUtils.ksDatabasePassword.set(oldKey!!)
            initChatController(useKey = oldKey, confirmMigrations = defaultMigrationConfirmation(appPrefs)) { CompletableDeferred(false) }
            val u = chatModel.currentUser.value
            if (wasRunning && u != null) {
              chatModel.controller.startChat(u)
              platform.androidChatStartedAfterBeingOff()
            }
          } else {
            throw Exception("no rollback copy")
          }
        },
        restartChatIfWasRunning = { was ->
          val u = chatModel.currentUser.value
          if (was && u != null) {
            chatModel.controller.startChat(u)
            platform.androidChatStartedAfterBeingOff()
          }
        },
      )
      when (result) {
        pc.android.home.KeylineRestoreOrder.Result.RESTORED -> {}
        pc.android.home.KeylineRestoreOrder.Result.STOP_FAILED,
        pc.android.home.KeylineRestoreOrder.Result.COPY_FAILED -> { pc.android.home.KeylineBackupLog.step("restore", "rollback-copy", false, "chats"); onError("Couldn't start the restore. Nothing was changed.") }
        pc.android.home.KeylineRestoreOrder.Result.ROLLED_BACK -> { pc.android.home.KeylineBackupLog.step("restore", "replace", false, "chats"); onError("Restore failed. Your data was not changed.") }
        pc.android.home.KeylineRestoreOrder.Result.RESTORED -> pc.android.home.KeylineBackupLog.step("restore", "done", true)
        else -> { pc.android.home.KeylineBackupLog.step("restore", "replace", false); onError("Check the password and try again.") }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "importKeylineBackup: ${e.javaClass.simpleName}")
      wasRunning = chatWas.wasRunning()
      // 2.2.47: put back what was on this phone before the restore, and restart chat if it was running.
      val rolledBack = runCatching {
        if (journal?.finished() == true) {
          journal?.rollback()
          true
        } else if (journal?.pending() == true) {
          if (chatModel.chatRunning.value == true) { chat.simplex.common.views.database.stopChatAsync(chatModel); platform.androidChatStopped() }
          journal?.rollback()
          runCatching { pc.android.phonelink.jmp.JmpRuntime.reloadAfterRestore() }
          pc.android.home.keylineCompleteBackupFor(androidAppContext).dropStaged()
          KeylineIdentity.forget()
          runCatching { chatModel.controller.getChatCtrl()?.let { if (it != -1L) chat.simplex.common.platform.chatCloseStore(it) } }
          if (oldKey != null) DatabaseUtils.ksDatabasePassword.set(oldKey!!)
          initChatController(useKey = oldKey, confirmMigrations = defaultMigrationConfirmation(appPrefs)) { CompletableDeferred(false) }
          val u = chatModel.currentUser.value
          if (wasRunning && u != null) {
            chatModel.controller.startChat(u)
            platform.androidChatStartedAfterBeingOff()
          }
          true
        } else false
      }.getOrDefault(false)
      pc.android.home.KeylineBackupLog.fail("restore", "replace", e, "chats")
      onError(if (rolledBack) "Restore failed. Your data was not changed." else "Check the password and try again.")
    } finally {
      archivePath?.let { File(it).delete() }
      setBusy(false)
    }
  }
}

