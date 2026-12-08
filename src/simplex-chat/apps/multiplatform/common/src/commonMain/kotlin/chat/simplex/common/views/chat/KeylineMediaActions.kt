package chat.simplex.common.views.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import chat.simplex.common.model.*
import chat.simplex.common.platform.*
import chat.simplex.common.views.chat.item.ItemAction
import chat.simplex.common.views.chat.item.SaveContentItemAction
import chat.simplex.common.views.chat.item.rememberSaveFileLauncher
import chat.simplex.common.views.helpers.ModalManager
import chat.simplex.res.MR
import dev.icerock.moko.resources.compose.painterResource

/**
 * KeyLine 2.2.12: Copy, Save, Share and Forward for a contact's media (Contact > Media long-press and the full-screen
 * viewer's menu). Save, Share and Forward are upstream's own actions (SaveContentItemAction, shareFile, SharedContent.Forward).
 * View once and disappearing media get no Copy, Save or Share (view once media is already kept out of this gallery).
 */
enum class KeylineMediaAction(val label: String) { COPY("Copy"), SAVE("Save"), SHARE("Share"), FORWARD("Forward") }

fun keylineMediaActions(isImage: Boolean, fileOnPhone: Boolean, viewOnce: Boolean, disappearing: Boolean,
                        forwardingAllowed: Boolean, deleted: Boolean): List<KeylineMediaAction> {
  if (!fileOnPhone || viewOnce || deleted) return emptyList()
  val out = mutableListOf<KeylineMediaAction>()
  if (!disappearing) {
    if (isImage) out += KeylineMediaAction.COPY
    out += KeylineMediaAction.SAVE
    out += KeylineMediaAction.SHARE
  }
  if (forwardingAllowed) out += KeylineMediaAction.FORWARD // upstream's forward rule
  return out
}

fun ChatItem.keylineMediaActions(): List<KeylineMediaAction> = keylineMediaActions(
  isImage = content.msgContent is MsgContent.MCImage,
  fileOnPhone = isKeylineMedia() && file?.loaded == true && getLoadedFilePath(file) != null,
  viewOnce = isViewOnceLocked(),
  disappearing = meta.itemTimed != null,
  forwardingAllowed = file == null || file.forwardingAllowed(),
  deleted = meta.itemDeleted != null,
)

/** Puts the image on the clipboard as a content:// URI from the app's FileProvider (Android). */
expect fun keylineCopyImage(ci: ChatItem)

@Composable
fun KeylineMediaActionItems(ci: ChatItem, chat: Chat, showMenu: MutableState<Boolean>) {
  val saveFileLauncher = rememberSaveFileLauncher(ciFile = ci.file)
  ci.keylineMediaActions().forEach { a ->
    when (a) {
      KeylineMediaAction.COPY -> ItemAction(a.label, painterResource(MR.images.ic_content_copy)) { showMenu.value = false; keylineCopyImage(ci) }
      KeylineMediaAction.SAVE -> SaveContentItemAction(ci, saveFileLauncher, showMenu)
      KeylineMediaAction.SHARE -> ItemAction(a.label, painterResource(MR.images.ic_share)) {
        showMenu.value = false
        getLoadedFileSource(ci.file)?.let { shareFile(ci.text, it) }
      }
      KeylineMediaAction.FORWARD -> ItemAction(a.label, painterResource(MR.images.ic_forward)) {
        showMenu.value = false
        // Same as forwarding from the chat: leave the chat, then pick where to send it.
        ModalManager.closeAllModalsEverywhere()
        chatModel.chatId.value = null
        chatModel.sharedContent.value = SharedContent.Forward(listOf(ci), chat.chatInfo)
      }
    }
  }
}
