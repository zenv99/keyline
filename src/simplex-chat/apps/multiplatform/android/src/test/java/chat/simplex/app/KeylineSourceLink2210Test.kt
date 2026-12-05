package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: every in-app source link points to the public source repo, github.com/zenv99/keyline-source,
 * with the tag v<versionName>-source (the private zenv99/keyline repo is not a valid link for users).
 */
class KeylineSourceLink2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val root = generateSequence(mp) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "LICENSE").exists() }

  @Test fun tagMatchesVersionName() {
    val v = chat.simplex.common.PcBranding.VERSION_NAME
    val tabs = File(root, "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
    assertTrue(tabs.contains("const val KEYLINE_SOURCE_TAG = \"v$v-source\""))
    assertTrue(tabs.contains("const val KEYLINE_SOURCE_REPO = \"github.com/zenv99/keyline-source\""))
    val lic = File(root, "pc-android/src/main/assets/keyline-licenses.txt").readText()
    assertTrue(lic.contains("Complete source for this version: github.com/zenv99/keyline-source (tag v$v-source)."))
  }

  @Test fun noLinkToPrivateRepo() {
    val bad = Regex("zenv99/keyline(?![-\\w])")
    val files = listOf("pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt", "pc-android/src/main/assets/keyline-licenses.txt", "README.md", "BUILDING.md", "NOTICE.md", "MODIFIED-FILES.md")
    for (f in files) assertFalse("$f links to the private repo", bad.containsMatchIn(File(root, f).readText()))
  }
}
