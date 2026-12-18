package chat.simplex.app

import chat.simplex.common.model.*
import chat.simplex.common.views.chat.KeylineSeen
import chat.simplex.common.views.chat.KeylineViewOnce
import chat.simplex.common.views.chat.isPendingViewOnceMedia
import chat.simplex.common.views.chat.isViewOnceOpenedState
import chat.simplex.common.views.chat.viewOnceLabel
import kotlinx.datetime.Clock
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 2.2.21: the 5-second timer starts only when the recipient opens the media; the sender never treats delivery as opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class KeylineViewOnce2221Test {
  @Before fun reset() {
    chat.simplex.common.platform.androidAppContext = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    KeylineViewOnce.resetForTest()
    KeylineSeen.resetForTest(File.createTempFile("kl-seen", ".txt"))
  }

  private fun rcv(id: Long, ttl: Int, pending: Boolean) = ChatItem(
    chatDir = CIDirection.DirectRcv(),
    meta = CIMeta.getSample(id, Clock.System.now(), "", if (pending) CIStatus.RcvNew() else CIStatus.RcvRead(),
      itemTimed = CITimed(ttl, if (pending) null else Clock.System.now())),
    content = CIContent.RcvMsgContent(msgContent = MsgContent.MCImage("", "img")),
    reactions = listOf()
  )

  private fun snd(id: Long, ttl: Int, status: CIStatus, shared: String) = ChatItem(
    chatDir = CIDirection.DirectSnd(),
    meta = CIMeta.getSample(id, Clock.System.now(), "", status, itemTimed = CITimed(ttl, Clock.System.now())).copy(itemSharedMsgId = shared),
    content = CIContent.SndMsgContent(msgContent = MsgContent.MCImage("", "img")),
    reactions = listOf()
  )

  @Test fun recipient_delivered_or_chat_opened_does_not_start_timer() {
    val five = rcv(1, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, pending = true)
    // Delivered, chat opened, chat-list / notification "Mark as read": the item stays pending until the recipient opens it.
    assertTrue(five.isPendingViewOnceMedia())
    assertFalse(five.isViewOnceOpenedState())
    assertEquals("5 seconds", five.viewOnceLabel())
    assertEquals(emptyList<Long>(), KeylineViewOnce.readableIds(listOf(five)))
    val once = rcv(2, KeylineViewOnce.FALLBACK_TTL_SECONDS, pending = true)
    val text = rcv(3, 0, pending = true).let { it.copy(content = CIContent.RcvMsgContent(msgContent = MsgContent.MCText("hi")), meta = it.meta.copy(itemTimed = null)) }
    assertEquals(listOf(3L), KeylineViewOnce.readableIds(listOf(five, once, text)))
  }

  @Test fun recipient_after_open_is_opened() {
    val opened = rcv(4, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, pending = false)
    assertFalse(opened.isPendingViewOnceMedia())
    assertTrue(opened.isViewOnceOpenedState())
    assertEquals("Opened", opened.viewOnceLabel())
  }

  @Test fun sender_delivery_receipt_is_not_opened() {
    val delivered = snd(5, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete), "shared-5")
    val sent = snd(6, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, CIStatus.SndSent(SndCIStatusProgress.Complete), "shared-6")
    assertFalse(delivered.isViewOnceOpenedState())
    assertEquals("5 seconds · Sent", delivered.viewOnceLabel())
    assertEquals("5 seconds · Sent", sent.viewOnceLabel())
    val once = snd(7, KeylineViewOnce.FALLBACK_TTL_SECONDS, CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete), "shared-7")
    assertEquals("View once · Sent", once.viewOnceLabel())
    // Delivery must not wipe the sender's file.
    KeylineViewOnce.onSentItemUpdated("@1", delivered)
  }

  @Test fun sender_seen_signal_means_opened() {
    val delivered = snd(8, KeylineViewOnce.FIVE_WIRE_TTL_SECONDS, CIStatus.SndRcvd(MsgReceiptStatus.Ok, SndCIStatusProgress.Complete), "shared-8")
    KeylineSeen.markSeen(listOf("shared-8"))
    assertTrue(delivered.isViewOnceOpenedState())
    assertEquals("Opened", delivered.viewOnceLabel())
  }

  @Test fun read_paths_never_use_whole_chat_read_for_view_once() {
    val list = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chatlist/ChatListNavLinkView.kt").readText()
    val mark = list.substring(list.indexOf("fun markChatRead(c: Chat)"))
    assertFalse("chat list Mark as read must not call apiChatRead (it marks every item)", mark.substring(0, mark.indexOf("fun markChatUnread")).contains("apiChatRead("))
    val chat = File("../common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatView.kt").readText()
    assertFalse(chat.contains("chatModel.controller.apiChatRead("))
    assertTrue(chat.contains("chatModel.chatsContext.chatItems.toList()"))
  }
}
