package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.2.12: Contact > Media opens the received file at full size in the upstream gallery (ImageFullScreenView +
 * providerForGallery), and the profile photo viewer fills the screen like that gallery.
 * On 2.2.11 a Media tap opened the ~14 KB preview inside the profile-photo viewer, and that viewer drew the picture
 * at its own pixel size (fillMaxWidth only). The source checks below fail on the 2.2.11 code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineMediaFullSize2212Test {
  private fun src(rel: String) = File("../common/src/commonMain/kotlin/chat/simplex/common/views/" + rel).readText()

  /** Fails on 2.2.11: its thumbnail tap was only `if (canOpen && preview != null) openProfilePhoto(preview)`. */
  @Test fun media_thumbnail_tap_tries_the_full_size_file_first() {
    val s = src("chat/KeylineContactProfile.kt")
    assertTrue(s.contains("if (!openKeylineMediaFullSize(ci, chat, media) && canOpen && preview != null) openProfilePhoto(preview)"))
    assertTrue(s.contains("ImageFullScreenView({ providerForGallery(items, ci.id, chat) {} }, close)"))
  }

  /** Fails on 2.2.11: its profile photo viewer used `Modifier.fillMaxWidth().imageZoomable(zoom, null)`. */
  @Test fun profile_photo_viewer_fills_the_screen_like_the_gallery() {
    val viewer = src("helpers/ChatInfoImage.kt").substringAfter("fun openProfilePhoto(")
    assertTrue(viewer.contains(".imageZoomable(")) ; assertTrue(viewer.contains("zoom,")) ; assertTrue(viewer.contains("bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1),")) ; assertTrue(viewer.contains(".fillMaxSize()"))
    assertFalse(viewer.contains("fillMaxWidth().imageZoomable"))
  }
}
