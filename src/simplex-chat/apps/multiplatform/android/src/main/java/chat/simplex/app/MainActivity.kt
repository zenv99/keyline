package chat.simplex.app

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.*
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import chat.simplex.app.model.NtfManager
import chat.simplex.app.model.NtfManager.getUserIdFromIntent
import chat.simplex.common.*
import chat.simplex.common.helpers.*
import chat.simplex.common.model.*
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chatlist.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.onboarding.*
import chat.simplex.common.platform.*
import chat.simplex.res.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class MainActivity: FragmentActivity() {
  companion object {
    const val OLD_ANDROID_UI_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    mainActivity = WeakReference(this)
    platform.androidSetNightModeIfSupported()
    val c = CurrentColors.value.colors
    platform.androidSetStatusAndNavigationBarAppearance(c.isLight, c.isLight)
    applyAppLocale(ChatModel.controller.appPrefs.appLanguage)
    // This flag makes status bar and navigation bar fully transparent. But on API level < 30 it breaks insets entirely
    // https://issuetracker.google.com/issues/236862874
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      window.setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    }
    super.onCreate(savedInstanceState)
    lastOrientation = resources.configuration.orientation
    onBackPressedDispatcher.addCallback(rootBackCallback) // no lifecycle owner: stays the lowest-priority callback
    // testJson()
    // When call ended and orientation changes, it re-process old intent, it's unneeded.
    // Only needed to be processed on first creation of activity
    if (savedInstanceState == null) {
      processNotificationIntent(intent)
      processIntent(intent, this)
      processExternalIntent(intent)
    }
    if (ChatController.appPrefs.privacyProtectScreen.get()) {
      Log.d(TAG, "onCreate: set FLAG_SECURE")
      window.setFlags(
        WindowManager.LayoutParams.FLAG_SECURE,
        WindowManager.LayoutParams.FLAG_SECURE
      )
    }
    enableEdgeToEdge()
    setContent {
      AppScreen()
    }
    SimplexApp.context.schedulePeriodicServiceRestartWorker()
    SimplexApp.context.schedulePeriodicWakeUp()
  }

  private var lastOrientation = Configuration.ORIENTATION_UNDEFINED

  /**
   * Keyline 2.2.10: rotation does not recreate this Activity (see the manifest). Compose gets the new Configuration by itself;
   * this wakes the callers of windowOrientation() and redoes the bar appearance that onCreate used to set after each turn.
   */
  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    if (newConfig.orientation == lastOrientation) return
    lastOrientation = newConfig.orientation
    notifyWindowConfigurationChanged()
    if (chatModel.fullscreenGalleryVisible.value) {
      platform.androidSetStatusAndNavigationBarAppearance(false, false, blackNavBar = true)
    } else {
      val c = CurrentColors.value.colors
      platform.androidSetStatusAndNavigationBarAppearance(c.isLight, c.isLight)
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    processIntent(intent, this)
    processExternalIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    AppLock.recheckAuthState()
  }

  override fun onPause() {
    super.onPause()
    /**
     * When new activity is created after a click on notification, the old one receives onPause before
     * recreation but receives onStop after recreation. So using both (onPause and onStop) to prevent
     * unwanted multiple auth dialogs from [runAuthenticate]
     * */
    AppLock.appWasHidden()
  }

  override fun onStop() {
    super.onStop()
    // A recreate for locale / font scale / density is not leaving the app: keep the video playing instead of stop + re-prepare + seek
    if (!isChangingConfigurations) VideoPlayerHolder.stopAll()
    AppLock.appWasHidden()
  }

  /**
   * Keyline 1.3.7: back is handled through OnBackPressedDispatcher (predictive back is on in the manifest), not the
   * deprecated onBackPressed() override, which Android 16+ no longer calls for apps targeting API 36.
   * This callback is registered first, so it has the lowest priority: every Compose BackHandler (open chat, modals,
   * Keyline tabs and sub-pages) runs before it. It only runs when nothing else wants back, and it keeps the earlier
   * behaviour: Strandhogg-safe finish, app-lock reset, and the Forward shared-content exception.
   */
  private val rootBackCallback = object : androidx.activity.OnBackPressedCallback(true) {
    override fun handleOnBackPressed() = onRootBack()
  }

  private fun onRootBack() {
    val canFinishActivity = (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R // Android 11 or above
            || isTaskRoot // there are still other tasks after we reach the main (home) activity
        ) && SimplexApp.context.chatModel.sharedContent.value !is SharedContent.Forward
    if (ChatController.appPrefs.performLA.get()) {
      // When pressed Back and there is no one wants to process the back event, clear auth state to force re-auth on launch
      AppLock.clearAuthState()
      AppLock.laFailed.value = true
    }
    val sharedContent = chatModel.sharedContent.value
    // Drop shared content
    chatModel.sharedContent.value = null
    if (sharedContent is SharedContent.Forward) {
      chatModel.chatId.value = sharedContent.fromChatInfo.id
    }
    if (canFinishActivity) {
      // https://medium.com/mobile-app-development-publication/the-risk-of-android-strandhogg-security-issue-and-how-it-can-be-mitigated-80d2ddb4af06
      finish()
    }
  }
}

