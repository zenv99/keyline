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

/**
 * 1.0.5-test: the paperclip attachment sheet, fictional demo data only.
 * SIMULATED (Robolectric), not a real-phone screenshot.
 *
 * Opens the same ModalBottomSheet state the chat uses in production
 * (skipHalfExpanded = true, Expanded).
 */
@OptIn(ExperimentalMaterialApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineAttachSheet105 {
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
      rcv(3, "Perfect. I'll bring coffee", 39),
      snd(4, "Great, see you there", 12),
      rcv(5, "Can you call me later about the route?", 3),
      snd(6, "Sure, after lunch works", 2),
      rcv(7, "Sounds good, talk then!", 1))

  @Test fun attach_keyboardOpen() = render("Maya Lindqvist", items, "1.0.5-attach-sheet-keyboard-open", imeDp = 320)
  @Test fun attach_keyboardClosed() = render("Maya Lindqvist", items, "1.0.5-attach-sheet-keyboard-closed", imeDp = 0)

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

  /**
   * Height of the rounded attachment card, found as the tallest mid-screen run of the
   * sheet surface colour (not the scrim, wallpaper, or the drawn keyboard).
   */
  private fun cardBand(bmp: Bitmap, kbTop: Int): Pair<Int, Int>? {
    val mid = bmp.width / 2
    var bestStart = -1
    var bestEnd = -1
    var runStart = -1
    var prev = Int.MIN_VALUE
    val yMax = if (kbTop > 0) minOf(kbTop, bmp.height) else bmp.height
    for (y in 0 until yMax) {
      val c = bmp.getPixel(mid, y)
      val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
      // Material dark surface is a mid-dark grey, distinct from black scrim and chat bg.
      val isSurface = r in 20..80 && kotlin.math.abs(r - g) < 12 && kotlin.math.abs(g - b) < 12
      if (isSurface && kotlin.math.abs(c - prev) < 0x101010) {
        if (runStart < 0) runStart = y
      } else {
        if (runStart >= 0 && (y - runStart) > (bestEnd - bestStart)) {
          bestStart = runStart; bestEnd = y
        }
        runStart = -1
      }
      prev = c
    }
    if (runStart >= 0 && (yMax - runStart) > (bestEnd - bestStart)) {
      bestStart = runStart; bestEnd = yMax
    }
    return if (bestStart >= 0) bestStart to bestEnd else null
  }

  private fun render(name: String, items: List<ChatItem>, file: String, imeDp: Int) {
    val realImePx = (imeDp * 3f).toInt() // xxhdpi
    runCatching {
      val cls = Class.forName("chat.simplex.common.views.chat.ChatViewKt")
      for (field in arrayOf("keylineAttachCardHeightPx", "keylineAttachReservedBelowPx")) {
        cls.getDeclaredField(field).apply { isAccessible = true }.setInt(null, 0)
      }
    }

    runCatching {
      Class.forName("chat.simplex.common.platform.KeylineImeInsets_androidKt")
        .getMethod("setKeylineWindowImeBottomPx", Function1::class.java)
        .invoke(null, { _: View -> realImePx })
    }
    val contact = Contact.sampleData.copy(localDisplayName = name.substringBefore(' '), profile = LocalProfile.sampleData.copy(displayName = name, fullName = ""))
    check(contact.ready && contact.active)
    val chatInfo = ChatInfo.Direct(contact)
    val chat = Chat(remoteHostId = null, chatInfo = chatInfo, chatItems = items)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.enableEdgeToEdge()
    val modal = ModalData()
    val openSheet = mutableStateOf(false)
    val sheetStateHolder = mutableStateOf<ModalBottomSheetState?>(null)
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        val chatsCtx = remember { ChatModel.ChatsContext(secondaryContextFilter = null).also { it.chatItems.replaceAll(items) } }
        val composeState = remember { mutableStateOf(ComposeState(useLinkPreviews = false)) }
        val attachmentOption = remember { mutableStateOf<AttachmentOption?>(null) }
        // Same flags as ChatView (skipHalfExpanded = true). Start hidden and show() after
        // IME insets are applied, so anchors are measured with the keyboard in place.
        val sheet = rememberModalBottomSheetState(initialValue = ModalBottomSheetValue.Hidden, skipHalfExpanded = true)
        LaunchedEffect(openSheet.value) { if (openSheet.value) sheet.show() }
        SideEffect { sheetStateHolder.value = sheet }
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
    val d = act.resources.displayMetrics.density
    val navPx = (48 * d).toInt(); val statusPx = (24 * d).toInt(); val imePx = (imeDp * d).toInt()
    val insets = WindowInsetsCompat.Builder()
      .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
      .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
      .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (imeDp > 0) imePx else 0))
      .setVisible(WindowInsetsCompat.Type.ime(), imeDp > 0)
      .build()
    val content = act.findViewById<ViewGroup>(android.R.id.content)
    val composeRoot = content.getChildAt(0)
    ViewCompat.dispatchApplyWindowInsets(composeRoot, insets)
    repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    Thread.sleep(400)
    openSheet.value = true
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    Thread.sleep(800)
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val sheetNow = sheetStateHolder.value
    println("KL105 sheet current=${sheetNow?.currentValue} target=${sheetNow?.targetValue} visible=${sheetNow?.isVisible}")
    Assume.assumeTrue(out != null)
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    v.draw(Canvas(bmp))
    val h = v.height
    val kbTop = h - (if (imeDp > 0) imePx else navPx)
    val edit = findEdit(v)
    val loc = IntArray(2); edit?.getLocationInWindow(loc)
    val band = cardBand(bmp, kbTop)
    val cardH = band?.let { it.second - it.first } ?: -1
    val cardHdp = cardH / d
    val hookH = runCatching {
      Class.forName("chat.simplex.common.views.chat.ChatViewKt")
        .getDeclaredField("keylineAttachCardHeightPx")
        .apply { isAccessible = true }
        .getInt(null)
    }.getOrDefault(-1)
    val reservedPx = runCatching {
      Class.forName("chat.simplex.common.views.chat.ChatViewKt")
        .getDeclaredField("keylineAttachReservedBelowPx")
        .apply { isAccessible = true }
        .getInt(null)
    }.getOrDefault(-1)
    val metrics = "file=$file window h=$h px kbTop=$kbTop px editTop=${loc[1]} editH=${edit?.height} cardBand=${band?.first}-${band?.second} cardH=$cardH px (${"%.1f".format(cardHdp)} dp) hookH=$hookH px reservedBelow=$reservedPx px assertCompact=${System.getenv("KEYLINE_ATTACH_ASSERT_COMPACT")}\n"
    println("KL105 $metrics")
    File(out, "$file.metrics.txt").writeText(metrics)
    // After the fix, require a compact card (one row of actions), not a near-full-screen sheet.
    if (System.getenv("KEYLINE_ATTACH_ASSERT_COMPACT") == "1") {
      val hPx = if (hookH > 0) hookH else cardH
      check(hPx > 0) { "attachment card height was not measured" }
      check(hPx / d <= 220f) { "attachment card is too tall: ${hPx / d} dp (max 220 dp)" }
      check(reservedPx > (48 * d).toInt()) { "reserved space below the card is too small: $reservedPx px" }
    }
    if (imeDp > 0) drawKeyboard(Canvas(bmp), v.width, h, imePx, navPx, d)
    File(out, "$file.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
}
