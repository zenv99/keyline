package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * The Nostr directory publish path must stay out of the app. Fails if sources or the classpath
 * reference RelayClient, NostrEvent, or HeartbeatWorker.
 */
class NostrDirectoryRemovedTest {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }
    .first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val root = mp.parentFile.parentFile.parentFile.parentFile

  private val forbidden = Regex(
    """HeartbeatWorker|RelayClient|recordsToPublish|ReachabilityEvents|\bNostrEvent\b|pc\.discovery"""
  )

  @Test fun sources_do_not_reference_directory_publish() {
    val roots = listOf(
      File(root, "pc-android/src/main"),
      File(root, "pc-identity/src/main"),
      File(mp, "android/src/main"),
      File(mp, "common/src"),
    )
    val hits = ArrayList<String>()
    for (dir in roots) {
      if (!dir.isDirectory) continue
      dir.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "kts", "xml") }.forEach { f ->
        f.readText().lineSequence().forEachIndexed { i, line ->
          if (forbidden.containsMatchIn(line)) hits += "${f.relativeTo(root)}:${i + 1}:$line"
        }
      }
    }
    assertTrue(hits.joinToString("\n"), hits.isEmpty())
  }

  @Test fun classes_are_not_on_the_classpath() {
    val names = listOf(
      "pc.android.HeartbeatWorker",
      "pc.discovery.RelayClient",
      "pc.discovery.Directory",
      "pc.identity.NostrEvent",
      "pc.identity.ReachabilityEvents",
    )
    val present = names.filter { name ->
      try { Class.forName(name); true } catch (_: ClassNotFoundException) { false }
    }
    assertTrue("still on classpath: $present", present.isEmpty())
  }
}
