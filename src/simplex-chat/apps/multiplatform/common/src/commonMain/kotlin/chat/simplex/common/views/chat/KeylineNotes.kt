package chat.simplex.common.views.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.platform.appFilesDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Private local-only per-contact notes (KeyLine 2.2.4).
 * Never sent. Must not be stored in [chat.simplex.common.model.Contact.localAlias]
 * (that field is a display-name override).
 */
object KeylineNotes {
  private val lock = Any()
  private val cache = ConcurrentHashMap<String, String>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_contact_notes.v1")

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
          val tab = line.indexOf('\t')
          if (tab > 0) {
            cache[line.substring(0, tab)] = line.substring(tab + 1)
              .replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")
          }
        }
      }
      loaded = true
    }
  }

  private fun persist() {
    val lines = cache.entries.map { (k, v) ->
      "$k\t${v.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")}"
    }
    val f = file()
    f.parentFile?.mkdirs()
    f.writeText(lines.joinToString("\n"))
  }

  fun get(chatId: String): String {
    ensureLoaded()
    return cache[chatId] ?: ""
  }

  fun set(chatId: String, text: String) {
    ensureLoaded()
    synchronized(lock) {
      if (text.isBlank()) cache.remove(chatId) else cache[chatId] = text
      persist()
      revision++
    }
  }
}
