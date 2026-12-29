package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.appFilesDir
import chat.simplex.common.platform.chatModel
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.chat.*
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.helpers.ModalManager
import chat.simplex.common.views.helpers.getLoadedImage
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 2.2.53: Starred messages shows each item with its sender and date; photos open in the image viewer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h1200dp-night-xxhdpi")
class KeylineStarredMediaTest {
  @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

  private lateinit var store: File
  private lateinit var chat: Chat
  private val db = mutableListOf<ChatItem>()
  private val jumps = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
  private val ts = Instant.fromEpochSeconds(1_764_000_000)
  private var savedTheme: ThemeManager.ActiveTheme? = null
  private var savedThemePreference: String? = null
  private var activeBackground = Color.Unspecified

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    savedTheme = CurrentColors.value
    savedThemePreference = ChatController.appPrefs.currentTheme.get()
    setTheme(DefaultTheme.DARK)
    store = File.createTempFile("kl-starred-media-", ".v1"); store.writeText("")
    KeylineStarred.resetForTest(store)
    ChatController.appPrefs.privacyMediaBlurRadius.set(0)
    val contact = Contact.sampleData.copy(
      localDisplayName = "Ava",
      profile = LocalProfile.sampleData.copy(displayName = "Ava", fullName = "", shortDescr = null)
    )
    chat = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact), chatItems = emptyList())
    KeylineStarredItems.dbFetchForTest = { _, p ->
      when (p) {
        is ChatPagination.Around -> db.filter { kotlin.math.abs(it.id - p.chatItemId) <= p.count }
        else -> db.toList()
      }
    }
    KeylineStarredNavigation.openForTest = { c, id -> jumps.add(c.id to id); true }
    ModalManager.closeAllModalsEverywhere()
    chatModel.openAroundItemId.value = null
    appFilesDir.mkdirs()
  }

  private fun setTheme(theme: DefaultTheme) {
    // SimpleXTheme uses the app's saved theme and ignores its darkTheme argument.
    ThemeManager.applyTheme(theme.themeName)
  }

  @After fun tearDown() {
    KeylineStarredItems.dbFetchForTest = null
    KeylineStarredNavigation.openForTest = null
    ModalManager.closeAllModalsEverywhere()
    ChatController.appPrefs.privacyMediaBlurRadius.set(0)
    chatModel.openAroundItemId.value = null
    ChatController.appPrefs.currentTheme.set(savedThemePreference)
    savedTheme?.let { CurrentColors.value = it }
  }

  private fun fixture(name: String): ByteArray =
    (javaClass.classLoader.getResourceAsStream("media-fixtures/" + name) ?: error("missing fixture " + name))
      .use { it.readBytes() }

  private fun attachment(
    name: String,
    bytes: ByteArray? = fixture("ava-trail.jpg"),
    displayName: String = name,
    status: CIFileStatus = CIFileStatus.RcvComplete,
  ): CIFile {
    val f = File(appFilesDir, name)
    if (bytes != null) f.writeBytes(bytes) else if (f.exists()) f.writeText("")
    if (bytes == null && f.exists()) {
      // Leave no stale fixture behind without touching anything but this test's own file.
      f.delete()
    }
    return CIFile.getSample(
      fileId = (name.hashCode().toLong() and 0x7fffffff),
      fileName = displayName,
      fileSize = bytes?.size?.toLong() ?: 10L,
      filePath = name,
      fileStatus = status
    )
  }

  private fun item(
    id: Long,
    mc: MsgContent,
    file: CIFile? = null,
    sent: Boolean = false,
    timed: CITimed? = null,
    deleted: CIDeleted? = null,
  ): ChatItem = ChatItem(
    chatDir = if (sent) CIDirection.DirectSnd() else CIDirection.DirectRcv(),
    meta = CIMeta.getSample(id, Instant.fromEpochSeconds(ts.epochSeconds + id), "",
      if (sent) CIStatus.SndSent(SndCIStatusProgress.Complete) else CIStatus.RcvRead(),
      itemTimed = timed, itemDeleted = deleted),
    content = if (sent) CIContent.SndMsgContent(mc) else CIContent.RcvMsgContent(mc),
    reactions = listOf(),
    file = file
  )

  private fun photo(id: Long = 101, name: String = "IMG_20261229_002659.jpg") =
    item(id, MsgContent.MCImage("", ""), attachment(name))

  private fun show(vararg list: ChatItem) {
    db.clear(); db.addAll(list)
    list.reversed().forEach { KeylineStarred.toggle(chat.id, it.id, KeylineStarred.previewOf(it)) }
    runBlocking { KeylineStarredItems.load(chat, KeylineStarred.entries(chat.id)) }
    rule.setContent {
      SimpleXTheme {
        val md = ModalData()
        CompositionLocalProvider(LocalAppBarHandler provides md.appBarHandler) {
          // The app's modal draws this background behind Starred messages.
          activeBackground = MaterialTheme.colors.background
          Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
            KeylineStarredMessagesView(chat)
          }
          if (ModalManager.fullscreen.modalCount.value > 0) ModalManager.fullscreen.showInView()
        }
      }
    }
    settle()
  }

  private fun settle() {
    repeat(8) {
      shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
      rule.waitForIdle()
      Thread.sleep(40)
    }
    rule.waitForIdle()
  }

  private fun row(id: Long) = rule.onNodeWithTag("kl-starred-" + id, useUnmergedTree = true)

  private fun assertInRow(id: Long, text: String) {
    rule.onNode(
      hasAnyAncestor(hasTestTag("kl-starred-" + id)) and hasText(text),
      useUnmergedTree = true
    ).assertExists()
  }

  private fun tap(id: Long) {
    // The whole SectionItemView row is the clickable parent.
    row(id).performScrollTo().performClick()
    settle()
  }

  private fun screenshot(name: String) {
    val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "build/keyline-screenshots").apply { mkdirs() }
    val v = rule.activity.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, name + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun all_starred_types_show_thumbnail_or_icon_sender_chat_and_date() {
    val p = photo(101).copy(chatDir = CIDirection.DirectSnd())
    val videoPreview = android.util.Base64.encodeToString(fixture("hike-clip-preview.jpg"), android.util.Base64.NO_WRAP)
    val v = item(102, MsgContent.MCVideo("", videoPreview, 2), attachment("starred-video.mp4", fixture("hike-clip.mp4")))
    val f = item(103, MsgContent.MCFile(""), attachment("starred-notes.pdf", "pdf".toByteArray()))
    val voice = item(104, MsgContent.MCVoice("", 4), attachment("starred-voice.m4a", "audio".toByteArray()))
    val t = item(105, MsgContent.MCText("Meet at six"))
    show(p, v, f, voice, t)

    assertInRow(101, "You · Ava")
    assertInRow(101, "Photo")
    assertInRow(102, "Video")
    assertInRow(103, "starred-notes.pdf")
    assertInRow(104, "Voice message · 00:04")
    assertInRow(105, "Meet at six")
    listOf(p, v, f, voice, t).forEach { ci ->
      assertInRow(ci.id, localDate(ci.meta.itemTs))
      if (ci.id != 101L) assertInRow(ci.id, "Ava")
    }
    rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-starred-thumb-101")) and hasContentDescription("Photo"),
      useUnmergedTree = true).assertCountEquals(1)
    rule.onAllNodes(hasAnyAncestor(hasTestTag("kl-starred-thumb-102")) and hasContentDescription("Video"),
      useUnmergedTree = true).assertCountEquals(1)
    rule.onNodeWithText("IMG_20261229_002659.jpg").assertDoesNotExist()

    // The existing scrolling container keeps the title below the app bar and status bar.
    val title = rule.onNodeWithText("Starred messages").getUnclippedBoundsInRoot()
    assertTrue("title top was " + title.top, title.top >= 40.dp)
    screenshot("starred-media-dark")
  }

  private fun contrast(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
  }

  private fun assertReadable(id: Long, text: String, expected: Color, bmp: Bitmap) {
    val node = rule.onNode(hasAnyAncestor(hasTestTag("kl-starred-" + id)) and hasText(text), useUnmergedTree = true)
    node.assertExists()
    val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
    node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
    assertEquals("color of " + text, expected.toArgb(), layouts.single().layoutInput.style.color.toArgb())

    val bounds = node.fetchSemanticsNode().boundsInWindow
    val left = bounds.left.toInt().coerceIn(0, bmp.width - 1)
    val top = bounds.top.toInt().coerceIn(0, bmp.height - 1)
    val right = kotlin.math.ceil(bounds.right).toInt().coerceIn(left + 1, bmp.width)
    val bottom = kotlin.math.ceil(bounds.bottom).toInt().coerceIn(top + 1, bmp.height)
    val bg = Color(bmp.getPixel(bmp.width - 2, top))
    assertEquals("background behind " + text, activeBackground.toArgb(), bg.toArgb())
    var pixels = 0
    var strongest = 1f
    for (y in top until bottom) for (x in left until right) {
      val c = Color(bmp.getPixel(x, y))
      if (c.toArgb() == expected.toArgb()) pixels++
      strongest = maxOf(strongest, contrast(c, bg))
    }
    val ratio = contrast(expected, bg)
    println("STARRED_CONTRAST theme=" + CurrentColors.value.base + " text=" + text +
      " color=" + Integer.toHexString(expected.toArgb()) +
      " background=" + Integer.toHexString(bg.toArgb()) + " ratio=" + ratio)
    assertTrue("rendered pixels missing for " + text, pixels > 0)
    assertTrue("contrast " + ratio + " for " + text, ratio >= 4.5f && strongest >= 4.5f)
  }

  @Test fun starred_rows_are_readable_in_dark_and_light_themes() {
    val p = photo(101).copy(chatDir = CIDirection.DirectSnd())
    val t = item(105, MsgContent.MCText("Meet at six"))
    val gone = item(106, MsgContent.MCImage("", ""), attachment("starred-theme-gone.jpg", null))
    setTheme(DefaultTheme.DARK)
    show(p, t, gone)

    for (theme in listOf(DefaultTheme.DARK, DefaultTheme.LIGHT)) {
      rule.runOnUiThread { setTheme(theme) }
      settle()
      assertEquals(theme, CurrentColors.value.base)
      val dark = theme == DefaultTheme.DARK
      val main = if (dark) Color(0xFFECF2FF) else Color.Black
      val secondary = if (dark) Color(0xFF9AA6C2) else MessagePreviewLight
      val v = rule.activity.window.decorView
      val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
      v.draw(android.graphics.Canvas(bmp))
      screenshot(if (dark) "starred-media-dark" else "starred-media-light")
      assertEquals(if (dark) 0xFF0B0E14.toInt() else 0xFFFFFFFF.toInt(), bmp.getPixel(bmp.width - 2, 0))
      assertReadable(101, "You · Ava", main, bmp)
      assertReadable(101, "Photo", main, bmp)
      assertReadable(105, "Ava", main, bmp)
      assertReadable(105, "Meet at six", main, bmp)
      for (ci in listOf(p, t, gone)) assertReadable(ci.id, localDate(ci.meta.itemTs), secondary, bmp)
      assertReadable(106, "Photo no longer on this phone.", secondary, bmp)
      bmp.recycle()
    }
  }

  @Test fun tapping_a_starred_photo_opens_the_existing_full_screen_viewer() {
    val p = photo()
    show(p)
    tap(p.id)
    assertEquals(1, ModalManager.fullscreen.openModalCount())
    rule.onNodeWithTag("kl-media-back").assertExists()
    assertTrue(jumps.isEmpty())
    rule.onNodeWithTag("kl-media-back").performClick()
    settle()
    assertEquals(0, ModalManager.fullscreen.openModalCount())
    rule.onNodeWithText("Starred messages").assertExists()
  }

  @Test fun forwarded_photo_is_read_from_its_stored_path_not_its_original_name() = runBlocking {
    val bytes = fixture("sam-sunset.jpg")
    // A different file with the original display name must never be shown in its place.
    attachment("starred-original-name.jpg", fixture("ava-trail.jpg"))
    val forwarded = attachment("starred-forwarded-copy.jpg", bytes, displayName = "starred-original-name.jpg")
    val loaded = getLoadedImage(forwarded)
    assertNotNull(loaded)
    assertArrayEquals(bytes, loaded!!.second)
  }

  @Test fun other_starred_items_jump_to_their_message_and_close_the_profile() {
    val v = item(102, MsgContent.MCVideo("", "", 2), attachment("starred-video.mp4", fixture("hike-clip.mp4")))
    val f = item(103, MsgContent.MCFile(""), attachment("starred-notes.pdf", "pdf".toByteArray()))
    val voice = item(104, MsgContent.MCVoice("", 4), attachment("starred-voice.m4a", "audio".toByteArray()))
    val t = item(105, MsgContent.MCText("Meet at six"))
    show(v, f, voice, t)
    for (ci in listOf(v, f, voice, t)) {
      ModalManager.end.showCustomModal { _ -> }
      tap(ci.id)
      assertEquals(0, ModalManager.end.openModalCount())
    }
    assertEquals(listOf(102L, 103L, 104L, 105L).map { chat.id to it }, jumps.toList())
    assertNull(chatModel.openAroundItemId.value)
  }

  @Test fun missing_or_unreadable_photo_shows_a_short_message_and_stays_here() {
    val gone = item(106, MsgContent.MCImage("", ""), attachment("starred-gone.jpg", null))
    val broken = item(107, MsgContent.MCImage("", ""), attachment("starred-broken.jpg", "not an image".toByteArray()))
    val later = photo(108, "starred-later.jpg")
    val deleted = item(109, MsgContent.MCText("private old text"), deleted = CIDeleted.Deleted(null))
    show(gone, broken, later, deleted)

    assertInRow(106, "Photo no longer on this phone.")
    tap(106)
    assertEquals(0, ModalManager.fullscreen.openModalCount())

    tap(107)
    assertInRow(107, "Can't open this photo.")
    assertEquals(0, ModalManager.fullscreen.openModalCount())

    // Removed after the list was drawn.
    File(appFilesDir, "starred-later.jpg").writeBytes(ByteArray(0))
    tap(108)
    assertInRow(108, "Photo no longer on this phone.")
    assertEquals(0, ModalManager.fullscreen.openModalCount())

    // Deleted messages do not reveal their old content.
    assertInRow(109, "Message deleted")
    rule.onNodeWithText("private old text").assertDoesNotExist()

    db.removeAll { it.id == 106L }
    tap(106)
    assertInRow(106, "Message no longer on this phone.")
    assertTrue(jumps.isEmpty())
  }

  @Test fun failed_jump_keeps_the_starred_screen_open() {
    val t = item(105, MsgContent.MCText("Meet at six"))
    show(t)
    KeylineStarredNavigation.openForTest = { _, _ -> false }
    ModalManager.end.showCustomModal { _ -> }
    tap(105)
    assertInRow(105, "Can't open this message. Try again.")
    assertEquals(1, ModalManager.end.openModalCount())
  }

  @Test fun database_refresh_replaces_a_stale_preview_and_keeps_old_stars() = runBlocking {
    val fresh = photo()
    val stale = fresh.copy(file = CIFile.getSample(
      fileId = fresh.file!!.fileId, fileName = fresh.file!!.fileName, fileSize = fresh.file!!.fileSize,
      filePath = null, fileStatus = CIFileStatus.RcvInvitation))
    // A star saved by an older version, with only the file name.
    store.writeText(chat.id + "\t101\tIMG_20261229_002659.jpg")
    KeylineStarred.resetForTest(store)
    val entries = KeylineStarred.entries(chat.id)
    assertEquals(listOf(StarredEntry(chat.id, 101, "IMG_20261229_002659.jpg")), entries)

    val found = KeylineStarredItems.loadFresh(entries, listOf(stale)) { listOf(fresh) }
    assertSame(fresh, found.getValue(101))
    assertEquals(KeylineStarredAction.ViewPhoto, KeylineStarredDisplay.action(found.getValue(101)))

    val offline = KeylineStarredItems.loadFresh(entries, listOf(fresh)) { emptyList() }
    assertSame(fresh, offline.getValue(101))
  }

  @Test fun view_once_media_is_never_revealed_and_downloads_jump_to_chat() = runBlocking {
    val once = item(110, MsgContent.MCImage("secret caption", ""),
      attachment("starred-once.jpg"), timed = CITimed(KeylineViewOnce.FALLBACK_TTL_SECONDS, null))
    assertNull(KeylineStarredDisplay.thumbnail(once))
    // A received view-once photo uses the chat's own locked label ("Opened"); never its caption or the file name.
    val oncePreview = KeylineStarredDisplay.row(chat, StarredEntry(chat.id, 110, ""), once).preview
    assertEquals(once.viewOnceLabel(), oncePreview)
    assertTrue(oncePreview, oncePreview in setOf("View once", "Opened"))
    assertFalse(oncePreview.contains("secret caption"))
    val onceSent = once.copy(chatDir = CIDirection.DirectSnd())
    assertEquals("View once · Sent", KeylineStarredDisplay.row(chat, StarredEntry(chat.id, 110, ""), onceSent).preview)
    assertEquals(KeylineStarredAction.OpenChat, KeylineStarredDisplay.action(once))

    val pending = item(111, MsgContent.MCImage("", ""),
      CIFile.getSample(fileId = 111, fileName = "later.jpg", fileSize = 10, filePath = null,
        fileStatus = CIFileStatus.RcvInvitation))
    assertEquals(KeylineStarredAction.OpenChat, KeylineStarredDisplay.action(pending))
    assertEquals("Not downloaded yet", KeylineStarredDisplay.row(chat, StarredEntry(chat.id, 111, ""), pending).notice)
  }

  @Test fun photos_sent_as_files_and_group_messages_are_shown_correctly() = runBlocking {
    val asFile = item(112, MsgContent.MCFile(""), attachment("starred-as-file.jpg"))
    assertEquals(KeylineStarredAction.ViewPhoto, KeylineStarredDisplay.action(asFile))
    val thumb = KeylineStarredDisplay.thumbnail(asFile)
    assertNotNull(thumb)
    assertFalse(thumb!!.asAndroidBitmap().isRecycled)
    val viewer = KeylineStarredDisplay.viewerItem(asFile)
    val provider = providerForGallery(listOf(viewer), viewer.id, chat) {}
    assertTrue(provider.getMedia(provider.initialIndex) is ProviderMedia.Image)

    val group = Chat(remoteHostId = null, chatInfo = ChatInfo.Group.sampleData, chatItems = emptyList())
    val member = GroupMember.sampleData
    val g = asFile.copy(chatDir = CIDirection.GroupRcv(member))
    val sender = KeylineStarredDisplay.sender(group, g)
    assertTrue(sender, sender.contains(group.chatInfo.displayName))

    val wrongChat = KeylineStarredItems.current(chat, StarredEntry("#999", 112, ""), asFile)
    assertEquals(KeylineStarredItems.Lookup.Gone, wrongChat)
  }
}
