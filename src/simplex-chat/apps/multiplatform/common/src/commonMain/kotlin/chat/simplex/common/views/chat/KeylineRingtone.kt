package chat.simplex.common.views.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.platform.appFilesDir
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class KeylineRingtoneChoice(
  val uri: String?,
  val startMs: Int = 0,
  val durationMs: Int = MAX_CLIP_MS,
  val label: String = "Default"
) {
  companion object {
    const val MAX_CLIP_MS = 30_000
    val DEFAULT = KeylineRingtoneChoice(null)
  }
}

/**
 * Global + per-contact ringtones. Local only; no online catalog.
 * Trim is capped at 30 seconds and applied when the incoming ring plays.
 */
object KeylineRingtones {
  const val GLOBAL_KEY = "global"
  private val lock = Any()
  private val cache = ConcurrentHashMap<String, KeylineRingtoneChoice>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_ringtones.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file
      cache.clear()
      loaded = false
      revision++
    }
  }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) {
        f.readLines().forEach { line ->
          val p = line.split('\t')
          if (p.size >= 4) {
            val uri = p[1].ifBlank { null }
            val start = p[2].toIntOrNull() ?: 0
            val dur = (p[3].toIntOrNull() ?: KeylineRingtoneChoice.MAX_CLIP_MS).coerceIn(500, KeylineRingtoneChoice.MAX_CLIP_MS)
            val label = p.getOrElse(4) { "Custom" }.replace("\\t", "\t")
            cache[p[0]] = KeylineRingtoneChoice(uri, start.coerceAtLeast(0), dur, label)
          }
        }
      }
      loaded = true
    }
  }

  private fun persist() {
    val lines = cache.entries.map { (k, v) ->
      val uri = v.uri ?: ""
      "$k\t$uri\t${v.startMs}\t${v.durationMs}\t${v.label.replace("\t", " ")}"
    }
    val f = file()
    f.parentFile?.mkdirs()
    f.writeText(lines.joinToString("\n"))
  }

  fun get(key: String): KeylineRingtoneChoice {
    ensureLoaded()
    return cache[key] ?: KeylineRingtoneChoice.DEFAULT
  }

  fun set(key: String, choice: KeylineRingtoneChoice) {
    ensureLoaded()
    synchronized(lock) {
      if (choice.uri == null && key != GLOBAL_KEY) cache.remove(key)
      else cache[key] = choice
      persist()
      revision++
    }
  }

  /** Per-contact override if set, otherwise the global ringtone, otherwise Default. */
  fun resolved(contactId: Long?): KeylineRingtoneChoice {
    if (contactId != null) {
      val per = get(contactId.toString())
      if (per.uri != null) return per
    }
    return get(GLOBAL_KEY)
  }
}

expect fun keylineStartIncomingRing(scope: CoroutineScope, sound: Boolean, contactId: Long?)
expect fun keylineStopIncomingRing()

/** 2.2.41: pick the sound for message alerts (KeyLine messages and My Number texts). Each sound has Play / Stop. */
@Composable
expect fun KeylineMessageSoundPicker(close: () -> Unit)

/** 2.2.41: name of the saved message sound, "Default" when none is chosen. */
expect fun keylineMessageSoundLabel(): String

/** 2.2.41: changes whenever the message sound is saved, so settings rows refresh. */
expect val keylineMessageSoundRevision: androidx.compose.runtime.State<Int>

@Composable
expect fun KeylineRingtonePicker(contactId: Long?, close: () -> Unit)
