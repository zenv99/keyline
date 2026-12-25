package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.ChatInfoLayout
import chat.simplex.common.views.chat.KeylineNotes
import chat.simplex.common.views.chat.KeylineStarred
import chat.simplex.common.views.chat.SendReceipts
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * KeyLine 2.2.40: the profile shows "Notes" with "Private on device" beside it, and the note typed right under it. COMPUTER render, not a phone.
 * Pictures go to the temp folder (keyline-2240-notes-renders); nothing here needs an environment variable.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h2400dp-night-xxhdpi")
class Keyline2240NotesProfileTest {
  private val picDir = File(System.getProperty("java.io.tmpdir"), "keyline-2240-notes-renders").apply { mkdirs() }
  private lateinit var notesFile: File

  @Before fun setUp() {
    androidAppContext = ApplicationProvider.getApplicationContext()
    notesFile = File.createTempFile("kl-notes-2240-", ".v1").apply { writeText("") }
    KeylineNotes.resetForTest(notesFile)
    val stars = File.createTempFile("kl-starred-2240-", ".v1").apply { writeText("") }
    KeylineStarred.resetForTest(stars)
  }

  private fun contact(name: String, id: Long) = Contact.sampleData.copy(
    contactId = id,
    localDisplayName = name,
    profile = LocalProfile.sampleData.copy(displayName = name, fullName = "", shortDescr = null)
  )

  private fun chat(name: String, id: Long) = Chat(remoteHostId = null, chatInfo = ChatInfo.Direct(contact(name, id)), chatItems = listOf())

