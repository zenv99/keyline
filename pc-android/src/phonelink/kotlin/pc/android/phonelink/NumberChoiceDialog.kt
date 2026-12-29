package pc.android.phonelink

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import pc.android.home.KeylineColors

const val NUMBER_CHOICE_ADD = "Add new number"
const val NUMBER_CHOICE_REPLACE = "Replace my number"

const val REPLACE_CONFIRM_MOVE_NOTE = "This moves a number from another carrier."

fun replaceNumberConfirm(current: String?): String =
    if (current.isNullOrBlank()) "Replace this number? The old number will be removed."
    else "Replace $current? The old number will be removed."

/** Exactly two choices when adding a number while a line already exists. Replacing needs a separate confirmation. */
@Composable
fun NumberChoiceDialog(
    current: String?,
    onAdd: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val bg = if (light) MaterialTheme.colorScheme.surface else KeylineColors.Surface
    val text = if (light) MaterialTheme.colorScheme.onSurface else KeylineColors.Text
    val accent = KeylineColors.Accent
    val onAccent = KeylineColors.AccentInk
    val red = if (light) Color(0xFFB3261E) else KeylineColors.Red

    val dismiss by rememberUpdatedState(onDismiss)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = bg,
                contentColor = text,
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag(if (confirm) "kl-number-replace-confirm" else "kl-number-choice"),
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!confirm) {
                        Button(
                            onClick = onAdd,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-number-choice-add"),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
                        ) { Text(NUMBER_CHOICE_ADD, fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = { confirm = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-number-choice-replace"),
                        ) { Text(NUMBER_CHOICE_REPLACE, color = text, fontWeight = FontWeight.SemiBold) }
                    } else {
                        Text(replaceNumberConfirm(current), color = text, modifier = Modifier.testTag("kl-number-replace-text"))
                        Text(REPLACE_CONFIRM_MOVE_NOTE, color = text, modifier = Modifier.testTag("kl-number-replace-move-note"))
                        Button(
                            onClick = onReplace,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-number-replace-yes"),
                            colors = ButtonDefaults.buttonColors(containerColor = red, contentColor = if (light) Color.White else Color.Black),
                        ) { Text("Replace", fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = { confirm = false },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-number-replace-cancel"),
                        ) { Text("Cancel", color = text, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
            }
    }
}
