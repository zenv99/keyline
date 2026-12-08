package chat.simplex.app

import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.filesDir
import chat.simplex.common.platform.inputStream
import chat.simplex.common.platform.tmpDir
import chat.simplex.common.views.helpers.appOwnFile
import chat.simplex.common.views.helpers.getFileName
import chat.simplex.common.views.helpers.getFileSize
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Hold-to-record and converted videos are file:// paths in the app's tmpDir. They must be readable (name, size, stream);
 * any other file:// path must stay refused.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineVideoFileUriTest {
  @get:Rule val tmp = TemporaryFolder()
  private lateinit var root: File
  private lateinit var outside: File

  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    root = tmp.newFolder("root")
    outside = tmp.newFolder("outside")
  }

  private fun file(dir: File, name: String) = File(dir, name).also { it.writeBytes(ByteArray(1234) { i -> i.toByte() }) }

  @Test fun insideRootPasses() {
    val f = file(root, "VID_1.mp4")
    assertEquals(f.canonicalFile, appOwnFile(f.toURI(), listOf(root)))
  }
  @Test fun nestedInsideRootPasses() {
    val f = file(File(root, "video_compat").also { it.mkdirs() }, "VID_2.mp4")
    assertNotNull(appOwnFile(f.toURI(), listOf(root)))
  }
  @Test fun outsidePathRejected() = assertNull(appOwnFile(file(outside, "x.mp4").toURI(), listOf(root)))
  @Test fun traversalRejected() {
    val target = file(outside, "secret.mp4")
    val sneaky = java.net.URI("file://" + root.canonicalPath + "/../outside/" + target.name)
    assertNull(appOwnFile(sneaky, listOf(root)))
  }
  @Test fun encodedTraversalRejected() {
    file(outside, "secret.mp4")
    val sneaky = java.net.URI("file://" + root.canonicalPath + "/%2e%2e/outside/secret.mp4")
    assertNull(appOwnFile(sneaky, listOf(root)))
  }
  @Test fun siblingWithSamePrefixRejected() {
    val sibling = tmp.newFolder("root-evil")
    assertNull(appOwnFile(file(sibling, "x.mp4").toURI(), listOf(root)))
  }
  @Test fun symlinkOutOfRootRejected() {
    val target = file(outside, "secret.mp4")
    val link = File(root, "link.mp4")
    java.nio.file.Files.createSymbolicLink(link.toPath(), target.toPath())
    assertNull(appOwnFile(link.toURI(), listOf(root)))
  }
  @Test fun rootItselfAndMissingFileRejected() {
    assertNull(appOwnFile(root.toURI(), listOf(root)))
    assertNull(appOwnFile(File(root, "nope.mp4").toURI(), listOf(root)))
  }
  @Test fun contentAndOtherSchemesRejected() {
    assertNull(appOwnFile(java.net.URI("content://media/external/video/media/1"), listOf(root)))
    assertNull(appOwnFile(java.net.URI("http://example.com/a.mp4"), listOf(root)))
  }
  @Test fun noRootsRejectsEverything() = assertNull(appOwnFile(file(root, "a.mp4").toURI(), emptyList()))

  // the platform functions, with the real tmpDir
  @Test fun tmpDirFileGivesNameSizeAndStream() {
    val f = File(tmpDir, "VID_20261208_test.mp4").also { it.parentFile?.mkdirs(); it.writeBytes(ByteArray(4321) { i -> (i % 7).toByte() }) }
    try {
      val uri = f.toURI()
      assertEquals("VID_20261208_test.mp4", getFileName(uri))
      assertEquals(4321L, getFileSize(uri))
      uri.inputStream()!!.use { assertEquals(4321, it.readBytes().size) }
    } finally { f.delete() }
  }
  @Test fun databaseFolderTopLevelIsRefused() {
    val f = File(filesDir, "kl_test_chat.db").also { it.parentFile?.mkdirs(); it.writeBytes(ByteArray(16)) }
    try {
      val uri = f.toURI()
      assertNull(getFileName(uri))
      assertNull(uri.inputStream())
    } finally { f.delete() }
  }
  @Test fun outsideFileGivesNothingFromPlatformFunctions() {
    val uri = file(outside, "x.mp4").toURI()
    assertNull(getFileName(uri))
    assertNull(uri.inputStream())
  }
}
