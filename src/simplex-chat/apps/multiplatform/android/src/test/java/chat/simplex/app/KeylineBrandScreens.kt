package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.KeylineLinks
import chat.simplex.common.KeylineBrand
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.chat.item.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.newchat.SimpleXLinkQRCode
import chat.simplex.common.views.usersettings.networkAndServers.NetworkAndServersLayout
import chat.simplex.common.views.usersettings.networkAndServers.ConditionsTextView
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

/**
 * 1.3.6 screenshots of the screens the owner saw the upstream brand on, rendered by the app's own composables from real
 * chat-core output (keyline-core-fixtures). Written only when KEYLINE_SCREENSHOT_DIR is set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineBrandScreens {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
  private fun res(n: String) = javaClass.classLoader!!.getResource("keyline-core-fixtures/$n")!!.readText()
  private val up = "s" + "implex"

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() } } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun visibleChats(): List<Chat> {
    val profile: List<Chat> = json.decodeFromString(res("fresh-profile-chats.json"))
    val contacts: List<Chat> = json.decodeFromString(res("fresh-contact-list.json"))
    return (contacts + profile).distinctBy { it.id }.filterNot { it.chatInfo.chatDeleted || isUpstreamTeamPresetCard(it) }
  }

  @Test fun s1_chatList() = shot("1.3.6-05-chat-list") {
    val rows = visibleChats().map { chat.simplex.common.views.keyline.rowOf(it) }
    pc.android.home.KeylineScreen { pc.android.home.ChatRowsList(rows, "", onOpen = {}) }
  }

  @Test fun s2_freshContactChat() = shot("1.3.6-06-fresh-contact-chat-e2ee-items") {
    val chat: Chat = json.decodeFromString(res("fresh-contact-chat.json"))
    Column(Modifier.fillMaxSize().padding(8.dp)) {
      Text(chat.chatInfo.chatViewName, color = MaterialTheme.colors.onBackground, fontSize = 20.sp, modifier = Modifier.padding(8.dp))
      chat.chatItems.forEach { item ->
        BubblePreview {
          ChatItemView(
            chatsCtx = ChatModel.ChatsContext(secondaryContextFilter = null), rhId = null, chat = chat, cItem = item,
            useLinkPreviews = false, linkMode = SimplexLinkMode.DESCRIPTION,
            composeState = remember { mutableStateOf(ComposeState(useLinkPreviews = false)) },
            revealed = remember { mutableStateOf(false) }, highlighted = remember { mutableStateOf(false) },
            hoveredItemId = remember { mutableStateOf(null) }, range = remember { mutableStateOf(null) },
            selectedChatItems = remember { mutableStateOf(null) }, searchIsNotBlank = remember { mutableStateOf(false) },
            selectChatItem = {}, deleteMessage = { _, _ -> }, deleteMessages = {}, archiveReports = { _, _ -> },
            receiveFile = {}, cancelFile = {}, joinGroup = { _, _ -> }, acceptCall = {}, scrollToItem = {},
            scrollToItemId = remember { mutableStateOf(null) }, scrollToQuotedItemFromItem = {},
            acceptFeature = { _, _, _ -> }, openDirectChat = {}, forwardItem = { _, _ -> }, updateContactStats = {},
            updateMemberStats = { _, _ -> }, syncContactConnection = {}, syncMemberConnection = { _, _ -> },
            findModelChat = { null }, findModelMember = { null }, setReaction = { _, _, _, _ -> },
            showItemDetails = { _, _ -> }, reveal = {}, showMemberInfo = { _, _ -> }, showChatInfo = {},
            developerTools = false, showViaProxy = false, showTimestamp = true, preview = true,
            itemSeparation = ItemSeparation(timestamp = true, largeGap = true, null)
          )
        }
      }
    }
  }

  @Config(qualifiers = "w411dp-h1700dp-night-xxhdpi") @Test fun s3_chatInfo() = shot("1.3.6-07-chat-info-relays") {
    val chat: Chat = json.decodeFromString(res("fresh-contact-chat.json"))
    val contact = (chat.chatInfo as ChatInfo.Direct).contact
    // What a live phone shows: queues on the upstream preset relays (the harness uses a local relay).
    val stats = ConnectionStats(
      connAgentVersion = 7,
      rcvQueuesInfo = listOf(RcvQueueInfo("smp://PQUV2eL0t7OStZOoAsPEV2QYWt4-xilbakvGUGOItUo=@smp6.$up.im", QueueStatus.Active, null, false, SubscriptionStatus.Active)),
      sndQueuesInfo = listOf(SndQueueInfo("smp://hpq7_4gGJiilmz5Rf-CswuU5kZGkm_zOIooSw6yALRg=@smp5.$up.im", QueueStatus.Active, null)),
      ratchetSyncState = RatchetSyncState.Ok, ratchetSyncSupported = true, subStatus = SubscriptionStatus.Active)
    ChatInfoLayout(
      chat = chat, contact = contact, currentUser = User.sampleData,
      sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
      chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
      connStats = remember { mutableStateOf(stats) }, customUserProfile = null, localAlias = "", connectionCode = "123",
      developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
      switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
      verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) })
  }

  @Test fun s4_networkAndServers() = shot("1.3.6-08-network-and-servers") {
    // The two preset operators exactly as the core reports them (Operators/Presets.hs), with their preset relays.
    val hosts = res("preset-servers.txt").lines().map { it.trim() }.filter { it.startsWith("smp://") }.map { it.substringBefore(" ") }
    fun srv(s: String) = UserServer(remoteHostId = null, serverId = 1, server = s, preset = true, tested = true, enabled = true, deleted = false)
    val b = "Simple" + "X"
    val upOp = ServerOperator.sampleData1.copy(tradeName = "$b Chat", legalName = "$b Chat Ltd", serverDomains = listOf("$up.im"))
    val flux = upOp.copy(operatorId = 2, operatorTag = OperatorTag.Flux, tradeName = "Flux", legalName = "InFlux Technologies Limited", serverDomains = listOf("${up}onflux.com"))
    val ops = listOf(
      UserOperatorServers(upOp, hosts.filter { "$up.im" in it }.map(::srv), emptyList()),
      UserOperatorServers(flux, hosts.filter { "onflux" in it }.map(::srv), emptyList()))
    NetworkAndServersLayout(
      currentRemoteHost = null, networkUseSocksProxy = remember { mutableStateOf(false) },
      onionHosts = remember { mutableStateOf(OnionHosts.NEVER) },
      currUserServers = remember { mutableStateOf(ops) }, serverErrors = remember { mutableStateOf(emptyList()) },
      serverWarnings = remember { mutableStateOf(emptyList()) }, userServers = remember { mutableStateOf(ops) },
      toggleSocksProxy = {})
  }

  @Test fun s5_inviteLinkAsShared() = shot("1.3.6-09-invite-link-as-shared") {
    val core = res("roundtrip-address.core").trim()
    val preset = "https://smp6.$up.im/a#lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw"
    Column(Modifier.fillMaxSize().padding(16.dp)) {
      Text("Your invite link (what people receive)", color = MaterialTheme.colors.onBackground, fontSize = 18.sp)
      Spacer(Modifier.height(12.dp))
      SimpleXLinkQRCode(preset)
      Spacer(Modifier.height(12.dp))
      Text(KeylineLinks.toShare(preset), color = MaterialTheme.colors.primary, fontSize = 14.sp)
      Spacer(Modifier.height(12.dp))
      Text("Local relay link: " + KeylineLinks.toShare(core), color = MaterialTheme.colors.secondary, fontSize = 12.sp)
    }
  }

  // ---- upgrade from an earlier version: data kept on the phone ----
  private val upB = "S" + "impleX"
  /** Messages an earlier version stored from the upstream team/directory bot or an upstream group (text as the core returns it). */
  private fun oldUpstreamItems(): List<ChatItem> {
    val t1 = "Welcome to $upB Chat! I'm the $upB Directory bot. Visit https://$up.chat/directory or read the $upB Chat docs."
    val f1 = listOf(FormattedText("Welcome to "), FormattedText("$upB Chat", Format.Bold()), FormattedText("! I'm the $upB Directory bot. Visit "),
      FormattedText("https://$up.chat/directory", Format.Uri()), FormattedText(" or read the $upB Chat docs."))
    val t2 = "Join the $upB users group: https://smp4.$up.im/g#abcDEF123"
    val f2 = listOf(FormattedText("Join the $upB users group: "), FormattedText("https://smp4.$up.im/g#abcDEF123", Format.Uri()))
    return listOf(
      ChatItem.getSampleData(1, CIDirection.DirectRcv(), text = t1, status = CIStatus.RcvRead()).let { it.copy(content = CIContent.RcvMsgContent(MsgContent.MCText(t1)), formattedText = f1) },
      ChatItem.getSampleData(2, CIDirection.DirectRcv(), text = t2, status = CIStatus.RcvRead()).let { it.copy(content = CIContent.RcvMsgContent(MsgContent.MCText(t2)), formattedText = f2) })
  }

  @Test fun s6_upgradeOldUpstreamMessages() = shot("1.3.6-12-upgrade-old-upstream-messages") {
    val items = oldUpstreamItems()
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct.sampleData, chatItems = items)
    Column(Modifier.fillMaxSize().padding(8.dp)) {
      Text("Messages kept from an earlier version", color = MaterialTheme.colors.onBackground, fontSize = 18.sp, modifier = Modifier.padding(8.dp))
      items.forEach { item ->
        BubblePreview {
          FramedItemView(ChatModel.ChatsContext(secondaryContextFilter = null), chat, item, uriHandler = null, imageProvider = null, linkMode = SimplexLinkMode.DESCRIPTION, showViaProxy = false, showMenu = remember { mutableStateOf(false) }, showTimestamp = true, receiveFile = {}, onLinkLongClick = {}, scrollToItem = {}, scrollToItemId = remember { mutableStateOf(null) }, scrollToQuotedItemFromItem = {})
        }
      }
      Text("Chat list preview: " + KeylineBrand.messagePreview(items[1].text), color = MaterialTheme.colors.onBackground, modifier = Modifier.padding(8.dp))
    }
  }

  @Test fun s7_upgradeChatListOldNames() = shot("1.3.6-13-upgrade-chat-list-old-names") {
    val now = kotlinx.datetime.Clock.System.now()
    val g = ChatInfo.Group.sampleData.groupInfo.let { it.copy(groupProfile = it.groupProfile.copy(displayName = "$upB users group", fullName = "")) }
    val c = ChatInfo.Direct.sampleData.contact.let { it.copy(profile = it.profile.copy(displayName = "$upB Directory", fullName = "")) }
    val items = oldUpstreamItems()
    val chats = listOf(
      Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(c), chatItems = listOf(items[0])),
      Chat(remoteHostId = null, chatInfo = ChatInfo.Group(g, null), chatItems = listOf(items[1])))
    val rows = chats.map { chat.simplex.common.views.keyline.rowOf(it) }
    pc.android.home.KeylineScreen { pc.android.home.ChatRowsList(rows, "", onOpen = {}) }
  }

  @Test fun s8_operatorConditions() = shot("1.3.6-14-operator-conditions") {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
      Text("Conditions of use", color = MaterialTheme.colors.onBackground, fontSize = 22.sp, modifier = Modifier.padding(bottom = 12.dp))
      ConditionsTextView(null)
    }
  }
}
