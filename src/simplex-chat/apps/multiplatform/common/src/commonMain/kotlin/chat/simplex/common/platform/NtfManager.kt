package chat.simplex.common.platform

import chat.simplex.common.AppLock
import chat.simplex.common.model.*
import chat.simplex.common.views.call.RcvCallInvitation
import chat.simplex.common.views.chatlist.acceptContactRequest
import chat.simplex.common.views.chatlist.openChat
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.onboarding.OnboardingStage
import chat.simplex.res.*
import kotlinx.coroutines.delay

enum class NotificationAction {
  ACCEPT_CONTACT_REQUEST
}

// Spec: spec/services/notifications.md#ntfManager
lateinit var ntfManager: NtfManager

abstract class NtfManager {
  fun notifyContactConnected(user: UserLike, contact: Contact) = displayNotification(
    user = user,
    chatId = contact.id,
    displayName = contact.displayName,
    msgText = generalGetString(MR.strings.notification_contact_connected)
  )

  fun notifyContactRequestReceived(user: UserLike, cInfo: ChatInfo.ContactRequest) = displayNotification(
    user = user,
    chatId = cInfo.id,
    displayName = cInfo.displayName,
    msgText = generalGetString(MR.strings.notification_new_contact_request),
    image = cInfo.image,
    listOf(
      NotificationAction.ACCEPT_CONTACT_REQUEST to { acceptContactRequestAction(user.userId, incognito = false, cInfo.id) }
    )
  )

  fun notifyMessageReceived(rhId: Long?, user: UserLike, cInfo: ChatInfo, cItem: ChatItem) {
    // Keyline: the upstream team contact is never shown, so it never notifies either.
    if (cInfo is ChatInfo.Direct && isUpstreamTeamContact(cInfo.contact)) { chat.simplex.common.KeylineDeliveryLog.log("ntf", "skip team contact"); return }
    val ref = chat.simplex.common.KeylineDeliveryLog.chatRef(cInfo.id)
    val allowed = allowedToShowNotification()
    if (!cItem.showNotification || !cInfo.ntfsEnabled(cItem) || !(allowed || chatModel.chatId.value != cInfo.id || chatModel.remoteHostId() != rhId)) {
      // KeyLine 2.2.17: log why no alert (no content)
      chat.simplex.common.KeylineDeliveryLog.log("ntf", "skip $ref show=${cItem.showNotification} on=${cInfo.ntfsEnabled(cItem)} allowed=$allowed open=${chatModel.chatId.value == cInfo.id}")
    }
    if (
      cItem.showNotification &&
      cInfo.ntfsEnabled(cItem) &&
      (
          allowed ||
              chatModel.chatId.value != cInfo.id ||
              chatModel.remoteHostId() != rhId)
    ) {
      val missed = cItem.content is CIContent.RcvCall && cItem.content.status == CICallStatus.Missed
      val text = hideSecrets(cItem, cInfo.isChannel).let { if (cItem.content.msgContent == null) chat.simplex.common.KeylineBrand.text(it) else chat.simplex.common.KeylineBrand.messagePreview(it) }
      if (missed) displayMissedCallNotification(user, cInfo.id, cInfo.displayName, text)
      else displayNotification(user = user, chatId = cInfo.id, displayName = cInfo.displayName, msgText = text)
    }
  }

  fun acceptContactRequestAction(userId: Long?, incognito: Boolean, chatId: ChatId) {
    val apiId = chatId.replace("<@", "").toLongOrNull() ?: return
    withLongRunningApi {
      awaitChatStartedIfNeeded(chatModel)
      // switching to the user the request was sent to, so that accepted contact is shown
      if (userId != null && userId != chatModel.currentUser.value?.userId && chatModel.currentUser.value != null) {
        chatModel.controller.showProgressIfNeeded {
          chatModel.controller.changeActiveUser(null, userId, null)
        }
        chatModel.clearOverlays.value = true
      }
      val isCurrentUser = chatModel.currentUser.value?.userId == userId
      // TODO include remote host in notification
      acceptContactRequest(null, incognito, apiId, isCurrentUser, chatModel)
      cancelNotificationsForChat(chatId)
    }
  }

