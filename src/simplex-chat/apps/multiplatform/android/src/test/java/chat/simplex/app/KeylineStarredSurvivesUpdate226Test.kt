package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.KeylineStarred
import chat.simplex.common.views.chat.KeylineStarredItems
import chat.simplex.common.views.chat.StarredEntry
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.2.6: starred messages after an app update. The star list (a file in app_files) survives; the chat list only holds
 * the last message as its preview, so the starred items must be looked up in the chat database.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineStarredSurvivesUpdate226Test {
  private val t0 = Instant.fromEpochSeconds(1_764_000_000)
  private lateinit var store: File

  @Before fun setUp() {
    androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    store = File.createTempFile("kl-starred-226-", ".v1"); store.writeText("")
    KeylineStarred.resetForTest(store)
  }

  private fun text(id: Long, t: String) = ChatItem(
    chatDir = CIDirection.DirectRcv(),
    meta = CIMeta.getSample(id, Instant.fromEpochSeconds(t0.epochSeconds + id), t, CIStatus.RcvRead()),
    content = CIContent.RcvMsgContent(msgContent = MsgContent.MCText(t)),
    reactions = listOf()
  )

  @Test fun starred_items_resolve_from_db_after_update() = runBlocking {
    // Before the update: Ava's messages 3 and 40 were starred (40 was later edited).
    KeylineStarred.toggle("@1", 3, "Trail map is in the car")
    KeylineStarred.toggle("@1", 40, "Meet at 6")
    // "Update": the process restarts; the star file is re-read from disk.
    KeylineStarred.resetForTest(store)
    val entries = KeylineStarred.entries("@1")
    assertEquals(setOf(3L, 40L), entries.map { it.itemId }.toSet())

    val db = (1L..60L).map { text(it, "message $it") }.toMutableList()
    db[2] = text(3, "Trail map is in the car")
    db[39] = text(40, "Meet at 7 at the trail head")
    val preview = listOf(db.last()) // the chat list's one preview item

    // Old behaviour: matching against the preview finds nothing.
    assertTrue(entries.none { e -> preview.any { it.id == e.itemId } })

    val asked = mutableListOf<ChatPagination>()
    val found = KeylineStarredItems.resolve(entries, preview) { p ->
      asked += p
      when (p) {
        is ChatPagination.Last -> db.takeLast(25) // ids 36-60: item 40 is in the recent page, item 3 is not
        is ChatPagination.Around -> db.filter { kotlin.math.abs(it.id - p.chatItemId) <= p.count }
        else -> emptyList()
      }
    }
    assertEquals(setOf(3L, 40L), found.keys)
    assertEquals("Meet at 7 at the trail head", KeylineStarred.previewOf(found.getValue(40)))
    assertEquals("Trail map is in the car", KeylineStarred.previewOf(found.getValue(3)))
    // One recent page, then one lookup for the older item only.
    assertEquals(2, asked.size)
    assertEquals(3L, (asked[1] as ChatPagination.Around).chatItemId)
  }

  @Test fun no_db_queries_when_everything_is_in_memory() = runBlocking {
    val item = text(5, "Sam's address")
    var calls = 0
    val found = KeylineStarredItems.resolve(listOf(StarredEntry("@2", 5, "Sam's address")), listOf(item)) { calls++; emptyList() }
    assertEquals(setOf(5L), found.keys)
    assertEquals(0, calls)
  }

  @Test fun db_failure_keeps_saved_previews() = runBlocking {
    val found = KeylineStarredItems.resolve(listOf(StarredEntry("@2", 9, "saved text")), emptyList()) { emptyList() }
    assertTrue(found.isEmpty()) // the view then shows the saved preview, as before
  }
}
