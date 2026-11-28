package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** PR #2 (keyboard Send kept the first frame's send state): the editor-action listener reads the current values. */
class KeylineSendStaleState221Test {
  @Test fun keyboard_send_reads_current_state() {
    val s = File("../common/src/androidMain/kotlin/chat/simplex/common/platform/PlatformTextField.android.kt").readText()
    assertTrue(s.contains("val sendEnabledNow by rememberUpdatedState(sendMsgEnabled)"))
    assertTrue(s.contains("val sendDisabledNow by rememberUpdatedState(sendMsgButtonDisabled)"))
    assertTrue(s.contains("val sendNow by rememberUpdatedState(onDone)"))
    assertTrue(s.contains("if (sendEnabledNow && !sendDisabledNow && editText.text.isNotBlank()) sendNow()"))
    assertFalse("stale first-frame read", s.contains("if (sendMsgEnabled && !sendMsgButtonDisabled && editText.text.isNotBlank()) onDone()"))
  }
}
