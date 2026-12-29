package chat.simplex.app

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import chat.simplex.common.platform.Log
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.*
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.ViewCompat
import androidx.lifecycle.*
import androidx.work.*
import chat.simplex.app.MainActivity.Companion.OLD_ANDROID_UI_FLAGS
import chat.simplex.app.model.NtfManager
import chat.simplex.app.model.NtfManager.AcceptCallAction
import chat.simplex.app.views.call.CallActivity
import chat.simplex.common.helpers.*
import chat.simplex.common.model.*
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.platform.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.badges.BadgeProduct
import chat.simplex.common.views.badges.BadgePurchaseOutcome
import chat.simplex.common.views.badges.BadgeStore
import chat.simplex.common.views.badges.BadgeStoreProductId
import chat.simplex.common.views.badges.BadgeStoreReceipt
import chat.simplex.common.views.call.*
import chat.simplex.common.views.database.deleteOldChatArchive
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.onboarding.OnboardingStage
import com.jakewharton.processphoenix.ProcessPhoenix
import kotlinx.coroutines.*
import java.io.*
import java.util.*
import java.util.concurrent.TimeUnit

const val TAG = "SIMPLEX"

class SimplexApp: Application(), LifecycleEventObserver {
  val chatModel: ChatModel
    get() = chatController.chatModel

  val chatController: ChatController = ChatController

