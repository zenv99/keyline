package pc.android.sounds

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

/** A saved sound choice. [uri] null = the default (nothing chosen). */
data class KeylineSoundChoice(val uri: String?, val startMs: Int = 0, val durationMs: Int = 30_000, val label: String = "Default")

/**
 * KeyLine 2.2.41: reads the ring choices saved by the ringtone picker (common KeylineRingtones, file
 * files/app_files/keyline_ringtones.v1) and keeps the message sound choice (files/app_files/keyline_message_sound.v1).
 * Lives in pc-android so the My Number call screen can read the ring too. Never logs a choice or a name.
 */
object KeylineSoundChoices {
  const val GLOBAL_KEY = "global"
  const val RING_FILE = "keyline_ringtones.v1"
  const val MESSAGE_FILE = "keyline_message_sound.v1"
  /** Explicit "no sound" for message alerts (stored as this uri). */
  const val SILENT = "keyline:silent"
  private val lock = Any()

  /** Test hook: folder that holds the two files. */
  @Volatile var dirOverride: File? = null

  fun dir(context: Context): File = dirOverride ?: File(File(context.dataDir, "files"), "app_files")

  private fun readRings(context: Context): Map<String, KeylineSoundChoice> {
    val f = File(dir(context), RING_FILE)
    if (!f.exists()) return emptyMap()
    val out = HashMap<String, KeylineSoundChoice>()
    runCatching {
      f.readLines().forEach { line ->
        val p = line.split('\t')
        if (p.size >= 4) {
          val uri = p[1].ifBlank { null }
          val start = p[2].toIntOrNull() ?: 0
          val dur = (p[3].toIntOrNull() ?: 30_000).coerceIn(500, 30_000)
          out[p[0]] = KeylineSoundChoice(uri, start.coerceAtLeast(0), dur, p.getOrElse(4) { "Custom" })
        }
      }
    }
    return out
  }

  /** Global ring, or Default when nothing is chosen. */
  fun globalRing(context: Context): KeylineSoundChoice = readRings(context)[GLOBAL_KEY] ?: KeylineSoundChoice(null)

  /** Per-contact ring if that contact has one, else the global ring (same rule as KeylineRingtones.resolved). */
  fun ringFor(context: Context, contactId: Long?): KeylineSoundChoice {
    val all = readRings(context)
    if (contactId != null) {
      val per = all[contactId.toString()]
      if (per?.uri != null) return per
    }
    return all[GLOBAL_KEY] ?: KeylineSoundChoice(null)
  }

  /** Every ring uri saved anywhere (global and contacts), for cleaning up old sound channels. */
  fun allRingUris(context: Context): Set<String> = readRings(context).values.mapNotNull { it.uri }.toSet()

  fun messageSound(context: Context): KeylineSoundChoice {
    val f = File(dir(context), MESSAGE_FILE)
    if (!f.exists()) return KeylineSoundChoice(null)
    return runCatching {
      val p = f.readText().split('\t')
      val uri = p[0].ifBlank { null }
      KeylineSoundChoice(uri, 0, 30_000, p.getOrElse(1) { "Custom" }.trim().ifBlank { "Custom" })
    }.getOrDefault(KeylineSoundChoice(null))
  }

  fun setMessageSound(context: Context, choice: KeylineSoundChoice) {
    synchronized(lock) {
      val d = dir(context)
      d.mkdirs()
      val f = File(d, MESSAGE_FILE)
      if (choice.uri == null) { if (f.exists()) f.writeText("") }
      else f.writeText(choice.uri + "\t" + choice.label.replace('\t', ' ').replace('\n', ' '))
    }
  }

