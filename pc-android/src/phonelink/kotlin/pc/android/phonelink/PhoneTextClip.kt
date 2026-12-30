package pc.android.phonelink

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors

/**
 * 2.2.39 copy and paste for My Number texts. Copying is always started by the user (hold, then Copy). Nothing here reads the
 * clipboard; paste is Android's own text-field menu. Copied text is never logged.
 */
object PhoneTextClip {
    const val COPY = "Copy"
    const val SELECT_TEXT = "Select text"
    const val SHARE = "Share"
    const val COPIED = "Copied"
    const val MESSAGE_OPTIONS = "Message options"
    const val COPY_NUMBER = "Copy number"

    private val CODE_WORDS = Regex("\\b(code|pin|passcode|password|otp|verification|verify|login|log in|sign in|signin|2fa|one[- ]time)\\b", RegexOption.IGNORE_CASE)
    private val CODE_DIGITS = Regex("(?<![0-9])[0-9]{4,8}(?![0-9])|(?<![0-9])[0-9]{3}[ -][0-9]{3}(?![0-9])")

    /** A login / verification code: short digits alone, or a code word next to 4-8 digits. Such copies are marked sensitive. */
    fun looksLikeLoginCode(body: String): Boolean {
        val t = body.trim()
        if (t.isEmpty()) return false
        if (Regex("^[0-9][0-9 -]{2,9}[0-9]$").matches(t) && t.count { it.isDigit() } in 4..8) return true
        return CODE_WORDS.containsMatchIn(t) && CODE_DIGITS.containsMatchIn(t)
    }

    /** Puts [text] on the clipboard. [sensitive] hides it in Android's clipboard preview (Android 13+), as the Number Lock PIN copy does. */
    fun copy(ctx: Context, label: String, text: String, sensitive: Boolean = false): Boolean {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return false
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        cm.setPrimaryClip(clip)
        return true
    }

    /** Opens Android's share sheet with [text]. Never sends a text. */
    fun share(ctx: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        // 2.2.55: a context that is not a screen (for example the app context) needs NEW_TASK, or Android refuses to open the sheet.
        val chooser = Intent.createChooser(send, SHARE)
        if (ctx !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(chooser) }
    }
}

/**
 * Hold a My Number text (sent, received, failed, or from the JMP service thread): Copy, Select text, Share.
 * [onTap] stays the bubble's own tap (retry on a failed text); a hold never calls it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HoldTextMenu(
    body: String,
    id: String,
    onTap: (() -> Unit)? = null,
    tapEnabled: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable (selecting: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier.combinedClickable(
                onClickLabel = null,
                onLongClickLabel = PhoneTextClip.MESSAGE_OPTIONS,
                onLongClick = { open = true },
                onClick = { if (selecting) selecting = false else if (tapEnabled) onTap?.invoke() },
            ),
        ) { content(selecting) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(PhoneTextClip.COPY) }, onClick = {
                open = false
                PhoneTextClip.copy(ctx, "KeyLine", body, sensitive = PhoneTextClip.looksLikeLoginCode(body))
            }, modifier = Modifier.testTag("kl-msg-copy-$id"))
            DropdownMenuItem(text = { Text(PhoneTextClip.SELECT_TEXT) }, onClick = { open = false; selecting = true },
                modifier = Modifier.testTag("kl-msg-select-$id"))
            DropdownMenuItem(text = { Text(PhoneTextClip.SHARE) }, onClick = { open = false; PhoneTextClip.share(ctx, body) },
                modifier = Modifier.testTag("kl-msg-share-$id"))
        }
    }
}

/**
 * The message body while "Select text" is on: a read-only text field, all selected, so Android's own selection handles and
 * Copy / Share toolbar work on part of the text. Read-only: nothing can be typed or sent.
 */
@Composable
fun SelectableBody(body: String, id: String) {
    var value by remember(body) { mutableStateOf(TextFieldValue(body, TextRange(0, body.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(KeylineColors.Accent, KeylineColors.Accent.copy(alpha = 0.4f))) {
        BasicTextField(
            value = value, onValueChange = { value = it.copy(text = body) }, readOnly = true,
            textStyle = TextStyle(color = KeylineColors.Text, fontSize = 15.sp),
            cursorBrush = SolidColor(KeylineColors.Accent),
            modifier = Modifier.focusRequester(focus).testTag("kl-msg-selectable-$id"),
        )
    }
}

/** Hold a phone number (thread title, a Calls row, a Texts row) to copy the number, never the contact name. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.holdToCopyNumber(number: String, onTap: (() -> Unit)? = null, tapEnabled: Boolean = true): Modifier {
    val copy = LocalCopyNumber.current
    if (number == pc.android.phonelink.jmp.JmpAddress.SERVICE_THREAD) return this.then(if (onTap != null) Modifier.clickable(enabled = tapEnabled) { onTap() } else Modifier)
    return this.combinedClickable(
        onLongClickLabel = PhoneTextClip.COPY_NUMBER,
        onLongClick = { copy(number) },
        onClick = { if (tapEnabled) onTap?.invoke() },
    )
}

/** Copies a held number (plain copy). Provided by the My Number screens; default does nothing outside them. */
val LocalCopyNumber = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
fun rememberCopyNumber(): (String) -> Unit {
    val ctx = LocalContext.current
    return remember(ctx) { { n: String -> PhoneTextClip.copy(ctx, "KeyLine", pc.android.phonelink.jmp.JmpAddress.pretty(n)) } }
}


/**
 * 2.2.55: hold a phone number (your own My Number on the Setup list, or a contact in search) for Copy number / Share.
 * Share opens Android's share sheet with the number, so it can go into any chat. It never sends a text itself.
 * A tap still does [onTap]. The number is shared as shown on screen, never a contact name.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HoldNumberBox(
    number: String,
    tag: String,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
    tapEnabled: Boolean = true,
    /** Test tag on the box that handles the tap, so tests can tap the line itself. */
    clickableTag: String? = null,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val service = number.isBlank() || number == pc.android.phonelink.jmp.JmpAddress.SERVICE_THREAD
    val pretty = pc.android.phonelink.jmp.JmpAddress.pretty(number)
    Box(modifier) {
        Box(
            (if (clickableTag != null) Modifier.testTag(clickableTag) else Modifier).combinedClickable(
                onLongClickLabel = if (service) null else PhoneTextClip.MESSAGE_OPTIONS,
                onLongClick = if (service) null else ({ open = true }),
                onClick = { if (tapEnabled) onTap?.invoke() },
            ),
        ) { content() }
        if (!service) DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(PhoneTextClip.COPY_NUMBER) }, onClick = {
                open = false
                PhoneTextClip.copy(ctx, "KeyLine", pretty)
            }, modifier = Modifier.testTag("kl-number-copy-$tag"))
            DropdownMenuItem(text = { Text(PhoneTextClip.SHARE) }, onClick = {
                open = false
                PhoneTextClip.share(ctx, pretty)
            }, modifier = Modifier.testTag("kl-number-share-$tag"))
        }
    }
}
