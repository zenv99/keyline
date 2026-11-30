package chat.simplex.app

import chat.simplex.common.KeylinePendingDelete
import chat.simplex.common.KeylinePendingDelete.Outcome
import org.junit.Assert.*
import org.junit.Test

/** 2.2.5: deleting a pending invite must hit the core and never show a raw API error. */
class KeylinePendingDelete225Test {
  @Test fun success_and_already_gone_refresh_the_list() {
    assertTrue(KeylinePendingDelete.listShouldRefresh(Outcome.DELETED))
    assertTrue(KeylinePendingDelete.listShouldRefresh(Outcome.ALREADY_GONE))
    assertFalse(KeylinePendingDelete.listShouldRefresh(Outcome.NETWORK))
    assertFalse(KeylinePendingDelete.listShouldRefresh(Outcome.FAILED))
    assertNull(KeylinePendingDelete.userTitle(Outcome.DELETED))
    assertNull(KeylinePendingDelete.userTitle(Outcome.ALREADY_GONE))
  }

  @Test fun already_gone_is_not_an_error() {
    assertEquals(Outcome.ALREADY_GONE, KeylinePendingDelete.classify("storeError", "pendingConnectionNotFound 12"))
    assertEquals(Outcome.ALREADY_GONE, KeylinePendingDelete.classify("chatError", "SEPendingConnectionNotFound {connId = 12}"))
    assertEquals(Outcome.DELETED, KeylinePendingDelete.classify("contactConnectionDeleted", "{}"))
  }

  @Test fun network_and_failure_use_plain_copy_not_raw_error() {
    assertEquals(Outcome.NETWORK, KeylinePendingDelete.classify("chatError", "BROKER TIMEOUT turn.example"))
    assertEquals(Outcome.NETWORK, KeylinePendingDelete.classify("error", "network error connecting to relay"))
    assertEquals(Outcome.FAILED, KeylinePendingDelete.classify("error", "unexpected"))
    for (o in listOf(Outcome.NETWORK, Outcome.FAILED)) {
      val title = KeylinePendingDelete.userTitle(o)!!
      val body = KeylinePendingDelete.userBody(o)!!
      assertFalse(title.contains("responseType"))
      assertFalse(body.contains("responseType"))
      assertFalse(title.startsWith("Error deleting"))
      assertFalse(body.contains("pendingConnectionNotFound"))
    }
  }

  @Test fun confirm_copy_does_not_say_stops_or_removes() {
    assertEquals("Delete this invite?", KeylinePendingDelete.CONFIRM_TITLE)
    assertFalse(KeylinePendingDelete.CONFIRM_BODY.contains("stops them contacting", ignoreCase = true))
    assertFalse(KeylinePendingDelete.CONFIRM_BODY.contains("removes them", ignoreCase = true))
    assertFalse(KeylinePendingDelete.CONFIRM_BODY.contains("deleted", ignoreCase = true))
  }

  @Test fun chat_id_parses_connection_api_id() {
    assertEquals(10L, KeylinePendingDelete.apiIdFromChatId(":10"))
    assertNull(KeylinePendingDelete.apiIdFromChatId("@3"))
  }
}
