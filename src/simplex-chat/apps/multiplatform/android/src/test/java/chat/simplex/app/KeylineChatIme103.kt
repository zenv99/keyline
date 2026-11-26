package chat.simplex.app

import android.graphics.*
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.enableEdgeToEdge
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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

/** 1.0.3-test: the chat with the keyboard open (IME insets simulated, as on a phone). Fictional demo data only. */
@OptIn(ExperimentalMaterialApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineChatIme103 {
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
  private val items get() = listOf(
      rcv(1, "Hi! Are we still on for the hike on Saturday?", 42),
      snd(2, "Yes! Meet at the trailhead at 8?", 40),
      rcv(3, "Perfect. I'll bring coffee ☕", 39),
      snd(4, "Great, see you there 👍", 12),
      rcv(5, "Can you call me later about the route?", 3),
      snd(6, "Sure, after lunch works", 2),
      rcv(7, "Sounds good, talk then!", 1))

  @Test fun chat_keyboardOpen() = render("Maya Lindqvist", items, "1.0.3-chat-keyboard-open", imeDp = 320)
  /** Same keyboard, but Compose's animated copy of the inset stopped 40 dp short (the failure seen on the phone). */
  @Test fun chat_keyboardOpen_shortInset() = render("Maya Lindqvist", items, "1.0.3-chat-keyboard-open-short-inset", imeDp = 320, composeImeDp = 280)
  @Test fun chat_keyboardClosed() = render("Maya Lindqvist", items, "1.0.3-chat-keyboard-closed", imeDp = 0)
  /** 1.0.3-test cleaner fix: the keyboard is raised only once the chat-open transition has finished, not after a fixed delay. */
  @Test fun chat_autoRaise_waitsForOpenTransition() = render("Maya Lindqvist", items, "1.0.3-chat-auto-raise", imeDp = 0, checkAutoRaise = true)

  /** A plain stand-in keyboard drawn where the IME inset is (the real keyboard is a separate window, not part of the app). */
  private fun drawKeyboard(c: Canvas, w: Int, h: Int, imePx: Int, navPx: Int, d: Float) {
    val top = (h - imePx).toFloat()
    c.drawRect(0f, top, w.toFloat(), h.toFloat(), Paint().apply { color = Color.rgb(32, 33, 36) })
    val key = Paint().apply { color = Color.rgb(60, 64, 67); isAntiAlias = true }
    val txt = Paint().apply { color = Color.WHITE; textSize = 18 * d; isAntiAlias = true; textAlign = Paint.Align.CENTER }
    val rows = listOf("QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM")
    val keyH = (imePx - navPx - 16 * d) / 4.6f
    rows.forEachIndexed { r, s ->
      val kw = w / 10f; val off = (w - kw * s.length) / 2
      s.forEachIndexed { i, ch ->
        val x = off + i * kw; val y = top + 40 * d + r * keyH
        c.drawRoundRect(x + 3 * d, y, x + kw - 3 * d, y + keyH - 8 * d, 6 * d, 6 * d, key)
        c.drawText(ch.toString(), x + kw / 2, y + keyH / 2 + 2 * d, txt)
      }
    }
    val y = top + 40 * d + 3 * keyH
    c.drawRoundRect(w * 0.25f, y, w * 0.75f, y + keyH - 8 * d, 6 * d, 6 * d, key)
    c.drawText("Simulated keyboard (test)", w / 2f, top + 26 * d, Paint(txt).apply { textSize = 13 * d; color = Color.LTGRAY })
  }

  private fun render(name: String, items: List<ChatItem>, file: String, imeDp: Int = 0, composeImeDp: Int = imeDp, checkAutoRaise: Boolean = false) {
    // The window's own keyboard inset (what Android reports for the real keyboard). Set through reflection so this test
    // also runs on the 1.0.2 code, which has no such hook (there it has no effect).
    val realImePx = (imeDp * 3f).toInt() // xxhdpi
    runCatching {
      Class.forName("chat.simplex.common.platform.KeylineImeInsets_androidKt")
        .getMethod("setKeylineWindowImeBottomPx", Function1::class.java)
        .invoke(null, { _: View -> realImePx })
    }.onFailure { println("KL103 no window-inset hook (1.0.2 code)") }
    val contact = Contact.sampleData.copy(localDisplayName = name.substringBefore(' '), profile = LocalProfile.sampleData.copy(displayName = name, fullName = ""))
    check(contact.ready && contact.active) // Connection status Ready = established both ways
    val chatInfo = ChatInfo.Direct(contact)
    val chat = Chat(remoteHostId = null, chatInfo = chatInfo, chatItems = items)
    // App.kt's chat-open signal (1.0.3-test); reflection so this file still compiles against the 1.0.2 code
    val settled = runCatching { Class.forName("chat.simplex.common.AppKt").getMethod("getKeylineChatOpenSettled").invoke(null) as MutableState<String?> }.getOrNull()
    if (checkAutoRaise) { Assume.assumeTrue("no chat-open signal (1.0.2 code)", settled != null); ChatModel.chatId.value = chatInfo.id; settled!!.value = null }
    var effectsRun = false
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.enableEdgeToEdge() // as MainActivity
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        LaunchedEffect(Unit) { effectsRun = true }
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
    if (checkAutoRaise) {
      // a stalled recomposer (later tests in one shared Robolectric JVM) runs no effects: skip, never pass or fail on it
      Assume.assumeTrue("KL103 recomposer stalled in shared JVM - run this test on its own", effectsRun)
      Thread.sleep(800); repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
      val e = findEdit(act.window.decorView)!!
      println("KL103 autoRaise before transition end: focused=${e.isFocused}")
      check(!e.isFocused) { "keyboard was raised while the chat was still sliding in" }
      settled!!.value = chatInfo.id // AndroidScreen: the slide-in animation finished
      repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
      println("KL103 autoRaise after transition end: focused=${e.isFocused}")
      check(e.isFocused) { "keyboard was not raised after the chat-open transition finished" }
      ChatModel.chatId.value = null; settled.value = null
      return
    }
    val d = act.resources.displayMetrics.density
    val navPx = (48 * d).toInt(); val statusPx = (24 * d).toInt(); val imePx = (imeDp * d).toInt()
    // Simulated system insets as on a phone with the keyboard open: status bar, 3-button nav bar, and the IME
    // (the IME inset is measured from the screen bottom, so it includes the nav bar area under the keyboard).
    val insets = WindowInsetsCompat.Builder()
      .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
      .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
      .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (imeDp > 0) (composeImeDp * d).toInt() else 0))
      .setVisible(WindowInsetsCompat.Type.ime(), imeDp > 0)
      .build()
    // Robolectric does not route window insets from a real WindowManager, so hand them to the Compose root directly
    // (the same WindowInsets object Android delivers to the app's ComposeView on a phone).
    val content = act.findViewById<ViewGroup>(android.R.id.content)
    val composeRoot = content.getChildAt(0)
    ViewCompat.dispatchApplyWindowInsets(composeRoot, insets)
    // let the keyboard "settle" in real time too (coroutine delays in the UI use the wall clock)
    repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    Thread.sleep(800)
    println("KL103 root=${composeRoot.javaClass.name} child=${(composeRoot as? ViewGroup)?.getChildAt(0)?.javaClass?.name}")
    repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val edit = findEdit(act.window.decorView)
    val loc = IntArray(2); edit?.getLocationInWindow(loc)
    val h = act.window.decorView.height
    val kbTop = h - (if (imeDp > 0) imePx else navPx)
    val editBottom = loc[1] + (edit?.height ?: 0)
    println("KL103 file=$file h=$h kbTop=$kbTop editTop=${loc[1]} editBottom=$editBottom editH=${edit?.height} hiddenPx=${maxOf(0, editBottom - kbTop)}")
    File(System.getProperty("java.io.tmpdir"), "kl103-$file.txt").writeText("h=$h kbTop=$kbTop editTop=${loc[1]} editBottom=$editBottom hiddenPx=${maxOf(0, editBottom - kbTop)}\n")
    Assume.assumeTrue(out != null)
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    run {
      val e2 = findEdit(v); val l2 = IntArray(2); e2?.getLocationInWindow(l2)
      // the whole bar: the EditText plus SendMsgView's 8 dp bottom padding
      val barBottom = l2[1] + (e2?.height ?: 0) + (8 * d).toInt()
      println("KL103 afterDraw file=$file editTop=${l2[1]} editBottom=${l2[1] + (e2?.height ?: 0)} barBottom=$barBottom kbTop=$kbTop covered=${maxOf(0, barBottom - kbTop)}px")
      File(out, "$file.metrics.txt").writeText("window h=$h px, keyboard top=$kbTop px, message field top=${l2[1]} bottom=${l2[1] + (e2?.height ?: 0)} px, compose bar bottom=$barBottom px, covered by keyboard=${maxOf(0, barBottom - kbTop)} px\n")
    }
    if (imeDp > 0) drawKeyboard(Canvas(bmp), v.width, h, imePx, navPx, d)
    File(out, "$file.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