fun processNotificationIntent(intent: Intent?, userIdOf: (Intent?) -> Long? = { getUserIdFromIntent(it) }) {
  val userId = userIdOf(intent)
  when (intent?.action) {
    NtfManager.OpenChatAction -> {
      val chatId = intent.getStringExtra("chatId")
      Log.d(TAG, "processNotificationIntent: OpenChatAction $chatId")
      if (chatId != null) {
        ntfManager.openChatAction(userId, chatId)
      }
    }
    NtfManager.ShowChatsAction -> {
      Log.d(TAG, "processNotificationIntent: ShowChatsAction")
      ntfManager.showChatsAction(userId)
    }
    NtfManager.OpenPhoneLineAction -> {
      // 2.2.38: ids only. Home is shown first. With the app lock on, the thread or Calls tab opens (and counts as read) only after the user unlocks.
      val line = intent.getStringExtra(NtfManager.PhoneLineKey)
      val thread = intent.getStringExtra(NtfManager.PhoneThreadKey)?.takeIf { it.isNotEmpty() }
      val calls = intent.getBooleanExtra(NtfManager.PhoneCallsKey, false)
      ntfManager.showChatsAction(userId)
      if (line != null) {
        val open = { pc.android.phonelinkentry.PhoneLinkEntry.openFromNotification(line, thread, calls) }
        if (AppLock.userAuthorized.value == true) open()
        else kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
          val ok = kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) { androidx.compose.runtime.snapshotFlow { AppLock.userAuthorized.value }.first { it == true } }
          if (ok != null) open()
        }
      }
    }
    NtfManager.AcceptCallAction -> {
      val chatId = intent.getStringExtra("chatId")
      if (chatId == null || chatId == "") return
      Log.d(TAG, "processNotificationIntent: AcceptCallAction $chatId")
      ntfManager.acceptCallAction(chatId)
    }
  }
}

const val KEYLINE_LINK_INCOMPLETE_TITLE = "This link is incomplete"
const val KEYLINE_LINK_INCOMPLETE_BODY = "Part of the invite link was lost on the way. Ask them to send it again, or scan their QR code in KeyLine."

fun processIntent(intent: Intent?, ctx: android.content.Context? = null) {
  when (intent?.action) {
    "android.intent.action.VIEW" -> {
      val uri = intent.data
      // Keyline 1.3.8: connection links (https://keyline.tech/c#..., keyline://c#..., camera QR, messenger taps) go straight to the
      // connect flow with the #payload intact (dataString is the exact string the sender handed over). A link that lost its
      // payload on the way gets a clear message instead of a silent no-op.
      val raw = intent.dataString ?: uri?.toString()
      if (raw != null && pc.android.phonelinkentry.PhoneLinkEntry.handleLink(raw, ctx)) {
        // KeyLine My Number unlock link (after paying KeyLine): My Number checks the code offline. Never logged.
      } else if (raw != null && chat.simplex.common.KeylineLinks.isKeylineConnLink(raw)) {
        chatModel.appOpenUrl.value = null to chat.simplex.common.KeylineLinks.normalize(raw)
      } else if (raw != null && chat.simplex.common.KeylineLinks.isIncompleteConnLink(raw)) {
        AlertManager.shared.showAlertMsg(KEYLINE_LINK_INCOMPLETE_TITLE, KEYLINE_LINK_INCOMPLETE_BODY)
      } else if (uri != null && pc.links.KeylineLink.isKeylineLink(uri.toString())) {
        // Connect/group: confirmation sheet. Plus: Unlock Plus with the key prefilled; never unlocked until the user taps Unlock. Do not log the URI (it may carry a Plus key).
        chat.simplex.common.views.keyline.PcUiHooks.pendingLink.value = uri.toString()
      } else if (uri != null) {
        chatModel.appOpenUrl.value = null to uri.toString()
      } else {
        AlertManager.shared.showAlertMsg(generalGetString(MR.strings.error_parsing_uri_title), generalGetString(MR.strings.error_parsing_uri_desc))
      }
    }
  }
}

fun processExternalIntent(intent: Intent?) {
  when (intent?.action) {
    Intent.ACTION_SEND -> {
      // Close active chat and show a list of chats
      chatModel.chatId.value = null
      chatModel.clearOverlays.value = true
      when {
        intent.type == "text/plain" -> {
          val text = intent.getStringExtra(Intent.EXTRA_TEXT)
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            // Shared file that contains plain text, like `*.log` file
            chatModel.sharedContent.value = SharedContent.File(text ?: "", uri.toURI())
          } else if (text != null) {
            // Shared just a text
            chatModel.sharedContent.value = SharedContent.Text(text)
          }
        }
        isMediaIntent(intent) -> {
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.Media(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", listOf(uri.toURI()))
          } // All other mime types
        }
        else -> {
          val uri = intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
          if (uri != null) {
            if (uri.scheme != "content") return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.File(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", uri.toURI())
          }
        }
      }
    }
    Intent.ACTION_SEND_MULTIPLE -> {
      // Close active chat and show a list of chats
      chatModel.chatId.value = null
      chatModel.clearOverlays.value = true
      Log.e(TAG, "ACTION_SEND_MULTIPLE ${intent.type}")
      when {
        isMediaIntent(intent) -> {
          val uris = intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM) as? List<Uri>
          if (uris != null) {
            if (uris.any { it.scheme != "content" }) return showWrongUriAlert()
            chatModel.sharedContent.value = SharedContent.Media(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "", uris.map { it.toURI() })
          } // All other mime types
        }
        else -> {}
      }
    }
  }
}

fun isMediaIntent(intent: Intent): Boolean =
  intent.type?.startsWith("image/") == true || intent.type?.startsWith("video/") == true

//fun testJson() {
//  val str: String = """
//  """.trimIndent()
//
//  println(json.decodeFromString<APIResult>(str))
//}
