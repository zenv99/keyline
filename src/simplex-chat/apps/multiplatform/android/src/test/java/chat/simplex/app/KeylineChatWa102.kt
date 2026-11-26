package chat.simplex.app

import android.graphics.*
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.*
import kotlinx.datetime.Clock
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.minutes

/** 1.0.2: the 1:1 chat screen in the WhatsApp-style layout, fictional demo data only. */
@OptIn(ExperimentalMaterialApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineChatWa102 {
  private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun findEdit(v: View): EditText? = when (v) {
    is EditText -> v
    is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findEdit(v.getChildAt(it)) }
    else -> null
  }

  private val now = Clock.System.now()
  private fun snd(id: Long, t: String, m: Int) = ChatItem.getSampleData(id, CIDirection.DirectSnd(), now - m.minutes, t, status = CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete))
  private fun rcv(id: Long, t: String, m: Int) = ChatItem.getSampleData(id, CIDirection.DirectRcv(), now - m.minutes, t).copy(content = CIContent.RcvMsgContent(MsgContent.MCText(t)))

  @Test fun chat_waLayout_keyboard() = render("Maya Lindqvist", listOf(
      rcv(1, "Hi! Are we still on for the hike on Saturday?", 42),
      snd(2, "Yes! Meet at the trailhead at 8?", 40),
      rcv(3, "Perfect. I'll bring coffee ☕", 39),
      snd(4, "Great, see you there 👍", 12),
      rcv(5, "Can you call me later about the route?", 3),
    ), "1.0.2-chat-wa-layout-raw")

  /** The two sides of the two-client connect test (connect-exp/out2.txt), same message texts, as each app shows them. */
  @Test fun connected_clientA_maya() = render("Noah", listOf(
      snd(1, "Hi Noah, Maya here (message from client A)", 2),
      rcv(2, "Hi Maya, got it (reply from client B)", 1)), "1.0.2-connect-clientA-maya-sees-noah")
  @Test fun connected_clientB_noah() = render("Maya", listOf(
      rcv(1, "Hi Noah, Maya here (message from client A)", 2),
      snd(2, "Hi Maya, got it (reply from client B)", 1)), "1.0.2-connect-clientB-noah-sees-maya")

  @Config(qualifiers = "w411dp-h1500dp-night-xxhdpi") @Test fun contactInfo_maya() {
    val contact = Contact.sampleData.copy(localDisplayName = "Maya", profile = LocalProfile.sampleData.copy(displayName = "Maya Lindqvist", fullName = ""))
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = emptyList())
    val stats = ConnectionStats(connAgentVersion = 7,
      rcvQueuesInfo = listOf(RcvQueueInfo("smp://AAAA@relay-a.demo.invalid", QueueStatus.Active, null, false, SubscriptionStatus.Active)),
      sndQueuesInfo = listOf(SndQueueInfo("smp://BBBB@relay-b.demo.invalid", QueueStatus.Active, null)),
      ratchetSyncState = RatchetSyncState.Ok, ratchetSyncSupported = true, subStatus = SubscriptionStatus.Active)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        ChatInfoLayout(
          chat = chat, contact = contact, currentUser = User.sampleData,
          sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
          chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
          connStats = remember { mutableStateOf(stats) }, customUserProfile = null, localAlias = "", connectionCode = "123",
          developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
          switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
          verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) })
      }
    } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    Assume.assumeTrue(out != null)
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    File(out, "1.0.2-contact-info.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun render(name: String, items: List<ChatItem>, file: String) {
    val contact = Contact.sampleData.copy(localDisplayName = name.substringBefore(' '), profile = LocalProfile.sampleData.copy(displayName = name, fullName = ""))
    check(contact.ready && contact.active) // Connection status Ready = established both ways
    val chatInfo = ChatInfo.Direct(contact)
    val chat = Chat(remoteHostId = null, chatInfo = chatInfo, chatItems = items)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        val chatsCtx = remember { ChatModel.ChatsContext(secondaryContextFilter = null).also { it.chatItems.replaceAll(items) } }
        val composeState = remember { mutableStateOf(ComposeState(useLinkPreviews = false)) }
        val attachmentOption = remember { mutableStateOf<AttachmentOption?>(null) }
        val sheet = rememberModalBottomSheetState(initialValue = ModalBottomSheetValue.Hidden)
        val showCommandsMenu = remember { mutableStateOf(false) }
        ChatLayout(
          chatsCtx = chatsCtx, remoteHostId = remember { mutableStateOf(null) }, chat = remember { mutableStateOf(chat) },
          unreadCount = remember { mutableStateOf(0) }, composeState = composeState,
          composeView = { fr -> ComposeView(null, ChatModel, chatsCtx, chat, composeState, showCommandsMenu, attachmentOption, showChooseAttachment = {}, focusRequester = fr) },
          scrollToItemId = remember { mutableStateOf(null) }, attachmentOption = attachmentOption, attachmentBottomSheetState = sheet,
          remember { mutableStateOf("") }, useLinkPreviews = false, linkMode = SimplexLinkMode.DESCRIPTION,
          selectedChatItems = remember { mutableStateOf(null) }, back = {}, info = {}, showReports = {}, showSupportChats = {},
          showMemberInfo = { _, _ -> }, loadMessages = { _, _, _ -> }, deleteMessage = { _, _ -> }, deleteMessages = { _ -> },
          archiveReports = { _, _ -> }, receiveFile = { _ -> }, cancelFile = {}, joinGroup = { _, _ -> }, startCall = {}, endCall = {},
          acceptCall = { _ -> }, acceptFeature = { _, _, _ -> }, openDirectChat = { _ -> }, forwardItem = { _, _ -> },
          updateContactStats = { }, updateMemberStats = { _, _ -> }, syncContactConnection = { }, syncMemberConnection = { _, _ -> },
          findModelChat = { null }, findModelMember = { null }, setReaction = { _, _, _, _ -> }, showItemDetails = { _, _ -> },
          addMembers = { _ -> }, openGroupLink = {}, markItemsRead = { _ -> }, markChatRead = {}, changeNtfsState = { _ -> },
          onSearchValueChanged = {}, closeSearch = {}, onComposed = {}, developerTools = false, showViaProxy = false,
          showSearch = remember { mutableStateOf(false) }, showCommandsMenu = showCommandsMenu,
          contentFilter = remember { mutableStateOf(null) }, availableContent = remember { mutableStateOf(emptyList()) }, searchPlaceholder = null
        )
      }
    } } }
    repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val edit = findEdit(act.window.decorView)
    println("KL102 edit found=${edit != null} focused=${edit?.isFocused}")
    Assume.assumeTrue(out != null)
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    File(out, "$file.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
