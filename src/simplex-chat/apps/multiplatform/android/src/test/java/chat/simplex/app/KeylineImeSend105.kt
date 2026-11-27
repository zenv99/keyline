package chat.simplex.app

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.platform.PlatformTextField
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.chat.ComposeMessage
import chat.simplex.common.views.chat.ComposeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 1.0.5: the keyboard Send action (Secure Keyboard's big button and its dictation-send
 * face) posts the chat message; the enter key still inserts a newline.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineImeSend105 {
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun findEdit(v: View): EditText? = when (v) {
    is EditText -> v
    is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findEdit(v.getChildAt(it)) }
    else -> null
  }

  private data class Harness(
    val edit: EditText,
    val sent: () -> Int,
    val composeClicks: () -> Int,
    val setText: (String) -> Unit,
  )

  private fun idle() {
    repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
  }

  private fun open(
    initial: String = "hello",
    sendMsgEnabled: Boolean = true,
    sendMsgButtonDisabled: Boolean = false,
  ): Harness {
    val sent = intArrayOf(0)
    val composeClicks = intArrayOf(0)
    val composeState = mutableStateOf(ComposeState(message = ComposeMessage(initial), useLinkPreviews = false))
    val textStyle = mutableStateOf(TextStyle(fontSize = 18.sp))
    val showDelete = mutableStateOf(false)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent {
      SimpleXTheme(darkTheme = true) {
        Row(Modifier.fillMaxWidth()) {
          Box(Modifier.weight(1f)) {
            PlatformTextField(
              composeState = composeState,
              sendMsgEnabled = sendMsgEnabled,
              disabledText = null,
              sendMsgButtonDisabled = sendMsgButtonDisabled,
              textStyle = textStyle,
              showDeleteTextButton = showDelete,
              placeholder = "Message",
              showVoiceButton = false,
              onMessageChange = { composeState.value = composeState.value.copy(message = it) },
              onUpArrow = {},
              onFilesPasted = {},
              focusRequester = null as FocusRequester?,
              onDone = { sent[0] += 1 },
            )
          }
          // The in-app Compose send control. IME Send must not also click this.
          Button(onClick = { composeClicks[0] += 1 }) { Text("Send") }
        }
      }
    }
    idle()
    val edit = findEdit(act.window.decorView)
    assertNotNull("chat EditText should be in the tree", edit)
    return Harness(
      edit = edit!!,
      sent = { sent[0] },
      composeClicks = { composeClicks[0] },
      setText = { t ->
        edit.setText(t)
        edit.setSelection(t.length)
        composeState.value = composeState.value.copy(message = ComposeMessage(t))
        idle()
      },
    )
  }

  @Test fun imeOptions_areSendAndNoEnterAction() {
    val h = open()
    val opts = h.edit.imeOptions
    assertEquals(EditorInfo.IME_ACTION_SEND, opts and EditorInfo.IME_MASK_ACTION)
    assertEquals(EditorInfo.IME_FLAG_NO_ENTER_ACTION, opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
    val ei = EditorInfo()
    val ic = h.edit.onCreateInputConnection(ei)
    assertNotNull(ic)
    assertEquals(EditorInfo.IME_ACTION_SEND, ei.imeOptions and EditorInfo.IME_MASK_ACTION)
    assertEquals(EditorInfo.IME_FLAG_NO_ENTER_ACTION, ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
  }

  @Test fun onEditorAction_send_postsOnce_andDoesNotClickComposeButton() {
    val h = open("hello")
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(1, h.sent())
    assertEquals(0, h.composeClicks())
    // A second action would be a double-send if the field was not guarded by the app;
    // the listener itself fires once per action, so a second explicit action is a second send.
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(2, h.sent())
    assertEquals(0, h.composeClicks())
  }

  @Test fun performEditorAction_send_postsOnce() {
    val h = open("hello from keyboard")
    val ei = EditorInfo()
    val ic = h.edit.onCreateInputConnection(ei)!!
    val ok = ic.performEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertTrue(ok)
    assertEquals(1, h.sent())
    assertEquals(0, h.composeClicks())
    // Repeating the same InputConnection action must not have also fired a second path
    // (onEditorAction and performEditorAction share the listener; one call is one send).
    assertEquals(1, h.sent())
  }

  /** Secure Keyboard's dictation-send face calls InputConnection.performEditorAction(SEND). */
  @Test fun dictationSend_performEditorAction_postsOnce() {
    val h = open("dictated words")
    val ei = EditorInfo()
    val ic = h.edit.onCreateInputConnection(ei)!!
    val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
    assertEquals(EditorInfo.IME_ACTION_SEND, action)
    ic.performEditorAction(action)
    idle()
    assertEquals(1, h.sent())
    assertEquals(0, h.composeClicks())
  }

  /**
   * If Send is accepted but the field is not cleared yet (async send), Secure Keyboard
   * may fall back to KEYCODE_ENTER. That must insert a newline, not a second send.
   */
  @Test fun sendThenEnterFallback_doesNotDoubleSend() {
    val h = open("hello")
    val ei = EditorInfo()
    val ic = h.edit.onCreateInputConnection(ei)!!
    ic.performEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(1, h.sent())
    // Secure Keyboard may then deliver KEYCODE_ENTER if the field text did not change.
    // Robolectric's InputConnection.sendKeyEvent does not always mutate the EditText;
    // the view key path (dispatchKeyEvent) does, and must still be a newline, not a second send.
    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    idle()
    assertEquals("IME Send then InputConnection enter must not double-send", 1, h.sent())
    h.edit.setSelection(h.edit.text.length)
    h.edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
    h.edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    idle()
    assertEquals(1, h.sent())
    assertEquals("hello\n", h.edit.text.toString())
  }

  @Test fun blankDoesNotSend() {
    val h = open("")
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
    val ei = EditorInfo()
    h.edit.onCreateInputConnection(ei)!!.performEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(0, h.sent())
  }

  @Test fun whitespaceOnlyDoesNotSend() {
    val h = open("   ")
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(0, h.sent())
  }

  @Test fun disabledDoesNotSend() {
    val h = open("hello", sendMsgEnabled = false)
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(0, h.sent())
  }

  @Test fun sendButtonDisabledDoesNotSend() {
    val h = open("hello", sendMsgButtonDisabled = true)
    val ei = EditorInfo()
    h.edit.onCreateInputConnection(ei)!!.performEditorAction(EditorInfo.IME_ACTION_SEND)
    idle()
    assertEquals(0, h.sent())
  }

  @Test fun enterInsertsNewlineAndDoesNotSend() {
    val h = open("hello")
    h.edit.setSelection(h.edit.text.length)
    val down = h.edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
    val up = h.edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    idle()
    assertTrue("EditText should handle the enter key", down || up)
    assertTrue("enter must insert a newline", h.edit.text.toString().contains("\n"))
    assertEquals("hello\n", h.edit.text.toString())
    assertEquals(0, h.sent())
    assertEquals(0, h.composeClicks())
  }

  @Test fun otherEditorActionsDoNotSend() {
    val h = open("hello")
    h.edit.onEditorAction(EditorInfo.IME_ACTION_DONE)
    h.edit.onEditorAction(EditorInfo.IME_ACTION_GO)
    h.edit.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
    h.edit.onEditorAction(EditorInfo.IME_ACTION_NEXT)
    idle()
    assertEquals(0, h.sent())
  }
}
