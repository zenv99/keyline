package pc.android.home

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics

/** Merges recorded calls and chat call entries, hiding only entries removed from the Calls tab. */
object KeylineCallHistory {
    fun key(row: CallRowUi): String = row.historyKey ?: ("log:" + row.id)

    private fun duplicateKey(row: CallRowUi): String = "${row.contactKey}|${row.time}|${row.dir}"

    fun visible(logged: List<CallRowUi>, fromChats: List<CallRowUi>, deleted: Set<String>): List<CallRowUi> =
        (logged + fromChats).filterNot { key(it) in deleted }.distinctBy { duplicateKey(it) }

    fun deletionKeys(selected: CallRowUi, logged: List<CallRowUi>, fromChats: List<CallRowUi>): Set<String> {
        val keys = linkedSetOf(key(selected))
        (logged + fromChats).filter { duplicateKey(it) == duplicateKey(selected) }.forEach { keys += key(it) }
        return keys
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CallRowSwipe(
    onDelete: (() -> Unit)?,
    onReply: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val enableDelete = onDelete != null
    val enableReply = onReply != null
    if (!enableDelete && !enableReply) { content(); return }
    val swipe = rememberKeylineSwipe { value ->
        when {
            chatListSwipeIsDelete(value) && onDelete != null -> { onDelete(); false }
            chatListSwipeIsReply(value) && onReply != null -> { onReply(); false }
            value == SwipeToDismissBoxValue.Settled -> true
            else -> false
        }
    }
    val state = swipe.state
    SwipeToDismissBox(
        state = state,
        modifier = swipe.modifier.testTag("kl-call-swipe").semantics {
            customActions = buildList {
                if (onReply != null) add(CustomAccessibilityAction("Reply") { onReply(); true })
                if (onDelete != null) add(CustomAccessibilityAction("Delete") { onDelete(); true })
            }
        },
        enableDismissFromStartToEnd = enableReply,
        enableDismissFromEndToStart = enableDelete,
        backgroundContent = { ChatRowSwipeBackground(state.dismissDirection) },
    ) { content() }
}

@Composable
internal fun CallDeleteConfirm(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Delete this call?", color = KeylineColors.Text) },
        text = { Text("This removes it from this phone only.", color = KeylineColors.Muted) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("kl-call-delete-confirm")) {
                Text("Delete", color = KeylineColors.Red)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("kl-call-delete-cancel")) {
                Text("Cancel", color = KeylineColors.Accent)
            }
        },
    )
}
