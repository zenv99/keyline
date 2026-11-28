package chat.simplex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ModalBottomSheetValue
import androidx.compose.material.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.ChatInfoLayout
import chat.simplex.common.views.chat.SendReceipts
import chat.simplex.common.views.chat.keylineShowContactNetworkStatus
import chat.simplex.common.views.chat.keylineToolbarStatusText
import chat.simplex.common.views.chat.ChatInfoToolbarTitle
import chat.simplex.common.views.chat.ChatLayout
import chat.simplex.common.views.chat.ComposeState
import chat.simplex.common.views.chat.ComposeView
import chat.simplex.common.views.helpers.*
import kotlinx.datetime.Clock
import org.junit.After
import org.junit.Assert.*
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

/**
 * KeyLine 2.2.2: do not show "Connected" (or a connected indicator) under an established
 * contact's name — in the chat header or on the contact info/profile screen.
 * That text is only the handshake or this phone's server subscription, not that the person
 * is online. Problem states stay. Screenshots are RENDER, not a device shot. Demo names Ava and Sam.
 */
@OptIn(ExperimentalMaterialApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineConnectedStatus22Test {
  private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }
  private var savedSub: SubscriptionStatus? = null
  private var savedUser: User? = null

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    savedSub = ChatModel.chatSubStatus.value
    savedUser = ChatModel.currentUser.value
  }

  @After fun tearDown() {
    ChatModel.chatSubStatus.value = savedSub
    ChatModel.currentUser.value = savedUser
  }

  @Test fun established_contact_has_no_status_text() {
    val c = sam(ready = true, active = true)
    check(c.ready && c.active)
    assertNull("established contacts must not show Connected or any status line", keylineToolbarStatusText(ChatInfo.Direct(c)))
  }

  @Test fun pending_contact_keeps_waiting_to_connect() {
    val c = sam(ready = false, active = true)
    check(!c.ready && c.active)
    assertEquals("Waiting to connect…", keylineToolbarStatusText(ChatInfo.Direct(c)))
  }

  @Test fun inactive_contact_keeps_not_connected() {
    val c = sam(ready = true, active = false)
    check(c.ready && !c.active)
    assertEquals("Not connected", keylineToolbarStatusText(ChatInfo.Direct(c)))
  }

  @Test fun pending_connection_keeps_waiting_to_connect() {
    assertEquals("Waiting to connect…", keylineToolbarStatusText(ChatInfo.ContactConnection.getSampleData()))
  }

  @Test fun contact_info_hides_connected_network_status_keeps_problems() {
    assertFalse("healthy connected must not appear on contact info", keylineShowContactNetworkStatus(SubscriptionStatus.Active))
    assertTrue("connecting is a warning and stays", keylineShowContactNetworkStatus(SubscriptionStatus.Pending))
    assertTrue("server error stays", keylineShowContactNetworkStatus(SubscriptionStatus.Removed("demo-error")))
    assertTrue("no subscription stays", keylineShowContactNetworkStatus(SubscriptionStatus.NoSub))
  }

  @Test fun source_no_longer_shows_connected_for_established() {
    val mp = generateSequence(File("").absoluteFile) { it.parentFile }
      .first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
    val chatView = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt").readText()
    assertTrue(chatView.contains("fun keylineToolbarStatusText"))
    assertFalse("must not assign the Connected string for a ready+active contact", chatView.contains("keyline_status_connected"))
    assertFalse("must not keep the green Connected color", chatView.contains("KeylineConnectedGreen"))
    assertTrue(chatView.contains("keyline_status_pending"))
    assertTrue(chatView.contains("keyline_status_not_active"))
    val info = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatInfoView.kt").readText()
    assertTrue(info.contains("fun keylineShowContactNetworkStatus"))
    assertTrue(info.contains("keylineShowContactNetworkStatus(chatSubStatus)"))
  }

  private fun sam(ready: Boolean = true, active: Boolean = true): Contact {
    val conn = Connection.sampleData.copy(connStatus = if (ready) ConnStatus.Ready else ConnStatus.Accepted)
    return Contact.sampleData.copy(
      localDisplayName = "Sam",
      profile = LocalProfile.sampleData.copy(displayName = "Sam", fullName = ""),
      activeConn = conn,
      contactStatus = if (active) ContactStatus.Active else ContactStatus.Deleted,
    )
  }

  @Test fun render_header_established() {
    val c = sam(ready = true, active = true)
    check(c.ready && c.active)
    shot("keyline-connected-header-established-RENDER") { header(ChatInfo.Direct(c)) }
  }

  @Test fun render_header_pending() {
    val c = sam(ready = false, active = true)
    check(!c.ready && c.active)
    shot("keyline-connected-header-pending-RENDER") { header(ChatInfo.Direct(c)) }
  }

  @Test fun render_header_not_active() {
    val c = sam(ready = true, active = false)
    check(c.ready && !c.active)
    shot("keyline-connected-header-not-active-RENDER") { header(ChatInfo.Direct(c)) }
  }

  @Test fun render_chat_established() {
    val now = Clock.System.now()
    fun snd(id: Long, t: String, m: Int) =
      ChatItem.getSampleData(id, CIDirection.DirectSnd(), now - m.minutes, t, status = CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete))
    fun rcv(id: Long, t: String, m: Int) =
      ChatItem.getSampleData(id, CIDirection.DirectRcv(), now - m.minutes, t)
        .copy(content = CIContent.RcvMsgContent(MsgContent.MCText(t)))
    renderChat(
      sam(ready = true, active = true),
      listOf(
        rcv(1, "Hi Ava, are you free later?", 20),
        snd(2, "Yes, I'll message you.", 12),
        rcv(3, "Sounds good.", 4),
      ),
      "keyline-connected-chat-established-RENDER"
    )
  }

  @Config(qualifiers = "w411dp-h1800dp-night-xxhdpi")
  @Test fun render_contact_info_established() {
    renderContactInfo(sam(ready = true, active = true), SubscriptionStatus.Active, "keyline-connected-contact-info-established-RENDER")
  }

  @Config(qualifiers = "w411dp-h1800dp-night-xxhdpi")
  @Test fun render_contact_info_server_connecting() {
    renderContactInfo(sam(ready = true, active = true), SubscriptionStatus.Pending, "keyline-connected-contact-info-server-connecting-RENDER")
  }

  @androidx.compose.runtime.Composable
  private fun header(cInfo: ChatInfo) {
    Column(
      Modifier
        .fillMaxWidth()
        .background(MaterialTheme.colors.background)
        .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
      ChatInfoToolbarTitle(cInfo)
    }
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() }
    } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun renderContactInfo(contact: Contact, sub: SubscriptionStatus, file: String) {
    ChatModel.currentUser.value = User.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = ""),
    )
    ChatModel.chatSubStatus.value = sub
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = emptyList())
    val stats = ConnectionStats(
      connAgentVersion = 7,
      rcvQueuesInfo = listOf(RcvQueueInfo("smp://AAAA@relay-a.demo.invalid", QueueStatus.Active, null, false, sub)),
      sndQueuesInfo = listOf(SndQueueInfo("smp://BBBB@relay-b.demo.invalid", QueueStatus.Active, null)),
      ratchetSyncState = RatchetSyncState.Ok,
      ratchetSyncSupported = true,
      subStatus = sub,
    )
    shot(file) {
      ChatInfoLayout(
        chat = chat, contact = contact, currentUser = ChatModel.currentUser.value!!,
        sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
        chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
        connStats = remember { mutableStateOf(stats) }, customUserProfile = null, localAlias = "", connectionCode = "123",
        developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
        switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
        verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) },
      )
    }
  }

  private fun renderChat(contact: Contact, items: List<ChatItem>, file: String) {
    check(contact.localDisplayName == "Sam")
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
    Assume.assumeTrue(out != null)
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    File(out, "$file.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
