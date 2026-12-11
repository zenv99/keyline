package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.2.12: recording a voice message keeps the message box focusable, so the keyboard stays open. */
class Keyline2212VoiceKeyboardTest {
  @Test fun message_box_stays_focusable_during_voice_recording() {
    val s = File("../common/src/androidMain/kotlin/chat/simplex/common/platform/PlatformTextField.android.kt").readText()
    assertFalse(s.contains("it.isFocusable = composeState.value.preview !is ComposePreview.VoicePreview"))
    assertTrue(s.contains("it.isFocusable = true"))
  }
}
