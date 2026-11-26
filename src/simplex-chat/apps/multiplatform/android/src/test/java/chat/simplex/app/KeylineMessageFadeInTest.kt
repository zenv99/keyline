package chat.simplex.app

import chat.simplex.common.KeylineMessageFadeIn
import org.junit.Assert.*
import org.junit.Test

/** Keyline 1.3.7 "Message fade-in": default on, ~0.45 s opacity only, off with the system "Remove animations" setting, new incoming messages only. */
class KeylineMessageFadeInTest {
  @Test fun toggle_and_system_remove_animations() {
    assertEquals("Message fade-in", KeylineMessageFadeIn.TITLE)
    assertEquals(450, KeylineMessageFadeIn.DURATION_MS)
    assertTrue(KeylineMessageFadeIn.effective(prefOn = true, systemAnimationsOff = false))
    assertFalse("auto-off when Remove animations is on", KeylineMessageFadeIn.effective(prefOn = true, systemAnimationsOff = true))
    assertFalse(KeylineMessageFadeIn.effective(prefOn = false, systemAnimationsOff = false))
  }

  @Test fun only_new_incoming_messages_fade() {
    val now = 1_000_000L
    assertTrue(KeylineMessageFadeIn.shouldFade(true, true, now - 200, now))
    assertFalse("sent messages do not fade", KeylineMessageFadeIn.shouldFade(true, false, now - 200, now))
    assertFalse("history does not fade", KeylineMessageFadeIn.shouldFade(true, true, now - 60_000, now))
    assertFalse("setting off", KeylineMessageFadeIn.shouldFade(false, true, now - 200, now))
  }

  @Test fun default_on_and_key_kept_across_updates() {
    val src = java.io.File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    assertTrue(src.contains("val keylineMessageFadeIn = mkBoolPreference(\"KeylineMessageFadeIn\", true)"))
  }
}
