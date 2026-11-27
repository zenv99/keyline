package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** KeyLine 2.0 (the owner: "everything changes to KeyLine"): user-facing name only; ids, package, domain, APK names unchanged. */
class KeylineRename20Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private val root = mp.parentFile.parentFile.parentFile.parentFile
  private val old = Regex("(?<![A-Za-z0-9_./:@\${])" + "Key" + "line" + "(?![A-Za-z0-9_])") // the old spelling (split so the rename never rewrites it)

  @Test fun app_name_every_locale() {
    File(mp, "common/src/commonMain/moko-resources").listFiles()!!.map { File(it, "strings.xml") }.filter { it.exists() }.forEach { f ->
      val raw = f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
      Regex("<string name=\"app_name\">(.*?)</string>").find(raw)?.let { assertEquals(f.path, "KeyLine", it.groupValues[1]) }
      Regex("<string name=\"[^\"]+\"[^>]*>([\\s\\S]*?)</string>").findAll(raw).forEach { m -> assertFalse("${f.path}: ${m.value}", old.containsMatchIn(m.groupValues[1].replace("\\n", " ").replace("\\t", " "))) }
    }
    val gradle = File(mp, "android/build.gradle.kts").readText()
    assertTrue(gradle.contains("manifestPlaceholders[\"app_name\"] = \"KeyLine\""))
  }

  @Test fun not_renamed() {
    val gradle = File(mp, "android/build.gradle.kts").readText()
    assertTrue(gradle.contains("tech.keyline.app"))
    assertTrue("APK names stay keyline-X.Y", gradle.contains("keyline-"))
    assertFalse(gradle.contains("KeyLine-\$"))
    val api = File(mp, "common/src/commonMain/kotlin/chat/simplex/common/model/SimpleXAPI.kt").readText()
    assertTrue("pref keys unchanged", api.contains("\"KeylineKeepAlive120Migrated\"") && api.contains("\"KeylineRelayDefault20Migrated\""))
  }

  @Test fun home_title_and_brand_guard() {
    val home = File(root, "pc-android/src/main/kotlin/pc/android/home/KeylineHome.kt").readText()
    assertTrue(home.contains("const val HOME_TITLE = \"KeyLine\""))
    assertTrue(home.contains("fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text"))
    val p = ProcessBuilder("python3", File(root, "scripts/check-keyline-no-upstream-brand.py").path, "--sources").redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText()
    assertEquals(out, 0, p.waitFor())
    assertTrue(File(root, "scripts/check-keyline-no-upstream-brand.py").readText().contains("OLD_NAME"))
  }
}