  /** Stable short id for a sound uri (channel ids). Not the uri itself. */
  fun hash(uri: String): String =
    MessageDigest.getInstance("SHA-256").digest(uri.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

  /** True when the phone is on silent or vibrate. */
  fun ringerQuiet(context: Context): Boolean = runCatching {
    (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode != AudioManager.RINGER_MODE_NORMAL
  }.getOrDefault(false)
}

/**
 * KeyLine 2.2.41: notification channels for chosen sounds.
 *
 * Android fixes a channel's sound when the channel is created (developer.android.com/develop/ui/views/notifications/channels:
 * "After you create a notification channel, you cannot change the notification behaviors"). So each chosen sound gets its own
 * channel id, "<base>.snd.<hash>". The system then plays the sound, repeats it for calls (FLAG_INSISTENT), and applies silent,
 * vibrate and Do Not Disturb exactly as it does today. Playing the sound ourselves on a silent channel would lose the repeat
 * and the system's silent / Do Not Disturb handling, and could ring twice.
 *
 * With nothing chosen, the base channel is used and nothing changes.
 */
object KeylineSoundChannels {
  const val SEP = ".snd."
  private const val SILENT_TAG = "silent"
  private const val SOUND_DIR = "keyline_sounds"

  fun isFamily(channelId: String?, base: String): Boolean =
    channelId != null && (channelId == base || channelId.startsWith(base + SEP))

  fun isSoundChannel(channelId: String, base: String): Boolean = channelId.startsWith(base + SEP)

  /**
   * A uri the system (SystemUI) can read for a channel sound, or null when it cannot be made readable.
   * System ringtones and app resources are readable as they are. A song from the phone's media list is copied into
   * KeyLine's own files and shared through the existing FileProvider, with read access granted to SystemUI.
   */
  fun readableSound(context: Context, uri: String): Uri? {
    val u = runCatching { Uri.parse(uri) }.getOrNull() ?: return null
    val scheme = u.scheme ?: return null
    val media = u.authority == "media"
    val external = media && (u.pathSegments.firstOrNull()?.startsWith("external") == true)
    if (!external && scheme != "file") {
      // Readable by the system as is, if we can open it.
      return if (canOpen(context, u)) u else null
    }
    return runCatching {
      val d = File(File(File(context.dataDir, "files"), "app_files"), SOUND_DIR).apply { mkdirs() }
      val ext = runCatching { context.contentResolver.getType(u) }.getOrNull()?.substringAfter('/')?.takeIf { t -> t.length in 2..5 && t.all { c -> c.isLetterOrDigit() } } ?: "snd"
      val f = File(d, KeylineSoundChoices.hash(uri) + "." + ext)
      if (!f.exists() || f.length() == 0L) {
        val input = if (scheme == "file") File(u.path!!).inputStream() else context.contentResolver.openInputStream(u)
        if (input == null) return null
        val tmp = File(d, f.name + ".part")
        input.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        if (tmp.length() == 0L) { tmp.delete(); return null }
        if (!tmp.renameTo(f)) { tmp.delete(); return null }
      }
      val shared = FileProvider.getUriForFile(context, context.packageName + ".provider", f)
      runCatching { context.grantUriPermission("com.android.systemui", shared, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
      shared
    }.getOrNull()
  }

  private fun canOpen(context: Context, u: Uri): Boolean = runCatching {
    if (u.scheme == "android.resource") true
    else context.contentResolver.openAssetFileDescriptor(u, "r")?.use { true } ?: false
  }.getOrDefault(false)

  private fun copySettings(from: NotificationChannel?, to: NotificationChannel) {
    if (from == null) return
    to.setShowBadge(from.canShowBadge())
    to.enableVibration(from.shouldVibrate())
    from.vibrationPattern?.let { to.vibrationPattern = it }
    to.enableLights(from.shouldShowLights())
    to.lightColor = from.lightColor
    to.lockscreenVisibility = from.lockscreenVisibility
    to.setBypassDnd(from.canBypassDnd())
  }

  /**
   * Channel to post on for [soundUri] (null = default, [KeylineSoundChoices.SILENT] = no sound).
   * Returns [base] when nothing is chosen or the sound cannot be read, so the alert always uses today's sound then.
   * [keep] = sound uris still chosen somewhere in this family; older sound channels of this family are removed.
   */
  fun channelFor(
    context: Context,
    manager: NotificationManager,
    base: String,
    soundUri: String?,
    keep: Set<String>,
    makeBase: () -> NotificationChannel,
    attrs: AudioAttributes,
  ): String {
    if (Build.VERSION.SDK_INT < 26) return base
    return runCatching {
      val chosen = soundUri?.takeIf { it.isNotBlank() }
      val result = if (chosen == null) base else {
        val silent = chosen == KeylineSoundChoices.SILENT
        val playable = if (silent) null else readableSound(context, chosen)
        if (!silent && playable == null) base else {
          val id = base + SEP + (if (silent) SILENT_TAG else KeylineSoundChoices.hash(chosen))
          if (manager.getNotificationChannel(id) == null) {
            val template = makeBase()
            // Settings come from the channel in use now: an earlier sound channel of this family if there is one, else today's channel.
            val baseCh = runCatching { manager.notificationChannels.firstOrNull { isSoundChannel(it.id, base) } }.getOrNull()
              ?: manager.getNotificationChannel(base)
            // Importance can only be set at creation: start from what the user set on the channel in use.
            val ch = NotificationChannel(id, template.name, baseCh?.importance ?: template.importance)
            ch.setSound(playable, attrs)
            ch.enableVibration(template.shouldVibrate())
            template.vibrationPattern?.let { ch.vibrationPattern = it }
            ch.setShowBadge(template.canShowBadge())
            // Carry over what the user changed on the channel in use.
            copySettings(baseCh, ch)
            manager.createNotificationChannel(ch)
          }
          id
        }
      }
      cleanUp(manager, base, keep, result)
      result
    }.getOrDefault(base)
  }

  /** Removes only sound channels KeyLine made for this family that no saved choice uses any more. */
  private fun cleanUp(manager: NotificationManager, base: String, keep: Set<String>, current: String) {
    val keepIds = keep.map { base + SEP + (if (it == KeylineSoundChoices.SILENT) SILENT_TAG else KeylineSoundChoices.hash(it)) }.toSet() + current
    runCatching {
      manager.notificationChannels.forEach { ch ->
        val id = ch.id
        if (isSoundChannel(id, base) && id !in keepIds) manager.deleteNotificationChannel(id)
      }
    }
  }

  fun callAttrs(): AudioAttributes = AudioAttributes.Builder()
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
    .build()

  fun messageAttrs(): AudioAttributes = AudioAttributes.Builder()
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
    .build()
}
