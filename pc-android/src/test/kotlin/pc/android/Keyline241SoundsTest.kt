package pc.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.sounds.KeylineSoundChannels
import pc.android.sounds.KeylineSoundChoices
import java.io.File

/** KeyLine 2.2.41: ring and message sound choices, fallback, sound channels and clean-up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline241SoundsTest {
  private val ctx: Context = ApplicationProvider.getApplicationContext()
  private val nm get() = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  private lateinit var dir: File
  private val base = "chat.simplex.app.CALL_NOTIFICATION_2"
  private val msgBase = "chat.simplex.app.MESSAGE_NOTIFICATION_V2"
  private val toneA = "android.resource://pc.android/raw/tone_a"
  private val toneB = "android.resource://pc.android/raw/tone_b"

  @Before fun setup() {
    dir = File(ctx.cacheDir, "snd-test-" + System.nanoTime()).apply { mkdirs() }
    KeylineSoundChoices.dirOverride = dir
  }

  private fun writeRings(vararg lines: String) = File(dir, KeylineSoundChoices.RING_FILE).writeText(lines.joinToString("\n"))

  private fun baseCall() = NotificationChannel(base, "Calls", NotificationManager.IMPORTANCE_HIGH).also { it.enableVibration(true) }
  private fun baseMsg() = NotificationChannel(msgBase, "Messages", NotificationManager.IMPORTANCE_HIGH).also { it.setShowBadge(true) }

  private fun call(uri: String?, keep: Set<String>) = KeylineSoundChannels.channelFor(ctx, nm, base, uri, keep, { baseCall() }, KeylineSoundChannels.callAttrs())

  @Test fun nothing_chosen_reads_default() {
    assertNull(KeylineSoundChoices.globalRing(ctx).uri)
    assertNull(KeylineSoundChoices.ringFor(ctx, 5L).uri)
    assertNull(KeylineSoundChoices.messageSound(ctx).uri)
  }

  @Test fun ring_selection_contact_then_global() {
    writeRings("global\t$toneA\t0\t30000\tTone A", "7\t$toneB\t1000\t5000\tTone B", "8\t\t0\t30000\tDefault")
    assertEquals(toneA, KeylineSoundChoices.globalRing(ctx).uri)
    assertEquals(toneB, KeylineSoundChoices.ringFor(ctx, 7L).uri)
    assertEquals(1000, KeylineSoundChoices.ringFor(ctx, 7L).startMs)
    assertEquals(toneA, KeylineSoundChoices.ringFor(ctx, 8L).uri)
    assertEquals(toneA, KeylineSoundChoices.ringFor(ctx, 99L).uri)
    assertEquals(toneA, KeylineSoundChoices.ringFor(ctx, null).uri)
    assertEquals(setOf(toneA, toneB), KeylineSoundChoices.allRingUris(ctx))
  }

  @Test fun message_sound_saved_and_cleared() {
    KeylineSoundChoices.setMessageSound(ctx, pc.android.sounds.KeylineSoundChoice(toneB, label = "Tone B"))
    assertEquals(toneB, KeylineSoundChoices.messageSound(ctx).uri)
    assertEquals("Tone B", KeylineSoundChoices.messageSound(ctx).label)
    KeylineSoundChoices.setMessageSound(ctx, pc.android.sounds.KeylineSoundChoice(null))
    assertNull(KeylineSoundChoices.messageSound(ctx).uri)
  }

  @Test fun default_uses_base_channel_and_creates_nothing() {
    nm.createNotificationChannel(baseCall())
    val before = nm.notificationChannels.map { it.id }.toSet()
    assertEquals(base, call(null, emptySet()))
    assertEquals(before, nm.notificationChannels.map { it.id }.toSet())
  }

  @Test fun chosen_sound_gets_its_own_channel_with_that_sound() {
    nm.createNotificationChannel(baseCall())
    val id = call(toneA, setOf(toneA))
    assertEquals(base + ".snd." + KeylineSoundChoices.hash(toneA), id)
    assertEquals(toneA, nm.getNotificationChannel(id).sound.toString())
    // Same choice again: same channel, no new one.
    assertEquals(id, call(toneA, setOf(toneA)))
    assertEquals(1, nm.notificationChannels.count { it.id.startsWith(base + ".snd.") })
  }

  @Test fun missing_sound_falls_back_to_base_channel() {
    nm.createNotificationChannel(baseCall())
    val missing = "content://media/external/audio/media/424242"
    assertEquals(base, call(missing, setOf(missing)))
    assertEquals(0, nm.notificationChannels.count { it.id.startsWith(base + ".snd.") })
  }

  @Test fun new_sound_channel_keeps_user_channel_settings() {
    val b = NotificationChannel(base, "Calls", NotificationManager.IMPORTANCE_LOW).also { it.enableVibration(true) }
    b.enableVibration(false)
    b.setShowBadge(false)
    nm.createNotificationChannel(b)
    val id = call(toneA, setOf(toneA))
    val ch = nm.getNotificationChannel(id)
    assertEquals(NotificationManager.IMPORTANCE_LOW, ch.importance)
    assertFalse(ch.shouldVibrate())
    assertFalse(ch.canShowBadge())
  }

  @Test fun only_superseded_keyline_sound_channels_are_removed() {
    nm.createNotificationChannel(baseCall())
    nm.createNotificationChannel(baseMsg())
    val other = NotificationChannel("some.other.channel", "Other", NotificationManager.IMPORTANCE_LOW)
    nm.createNotificationChannel(other)
    val a = call(toneA, setOf(toneA))
    val m = KeylineSoundChannels.channelFor(ctx, nm, msgBase, toneB, setOf(toneB), { baseMsg() }, KeylineSoundChannels.messageAttrs())
    // Switch ring to B: A goes, B exists, message sound channel and other channels stay.
    val b = call(toneB, setOf(toneB))
    assertNull(nm.getNotificationChannel(a))
    assertNotNull(nm.getNotificationChannel(b))
    assertNotNull(nm.getNotificationChannel(m))
    assertNotNull(nm.getNotificationChannel(other.id))
    assertNotNull(nm.getNotificationChannel(base))
    // Back to default: ring sound channels go, base stays.
    assertEquals(base, call(null, emptySet()))
    assertNull(nm.getNotificationChannel(b))
    assertNotNull(nm.getNotificationChannel(base))
    assertNotNull(nm.getNotificationChannel(m))
  }

  @Test fun per_contact_rings_keep_their_channels() {
    nm.createNotificationChannel(baseCall())
    val a = call(toneA, setOf(toneA, toneB))
    val b = call(toneB, setOf(toneA, toneB))
    assertNotNull(nm.getNotificationChannel(a))
    assertNotNull(nm.getNotificationChannel(b))
  }

  @Test fun channel_family_matching() {
    assertTrue(KeylineSoundChannels.isFamily(msgBase, msgBase))
    assertTrue(KeylineSoundChannels.isFamily(msgBase + ".snd.abc", msgBase))
    assertFalse(KeylineSoundChannels.isFamily(base, msgBase))
    assertFalse(KeylineSoundChannels.isFamily(null, msgBase))
    assertFalse(KeylineSoundChannels.isFamily("chat.simplex.app.MESSAGE_NOTIFICATION", msgBase))
  }

  @Test fun my_number_foreground_ring_respects_silent_and_vibrate() {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
    assertFalse(KeylineSoundChoices.ringerQuiet(ctx))
    assertTrue(pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(am.ringerMode))
    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
    assertTrue(KeylineSoundChoices.ringerQuiet(ctx))
    assertFalse(pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(am.ringerMode))
    am.ringerMode = AudioManager.RINGER_MODE_SILENT
    assertFalse(pc.android.phonelink.PhoneLinkRingPolicy.shouldPlayRingtoneSound(am.ringerMode))
  }

  @Test fun my_number_call_screen_reads_global_ring() {
    val f = File(generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }, "pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt").readText()
    assertTrue(f.contains("KeylineSoundChoices.globalRing(this)"))
    assertTrue(f.contains("stopChosenRing()"))
    assertTrue(f.contains("RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)"))
  }
}
