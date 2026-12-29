package pc.android.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.pstn.*
import java.io.File

/** Saves number orders on this phone (plain text, no secrets; not included in cloud backups). */
class NumberOrderStore(private val file: File) {
    fun load(): NumberOrderBook = runCatching { if (file.exists()) NumberOrderBook.decode(file.readText()) else NumberOrderBook() }.getOrElse { NumberOrderBook() }
    fun save(book: NumberOrderBook) { file.parentFile?.mkdirs(); val tmp = File(file.path + ".tmp"); tmp.writeText(book.encode()); tmp.renameTo(file) }

    companion object {
        fun forContext(ctx: Context) = NumberOrderStore(File(ctx.noBackupFilesDir, "pc-number-orders.txt"))
        /** Withdrawn: Keyline no longer sells numbers or opens a first-party checkout. Always returns false. */
        fun openCheckout(ctx: Context, order: NumberOrder): Boolean = false
    }
}

const val BURN_CONFIRM_TITLE = "Remove this number?"
const val BURN_CONFIRM_BODY = "This removes the number from your KeyLine list. It does not cancel the number or eSIM with the partner. You would need to do that on the partner's site."
const val BURN_DONE_TITLE = "Removed from this list"
const val BURN_DONE_BODY = "It's been removed from this list. You can get a different number from a partner."

/**
 * List of every number still on this account. Several numbers are allowed. Burn is permanent and asks for one confirm.
 * After a removal, [onAdd] should open the partner Get a number screen.
 */
@Composable
fun NumberOrdersCard(orders: List<NumberOrder>, onBurn: (String) -> Unit, onAdd: (() -> Unit)? = null, onHelpInstall: ((NumberOrder) -> Unit)? = null) {
    var pendingBurn by remember { mutableStateOf<NumberOrder?>(null) }
    var burned by remember { mutableStateOf<NumberOrder?>(null) }
    Box(Modifier.fillMaxWidth().testTag("kl-numbers-list")) {
        Column(Modifier.fillMaxWidth()) {
            if (orders.isEmpty()) {
                Text("You don't have a number on this account yet. A number is optional — KeyLine-to-KeyLine calls never need one.", color = KeylineColors.Muted, fontSize = 14.sp)
            } else {
                SectionCard("Numbers", Icons.Default.Phone) {
                    orders.forEach { o -> NumberRow(o, onBurnRequest = { pendingBurn = o }, onHelpInstall = onHelpInstall) }
                }
            }
        }
        pendingBurn?.let { o ->
            BurnNumberDialog(order = o, onDismiss = { pendingBurn = null }, onConfirm = {
                onBurn(o.id); pendingBurn = null; burned = o
            })
        }
        burned?.let { o ->
            BurnedNumberDialog(order = o, onDismiss = { burned = null }, onGetNew = { burned = null; onAdd?.invoke() })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NumberRow(o: NumberOrder, onBurnRequest: () -> Unit, onHelpInstall: ((NumberOrder) -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    val swipe = rememberKeylineSwipe(deleteBothDirections = true) { v ->
        if (v == SwipeToDismissBoxValue.EndToStart || v == SwipeToDismissBoxValue.StartToEnd) { onBurnRequest(); false } else true
    }
    val dismiss = swipe.state
    val swiping = dismiss.currentValue != SwipeToDismissBoxValue.Settled || dismiss.targetValue != SwipeToDismissBoxValue.Settled
    SwipeToDismissBox(state = dismiss, backgroundContent = {
        if (swiping) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Red).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterEnd) {
            Text("Remove", color = KeylineColors.Text, fontWeight = FontWeight.Bold)
        }
    }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).then(swipe.modifier).testTag("kl-order-row-${o.id}")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface).padding(4.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(o.displayArea, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.testTag("kl-order-row-number-${o.id}"))
                o.poweredBy?.let { Text(it, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-order-row-powered-${o.id}")) }
                Text("On this list only. Sold by the partner, not by KeyLine.", color = KeylineColors.Muted, fontSize = 12.sp)
                if (o.isPartner && onHelpInstall != null) {
                    Text("Need help installing?", color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp).clickable { onHelpInstall(o) }.testTag("kl-esim-help-${o.id}"))
                }
            }
            Box {
                IconButton({ menu = true }, Modifier.testTag("kl-number-menu-${o.id}")) { Icon(Icons.Default.MoreVert, "Number actions", tint = KeylineColors.Muted) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Remove from this list") }, onClick = { menu = false; onBurnRequest() },
                        modifier = Modifier.testTag("kl-number-burn-${o.id}"))
                }
            }
        }
    }
}

@Composable
fun BurnNumberDialog(order: NumberOrder, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val body = BURN_CONFIRM_BODY
    val detail = listOfNotNull(order.displayArea, order.poweredBy).joinToString(" · ")
    ConfirmOverlay(tag = "kl-burn-dialog", title = BURN_CONFIRM_TITLE, titleTag = "kl-burn-title",
        body = body, bodyTag = "kl-burn-body",
        detail = detail,
        confirm = "Remove from this list", confirmTag = "kl-burn-confirm", confirmDestructive = true,
        dismiss = "Keep number", dismissTag = "kl-burn-keep", onConfirm = onConfirm, onDismiss = onDismiss)
}

@Composable
fun BurnedNumberDialog(order: NumberOrder, onDismiss: () -> Unit, onGetNew: () -> Unit) {
    ConfirmOverlay(tag = "kl-burned-dialog", title = BURN_DONE_TITLE, titleTag = "kl-burned-title",
        body = BURN_DONE_BODY + " " + order.displayArea + " is no longer on this account.", bodyTag = "kl-burned-body",
        confirm = "Get a new number", confirmTag = "kl-burned-get-new", confirmDestructive = false,
        dismiss = "Done", dismissTag = "kl-burned-done", onConfirm = onGetNew, onDismiss = onDismiss)
}

/** In-tree modal so a screenshot of the activity view includes the dialog (AlertDialog is a separate window). */
@Composable
fun ConfirmOverlay(tag: String, title: String, titleTag: String, body: String, bodyTag: String, detail: String? = null,
                   confirm: String, confirmTag: String, confirmDestructive: Boolean, dismiss: String? = null, dismissTag: String = "",
                   onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().background(KeylineColors.Obsidian.copy(alpha = 0.72f)).testTag(tag), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().padding(24.dp).clip(RoundedCornerShape(22.dp)).background(KeylineColors.Surface).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag(titleTag))
            detail?.let { Text(it, color = KeylineColors.Muted, fontSize = 13.sp) }
            Text(body, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.testTag(bodyTag))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (dismiss != null) {
                    TextButton(onDismiss, modifier = Modifier.testTag(dismissTag)) { Text(dismiss, color = KeylineColors.Muted) }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onConfirm, modifier = Modifier.testTag(confirmTag)) {
                    Text(confirm, color = if (confirmDestructive) KeylineColors.Red else KeylineColors.Accent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Prominent one-tap entry into partner sites. Label switches once the account already has a number. */
@Composable
fun AddNumberButton(hasNumbers: Boolean, fromPrice: String? = null, onClick: () -> Unit) {
    val title = if (hasNumbers) "Add number" else "Get a number"
    Column(Modifier.fillMaxWidth().testTag("kl-numbers-get"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick, modifier = Modifier.fillMaxWidth().height(56.dp).testTag("kl-numbers-add"), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) {
            Icon(Icons.Default.Add, null, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
            Text("$title · Partner sites", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Text("Open a partner to get a number or eSIM. Price shown on their site. Sold by the partner, not by KeyLine.",
            color = KeylineColors.Muted, fontSize = 13.sp)
    }
}
