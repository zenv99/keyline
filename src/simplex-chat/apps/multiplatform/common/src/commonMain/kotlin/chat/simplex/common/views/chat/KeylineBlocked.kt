package chat.simplex.common.views.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.simplex.common.platform.appFilesDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-only 1:1 block list. There is no core API to drop inbound messages from a
 * direct contact, so this hides the chat and mutes notifications on this device only.
 */
object KeylineBlocked {
  private val lock = Any()
  private val ids = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var loaded = false
  @Volatile var storeOverride: File? = null
  var revision by mutableStateOf(0)
    private set

  private fun file(): File = storeOverride ?: File(appFilesDir, "keyline_blocked_contacts.v1")

  fun resetForTest(file: File) {
    synchronized(lock) {
      storeOverride = file
      ids.clear()
      loaded = false
      revision++
    }
  }

  private fun ensureLoaded() {
    if (loaded) return
    synchronized(lock) {
      if (loaded) return
      val f = file()
      if (f.exists()) f.readLines().filter { it.isNotBlank() }.forEach { ids.add(it) }
      loaded = true
    }
  }

  private fun persist() {
    val f = file()
    f.parentFile?.mkdirs()
    f.writeText(ids.sorted().joinToString("\n"))
  }

  fun isBlocked(chatId: String): Boolean {
    ensureLoaded()
    return ids.contains(chatId)
  }

  fun setBlocked(chatId: String, blocked: Boolean) {
    ensureLoaded()
    synchronized(lock) {
      if (blocked) ids.add(chatId) else ids.remove(chatId)
      persist()
      revision++
    }
  }

  /** 2.2.12: contact deleted: off the list, since a new contact can later get the same id. */
  fun forget(chatId: String) { runCatching { if (isBlocked(chatId)) setBlocked(chatId, false) } }
}
