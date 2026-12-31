package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: every in-app source link points to the public source repo, github.com/zenv99/keyline,
 * with the tag v<versionName>-source in the main public repo.
 */
class KeylineSourceLink2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val root = generateSequence(mp) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "LICENSE").exists() }

  @Test fun tagMatchesVersionName() {
    // 2.2.15 to 2.2.27: the in-app source tag stays v2.2.14-source until a newer source tag is published (not changed here).
    val v = chat.simplex.common.PcBranding.VERSION_NAME.removeSuffix(" test").let { if (it == "2.2.15" || it == "2.2.16" || it == "2.2.17" || it == "2.2.18" || it == "2.2.19" || it == "2.2.20" || it == "2.2.21" || it == "2.2.22" || it == "2.2.23" || it == "2.2.24" || it == "2.2.25" || it == "2.2.26" || it == "2.2.27" || it == "2.2.28" || it == "2.2.29" || it == "2.2.30" || it == "2.2.31" || it == "2.2.32" || it == "2.2.33" || it == "2.2.34" || it == "2.2.35" || it == "2.2.36" || it == "2.2.37" || it == "2.2.38" || it == "2.2.39" || it == "2.2.40" || it == "2.2.41" || it == "2.2.42" || it == "2.2.43" || it == "2.2.44" || it == "2.2.45" || it == "2.2.46" || it == "2.2.47") "2.2.14" else it }
    val tabs = File(root, "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
    assertTrue(tabs.contains("const val KEYLINE_SOURCE_TAG = \"v$v-source\""))
    assertTrue(tabs.contains("const val KEYLINE_SOURCE_REPO = \"github.com/zenv99/keyline\""))
    val lic = File(root, "pc-android/src/main/assets/keyline-licenses.txt").readText()
    assertTrue(lic.contains("Complete source for this version: github.com/zenv99/keyline (tag v$v-source)."))
  }

  @Test fun inAppLinksUseMainRepoSourceTag() {
    val files = listOf("pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt", "pc-android/src/main/assets/keyline-licenses.txt")
    for (f in files) assertFalse("old source link: $f", File(root, f).readText().contains("github.com/zenv99/keyline-source"))
    val tabs = File(root, files[0]).readText()
    val urlLine = tabs.lines().single { it.startsWith("const val KEYLINE_SOURCE_URL") }
    assertTrue(urlLine, urlLine.contains("/tree/"))
    assertTrue(urlLine, urlLine.contains("https://"))
    assertTrue(urlLine, urlLine.contains("KEYLINE_SOURCE_TAG"))
  }
}
