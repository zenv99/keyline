package chat.simplex.app

import SectionTextFooter
import SectionView
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.chat.item.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.usersettings.SettingsActionItem
import chat.simplex.res.MR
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

/** KeyLine 2.0 (14.1 option 3): the in-group banner of a public group, rendered by ChatItemView. RENDER, not a device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylinePublicGroupRender20 {
  private val out = (System.getenv("KEYLINE_SCREENSHOT_DIR") ?: System.getenv("PC_SCREENSHOT_DIR"))?.let { File(it).apply { mkdirs() } }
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

  /** Common's MR members are internal to that module, so look the resource up by its Android name. */
  private fun str(name: String) = MR.strings.values().first { androidAppContext.resources.getResourceEntryName(it.resourceId) == name }

  @Composable private fun Item(chat: Chat, item: ChatItem) = ChatItemView(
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

  @Test fun in_group_banner() = shot("2.0-25-public-group-in-group-banner-RENDER-not-device") {
    val g = GroupInfo.sampleData.copy(groupProfile = GroupProfile.sampleData.copy(displayName = "Ava's book club", fullName = ""))
    val chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Group(g, groupChatScope = null), chatItems = emptyList())
    val banner = ChatItem(chatDir = CIDirection.GroupSnd(), meta = CIMeta.getSample(1, Clock.System.now(), "", CIStatus.SndNew()),
      content = CIContent.SndGroupE2EEInfo(E2EEInfo(pqEnabled = false, public = true)), quotedItem = null, reactions = listOf(), file = null)
    val post = ChatItem.getSampleData(2, CIDirection.GroupSnd(), Clock.System.now(), "Welcome, Sam! This week: chapter 3.")
    Column(Modifier.fillMaxSize().padding(8.dp)) {
      Text("Ava's book club", color = MaterialTheme.colors.onBackground, fontSize = 20.sp, modifier = Modifier.padding(8.dp))
      Item(chat, banner)
      Item(chat, post)
    }
  }

  // The create screen's bottom block, built from the same components and strings as AddChannelView's KeyLine branch
  // (footer above Create). COMPONENT RENDER: the full screen needs the chat engine to list relays.
  @Test fun create_screen_block() = shot("2.0-26-create-public-group-block-COMPONENT-RENDER-not-device") {
    val name = "Ava"
    Column(Modifier.fillMaxSize()) {
      AppBarTitle(generalGetString(str("create_channel_title")))
      SectionView {
        Text("Ava's book club", color = MaterialTheme.colors.onBackground, modifier = Modifier.padding(horizontal = DEFAULT_PADDING, vertical = 12.dp))
      }
      SectionTextFooter(String.format(generalGetString(str("your_profile_shared_with_channel_relays")), name))
      SettingsActionItem(
        androidx.compose.ui.res.painterResource(MR.images.values().first { androidAppContext.resources.getResourceEntryName(it.drawableResId) == "ic_check" }.drawableResId),
        generalGetString(str("create_channel_button")), click = {}, textColor = MaterialTheme.colors.primary, iconColor = MaterialTheme.colors.primary)
    }
  }

  // No FULL-SCREEN render of the create screen (AddChannelView) is possible in this JVM test: composing it calls
  // isValidDisplayName -> mkValidName -> chatValidName, a JNI function in the native chat core (libsimplex), which is
  // not loaded here (UnsatisfiedLinkError at setContent, a 2.0 test run). Its relay check would also need the
  // core (sendCmd -> "Controller is not initialized" -> hasRelays = false, which hides the label footer). Needs a
  // device or emulator.
}
