package chat.simplex.app

import chat.simplex.common.KeylineTimeFormat
import chat.simplex.common.KeylineTimeFormat.Mode
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

/** Keyline 2.2.1 "Time format": Phone setting (default) / 12-hour (AM/PM) / 24-hour. */
class KeylineTimeFormat221Test {
  private val afternoon = LocalDateTime.of(2026, 11, 28, 15, 21, 7)
  private val morning = LocalDateTime.of(2026, 11, 28, 0, 5, 9)
  private val us = Locale.US

  @Test fun three_options_default_is_phone_setting() {
    assertEquals(listOf("Phone setting", "12-hour (AM/PM)", "24-hour"), Mode.values().map { it.label })
    assertEquals(Mode.PHONE, Mode.fromKey(null))
    assertEquals(Mode.PHONE, Mode.fromKey("garbage"))
    assertEquals(Mode.H12, Mode.fromKey("12h"))
    assertEquals(Mode.H24, Mode.fromKey("24h"))
    val src = java.io.File("../common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    assertTrue(src.contains("val keylineTimeFormat = mkStrPreference(\"KeylineTimeFormat\", \"phone\")"))
  }

  @Test fun twelve_hour_shows_am_pm() {
    assertEquals("3:21 PM", KeylineTimeFormat.time(afternoon, Mode.H12, phone24 = true, locale = us))
    assertEquals("12:05 AM", KeylineTimeFormat.time(morning, Mode.H12, phone24 = true, locale = us))
    assertEquals("3:21:07 PM", KeylineTimeFormat.time(afternoon, Mode.H12, phone24 = true, locale = us, seconds = true))
  }

  @Test fun twenty_four_hour_never_shows_am_pm() {
    assertEquals("15:21", KeylineTimeFormat.time(afternoon, Mode.H24, phone24 = false, locale = us))
    assertEquals("00:05", KeylineTimeFormat.time(morning, Mode.H24, phone24 = false, locale = us))
    assertEquals("15:21:07", KeylineTimeFormat.time(afternoon, Mode.H24, phone24 = false, locale = us, seconds = true))
  }

  @Test fun phone_setting_follows_the_phones_24_hour_switch() {
    assertEquals("15:21", KeylineTimeFormat.time(afternoon, Mode.PHONE, phone24 = true, locale = us))
    assertEquals("3:21 PM", KeylineTimeFormat.time(afternoon, Mode.PHONE, phone24 = false, locale = us))
  }

  @Test fun explicit_choice_beats_the_phone() {
    assertTrue(KeylineTimeFormat.use24Hour(Mode.H24, phone24 = false))
    assertFalse(KeylineTimeFormat.use24Hour(Mode.H12, phone24 = true))
    assertTrue(KeylineTimeFormat.use24Hour(Mode.PHONE, phone24 = true))
    assertFalse(KeylineTimeFormat.use24Hour(Mode.PHONE, phone24 = false))
  }

  @Test fun message_info_date_and_time_honour_the_mode() {
    val h12 = KeylineTimeFormat.dateTime(afternoon, Mode.H12, phone24 = true, locale = us)
    val h24 = KeylineTimeFormat.dateTime(afternoon, Mode.H24, phone24 = false, locale = us)
    assertTrue(h12, h12.endsWith("3:21:07 PM"))
    assertTrue(h24, h24.endsWith("15:21:07"))
    assertTrue(h12, h12.startsWith("Nov 28, 2026"))
  }

  @Test fun locale_fallback_for_phone_setting_without_android() {
    assertTrue(KeylineTimeFormat.localeUses24Hour(Locale.GERMANY))
    assertTrue(KeylineTimeFormat.localeUses24Hour(Locale.FRANCE))
    assertFalse(KeylineTimeFormat.localeUses24Hour(Locale.US))
  }

  @Test fun no_formatter_in_the_app_is_hard_coded_24_hour_any_more() {
    val home = java.io.File("../common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
    assertFalse("home list time", home.contains("\"%02d:%02d\".format(d.hour, d.minute)"))
    val model = java.io.File("../common/src/commonMain/kotlin/chat/simplex/common/model/ChatModel.kt").readText()
    assertFalse("chat time", model.contains("ofLocalizedTime(FormatStyle.SHORT)"))
    assertFalse("message info", model.contains("ofLocalizedDateTime(FormatStyle.MEDIUM)"))
  }
}
