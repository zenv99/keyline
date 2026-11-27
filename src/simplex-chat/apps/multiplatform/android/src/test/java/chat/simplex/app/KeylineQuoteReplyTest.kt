package chat.simplex.app

import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.views.chat.ComposeContextItem
import chat.simplex.common.views.chat.ComposeState
import chat.simplex.common.views.chat.item.applyQuoteReply
import chat.simplex.common.views.chat.item.chatItemCanReply
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Quote-reply eligibility matches the message Reply menu. In-chat swipe-right
 * and the menu both call [applyQuoteReply].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineQuoteReplyTest {
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private val direct get() = ChatInfo.Direct.sampleData
  private val notes get() = ChatInfo.Local.sampleData

  @Test fun text_message_can_be_replied_to() {
    assertTrue(chatItemCanReply(ChatItem.getSampleData(), direct, live = false))
  }

  @Test fun skips_deleted_live_notes_unsent_calls_and_events() {
    assertFalse(chatItemCanReply(ChatItem.getSampleData(itemDeleted = CIDeleted.Deleted(null)), direct, live = false))
    assertFalse(chatItemCanReply(ChatItem.getSampleData(itemLive = true), direct, live = false))
    assertFalse(chatItemCanReply(ChatItem.getSampleData(), direct, live = true))
    assertFalse(chatItemCanReply(ChatItem.getSampleData(), notes, live = false))
    assertFalse(chatItemCanReply(ChatItem.getSampleData(id = -1), direct, live = false))
    assertFalse(chatItemCanReply(ChatItem.getSampleData().copy(content = CIContent.RcvCall(CICallStatus.Ended, 12)), direct, live = false))
    assertFalse(chatItemCanReply(ChatItem.getGroupEventSample(), ChatInfo.Group.sampleData, live = false))
    assertFalse(chatItemCanReply(ChatItem.getGroupInvitationSample(), ChatInfo.Group.sampleData, live = false))
  }

  @Test fun applyQuoteReply_sets_quoted_item_on_composer() {
    val item = ChatItem.getSampleData(text = "On my way")
    val state = mutableStateOf(ComposeState(useLinkPreviews = false))
    applyQuoteReply(item, state, useLinkPreviews = false)
    val ctx = state.value.contextItem
    assertTrue(ctx is ComposeContextItem.QuotedItem)
    assertEquals(item.id, (ctx as ComposeContextItem.QuotedItem).chatItem.id)
    assertEquals("On my way", ctx.chatItem.content.text)
  }
}