  private inner class Screen(val act: ComponentActivity) {
    fun idle() = repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
    private fun views(): List<View> {
      val all = mutableListOf<View>()
      fun walk(v: View) { all += v; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
      walk(act.window.decorView)
      return all
    }
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    fun nodes(): List<SemanticsNode> {
      val root = views().filterIsInstance<ViewRootForTest>().first()
      val all = mutableListOf<SemanticsNode>()
      fun walk(n: SemanticsNode) { all += n; n.children.forEach { walk(it) } }
      walk(root.semanticsOwner.rootSemanticsNode)
      return all
    }
    fun texts(): List<String> = nodes().flatMap { n ->
      (n.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()) +
        (n.config.getOrNull(SemanticsProperties.EditableText)?.let { listOf(it.text) } ?: emptyList())
    }
    fun notesField(): SemanticsNode = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "kl-profile-notes" }
    fun fieldText(): String = notesField().config.getOrNull(SemanticsProperties.EditableText)?.text ?: ""
    fun type(text: String) {
      val set = notesField().config.getOrNull(SemanticsActions.SetText) ?: error("notes field has no SetText")
      assertTrue(set.action!!.invoke(AnnotatedString(text)))
      idle()
    }
    fun shot(name: String) {
      val v = act.window.decorView
      val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
      v.draw(android.graphics.Canvas(bmp))
      File(picDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    fun close() { act.finish() }
  }

  private fun open(chat: Chat): Screen {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    val contact = (chat.chatInfo as ChatInfo.Direct).contact
    val stats = ConnectionStats(
      connAgentVersion = 7,
      rcvQueuesInfo = listOf(RcvQueueInfo("smp://AAAA@relay-a.demo.invalid", QueueStatus.Active, null, false, SubscriptionStatus.Active)),
      sndQueuesInfo = listOf(SndQueueInfo("smp://BBBB@relay-b.demo.invalid", QueueStatus.Active, null)),
      ratchetSyncState = RatchetSyncState.Ok, ratchetSyncSupported = true, subStatus = SubscriptionStatus.Active
    )
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
          Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
            ChatInfoLayout(
              chat = chat, contact = contact, currentUser = User.sampleData,
              sendReceipts = remember { mutableStateOf(SendReceipts.Yes) }, setSendReceipts = {},
              chatItemTTL = remember { mutableStateOf(ChatItemTTL.fromSeconds(0)) }, setChatItemTTL = {},
              connStats = remember { mutableStateOf(stats) }, customUserProfile = null, localAlias = "", connectionCode = "123",
              developerTools = false, onLocalAliasChanged = {}, openPreferences = {}, deleteContact = {}, clearChat = {},
              switchContactAddress = {}, abortSwitchContactAddress = {}, syncContactConnection = {}, syncContactConnectionForce = {},
              verifyClicked = {}, close = {}, onSearchClicked = {}, deletingItems = remember { mutableStateOf(false) }
            )
          }
        }
      }
    }
    return Screen(act).also { it.idle() }
  }

  @Test fun heading_shown_and_old_footer_and_editor_gone() {
    val s = open(chat("Ava", 1))
    val t = s.texts()
    assertTrue("heading: $t", t.contains("Notes"))
    assertTrue("beside it: $t", t.contains("Private on device"))
    assertFalse(t.contains("Notes private on device"))
    assertFalse(t.any { it.contains("(Private") })
    assertFalse(t.contains("Private notes stay on this phone. They are never sent."))
    assertFalse(t.contains("Only you can see this. It is never sent."))
    assertEquals("", s.fieldText())
    assertFalse("empty box is blank, no placeholder", t.contains("Type here"))
    val cd = s.notesField().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(",")
    assertEquals("screen reader label", "Notes", cd)
    s.shot("2240-notes-dark-empty")
    s.close()
  }

  @Test fun heading_fits_or_wraps_at_320dp_with_large_text() {
    RuntimeEnvironment.setFontScale(1.3f)
    RuntimeEnvironment.setQualifiers("+w320dp-h2400dp")
    val s = open(chat("Ava", 1))
    val t = s.texts()
    assertTrue("heading: $t", t.contains("Notes"))
    assertTrue("beside it: $t", t.contains("Private on device"))
    val label = s.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "kl-profile-notes-private" }
    val field = s.notesField()
    assertTrue("label stays on screen", label.boundsInRoot.right <= s.act.window.decorView.width + 1)
    assertTrue("field is under the heading", field.boundsInRoot.top >= label.boundsInRoot.bottom - 1)
    s.shot("2240-notes-dark-320dp-large-text-empty")
    s.close()
  }

  @Test fun typing_in_place_saves_spaces_and_line_breaks() {
    val ava = chat("Ava", 1)
    val s = open(ava)
    s.type("Likes tea \n")
    assertEquals("Likes tea \n", KeylineNotes.get(ava.id))
    s.type("Likes tea \nCalls after 6 ")
    assertEquals("spaces and line break kept", "Likes tea \nCalls after 6 ", KeylineNotes.get(ava.id))
    s.close()
    // Leaving the screen and opening it again shows the saved note, spaces and line break included.
    val again = open(ava)
    assertEquals("Likes tea \nCalls after 6 ", again.fieldText())
    again.close()
    // Restart: the note is read back from the same file.
    KeylineNotes.resetForTest(notesFile)
    assertEquals("Likes tea \nCalls after 6 ", KeylineNotes.get(ava.id))
    val afterRestart = open(ava)
    assertEquals("Likes tea \nCalls after 6 ", afterRestart.fieldText())
    afterRestart.close()
  }

  @Test fun existing_note_appears_in_the_field() {
    val ava = chat("Ava", 1)
    KeylineNotes.set(ava.id, "Prefers morning calls")
    val s = open(ava)
    assertEquals("Prefers morning calls", s.fieldText())
    s.shot("2240-notes-dark-with-note")
    s.close()
  }

  @Test fun two_contacts_stay_separate() {
    val ava = chat("Ava", 1)
    val sam = chat("Sam", 2)
    assertNotEquals(ava.id, sam.id)
    val a = open(ava)
    a.type("Ava note")
    a.close()
    val b = open(sam)
    assertEquals("", b.fieldText())
    b.type("Sam note")
    b.close()
    assertEquals("Ava note", KeylineNotes.get(ava.id))
    assertEquals("Sam note", KeylineNotes.get(sam.id))
    val a2 = open(ava)
    assertEquals("Ava note", a2.fieldText())
    a2.close()
  }
}
