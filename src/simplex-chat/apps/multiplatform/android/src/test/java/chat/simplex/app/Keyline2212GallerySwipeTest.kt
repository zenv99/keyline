package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.keylineGalleryItems
import chat.simplex.common.views.chat.item.GallerySwipeDismiss
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * KeyLine 2.2.12: the contact media viewer swipes the way the grid reads (left = next item), and a swipe up or down closes it.
 * 2.2.12 vc442 sorted the viewer oldest first while the grid is newest first, so swiping left from the first thumbnail did nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Keyline2212GallerySwipeTest {
  private fun item(id: Long, ts: Long) = ChatItem(
    CIDirection.DirectRcv(), CIMeta.getSample(id, Instant.fromEpochSeconds(ts), "", CIStatus.RcvRead()),
    CIContent.RcvMsgContent(MsgContent.MCImage("", "")), reactions = listOf(), file = null
  )

  private fun src(rel: String) = File("../common/src/commonMain/kotlin/chat/simplex/common/views/" + rel).readText()

  @Test fun viewer_order_is_the_grid_order_newest_first() {
    val grid = listOf(item(3, 300), item(2, 200), item(1, 100)) // as the Media grid lists them
    assertEquals(listOf(3L, 2L, 1L), keylineGalleryItems(grid).map { it.id })
    assertEquals(listOf(3L, 2L, 1L), keylineGalleryItems(grid.reversed()).map { it.id })
  }

  @Test fun swipe_left_is_page_plus_one_which_is_the_next_grid_item() {
    // providerForGallery: page + 1 is the next later entry of the list it is given, so a newest-first list makes swipe left the next older item.
    val g = src("chat/ChatView.kt").substringAfter("fun providerForGallery(")
    assertTrue(g.contains("for (chatItemsIndex in if (skipInternalIndex >= 0) indexOfFirst downTo 0 else indexOfFirst..chatItems.lastIndex)"))
    assertTrue(g.contains("val internalIndex = initialIndex - index"))
    assertTrue(src("chat/KeylineContactProfile.kt").contains("sortedByDescending { it.meta.itemTs }"))
  }

  @Test fun vertical_swipe_is_taken_only_when_mostly_vertical_and_not_zoomed() {
    assertTrue(GallerySwipeDismiss.takesGesture(2f, 40f, 1f))
    assertTrue(GallerySwipeDismiss.takesGesture(-2f, -40f, 1f))
    assertFalse("a sideways swipe belongs to the pager", GallerySwipeDismiss.takesGesture(40f, 5f, 1f))
    assertFalse("a diagonal drag stays with the pager", GallerySwipeDismiss.takesGesture(30f, 32f, 1f))
    assertFalse("a zoomed picture pans instead", GallerySwipeDismiss.takesGesture(0f, 60f, 2f))
  }

  @Test fun closes_past_a_distance_or_a_fling_else_springs_back() {
    val h = 2000f
    assertTrue(GallerySwipeDismiss.shouldClose(450f, 0f, h))
    assertTrue(GallerySwipeDismiss.shouldClose(-450f, 0f, h))
    assertFalse(GallerySwipeDismiss.shouldClose(150f, 200f, h))
    assertTrue("fast flick down", GallerySwipeDismiss.shouldClose(120f, 3000f, h))
    assertTrue("fast flick up", GallerySwipeDismiss.shouldClose(-120f, -3000f, h))
    assertFalse("fast but back the other way", GallerySwipeDismiss.shouldClose(120f, -3000f, h))
    assertFalse("a tiny twitch is not a close", GallerySwipeDismiss.shouldClose(5f, 4000f, h))
    assertFalse(GallerySwipeDismiss.shouldClose(900f, 0f, 0f))
  }

  @Test fun content_fades_with_the_drag() {
    assertEquals(1f, GallerySwipeDismiss.alpha(0f, 2000f), 0.001f)
    assertEquals(0.5f, GallerySwipeDismiss.alpha(600f, 2000f), 0.001f)
    assertEquals(0f, GallerySwipeDismiss.alpha(-1200f, 2000f), 0.001f)
    assertEquals(0f, GallerySwipeDismiss.alpha(3000f, 2000f), 0.001f)
  }

  @Test fun both_viewers_use_it_and_the_zoom_state_guards_it() {
    val v = src("chat/item/ImageFullScreenView.kt")
    assertTrue(v.contains("Box(Modifier.fillMaxSize().gallerySwipeDismiss({ zoomStates[pagerState.currentPage]?.scale ?: 1f }, goBack))"))
    assertTrue(v.contains("zoomStates[pageKey] = zoomState"))
    assertTrue(src("helpers/ChatInfoImage.kt").contains(".gallerySwipeDismiss({ zoom.scale }, close)"))
    val d = src("chat/item/GallerySwipeDismiss.kt")
    assertTrue("watches before the children, takes only a vertical single-finger drag", d.contains("PointerEventPass.Initial") && d.contains("count { it.pressed } > 1"))
  }
}