  // Keyline 2.0: under memory pressure, stop the embedded Tor if nothing needs it (never during a ringing or ongoing call).
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    runCatching { chat.simplex.common.views.call.PcCallFlow.torDemand()?.onTrimMemory(level) }
  }

  override fun onCreate() {
    super.onCreate()
    // KeyLine 2.2.47: if a backup restore stopped midway, put the previous data back before the chat database opens.
    runCatching { pc.android.home.keylineRecoverInterruptedRestore(this) }
    chat.simplex.common.KeylineDeliveryLog.init(filesDir) // KeyLine 2.2.17: always-on delivery log
    chat.simplex.common.KeylineDeliveryLog.log("app", "process start")
    KeylineMainWatchdog.start() // 2.2.43: logs where the main thread is stuck when it stalls (see KeylineMainWatchdog)
    runCatching {
      pc.android.phonelinkentry.PhoneLinkEntry.wireDiagnostics(
        log = { chat.simplex.common.KeylineDeliveryLog.log("jmp", it) },
        shareLog = { chat.simplex.common.views.keyline.shareKeylineDeliveryLog() },
      )
    }
    // Keyline 2.0 jank audit: debug builds log main-thread disk/network work (log only, never in release builds).
    if (BuildConfig.DEBUG) android.os.StrictMode.setThreadPolicy(
      android.os.StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
    pc.support.Donations.configure(KeylineSupportAddresses.BTC, KeylineSupportAddresses.XMR) // Keyline 2.0: foss only (empty on google)
    runCatching { chat.simplex.common.views.call.PcCallFlow.install(this) } // private calling: onion-first calls (embedded Tor)
    pc.android.home.KeylineCallHandedness.source = { appPrefs.leftHandedCalls.state.value }
    chat.simplex.common.views.keyline.KeylineAppUi.install() // Keyline UI: welcome, one-step setup, WhatsApp-style home
    AppContextProvider.initialize(this)
    if (ProcessPhoenix.isPhoenixProcess(this)) {
      return
    } else {
      registerGlobalErrorHandler()
      Handler(Looper.getMainLooper()).post {
        while (true) {
          try {
            Looper.loop()
          } catch (e: Throwable) {
            if (e is UnsatisfiedLinkError || e.message?.startsWith("Unable to start activity") == true) {
              Process.killProcess(Process.myPid())
              break
            } else {
              // Send it to our exception handled because it will not get the exception otherwise
              Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Looper.getMainLooper().thread, e)
            }
          }
        }
      }
    }
    context = this
    // Do not initialize NtfManager here: it creates notification channels.
    KeylineNotificationHooks.install()
    runCatching { KeylineServiceChannels.migrateExisting(this) }
    initHaskell(packageName)
    initMultiplatform()
    reconfigureBroadcastReceivers()
    runMigrations()
    tmpDir.deleteRecursively()
    tmpDir.mkdir()
    deleteOldChatArchive()
    // Keyline 1.0.5: Tor ON by default (messaging via the embedded Tor's SOCKS port; calls Tor-only). Before the chat core starts.
    chat.simplex.common.views.keyline.KeylineTor.applyDefault(this)
    // 2.2.42: bridged chats ask the app for the permanent KeyLine link through this hook.
    pc.android.bridgesentry.BridgesEntry.inviteLinkProvider = { chat.simplex.common.views.keyline.keylinePermanentInviteLink() }
    // Keyline 1.1.0: Tor is held for messaging only while Tor is on for messages and Instant is on (or the app is open)
    chat.simplex.common.views.call.PcCallFlow.embeddedTor()?.let { tor ->
      chat.simplex.common.views.call.PcCallFlow.torDemand()?.let { chat.simplex.common.views.keyline.KeylineTor.start(this, tor, it) }
    }

    // Present screen for continue migration if it wasn't finished yet
    if (chatModel.migrationState.value != null) {
      // It's important, otherwise, user may be locked in undefined state
      appPrefs.onboardingStage.set(OnboardingStage.Step1_SimpleXInfo)
    } else if (DatabaseUtils.ksAppPassword.get() == null || DatabaseUtils.ksSelfDestructPassword.get() == null) {
      initChatControllerOnStart()
    }
    ProcessLifecycleOwner.get().lifecycle.addObserver(this@SimplexApp)
  }

  override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
    Log.d(TAG, "onStateChanged: $event")
    // KeyLine 2.2.12: set here, in event order, from the real lifecycle state. The background blocks below used to set it
    // too and could run after the app had already left the screen, leaving it "on screen" and holding back notifications.
    isAppOnForeground = source.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) chat.simplex.common.KeylineDeliveryLog.log("app", "$event fg=$isAppOnForeground")
    if (event == Lifecycle.Event.ON_RESUME && chat.simplex.common.AppLock.userAuthorized.value != false) {
      runCatching { NtfManager.onAppViewed() }
    }
    if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
      chat.simplex.common.views.keyline.KeylineTor.appForegroundTick?.invoke() // Keyline 1.1.0: Tor hold follows foreground
      runCatching { pc.android.phonelinkentry.PhoneLinkEntry.onForeground(isAppOnForeground) } // built-in JMP: XEP-0352 active/inactive
      runCatching { pc.android.bridgesentry.BridgesEntry.onForeground(this, isAppOnForeground) } // bridges: iMessage poll rate follows the screen
    }
    withLongRunningApi {
      when (event) {
        Lifecycle.Event.ON_START -> {
          if (chatModel.chatRunning.value == true) {
            withContext(Dispatchers.Main) {
              kotlin.runCatching {
                val currentUserId = chatModel.currentUser.value?.userId
                val chats = ArrayList(chatController.apiGetChats(chatModel.remoteHostId()))
                /** Active user can be changed in background while [ChatController.apiGetChats] is executing */
                if (chatModel.currentUser.value?.userId == currentUserId) {
                  val currentChatId = chatModel.chatId.value
                  val oldStats = if (currentChatId != null) chatModel.getChat(currentChatId)?.chatStats else null
                  if (oldStats != null) {
                    val indexOfCurrentChat = chats.indexOfFirst { it.id == currentChatId }
                    /** Pass old chatStats because unreadCounter can be changed already while [ChatController.apiGetChats] is executing */
                    if (indexOfCurrentChat >= 0) chats[indexOfCurrentChat] = chats[indexOfCurrentChat].copy(chatStats = oldStats)
                  }
                  chatModel.chatsContext.updateChats(chats)
                  // 2.2.12: chats read elsewhere or already read: clear their notifications, and the launcher dot if none is left
                  runCatching { ntfManager.cancelNotificationsForReadChats(chats.filter { it.chatStats.unreadCount == 0 && !it.chatStats.unreadChat }.map { it.id }) }
                }
              }.onFailure { Log.e(TAG, it.stackTraceToString()) }
            }
            BadgeStore.presentUnfinished()
          }
        }
        Lifecycle.Event.ON_RESUME -> {
          if (chatModel.controller.appPrefs.onboardingStage.get() == OnboardingStage.OnboardingComplete && chatModel.currentUser.value != null) {
            SimplexService.showBackgroundServiceNoticeIfNeeded()
          }
          /**
           * We're starting service here instead of in [Lifecycle.Event.ON_START] because
           * after calling [ChatController.showBackgroundServiceNoticeIfNeeded] notification mode in prefs can be changed.
           * It can happen when app was started and a user enables battery optimization while app in background
           * */
          if (chatModel.chatRunning.value != false &&
            chatModel.controller.appPrefs.onboardingStage.get() == OnboardingStage.OnboardingComplete &&
            appPrefs.notificationsMode.get() == NotificationsMode.SERVICE &&
            // New installation passes all checks above and tries to start the service which is not needed at all
            // because preferred notification type is not yet chosen. So, check that the user has initialized db already
            appPrefs.newDatabaseInitialized.get()
          ) {
            SimplexService.start()
          }
        }
        else -> {}
      }
    }
  }

  fun allowToStartServiceAfterAppExit() = with(chatModel.controller) {
    appPrefs.notificationsMode.get() == NotificationsMode.SERVICE &&
        (!NotificationsMode.SERVICE.requiresIgnoringBattery || SimplexService.isBackgroundAllowed())
  }

  private fun allowToStartPeriodically() = with(chatModel.controller) {
    appPrefs.notificationsMode.get() == NotificationsMode.PERIODIC &&
        (!NotificationsMode.PERIODIC.requiresIgnoringBattery || SimplexService.isBackgroundAllowed())
  }

  /*
  * It takes 1-10 milliseconds to process this function. Better to do it in a background thread
  * */
  fun schedulePeriodicServiceRestartWorker() = CoroutineScope(Dispatchers.Default).launch {
    if (!allowToStartServiceAfterAppExit()) {
      getWorkManagerInstance().cancelUniqueWork(SimplexService.SERVICE_START_WORKER_WORK_NAME_PERIODIC)
      return@launch
    }
    val workerVersion = chatController.appPrefs.autoRestartWorkerVersion.get()
    val workPolicy = if (workerVersion == SimplexService.SERVICE_START_WORKER_VERSION) {
      Log.d(TAG, "ServiceStartWorker version matches: choosing KEEP as existing work policy")
      ExistingPeriodicWorkPolicy.KEEP
    } else {
      Log.d(TAG, "ServiceStartWorker version DOES NOT MATCH: choosing REPLACE as existing work policy")
      chatController.appPrefs.autoRestartWorkerVersion.set(SimplexService.SERVICE_START_WORKER_VERSION)
      ExistingPeriodicWorkPolicy.REPLACE
    }
    val work = PeriodicWorkRequestBuilder<SimplexService.ServiceStartWorker>(SimplexService.SERVICE_START_WORKER_INTERVAL_MINUTES, TimeUnit.MINUTES)
      .addTag(SimplexService.TAG)
      .addTag(SimplexService.SERVICE_START_WORKER_WORK_NAME_PERIODIC)
      .build()
    Log.d(TAG, "ServiceStartWorker: Scheduling period work every ${SimplexService.SERVICE_START_WORKER_INTERVAL_MINUTES} minutes")
    getWorkManagerInstance().enqueueUniquePeriodicWork(SimplexService.SERVICE_START_WORKER_WORK_NAME_PERIODIC, workPolicy, work)
  }

  fun schedulePeriodicWakeUp() = CoroutineScope(Dispatchers.Default).launch {
    if (!allowToStartPeriodically()) {
      MessagesFetcherWorker.cancelAll(withLog = false)
      return@launch
    }
    MessagesFetcherWorker.scheduleWork()
  }

  companion object {
    lateinit var context: SimplexApp private set
  }

  private fun initMultiplatform() {
    androidAppContext = this
    APPLICATION_ID = BuildConfig.APPLICATION_ID
    ntfManager = object : chat.simplex.common.platform.NtfManager() {
      override fun notifyCallInvitation(invitation: RcvCallInvitation): Boolean = NtfManager.notifyCallInvitation(invitation)
      override fun hasNotificationsForChat(chatId: String): Boolean = NtfManager.hasNotificationsForChat(chatId)
      override fun cancelNotificationsForChat(chatId: String) = NtfManager.cancelNotificationsForChat(chatId)
      override fun cancelNotificationsForUser(userId: Long) = NtfManager.cancelNotificationsForUser(userId)
      override fun cancelNotificationsForReadChats(readChatIds: Collection<String>) = NtfManager.cancelNotificationsForReadChats(readChatIds)
      override fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String?, actions: List<Pair<NotificationAction, () -> Unit>>) = NtfManager.displayNotification(user, chatId, displayName, msgText, image, actions.map { it.first })
      override fun androidCreateNtfChannelsMaybeShowAlert() = NtfManager.createNtfChannelsMaybeShowAlert()
      override fun displayMissedCallNotification(user: UserLike, chatId: String, displayName: String, msgText: String) =
        NtfManager.displayMissedCallNotification(user, chatId, displayName, msgText)
      override fun cancelMissedCallNotifications(chatIds: Collection<String>) = NtfManager.cancelMissedCallNotifications(chatIds)
      override fun cancelCallNotification() = NtfManager.cancelCallNotification()
      override fun cancelAllNotifications() = NtfManager.cancelAllNotifications()
      override fun showMessage(title: String, text: String) = NtfManager.showMessage(title, text)
    }
    platform = object : PlatformInterface {
      override suspend fun androidServiceStart() {
        SimplexService.start()
      }

      override fun androidServiceSafeStop() {
        SimplexService.safeStopService()
      }

      override fun androidCallServiceSafeStop() {
        CallService.stopService()
      }

      override fun androidNotificationsModeChanged(mode: NotificationsMode) {
        if (mode.requiresIgnoringBattery && !SimplexService.isBackgroundAllowed()) {
          appPrefs.backgroundServiceNoticeShown.set(false)
        }
        SimplexService.StartReceiver.toggleReceiver(mode == NotificationsMode.SERVICE)
        SimplexService.AppUpdateReceiver.toggleReceiver(mode == NotificationsMode.SERVICE)
        // KeyLine 2.2.16: the idle wake runs only in Instant mode
        if (mode == NotificationsMode.SERVICE) KeylineIdleWake.arm(SimplexApp.context) else KeylineIdleWake.cancel(SimplexApp.context)
        CoroutineScope(Dispatchers.Default).launch {
          if (mode == NotificationsMode.SERVICE) {
            SimplexService.start()
            // Sometimes, when we change modes fast from one to another, system destroys the service after start.
            // We can wait a little and restart the service, and it will work in 100% of cases
            delay(2000)
            if (!SimplexService.isServiceStarted && appPrefs.notificationsMode.get() == NotificationsMode.SERVICE) {
              Log.i(TAG, "Service tried to start but destroyed by system, repeating once more")
              SimplexService.start()
            }
          } else {
            SimplexService.safeStopService()
          }
        }
        if (mode != NotificationsMode.SERVICE) {
          getWorkManagerInstance().cancelUniqueWork(SimplexService.SERVICE_START_WORKER_WORK_NAME_PERIODIC)
        }
        if (mode != NotificationsMode.PERIODIC) {
          MessagesFetcherWorker.cancelAll()
        }
        SimplexService.showBackgroundServiceNoticeIfNeeded(showOffAlert = false)
      }

      override fun androidChatStartedAfterBeingOff() {
        SimplexService.cancelPassphraseNotification()
        when (appPrefs.notificationsMode.get()) {
          NotificationsMode.SERVICE -> CoroutineScope(Dispatchers.Default).launch { platform.androidServiceStart() }
          NotificationsMode.PERIODIC -> SimplexApp.context.schedulePeriodicWakeUp()
          NotificationsMode.OFF -> {}
        }
      }

      override fun androidChatStopped() {
        KeylineIdleWake.cancel(SimplexApp.context)
        getWorkManagerInstance().cancelUniqueWork(SimplexService.SERVICE_START_WORKER_WORK_NAME_PERIODIC)
        SimplexService.safeStopService()
        MessagesFetcherWorker.cancelAll()
      }

      override fun androidChatInitializedAndStarted() {
        // Prevents from showing "Enable notifications" alert when onboarding wasn't complete yet
        if (chatModel.controller.appPrefs.onboardingStage.get() == OnboardingStage.OnboardingComplete) {
          SimplexService.showBackgroundServiceNoticeIfNeeded()
          if (appPrefs.notificationsMode.get() == NotificationsMode.SERVICE)
            withBGApi {
              platform.androidServiceStart()
            }
        }
      }

      override fun androidIsBackgroundCallAllowed(): Boolean = !SimplexService.isBackgroundRestricted()

      override fun androidSetNightModeIfSupported() {
        if (Build.VERSION.SDK_INT < 31) return
        val light = if (CurrentColors.value.name == DefaultTheme.SYSTEM_THEME_NAME) {
          null
        } else {
          CurrentColors.value.colors.isLight
        }
        val mode = when (light) {
          null -> UiModeManager.MODE_NIGHT_AUTO
          true -> UiModeManager.MODE_NIGHT_NO
          false -> UiModeManager.MODE_NIGHT_YES
        }
        val uiModeManager = androidAppContext.getSystemService(UI_MODE_SERVICE) as UiModeManager
        uiModeManager.setApplicationNightMode(mode)
      }

      override fun androidSetStatusAndNavigationBarAppearance(isLightStatusBar: Boolean, isLightNavBar: Boolean, blackNavBar: Boolean, themeBackgroundColor: Color) {
        val window = mainActivity.get()?.window ?: return
        @Suppress("DEPRECATION")
        val statusLight = isLightStatusBar && chatModel.activeCall.value == null
        val navBarLight = isLightNavBar || windowOrientation() == WindowOrientation.LANDSCAPE
        val windowInsetController = ViewCompat.getWindowInsetsController(window.decorView)
        if (windowInsetController?.isAppearanceLightStatusBars != statusLight) {
          windowInsetController?.isAppearanceLightStatusBars = statusLight
        }
        window.navigationBarColor = Color.Transparent.toArgb()
        if (windowInsetController?.isAppearanceLightNavigationBars != navBarLight) {
          windowInsetController?.isAppearanceLightNavigationBars = navBarLight
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
          window.decorView.systemUiVisibility = if (statusLight && navBarLight) {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or OLD_ANDROID_UI_FLAGS
          } else if (statusLight) {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or OLD_ANDROID_UI_FLAGS
          } else if (navBarLight) {
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or OLD_ANDROID_UI_FLAGS
          } else {
            OLD_ANDROID_UI_FLAGS
          }
          window.navigationBarColor = if (blackNavBar) Color.Black.toArgb() else themeBackgroundColor.toArgb()
        } else {
          window.navigationBarColor = Color.Transparent.toArgb()
        }
      }

      override fun androidStartCallActivity(acceptCall: Boolean, remoteHostId: Long?, chatId: ChatId?) {
        val context = mainActivity.get() ?: return
        val intent = Intent(context, CallActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (acceptCall) {
          intent.setAction(AcceptCallAction)
            .putExtra("remoteHostId", remoteHostId)
            .putExtra("chatId", chatId)
        }
        intent.flags += Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT
        context.startActivity(intent)
      }

      override fun androidPictureInPictureAllowed(): Boolean {
        val appOps = androidAppContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return appOps.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
      }

      override fun androidCallEnded() {
        activeCallDestroyWebView()
      }

      override fun androidRestartNetworkObserver() {
        NetworkObserver.shared.restartNetworkObserver()
      }

      override fun androidIsXiaomiDevice(): Boolean = setOf("xiaomi", "redmi", "poco").contains(Build.BRAND.lowercase())

      override fun androidLoadPlayStoreCountry() = loadPlayStoreCountry()

      override val androidHasPlatformStore: Boolean get() = hasPlatformStore

      override suspend fun androidLoadBadgeProducts(oneTimeIds: List<BadgeStoreProductId>, subscriptionIds: List<BadgeStoreProductId>): List<BadgeProduct> = loadBadgeProducts(oneTimeIds, subscriptionIds)

      override suspend fun androidPurchaseBadge(id: BadgeStoreProductId, invoiceId: String): BadgePurchaseOutcome = purchaseBadge(id, invoiceId)

      override suspend fun androidAcknowledgeBadgePurchase(receipt: BadgeStoreReceipt) = acknowledgeBadgePurchase(receipt)

      override suspend fun androidFinishBadgePurchase(receipt: BadgeStoreReceipt) = finishBadgePurchase(receipt)

      override suspend fun androidUnfinishedBadgePurchases(): List<BadgePurchaseOutcome> = unfinishedBadgePurchases()

      override fun androidManageBadgeSubscription(productId: String) = manageBadgeSubscription(productId)

      @SuppressLint("SourceLockedOrientationActivity")
      @Composable
      override fun androidLockPortraitOrientation() {
        val context = LocalContext.current
        DisposableEffect(Unit) {
          val activity = context as? Activity ?: return@DisposableEffect onDispose {}
          // Lock orientation to portrait in order to have good experience with calls
          activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
          onDispose {
            // Unlock orientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
          }
        }
      }

      override suspend fun androidAskToAllowBackgroundCalls(): Boolean {
        if (SimplexService.isBackgroundRestricted()) {
          val userChoice: CompletableDeferred<Boolean> = CompletableDeferred()
          SimplexService.showBGRestrictedInCall {
            userChoice.complete(it)
          }
          return userChoice.await()
        }
        return true
      }

      override fun androidCreateActiveCallState(): Closeable = ActiveCallState()

      override val androidApiLevel: Int get() = Build.VERSION.SDK_INT

      override val androidIsPlayStoreBuild: Boolean get() = BuildConfig.PLAY_STORE
    }
  }

  // Make sure that receivers enabled state is in actual state (same as in prefs)
  private fun reconfigureBroadcastReceivers() {
    val mode = appPrefs.notificationsMode.get()
    SimplexService.StartReceiver.toggleReceiver(mode == NotificationsMode.SERVICE)
    SimplexService.AppUpdateReceiver.toggleReceiver(mode == NotificationsMode.SERVICE)}
}
