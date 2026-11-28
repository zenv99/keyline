package chat.simplex.common

import chat.simplex.common.model.ChatController.appPrefs
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.chrono.IsoChronology
import java.util.Locale

/**
 * Keyline 2.2.1 "Time format" (Settings > Appearance): Phone setting (default) / 12-hour (AM/PM) / 24-hour.
 *
 * Before this, the home list and Calls tab always showed 24-hour times ("15:21", hard-coded), and chats followed the phone's
 * LANGUAGE (en-US 12-hour, en-GB 24-hour), never the phone's own 24-hour switch. Every timestamp the app draws (chat list,
 * Calls tab, chat messages, message info) now goes through here.
 */
object KeylineTimeFormat {
  const val TITLE = "Time format"

  enum class Mode(val key: String, val label: String) {
    PHONE("phone", "Phone setting"),
    H12("12h", "12-hour (AM/PM)"),
    H24("24h", "24-hour");

    companion object { fun fromKey(k: String?): Mode = values().firstOrNull { it.key == k } ?: PHONE }
  }

  /** Set on Android to DateFormat.is24HourFormat(context). Default (JVM tests): what the locale itself uses. */
  @Volatile var phoneIs24Hour: () -> Boolean = { localeUses24Hour(Locale.getDefault()) }

  /** The chosen mode. Reads the preference state, so Compose callers recompose when it changes. */
  @Volatile var currentMode: () -> Mode = { Mode.fromKey(appPrefs.keylineTimeFormat.state.value) }

  fun localeUses24Hour(locale: Locale): Boolean {
    val p = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale)
    return p.contains('H') || p.contains('k')
  }

  fun use24Hour(mode: Mode, phone24: Boolean): Boolean = when (mode) { Mode.H24 -> true; Mode.H12 -> false; Mode.PHONE -> phone24 }

  /** "15:21" or "3:21 PM" (a plain space before AM/PM; the AM/PM text follows the phone's language). */
  fun pattern(use24: Boolean, seconds: Boolean = false): String =
    if (use24) (if (seconds) "HH:mm:ss" else "HH:mm") else (if (seconds) "h:mm:ss a" else "h:mm a")

  fun time(t: LocalDateTime, mode: Mode, phone24: Boolean, locale: Locale = Locale.getDefault(), seconds: Boolean = false): String =
    t.format(DateTimeFormatter.ofPattern(pattern(use24Hour(mode, phone24), seconds), locale))

  fun time(t: LocalDateTime, seconds: Boolean = false): String = time(t, currentMode(), phoneIs24Hour(), Locale.getDefault(), seconds)

  /** Date (medium, in the phone's language) and time, for the message-info screens. */
  fun dateTime(t: LocalDateTime, mode: Mode, phone24: Boolean, locale: Locale = Locale.getDefault()): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(t) + ", " + time(t, mode, phone24, locale, seconds = true)

  fun dateTime(t: LocalDateTime): String = dateTime(t, currentMode(), phoneIs24Hour())

  /** Date and time to the minute, for the legal screen's "Accepted on this phone" line. */
  fun dateTimeShort(millis: Long): String {
    val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault())
    return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()).format(t) + ", " + time(t)
  }
}
