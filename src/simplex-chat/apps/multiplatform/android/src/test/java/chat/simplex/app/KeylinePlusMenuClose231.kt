package chat.simplex.app

import android.os.Looper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inputmethod.EditorInfo
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.*
import kotlinx.datetime.Clock
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.minutes
import java.io.File

/**
 * Plus menu close: with the plus menu open, tapping plus again or tapping the message box closes it.
 * SIMULATED (Robolectric). Touches are real MotionEvents sent to the compose view at screen positions.
 */
@OptIn(ExperimentalMaterialApi::class, InternalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylinePlusMenuClose231 {
  private val phase = System.getenv("KL231_PHASE") ?: "before"
  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    // Test JVM is x86_64 and the chat core is arm64 only: load a stand-in that answers markdown parsing.
    runCatching { System.load("/workspace/kl2241-plus/stub/libapp-lib.so") }.onFailure { println("KL231 stub load failed: $it") }
  }

  private val scenes = mutableListOf<Scene>()
  /** Close earlier scenes so their screens stop drawing frames while the next scene runs. */
  private fun disposeOldScenes() {
    for (o in scenes) { runCatching { o.recomposer.cancel() }; runCatching { o.ctl.pause().stop().destroy() } }
    scenes.clear()
  }
  @org.junit.After fun tearDown() { disposeOldScenes() }

  private val now = Clock.System.now()
  private fun rcv(id: Long, t: String, m: Int) = ChatItem.getSampleData(id, CIDirection.DirectRcv(), now - m.minutes, t).copy(content = CIContent.RcvMsgContent(MsgContent.MCText(t)))
  private val items get() = listOf(rcv(1, "Hi! Are we still on for the hike on Saturday?", 5), rcv(2, "Sounds good", 1))

  enum class Kind { DIRECT, GROUP, SECONDARY }

  inner class Scene(val kind: Kind, val imeDp: Int, val startText: String = "") {
    val ctl: org.robolectric.android.controller.ActivityController<ComponentActivity>
    val act: ComponentActivity
    lateinit var recomposer: androidx.compose.runtime.Recomposer
    val root: View
    val sheet = mutableStateOf<ModalBottomSheetState?>(null)
    val composeState: MutableState<ComposeState>
    val attachmentOption = mutableStateOf<AttachmentOption?>(null)
    val density: Float
    var backs = 0
    var sends = 0
    private var wasInProgress = false
    fun sampleSend() { val ip = composeState.value.inProgress; if (ip && !wasInProgress) sends++; wasInProgress = ip }

    init {
      runCatching {
        Class.forName("chat.simplex.common.platform.KeylineImeInsets_androidKt")
          .getMethod("setKeylineWindowImeBottomPx", Function1::class.java)
          .invoke(null, { _: View -> (imeDp * 3f).toInt() })
      }
      val chatInfo: ChatInfo = when (kind) {
        Kind.GROUP, Kind.SECONDARY -> ChatInfo.Group(GroupInfo.sampleData, null)
        else -> {
          val name = "Maya Lindqvist"
          val contact = Contact.sampleData.copy(localDisplayName = "Maya", profile = LocalProfile.sampleData.copy(displayName = name, fullName = ""))
          check(contact.ready && contact.active)
          ChatInfo.Direct(contact)
        }
      }
      val chat = Chat(remoteHostId = null, chatInfo = chatInfo, chatItems = items)
      disposeOldScenes()
      ctl = Robolectric.buildActivity(ComponentActivity::class.java).setup()
      act = ctl.get()
      scenes += this
      act.enableEdgeToEdge()
      // Robolectric gives each test a new main Looper, but Compose caches one UI dispatcher for the whole JVM.
      // From the second scene on, that cached dispatcher posts to a dead Looper, so scope.launch { sheet.show() }
      // never runs and the plus menu never opens. Give each scene its own dispatcher on its own Looper.
      val uiDispatcher = run {
        val ctor = androidx.compose.ui.platform.AndroidUiDispatcher::class.java.getDeclaredConstructor(android.view.Choreographer::class.java, android.os.Handler::class.java)
        ctor.isAccessible = true
        ctor.newInstance(android.view.Choreographer.getInstance(), android.os.Handler.createAsync(Looper.getMainLooper())) as androidx.compose.ui.platform.AndroidUiDispatcher
      }
      val effectContext = uiDispatcher + uiDispatcher.frameClock
      recomposer = androidx.compose.runtime.Recomposer(effectContext)
      kotlinx.coroutines.CoroutineScope(effectContext).launch { recomposer.runRecomposeAndApplyChanges() }
      val modal = ModalData()
      composeState = mutableStateOf(ComposeState(useLinkPreviews = false).let { if (startText.isEmpty()) it else it.copy(message = ComposeMessage(startText)) })
      act.setContent(recomposer) { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
          val secondary = if (kind == Kind.SECONDARY) SecondaryContextFilter.GroupChatScopeContext(GroupChatScopeInfo.MemberSupport(null)) else null
          val chatsCtx = remember { ChatModel.ChatsContext(secondaryContextFilter = secondary).also { it.chatItems.replaceAll(items) } }
          // Same flags and wiring as ChatView (skipHalfExpanded = true; plus calls show()).
          val st = rememberModalBottomSheetState(initialValue = ModalBottomSheetValue.Hidden, skipHalfExpanded = true)
          val scope = rememberCoroutineScope()
          SideEffect { sheet.value = st }
          val showCommandsMenu = remember { mutableStateOf(false) }
          ChatLayout(
            chatsCtx = chatsCtx, remoteHostId = remember { mutableStateOf(null) }, chat = remember { mutableStateOf(chat) },
            unreadCount = remember { mutableStateOf(0) }, composeState = composeState,
            composeView = { fr -> ComposeView(null, ChatModel, chatsCtx, chat, composeState, showCommandsMenu, attachmentOption, showChooseAttachment = {
              if (phase == "before") scope.launch { st.show() }
              else if (barTapClosed()) setBarTapClosed(false)
              else scope.launch { if (st.targetValue != ModalBottomSheetValue.Hidden) st.hide() else st.show() }
            }, focusRequester = fr) },
            scrollToItemId = remember { mutableStateOf(null) }, attachmentOption = attachmentOption, attachmentBottomSheetState = st,
            remember { mutableStateOf("") }, useLinkPreviews = false, linkMode = SimplexLinkMode.DESCRIPTION,
            selectedChatItems = remember { mutableStateOf(null) }, back = { backs++ }, info = {}, showReports = {}, showSupportChats = {},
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
      density = act.resources.displayMetrics.density
      settle(30)
      val navPx = (48 * density).toInt(); val statusPx = (24 * density).toInt(); val imePx = (imeDp * density).toInt()
      val insets = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (imeDp > 0) imePx else 0))
        .setVisible(WindowInsetsCompat.Type.ime(), imeDp > 0)
        .build()
      val content = act.findViewById<ViewGroup>(android.R.id.content)
      root = content.getChildAt(0)
      ViewCompat.dispatchApplyWindowInsets(root, insets)
      settle(10)
      Thread.sleep(300)
      settle(10)
      // The bottom and keyboard insets stay pending until a touch makes the screen lay out again:
      // the bar sits at its old place until the first touch, then jumps up. Lay it out before any tap.
      forcePendingLayout()
    }

    fun barAboveInsets(): Boolean {
      val inset = maxOf(48 * density, imeDp * density)
      val b = runCatching { plus().bottom }.getOrDefault(Float.MAX_VALUE)
      return b <= root.height - inset + 1f
    }

    /** Lay out the pending insets: re-dispatch them, request layout, then one harmless touch on an empty part of the message list. */
    fun forcePendingLayout() {
      var tries = 0
      while (!barAboveInsets() && tries < 6) {
        val navPx = (48 * density).toInt(); val statusPx = (24 * density).toInt(); val imePx = (imeDp * density).toInt()
        val insets = WindowInsetsCompat.Builder()
          .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusPx, 0, 0))
          .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
          .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (imeDp > 0) imePx else 0))
          .setVisible(WindowInsetsCompat.Type.ime(), imeDp > 0)
          .build()
        ViewCompat.dispatchApplyWindowInsets(root, insets)
        root.requestLayout()
        settle(6)
        if (!barAboveInsets()) {
          val x = root.width / 2f; val y = root.height * 0.35f
          clock = android.os.SystemClock.uptimeMillis()
          val down = clock
          ev(MotionEvent.ACTION_DOWN, x, y, down, clock)
          settle(2)
          clock += 60
          ev(MotionEvent.ACTION_UP, x, y, down, clock)
          settleLong()
        }
        tries++
      }
      waitForStableBar()
      println("KL231 layout forced kind=$kind ime=$imeDp tries=$tries plus=${runCatching { plus() }} aboveInsets=${barAboveInsets()} rootH=${root.height} touch[$touchLog]")
      check(barAboveInsets()) { "$kind ime=$imeDp: the message bar is not above the bottom inset: plus=${runCatching { plus() }} rootH=${root.height}" }
      touchLog = ""
    }

    /** Settle until the plus button bounds are the same on several checks in a row. */
    fun waitForStableBar() {
      var last = runCatching { plus() }.getOrNull()
      var same = 0
      var rounds = 0
      while (same < 4 && rounds < 40) {
        settle(4)
        Thread.sleep(100)
        settle(4)
        val now = runCatching { plus() }.getOrNull()
        if (now != null && now == last) same++ else same = 0
        last = now
        rounds++
      }
      println("KL231 bar stable kind=$kind ime=$imeDp rounds=$rounds plus=$last")
    }

    fun settle(n: Int = 12) = repeat(n) {
      sampleSend(); Snapshot.sendApplyNotifications()
      val t0 = System.nanoTime()
      shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
      if (System.nanoTime() - t0 > 20_000_000_000L) error("$kind ime=$imeDp: the screen kept redrawing for over 20 s while settling")
    }
    fun settleLong() { settle(16); Thread.sleep(500); settle(16) }

    fun nodes(): List<SemanticsNode> = mutableListOf<SemanticsNode>().also { walk(viewRoot().semanticsOwner.rootSemanticsNode, it) }
    fun viewRoot(): ViewRootForTest {
      val all = mutableListOf<View>()
      fun w(v: View) { all += v; if (v is ViewGroup) for (i in 0 until v.childCount) w(v.getChildAt(i)) }
      w(act.window.decorView)
      return all.filterIsInstance<ViewRootForTest>().first()
    }
    private fun walk(n: SemanticsNode, acc: MutableList<SemanticsNode>) { acc.add(n); n.children.forEach { walk(it, acc) } }
    fun byTag(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
    fun byTextPrefix(t: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { x -> x.text.startsWith(t) } == true }
    fun byText(t: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { x -> x.text == t } == true }
    fun texts(): List<String> = nodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList() }
    fun byDesc(d: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(d) == true }

    fun plus(): Rect = byTag("kl-compose-attach")!!.boundsInRoot
    fun edit(): EditText? = findEdit(act.window.decorView)
    private fun findEdit(v: View): EditText? = when (v) {
      is EditText -> v
      is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findEdit(v.getChildAt(it)) }
      else -> null
    }
    fun editBounds(): Rect {
      val e = edit()!!; val l = IntArray(2); e.getLocationInWindow(l)
      val r = IntArray(2); root.getLocationInWindow(r)
      return Rect((l[0] - r[0]).toFloat(), (l[1] - r[1]).toFloat(), (l[0] - r[0] + e.width).toFloat(), (l[1] - r[1] + e.height).toFloat())
    }

    val open: Boolean get() = sheet.value!!.targetValue != ModalBottomSheetValue.Hidden
    val shown: Boolean get() = sheet.value!!.isVisible

    var clock = android.os.SystemClock.uptimeMillis()
    var touchLog = ""
    fun ev(action: Int, x: Float, y: Float, down: Long, t: Long) {
      val e = MotionEvent.obtain(down, t, action, x, y, 0)
      val h1 = (viewRoot() as View).dispatchTouchEvent(e)
      // Diagnostic: if the compose view did not take it, try the window like the gallery swipe test does.
      val h2 = if (!h1) act.window.decorView.dispatchTouchEvent(e) else false
      touchLog += " a$action(${x.toInt()},${y.toInt()}|ev=${e.x.toInt()},${e.y.toInt()} raw=${e.rawX.toInt()},${e.rawY.toInt()})=$h1/$h2"
      e.recycle()
    }
    fun anchors(): String = runCatching {
      val st = sheet.value!!
      val ads = st.javaClass.getMethod("getAnchoredDraggableState\$material_release").invoke(st)
      val an = ads.javaClass.getMethod("getAnchors").invoke(ads)
      val off = ads.javaClass.getMethod("getOffset").invoke(ads)
      "$an offset=$off"
    }.getOrElse { "anchors? $it" }
    fun diag(): String {
      val p = byTag("kl-compose-attach")
      val click = p?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)
      return "touch[$touchLog] anchors=${anchors()} plusClick=${click != null} recomposer=${recomposer.currentState}"
    }
    /** Real tap: down, short hold, up. */
    fun tap(x: Float, y: Float, holdMs: Long = 60) {
      clock += 400
      val down = clock
      ev(MotionEvent.ACTION_DOWN, x, y, down, clock)
      settle(2)
      clock += holdMs
      ev(MotionEvent.ACTION_UP, x, y, down, clock)
      settleLong()
    }
    fun tap(r: Rect) = tap(r.center.x, r.center.y)
    fun tapPlus() {
      waitForStableBar()
      val q = plus()
      tap(q)
      val after = plus()
      println("KL231 tapPlus at ${q.center} before=$q after=$after touch[$touchLog]")
      check(after.contains(q.center)) { "$kind ime=$imeDp: plus moved during the tap: tapped ${q.center}, plus now $after" }
    }
    fun tapBox() {
      waitForStableBar()
      val b = editBounds()
      val x = b.left + 20 * density
      tap(x, b.center.y)
      val after = editBounds()
      check(after.contains(androidx.compose.ui.geometry.Offset(x, b.center.y))) { "$kind ime=$imeDp: message box moved during the tap: box now $after" }
    }

    fun openMenu() {
      tapPlus()
      val tapOpened = open
      if (!tapOpened) {
        println("KL231 openMenu failed kind=$kind ime=$imeDp root=${root.javaClass.name} viewRoot=${(viewRoot() as View).javaClass.name} plus=${runCatching { plus() }} sheet=${sheet.value?.currentValue}/${sheet.value?.targetValue} ${diag()} texts=${texts()}")
        // Diagnostic: does the plus button's own click action open the menu?
        val p = byTag("kl-compose-attach")
        val ok = runCatching { p!!.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!.invoke() }.getOrElse { "err $it" }
        settleLong()
        println("KL231 after semantic click on plus: invoked=$ok sheet=${sheet.value?.currentValue}/${sheet.value?.targetValue} ${anchors()}")
        picture("after-semantic-click")
        if (!open) {
          kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(3000) { sheet.value!!.show() } }
          settleLong()
          println("KL231 after direct show(): sheet=${sheet.value?.currentValue}/${sheet.value?.targetValue} ${anchors()}")
          picture("after-direct-show")
        }
        probeOtherWays()
        picture("open-failed")
      }
      check(tapOpened) { "$kind ime=$imeDp: tapping plus did not open the menu" }
      waitForSheetOnScreen()
    }

    /** The sheet state turns Expanded before the card has slid into view; wait until the card is on screen and still. */
    fun waitForSheetOnScreen() {
      var last: Float? = null
      var same = 0
      var rounds = 0
      while (rounds < 40) {
        settle(4)
        Thread.sleep(50)
        refreshSemantics()
        val top = cardTop()
        val onScreen = top != null && top < root.height && sheet.value!!.currentValue == sheet.value!!.targetValue
        if (onScreen && top == last) same++ else same = 0
        last = top
        if (same >= 2) break
        rounds++
      }
      println("KL231 sheet settled kind=$kind ime=$imeDp rounds=$rounds cardTop=${cardTop()} sheet=${sheetBounds()}")
    }

    /** Diagnostic only: a tap sent through the window like the gallery swipe test. */
    fun probeOtherWays() {
      val up = android.os.SystemClock.uptimeMillis()
      val p = plus()
      touchLog = ""
      clock = up + 1000
      val down = clock
      for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        if (a == MotionEvent.ACTION_UP) clock += 60
        val e = MotionEvent.obtain(down, clock, a, p.center.x, p.center.y, 0)
        val h = act.window.decorView.dispatchTouchEvent(e)
        touchLog += " a$a=$h"
        e.recycle()
        settle(2)
      }
      settleLong()
      println("KL231 probe decorView tap on plus: uptime=$up touch[$touchLog] sheet=${sheet.value?.currentValue}/${sheet.value?.targetValue} ${anchors()} cardTop=${cardTop()}")
      picture("after-decorview-tap")
    }

    /** Drawing the window makes Compose update the semantics bounds, which otherwise lag behind the slide-in. */
    fun refreshSemantics() {
      val v = act.window.decorView
      v.draw(Canvas(Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)))
      settle(2)
    }

    fun sheetBounds(): Rect? = byTag("kl-attach-sheet")?.boundsInRoot
    fun cardTop(): Float? = byText("Image")?.boundsInRoot?.top

    fun back() {
      act.onBackPressedDispatcher.onBackPressed()
      settleLong()
    }
    fun dump(label: String) {
      println("KL231 $label kind=$kind ime=$imeDp open=$open shown=$shown current=${sheet.value!!.currentValue} plus=${plus()} box=${editBounds()} sheet=${sheetBounds()} cardTop=${cardTop()} reserved=${reserved()} focused=${edit()?.isFocused}")
    }
    fun picture(name: String) {
      val dir = File("/workspace/kl2241-plus/pics/$phase").apply { mkdirs() }
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
      v.draw(Canvas(bmp))
      File(dir, "$name-$kind-ime$imeDp.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    fun typeText(t: String) {
      val e = edit()!!
      e.requestFocus()
      e.setText(t)
      e.setSelection(t.length)
      settleLong()
    }
    fun imeSend() {
      edit()!!.onEditorAction(EditorInfo.IME_ACTION_SEND)
      settleLong()
    }
    fun rightButton(): Pair<Float, Float> { waitForStableBar(); val b = editBounds(); return Pair(root.width - 28 * density, b.center.y) }
    fun state(label: String) {
      val cs = composeState.value
      println("KL231 $label kind=$kind ime=$imeDp open=$open text='${cs.message.text}' editText='${edit()?.text}' inProgress=${cs.inProgress} preview=${cs.preview::class.simpleName} focused=${edit()?.isFocused} enabled=${edit()?.isEnabled}")
    }
    /** Average brightness (0-255) of a small spot in the message box area of the bottom bar. */
    fun barBrightness(): Int {
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
      v.draw(Canvas(bmp))
      val b = editBounds()
      val cx = b.center.x.toInt(); val cy = b.center.y.toInt()
      var sum = 0L; var n = 0
      for (x in cx - 6..cx + 6) for (y in cy - 6..cy + 6) {
        if (x < 0 || y < 0 || x >= bmp.width || y >= bmp.height) continue
        val c = bmp.getPixel(x, y)
        sum += ((c shr 16) and 0xff) + ((c shr 8) and 0xff) + (c and 0xff); n += 3
      }
      return if (n == 0) -1 else (sum / n).toInt()
    }
    fun barTapClosed(): Boolean = runCatching {
      Class.forName("chat.simplex.common.views.chat.ChatViewKt").getDeclaredField("keylineAttachBarTapClosed").apply { isAccessible = true }.getBoolean(null)
    }.getOrDefault(false)
    fun setBarTapClosed(v: Boolean) { runCatching {
      Class.forName("chat.simplex.common.views.chat.ChatViewKt").getDeclaredField("keylineAttachBarTapClosed").apply { isAccessible = true }.setBoolean(null, v)
    } }
    fun reserved(): Int = runCatching {
      Class.forName("chat.simplex.common.views.chat.ChatViewKt").getDeclaredField("keylineAttachReservedBelowPx").apply { isAccessible = true }.getInt(null)
    }.getOrDefault(-1)
  }

  /** Every activity this screen started since the last check. */
  private fun startedActivities(s: Scene): List<String> {
    val out = mutableListOf<String>()
    while (true) {
      val i = shadowOf(s.act).nextStartedActivity ?: break
      out += "${i.action} ${i.component?.className ?: ""} ${i.type ?: ""}"
    }
    return out
  }

  private val kinds = listOf(Kind.DIRECT, Kind.GROUP, Kind.SECONDARY)
  private val imes = listOf(0, 320)

  @Test fun cause_probe_plus_and_box_lie_under_the_sheet() {
    val s = Scene(Kind.DIRECT, 0)
    s.openMenu()
    s.dump("probe-open")
    val sheet = s.sheetBounds()
    val p = s.plus()
    val b = s.editBounds()
    println("KL231 probe sheet=$sheet plus=$p box=$b plusInsideSheet=${sheet?.contains(p.center)} boxInsideSheet=${sheet?.contains(b.center)}")
  }

  @Test fun plus_again_closes() {
    for (k in kinds) for (ime in imes) {
      val s = Scene(k, ime)
      s.openMenu(); s.dump("open")
      s.picture("menu-open")
    s.tapPlus(); s.dump("plus-again")
    s.picture("closed-by-plus")
      if (phase == "before") assertTrue("$k ime=$ime BEFORE: tapping plus again leaves the menu open (bug)", s.open)
      else assertFalse("$k ime=$ime: tapping plus again should close the menu", s.open)
      s.settleLong()
      if (phase != "before") assertFalse("$k ime=$ime: menu should stay closed after tapping plus again", s.shown)
    }
  }

  @Test fun tap_message_box_closes_and_focuses() {
    for (k in kinds) for (ime in imes) {
      val s = Scene(k, ime)
      s.edit()!!.clearFocus()
      s.settle()
      s.openMenu(); s.dump("open")
      s.tapBox(); s.dump("box")
      s.picture("closed-by-message-box")
      if (phase == "before") assertTrue("$k ime=$ime BEFORE: tapping the message box leaves the menu open (bug)", s.open)
      else assertFalse("$k ime=$ime: tapping the message box should close the menu", s.open)
      if (phase != "before") assertTrue("$k ime=$ime: tapping the message box should focus it", s.edit()!!.isFocused)
      if (phase != "before") {
        val e = s.edit()!!
        s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_H))
        s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_H))
        s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_I))
        s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_I))
        s.settleLong()
        println("KL231 typed-after-box-tap kind=$k ime=$ime editText='${e.text}' state='${s.composeState.value.message.text}' open=${s.open}")
        assertEquals("$k ime=$ime: typing after tapping the message box works", "hi", e.text.toString())
        assertFalse("$k ime=$ime: menu stays closed while typing", s.open)
      }
    }
  }

  @Test fun plus_opens_when_closed_and_fast_taps_toggle() {
    val s = Scene(Kind.DIRECT, 0)
    s.tapPlus()
    assertTrue("plus opens the menu when closed", s.open)
    s.tapPlus()
    if (phase != "before") assertFalse("second tap closes", s.open) else println("KL231 fast second tap open=${s.open}")
    s.tapPlus()
    if (phase != "before") assertTrue("third tap opens again", s.open)
    // Quick repeated taps, about 120 ms apart in event time. Between taps the main thread runs what is
    // pending (the menu close/open coroutine), as a phone does before the next finger-down arrives.
    var down = android.os.SystemClock.uptimeMillis()
    s.waitForStableBar()
    val p = s.plus()
    fun quick() {
      down += 120
      val d = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, p.center.x, p.center.y, 0); (s.viewRoot() as View).dispatchTouchEvent(d); d.recycle()
      s.settle(1)
      val u = MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, p.center.x, p.center.y, 0); (s.viewRoot() as View).dispatchTouchEvent(u); u.recycle()
      down += 40
      s.settle(3)
    }
    var expectOpen = true
    for (n in 1..4) {
      quick()
      expectOpen = !expectOpen
      println("KL231 quick-$n open=${s.open} current=${s.sheet.value!!.currentValue} flag=${s.barTapClosed()} expectOpen=$expectOpen")
      if (phase != "before") assertEquals("quick tap $n on plus toggles the menu once", expectOpen, s.open)
    }
    s.settleLong()
    s.dump("after-four-quick-taps")
    if (phase != "before") {
      // Four quick taps on the open menu: closed, open, closed, open.
      assertTrue("menu is open after four quick taps", s.open)
      assertTrue("menu is open after four quick taps (shown)", s.shown)
      quick()
      s.settleLong()
      s.refreshSemantics()
      s.dump("after-five-quick-taps")
      println("KL231 quick-5 open=${s.open} shown=${s.shown} current=${s.sheet.value!!.currentValue}")
      assertFalse("fifth quick tap closes the menu", s.open)
      assertFalse("fifth quick tap closes the menu (shown)", s.shown)
    }
  }

  @Test fun options_outside_and_back_still_close() {
    for (label in listOf("Camera", "Image", "Video", "File")) {
      val s = Scene(Kind.DIRECT, 0)
      s.openMenu()
      val n = s.byText(label) ?: error("no $label option")
      println("KL231 option-$label bounds=${n.boundsInRoot} startedBefore=${startedActivities(s)}")
      s.tap(n.boundsInRoot)
      s.dump("option-$label")
      assertFalse("$label should close the menu", s.open)
      // The option is used up at once by the compose bar (ComposeView.android.kt sets it back to null after it
      // launches), so the proof that the option was picked is the screen it launches.
      val started = startedActivities(s)
      println("KL231 option-$label launched=$started")
      assertTrue("$label should pick its option and launch it, launched=$started", started.isNotEmpty())
      val want = when (label) {
        "Camera" -> listOf("IMAGE_CAPTURE", "REQUEST_PERMISSIONS")
        "Image" -> listOf("action.PICK  image/", "PICK_IMAGES", "GET_CONTENT", "OPEN_DOCUMENT", "photopicker")
        "Video" -> listOf("action.PICK  video/", "PICK_IMAGES", "GET_CONTENT", "OPEN_DOCUMENT", "photopicker")
        else -> listOf("GET_CONTENT", "OPEN_DOCUMENT", "action.PICK")
      }
      assertTrue("$label launched the wrong screen: $started", started.any { a -> want.any { w -> a.contains(w, ignoreCase = true) } })
    }
    run {
      val s = Scene(Kind.DIRECT, 0)
      s.openMenu()
      s.tap(s.root.width / 2f, s.root.height * 0.25f)
      s.dump("outside")
      assertFalse("tapping outside the card closes the menu", s.open)
    }
    run {
      val s = Scene(Kind.DIRECT, 0)
      s.openMenu()
      s.back()
      s.dump("back")
      println("KL231 back: open=${s.open} shown=${s.shown} backs=${s.backs}")
      // The menu sheet has no back handler of its own, so back goes to the chat screen, as on the unchanged app.
      assertEquals("back with the menu open goes back from the chat once, as before", 1, s.backs)
      assertTrue("back with the menu open leaves the menu as it was (open), as before", s.open)
    }
  }

  @Test fun send_button_with_menu_open() {
    for (ime in imes) {
      val s = Scene(Kind.DIRECT, ime)
      s.openMenu()
      s.typeText("hello")
      s.state("typed-with-menu-open")
      s.picture("send-ready-menu-open")
      val typed = s.composeState.value.message.text
      val rb = s.rightButton()
      // baseline: same tap with the menu closed
      s.sends = 0
      s.tap(rb.first, rb.second)
      s.state("send-tap-with-menu-open")
      println("KL231 send-button ime=$ime sends=${s.sends}")
      println("KL231 send-button ime=$ime typed='$typed' openAfter=${s.open} textAfter='${s.composeState.value.message.text}' inProgress=${s.composeState.value.inProgress}")
      s.picture("after-send-with-menu-open")
      if (phase != "before") {
        assertEquals("text was typed while the menu was open", "hello", typed)
        assertEquals("send button sends exactly once", 1, s.sends)
        assertFalse("menu closes after send", s.open)
      }
    }
  }

  @Test fun send_button_baseline_menu_closed() {
    val s = Scene(Kind.DIRECT, 0)
    s.typeText("hello")
    s.state("typed-menu-closed")
    val rb = s.rightButton()
    s.sends = 0
    s.tap(rb.first, rb.second)
    s.state("send-tap-menu-closed")
    println("KL231 send-button baseline sends=${s.sends}")
  }

  @Test fun keyboard_send_with_menu_open() {
    for (ime in imes) {
      val s = Scene(Kind.DIRECT, ime)
      s.openMenu()
      s.typeText("hello")
      s.state("typed-with-menu-open")
      s.sends = 0
      s.imeSend()
      s.state("ime-send-with-menu-open")
      println("KL231 ime-send ime=$ime sends=${s.sends}")
      if (phase != "before") {
        assertEquals("keyboard send sends exactly once", 1, s.sends)
        assertFalse("menu closes after keyboard send", s.open)
      }
    }
    val b = Scene(Kind.DIRECT, 0)
    b.typeText("hello")
    b.sends = 0
    b.imeSend()
    b.state("ime-send-menu-closed-baseline")
    println("KL231 ime-send baseline sends=${b.sends}")
  }

  @Test fun typing_while_menu_open() {
    val s = Scene(Kind.DIRECT, 320)
    s.openMenu()
    s.state("open-before-typing")
    s.typeText("abc")
    s.state("after-typing")
    // real key events into the focused box
    val e = s.edit()!!
    e.requestFocus()
    s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_D))
    s.act.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_D))
    s.settleLong()
    s.state("after-key-d")
  }

  @Test fun hold_to_record_with_menu_open() {
    for (ime in imes) {
      val s = Scene(Kind.DIRECT, ime)
      s.openMenu()
      val rb = s.rightButton()
      // short tap on the mic: should reach it (hint), never start a recording
      s.tap(rb.first, rb.second)
      s.state("mic-tap-with-menu-open")
      s.picture("mic-tap")
      val hint = s.texts().any { it.contains("Hold to record") }
      println("KL231 mic-tap ime=$ime hintShown=$hint open=${s.open} texts=${s.texts()}")
      if (phase != "before") {
        assertFalse("mic tap does not start recording", s.composeState.value.preview is ComposePreview.VoicePreview)
        assertFalse("menu closes on mic tap", s.open)
      }
    }
    // hold on the mic with the menu open
    val s = Scene(Kind.DIRECT, 0)
    s.openMenu()
    val rb = s.rightButton()
    s.clock += 400
    val down = s.clock
    s.ev(MotionEvent.ACTION_DOWN, rb.first, rb.second, down, down)
    repeat(12) { s.clock += 50; s.ev(MotionEvent.ACTION_MOVE, rb.first, rb.second, down, s.clock); s.settle(1) }
    s.state("mic-held-with-menu-open")
    s.clock += 50
    s.ev(MotionEvent.ACTION_UP, rb.first, rb.second, down, s.clock)
    s.settleLong()
    s.state("mic-released")
    println("KL231 mic-hold open=${s.open} preview=${s.composeState.value.preview}")
  }

  @Test fun card_position_unchanged_keyboard_open_and_closed() {
    // Positions measured on the unchanged 2.2.40 layout (slot 8 before, logs/xml-befored), same for DIRECT, GROUP, SECONDARY.
    for (k in kinds) for (ime in imes) {
      val s = Scene(k, ime)
      val closedPlus = s.plus()
      val closedBox = s.editBounds()
      val closedMsg = s.byTextPrefix("Sounds good")?.boundsInRoot
      val expPlusTop = if (ime == 0) 2379f else 1563f
      println("KL231 closed-bar kind=$k ime=$ime plus=$closedPlus box=$closedBox msg=$closedMsg reserved=${s.reserved()}")
      assertEquals("$k ime=$ime: message bar stays where it was with the menu closed", expPlusTop, closedPlus.top, 1f)
      val expMsgTop = if (ime == 0) 2184f else 1368f
      assertNotNull("$k ime=$ime: last message found", closedMsg)
      assertEquals("$k ime=$ime: message list stays where it was with the menu closed", expMsgTop, closedMsg!!.top, 1f)
      assertEquals("$k ime=$ime: space kept below the card stays as it was (menu closed)", if (ime == 0) 384 else 1200, s.reserved())
      s.openMenu()
      s.refreshSemantics()
      s.dump("position")
      val sheet = s.sheetBounds()!!
      val reserved = s.reserved()
      assertTrue("reserved space measured", reserved > 0)
      val expTop = if (ime == 0) 1871f else 1055f
      val expBottom = if (ime == 0) 2289f else 1473f
      val expCard = if (ime == 0) 1961f else 1145f
      println("KL231 position kind=$k ime=$ime sheet=$sheet reserved=$reserved cardTop=${s.cardTop()} plus=${s.plus()} closedMsg=$closedMsg")
      assertEquals("$k ime=$ime: menu top stays where it was", expTop, sheet.top, 1f)
      assertEquals("$k ime=$ime: menu bottom stays where it was", expBottom, sheet.bottom, 1f)
      assertEquals("$k ime=$ime: card stays where it was", expCard, s.cardTop()!!, 1f)
      assertEquals("$k ime=$ime: space kept below the card stays as it was", if (ime == 0) 384 else 1200, reserved)
      assertEquals("$k ime=$ime: message bar stays where it was with the menu open", expPlusTop, s.plus().top, 1f)
      s.picture("menu-open")
      val dimOpen = s.barBrightness()
      s.tap(s.root.width / 2f, s.root.height * 0.25f)
      val dimClosed = s.barBrightness()
      s.picture("menu-closed")
      val msgAfter = s.byTextPrefix("Sounds good")?.boundsInRoot
      println("KL231 dim kind=$k ime=$ime barBrightness menuOpen=$dimOpen menuClosed=$dimClosed plusAfterClose=${s.plus()} msgAfterClose=$msgAfter")
      assertEquals("$k ime=$ime: message bar stays where it was after the menu closes", expPlusTop, s.plus().top, 1f)
    }
  }
}