  fun openChatAction(userId: Long?, chatId: ChatId) {
    withLongRunningApi {
      awaitChatStartedIfNeeded(chatModel)
      if (userId != null && userId != chatModel.currentUser.value?.userId && chatModel.currentUser.value != null) {
        // TODO include remote host ID in desktop notifications?
        chatModel.controller.showProgressIfNeeded {
          chatModel.controller.changeActiveUser(null, userId, null)
        }
      }
      val cInfo = chatModel.getChat(chatId)?.chatInfo
      chatModel.clearOverlays.value = true
      if (cInfo != null && (cInfo is ChatInfo.Direct || cInfo is ChatInfo.Group)) openChat(secondaryChatsCtx = null, rhId = null, cInfo)
    }
  }

  open fun showChatsAction(userId: Long?) {
    withLongRunningApi {
      awaitChatStartedIfNeeded(chatModel)
      if (userId != null && userId != chatModel.currentUser.value?.userId && chatModel.currentUser.value != null) {
        // TODO include remote host ID in desktop notifications?
        chatModel.controller.showProgressIfNeeded {
          chatModel.controller.changeActiveUser(null, userId, null)
        }
      }
      chatModel.chatId.value = null
      chatModel.clearOverlays.value = true
    }
  }

  fun acceptCallAction(chatId: ChatId) {
    AppLock.recheckAuthState()
    chatModel.clearOverlays.value = true
    val invitation = chatModel.callInvitations[chatId]
    if (invitation == null) {
      AlertManager.shared.showAlertMsg(generalGetString(MR.strings.call_already_ended))
    } else {
      // Keyline 1.0.5: notification Accept also shows the video relay notice first (no-op for audio / non-Keyline)
      chat.simplex.common.views.call.keylineCallPrivacyGate(invitation.callType.media, invitation.contact.contactId) { chatModel.callManager.acceptIncomingCall(invitation = invitation) }
    }
  }

  abstract fun notifyCallInvitation(invitation: RcvCallInvitation): Boolean
  abstract fun hasNotificationsForChat(chatId: String): Boolean
  abstract fun cancelNotificationsForChat(chatId: String)
  abstract fun cancelNotificationsForUser(userId: Long)
  /** 2.2.12: clear notifications of chats that have nothing unread left, and the summary / launcher dot if none remains. */
  open fun cancelNotificationsForReadChats(readChatIds: Collection<String>) {}
  abstract fun displayNotification(user: UserLike, chatId: String, displayName: String, msgText: String, image: String? = null, actions: List<Pair<NotificationAction, () -> Unit>> = emptyList())
  open fun displayMissedCallNotification(user: UserLike, chatId: String, displayName: String, msgText: String) =
    displayNotification(user = user, chatId = chatId, displayName = displayName, msgText = msgText)
  open fun cancelMissedCallNotifications(chatIds: Collection<String>) {}
  abstract fun cancelCallNotification()
  abstract fun cancelAllNotifications()
  abstract fun showMessage(title: String, text: String)
  // Android only
  abstract fun androidCreateNtfChannelsMaybeShowAlert()

  private suspend fun awaitChatStartedIfNeeded(chatModel: ChatModel, timeout: Long = 30_000) {
    // Still decrypting database
    if (chatModel.chatRunning.value == null) {
      val step = 50L
      for (i in 0..(timeout / step)) {
        if (chatModel.chatRunning.value == true || chatModel.controller.appPrefs.onboardingStage.get() == OnboardingStage.Step1_SimpleXInfo) {
          break
        }
        delay(step)
      }
    }
  }

  private fun hideSecrets(cItem: ChatItem, isChannel: Boolean = false): String {
    val md = cItem.formattedText
    return if (md != null) {
      var res = ""
      for (ft in md) {
        res += when (ft.format) {
          is Format.Secret -> "..."
          is Format.Markup -> ft.format.token.previewText
          is Format.Escape -> ""
          else -> ft.text
        }
      }
      if (cItem.content.msgContent is MsgContent.MCReport) generalGetString(MR.strings.notification_group_report).format(res) else res
    } else {
      val mc = cItem.content.msgContent
      if (mc is MsgContent.MCReport) {
        generalGetString(MR.strings.notification_group_report).format(cItem.text(isChannel).ifEmpty { mc.reason.text })
      } else {
        cItem.text(isChannel)
      }
    }
  }
}
