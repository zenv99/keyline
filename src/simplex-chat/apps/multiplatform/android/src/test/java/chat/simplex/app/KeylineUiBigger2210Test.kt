package chat.simplex.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * KeyLine 2.2.10: incoming and ongoing call notifications use CallStyle (large
 * Answer/Decline and Hang up). Compose preview cancel buttons use a 56.dp
 * touch target, a 54.dp filled circle, and a 48.dp thick X (about 2x the original).
 */
class KeylineUiBigger2210Test {
  private val mp = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() && File(it, "common").isDirectory }
  private fun src(path: String) = File(mp, path).readText()

  private val ntf get() = src("android/src/main/java/chat/simplex/app/model/NtfManager.android.kt")
  private val style get() = src("android/src/main/java/chat/simplex/app/model/CallNotificationStyle.kt")
  private val callService get() = src("android/src/main/java/chat/simplex/app/CallService.kt")
  private val cancelBtn get() = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposePreviewCancelButton.kt")

  @Test fun incomingCall_usesCallStyleForIncomingCall() {
    val s = style
    assertTrue(s.contains("NotificationCompat.CallStyle.forIncomingCall(caller, declineIntent, answerIntent)"))
    assertTrue(s.contains("setIsVideo(video)"))
    val n = ntf
    val notify = n.substringAfter("fun notifyCallInvitation").substringBefore("fun pcPublicVersion")
    assertTrue(notify.contains("CallNotificationStyle.incoming(caller, declineIntent, acceptIntent"))
    assertTrue(notify.contains("addPerson(caller)"))
    assertTrue("full-screen intent stays so Android 14+ accepts CallStyle", notify.contains("setFullScreenIntent"))
    // CallStyle already provides Answer/Decline; adding the old small actions would duplicate them
    assertFalse(notify.contains("addAction(R.drawable.ntf_icon, generalGetString(MR.strings.accept)"))
    assertFalse(notify.contains("addAction(R.drawable.ntf_icon, generalGetString(MR.strings.reject)"))
    // Same Accept/Reject pending intents as before
    assertTrue(notify.contains("chatPendingIntent(AcceptCallAction, invitation.user.userId, contactId)"))
    assertTrue(notify.contains("chatPendingIntent(RejectCallAction, invitation.user.userId, contactId, true)"))
  }

  @Test fun ongoingCall_usesCallStyleForHangUp() {
    val s = style
    assertTrue(s.contains("NotificationCompat.CallStyle.forOngoingCall(participant, hangupIntent)"))
    val c = callService
    val create = c.substringAfter("private fun createNotification").substringBefore("override fun onBind")
    assertTrue(create.contains("CallNotificationStyle.ongoing(participant, endCallPendingIntent, callHasVideo())"))
    assertTrue(create.contains("addPerson(participant)"))
    assertTrue(create.contains("setCategory(NotificationCompat.CATEGORY_CALL)"))
    assertFalse(create.contains("addAction(R.drawable.ntf_icon, generalGetString(MR.strings.call_service_notification_end_call)"))
    // End-call broadcast target is unchanged
    assertTrue(c.contains("notificationIntent.setAction(EndCallAction)"))
  }

  @Test fun messageNotifications_haveNoReplyOrMarkReadActions() {
    val display = ntf.substringAfter("fun displayNotification").substringBefore("fun notifyCallInvitation")
    assertTrue(display.contains("NotificationAction.ACCEPT_CONTACT_REQUEST"))
    assertFalse(display.contains("MARK_READ") || display.contains("Mark read") || display.contains("REPLY"))
    // No CallStyle or MessagingStyle here; contact-request Accept stays a standard action
    assertFalse(display.contains("CallStyle"))
    assertFalse(display.contains("MessagingStyle"))
  }

  @Test fun composeCancel_56dpTargetFilledCircleAnd2xIcon() {
    val b = cancelBtn
    assertTrue(b.contains("val ComposePreviewCancelIconSize = 48.dp"))
    assertTrue(b.contains("val ComposePreviewCancelCircleSize = 54.dp"))
    assertTrue(b.contains("val ComposePreviewCancelTargetSize = 56.dp"))
    assertTrue(b.contains("val ComposePreviewCancelStroke = 5.5.dp"))
    // 2.2.37: the sizes are parameters whose defaults are the shared sizes above (only the voice bar passes others)
    assertTrue(b.contains("targetSize: Dp = ComposePreviewCancelTargetSize") && b.contains(".size(targetSize)"))
    assertTrue(b.contains("iconSize: Dp = ComposePreviewCancelIconSize") && b.contains("Canvas(Modifier.size(iconSize))"))
    assertTrue(b.contains("glyphInset: Dp = 9.dp") && b.contains("stroke: Dp = ComposePreviewCancelStroke"))
    assertTrue(b.contains("circleSize: Dp = ComposePreviewCancelCircleSize") && b.contains(".size(circleSize)"))
    assertTrue(b.contains("CircleShape"))
    assertTrue(b.contains("background(circleColor)"))
    assertTrue(b.contains("val circleColor = MaterialTheme.colors.primary"))
    assertTrue(b.contains("val crossColor = MaterialTheme.colors.background"))
    assertTrue(b.contains("StrokeCap.Round"))
    // IconButton forces 48.dp, which is too small for this control
    assertFalse(b.contains("IconButton("))
    assertFalse(b.contains("painterResource(MR.images.ic_close)"))
  }

  @Test fun composePreviews_useSharedCancelButton() {
    val image = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeImageView.kt")
    val file = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeFileView.kt")
    val voice = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeVoiceView.kt")
    val quote = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ContextItemView.kt")
    val link = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeChatLinkView.kt")
    assertTrue(image.contains("ComposePreviewCancelButton("))
    assertTrue(image.contains("icon_descr_cancel_image_preview"))
    assertTrue(file.contains("ComposePreviewCancelButton("))
    assertTrue(file.contains("icon_descr_cancel_file_preview"))
    assertTrue(voice.contains("ComposePreviewCancelButton("))
    assertTrue(voice.contains("AudioPlayer.stop(filePath)"))
    assertTrue(quote.contains("ComposePreviewCancelButton("))
    assertTrue(quote.contains("cancel_verb"))
    assertTrue(link.contains("ComposePreviewCancelButton("))
    // old padded 24.dp-looking close icons are gone from these previews
    for ((name, src) in listOf("image" to image, "file" to file, "voice" to voice, "quote" to quote, "link" to link)) {
      assertFalse("$name still uses a raw close IconButton", src.contains("painterResource(MR.images.ic_close)"))
      assertTrue("$name row is too short for a 56.dp cancel", src.contains("heightIn(min = 68.dp)"))
    }
  }

  @Test fun themeColorsUnchanged_andCopyUnchanged() {
    val b = cancelBtn
    assertFalse("do not hard-code a new accent", b.contains("0xFF12B76A") || b.contains("KeylineAccent"))
    assertTrue(b.contains("MaterialTheme.colors.primary"))
    assertTrue(b.contains("MaterialTheme.colors.background"))
    val image = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeImageView.kt")
    val file = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ComposeFileView.kt")
    val quote = src("common/src/commonMain/kotlin/chat/simplex/common/views/chat/ContextItemView.kt")
    assertTrue(image.contains("stringResource(MR.strings.icon_descr_cancel_image_preview)"))
    assertTrue(file.contains("stringResource(MR.strings.icon_descr_cancel_file_preview)"))
    assertTrue(quote.contains("stringResource(MR.strings.cancel_verb)"))
  }
}
