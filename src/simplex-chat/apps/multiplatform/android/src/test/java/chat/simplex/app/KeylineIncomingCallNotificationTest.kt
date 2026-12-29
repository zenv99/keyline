package chat.simplex.app

import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import chat.simplex.app.model.CallNotificationStyle
import chat.simplex.app.model.NtfManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeylineIncomingCallNotificationTest {
  @Test fun systemCallNotificationKeepsSeparateAcceptAndDeclineActions() {
    val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    chat.simplex.common.platform.androidAppContext = ctx
    val lists = listOf(
      NtfManager.AcceptCallAction to NtfManager.RejectCallAction,
      "pc.android.phonelink.jmp.ANSWER" to "pc.android.phonelink.jmp.DECLINE"
    )
    lists.forEachIndexed { i, (acceptAction, declineAction) ->
      fun pending(action: String, code: Int) = PendingIntent.getActivity(
        ctx, 100 + i * 10 + code, Intent(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )
      val accept = pending(acceptAction, 1)
      val decline = pending(declineAction, 2)
      val open = pending("open", 3)
      val n = NotificationCompat.Builder(ctx, "calls")
        .setSmallIcon(R.drawable.ic_call_end_filled)
        .setFullScreenIntent(open, true)
        .setStyle(CallNotificationStyle.incoming(CallNotificationStyle.person("Ava", null), decline, accept, false))
        .build()
      assertEquals(2, n.actions.size)
      val actions = n.actions.map { shadowOf(it.actionIntent).savedIntent.action }.toSet()
      assertEquals(setOf(acceptAction, declineAction), actions)
      assertEquals(open, n.fullScreenIntent)
    }
  }

  @Test fun screensAndNotificationsKeepTheirExistingCallHandlers() {
    val root = generateSequence(File("").absoluteFile) { it.parentFile }
      .first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }
    fun src(p: String) = File(root, p).readText()
    val mp = "src/simplex-chat/apps/multiplatform/"
    val incoming = src(mp + "common/src/commonMain/kotlin/chat/simplex/common/views/call/IncomingCallAlertView.kt")
    assertTrue(incoming.contains("rejectCall = { cm.endCall(invitation = invitation) }"))
    assertTrue(incoming.contains("keylineCallPrivacyGate(invitation.callType.media, invitation.contact.contactId) { cm.acceptIncomingCall(invitation = invitation) }"))
    val lock = src(mp + "android/src/main/java/chat/simplex/app/views/call/CallActivity.kt")
    assertTrue(lock.contains("keylineCallPrivacyGate(invitation.callType.media) { cm.acceptIncomingCall(invitation = invitation) }"))
    val jmp = src("pc-android/src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
    assertTrue(jmp.contains("onAccept = { if (!torBlocksAnswer()) withMic { calls.accept() } }"))
    assertTrue(jmp.contains("calls.decline()") && jmp.contains("if (!wasRinging) declineStale()"))
    assertTrue(jmp.contains("ACTION_ANSWER -> { i.action = null; if (!torBlocksAnswer()) withMic { calls.accept() } }"))
    assertTrue(jmp.contains("ACTION_DECLINE -> {") && jmp.contains("if (!wasRinging) declineStale()"))
  }
}
