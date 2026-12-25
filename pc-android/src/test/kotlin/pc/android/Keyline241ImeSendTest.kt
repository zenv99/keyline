package pc.android

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.phonelink.*
import pc.android.phonelink.jmp.*
import pc.android.home.KeylineTheme

/**
 * 2.2.41: My Number compose bar IME Send & dictation-send tests (modelled on KeylineImeSend105),
 * plus mirrored voice mic hold / lock / cancel / short-hold gesture tests.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class Keyline241ImeSendTest {

    private fun findEdit(v: View): EditText? = when (v) {
        is EditText -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findEdit(v.getChildAt(it)) }
        else -> null
    }

    private fun idle() {
        repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
    }

    private fun openThread(): Pair<EditText, MutableList<String>> {
        val sent = mutableListOf<String>()
        val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        act.setContent {
            KeylineTheme {
                JmpThreadScreen(
                    thread = "+15550100142",
                    texts = emptyList(),
                    status = JmpClient.Status.ONLINE,
                    onSend = { sent += it },
                    onRetry = {},
                    onBack = {},
                    onSendImage = { _, _ -> },
                    onSendVoice = { _, _ -> },
                )
            }
        }
        idle()
        val edit = findEdit(act.window.decorView)
        assertNotNull("My Number compose EditText should be in the tree", edit)
        return edit!! to sent
    }

    @Test fun imeOptions_areSendAndNoEnterAction() {
        val (edit, _) = openThread()
        assertEquals(EditorInfo.IME_ACTION_SEND, edit.imeOptions and EditorInfo.IME_MASK_ACTION)
        assertEquals(EditorInfo.IME_FLAG_NO_ENTER_ACTION, edit.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        val ei = EditorInfo()
        val ic = edit.onCreateInputConnection(ei)
        assertNotNull(ic)
        assertEquals(EditorInfo.IME_ACTION_SEND, ei.imeOptions and EditorInfo.IME_MASK_ACTION)
        assertEquals(EditorInfo.IME_FLAG_NO_ENTER_ACTION, ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
    }

    @Test fun dictationSend_performEditorAction_postsOnce_andClearsBox() {
        val (edit, sent) = openThread()
        edit.setText("dictated words")
        idle()
        val ei = EditorInfo()
        val ic = edit.onCreateInputConnection(ei)!!
        assertTrue(ic.performEditorAction(EditorInfo.IME_ACTION_SEND))
        idle()
        assertEquals(listOf("dictated words"), sent)
        assertEquals("", edit.text.toString())
        // Second send on cleared box does nothing (no double send)
        assertTrue(ic.performEditorAction(EditorInfo.IME_ACTION_SEND))
        idle()
        assertEquals(1, sent.size)
    }

    @Test fun blankText_sendAction_doesNothing() {
        val (edit, sent) = openThread()
        edit.setText("   ")
        idle()
        edit.onEditorAction(EditorInfo.IME_ACTION_SEND)
        idle()
        assertTrue(sent.isEmpty())
    }

    @Test fun enterKey_insertsNewline_neverSends() {
        val (edit, sent) = openThread()
        edit.setText("line one")
        edit.setSelection(edit.text.length)
        idle()
        edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        idle()
        assertTrue("Enter must not send", sent.isEmpty())
        assertTrue("Enter must insert a newline", edit.text.toString().contains("\n"))
    }

    @Test fun voiceMicGesture_hold_lock_cancel_shortHold_and_touchLost() {
        // Press -> Holding + StartRecording
        val s1 = JmpVoiceMicGesture.press(JmpMicState())
        assertEquals(JmpMicPhase.Holding, s1.state.phase)
        assertEquals(JmpMicAction.StartRecording, s1.action)

        // Release < 1s -> DiscardShort
        val shortRel = JmpVoiceMicGesture.release(s1.state, 400L)
        assertEquals(JmpMicAction.DiscardShort, shortRel.action)

        // Release >= 1s -> FinishAndSend
        val longRel = JmpVoiceMicGesture.release(s1.state, 1500L)
        assertEquals(JmpMicAction.FinishAndSend, longRel.action)

        // Drag up >= 64dp -> LockRecording (hands-free), then lift does nothing
        val locked = JmpVoiceMicGesture.drag(s1.state, 70f, 0f)
        assertEquals(JmpMicAction.LockRecording, locked.action)
        assertEquals(JmpMicAction.None, JmpVoiceMicGesture.release(locked.state, 2000L).action)

        // Drag left >= 100dp -> CancelRecording
        val cancelled = JmpVoiceMicGesture.drag(s1.state, 0f, 110f)
        assertEquals(JmpMicAction.CancelRecording, cancelled.action)

        // Touch lost -> FinishAsDraft (never auto-sends)
        val lost = JmpVoiceMicGesture.touchLost(s1.state)
        assertEquals(JmpMicAction.FinishAsDraft, lost.action)
    }
}
