package pc.android.phonelink

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.DataForm
import pc.android.phonelink.jmp.JmpTel

/*
 * 2.2.22 vc458: one-screen number registration. Mode toggle (Get a new number / Move my number), the number, Name,
 * required Email, one Submit. Name, Email, the number to move and the Transfer PIN stay in memory only: never saved,
 * never sent to a KeyLine server, never logged.
 */

const val REG_PRICE_CAPTION = "$2.00/mo KeyLine + " + GetNumberCosts.JMP_MONTHLY + " JMP"
/** 2.2.52: shown instead of [REG_PRICE_CAPTION] when KeyLine is already unlocked. */
const val REG_PRICE_CAPTION_UNLOCKED = "KeyLine unlocked · " + GetNumberCosts.JMP_MONTHLY + " JMP"
/** 2.2.52: shown when KeyLine is unlocked and this phone already has a JMP line. */
const val REG_PRICE_CAPTION_EXTRA_LINE = "KeyLine unlocked · " + GetNumberCosts.JMP_EXTRA_MONTHLY + " extra line on JMP"
const val REG_MODE_NEW = "Get a new number"
const val REG_MODE_MOVE = "Move my number"
const val REG_PIN_HELP = "Transfer PIN: in your carrier's app, or ask support."
const val REG_SUBMIT = "Continue"
/** 2.2.52: the Continue button when adding an extra line with KeyLine unlocked. */
const val REG_SUBMIT_EXTRA_LINE = "Get another for " + GetNumberCosts.JMP_EXTRA_MONTHLY
const val REG_AFTER_PAY = "Paste the code from the payment page."
const val REG_PICK_FIRST = "Pick a number first."
const val REG_EMAIL_BAD = "Enter your email."
const val REG_MOVE_BAD = "Enter the number to move and the Transfer PIN."

/**
 * Registration details. Carrier transfer secrets (moveTel, pin, accountNo) stay in memory only and clear when
 * the move flow ends. Name and email persist encrypted on-device via [PhoneLinkProfileStore] so the user only
 * has to type them once.
 */
object GnRegMemory {
    var move by mutableStateOf(false)
    var moveTel by mutableStateOf("")
    var pin by mutableStateOf("")
    var accountNo by mutableStateOf("")
    var name by mutableStateOf("")
    var email by mutableStateOf("")
    fun clear() { move = false; moveTel = ""; pin = ""; accountNo = "" }
}

fun regEmailOk(email: String): Boolean {
    val e = email.trim()
    val at = e.indexOf('@')
    return at > 0 && at == e.lastIndexOf('@') && e.indexOf('.', at) > at + 1 && !e.endsWith(".") && e.none { it.isWhitespace() }
}

/** Stripe Payment Links accept prefilled_email. Goes to Stripe's page only (buy.stripe.com), not to a KeyLine server. */
fun regPayUrl(base: String, email: String): String {
    val e = email.trim()
    if (!base.startsWith("https://buy.stripe.com/") || !regEmailOk(e)) return base
    return base + (if (base.contains('?')) "&" else "?") + "prefilled_email=" + java.net.URLEncoder.encode(e, "UTF-8")
}

/** Fills JMP's port-in (lnp) form from the in-memory move details. Only empty fields are filled; nothing is submitted. */
object GnPortPrefill {
    fun apply(form: DataForm?, values: MutableMap<String, List<String>>) {
        if (form == null || !GnRegMemory.move) return
        val first = GnRegMemory.name.trim().substringBefore(' ')
        val last = GnRegMemory.name.trim().substringAfter(' ', "")
        form.fields.forEach { f ->
            val v = f.name ?: return@forEach
            if (values[v].orEmpty().any { it.isNotBlank() }) return@forEach
            val fill = when (v) {
                "tel" -> GnRegMemory.moveTel.trim()
                "pin" -> GnRegMemory.pin.trim()
                "account_number" -> GnRegMemory.accountNo.trim()
                "first_name" -> first
                "last_name" -> last
                "name" -> GnRegMemory.name.trim()
                "email" -> GnRegMemory.email.trim()
                else -> ""
            }
            if (fill.isNotBlank()) values[v] = listOf(fill)
        }
    }
}

/** 2.2.24: one line only: drop any Return / newline a keyboard or paste puts in. */
fun regOneLine(s: String) = s.filterNot { it == '\n' || it == '\r' }

@Composable
private fun RegField(label: String, value: String, onValue: (String) -> Unit, tag: String, keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false,
                     imeAction: ImeAction = ImeAction.Default) =
    OutlinedTextField(
        value = value, onValueChange = onValue, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = imeAction),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
            focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted, focusedTextColor = KeylineColors.Text,
            unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent),
    )

@Composable
fun GnRegModeToggle(move: Boolean, onMove: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().testTag("kl-reg-mode"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FilterChip(selected = !move, onClick = { onMove(false) }, label = { Text(REG_MODE_NEW) }, modifier = Modifier.weight(1f).testTag("kl-reg-mode-new"))
    FilterChip(selected = move, onClick = { onMove(true) }, label = { Text(REG_MODE_MOVE) }, modifier = Modifier.weight(1f).testTag("kl-reg-mode-move"))
}

/** The form under the number list (new number) or in place of it (move). */
@Composable
fun GnRegForm(
    move: Boolean,
    picked: JmpTel?,
    unlocked: Boolean,
    working: Boolean,
    error: String?,
    errorCode: String?,
    submitted: Boolean,
    email: String,
    onEmail: (String) -> Unit,
    onSubmit: () -> Unit,
    onCode: (String) -> PhoneLinkLicense.Result,
    onShareLog: (() -> Unit)?,
    /** 2.2.24: "Change" next to the selected number clears it so the user can pick another. */
    onChangeNumber: (() -> Unit)? = null,
    /** 2.2.31: persists typed name to encrypted local profile store. */
    onName: ((String) -> Unit)? = null,
    /** 2.2.31 HOSS note: forgets the saved name and email (PhoneLinkProfileStore.clear). Shown only when something is saved. */
    onClearSaved: (() -> Unit)? = null,
    /** 2.2.52: this phone already has a JMP line, so this is an extra line ($2.45/mo on JMP). */
    extraLine: Boolean = false,
) = Column(Modifier.fillMaxWidth().testTag("kl-reg-form"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    var localError by remember { mutableStateOf<String?>(null) }
    if (move) {
        Small(REG_PIN_HELP, "kl-reg-pin-help")
        RegField("Number to move", GnRegMemory.moveTel, { GnRegMemory.moveTel = regOneLine(it).take(20); localError = null }, "kl-reg-move-tel", KeyboardType.Phone,
            imeAction = ImeAction.Done)
        RegField("Transfer PIN", GnRegMemory.pin, { GnRegMemory.pin = it.take(30); localError = null }, "kl-reg-pin", KeyboardType.NumberPassword, secret = true)
        RegField("Account number (optional)", GnRegMemory.accountNo, { GnRegMemory.accountNo = it.take(40) }, "kl-reg-account")
        Text(picked?.let { "Temporary number: " + it.pretty } ?: REG_PICK_FIRST, color = if (picked != null) KeylineColors.Accent else KeylineColors.Muted,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-reg-selected-temp"))
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(picked?.let { "Selected: " + it.pretty } ?: REG_PICK_FIRST, color = if (picked != null) KeylineColors.Accent else KeylineColors.Muted,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).testTag("kl-reg-selected"))
            if (picked != null && onChangeNumber != null) TextButton(onChangeNumber, Modifier.testTag("kl-reg-change")) {
                Text("Change", color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    RegField("Name", GnRegMemory.name, { val v = it.take(60); GnRegMemory.name = v; onName?.invoke(v) }, "kl-reg-name")
    RegField("Email", email, { onEmail(it.take(120)); localError = null }, "kl-reg-email", KeyboardType.Email)
    Small(PhoneLinkCopy.REG_NAME_NOTE, "kl-reg-name-note")
    if (onClearSaved != null && (GnRegMemory.name.isNotBlank() || email.isNotBlank())) {
        TextButton({ GnRegMemory.name = ""; onClearSaved() }, Modifier.testTag("kl-reg-clear-saved")) {
            Text(PhoneLinkCopy.REG_CLEAR_SAVED, color = KeylineColors.Muted, fontWeight = FontWeight.SemiBold)
        }
    }
    // 2.2.52: someone who already unlocked KeyLine only pays JMP.
    val extraPrice = GetNumberCosts.isExtraLine(extraLine, move)
    Small(when {
        extraPrice && unlocked -> REG_PRICE_CAPTION_EXTRA_LINE
        unlocked -> REG_PRICE_CAPTION_UNLOCKED
        extraPrice -> "$2.00/mo KeyLine + " + GetNumberCosts.jmpMonthly(true) + " JMP"
        else -> REG_PRICE_CAPTION
    }, "kl-reg-price")
    if (working) Text(PhoneLinkCopy.ONB_WORKING, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-reg-working"))
    (localError ?: error)?.let { Text(it, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-reg-error")) }
    if (error != null && errorCode != null && debugBuild()) Text("Code: " + errorCode, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-reg-code"))
    if (error != null && onShareLog != null && debugBuild()) TextButton(onShareLog, Modifier.testTag("kl-reg-share-log")) { Text(PhoneLinkCopy.ONB_SHARE_LOG, color = KeylineColors.Accent) }
    Primary(if (extraPrice && unlocked) REG_SUBMIT_EXTRA_LINE else if (extraPrice) REG_SUBMIT + " · " + GetNumberCosts.jmpMonthly(true) else REG_SUBMIT, "kl-reg-submit", enabled = !working) {
        localError = when {
            move && (GnRegMemory.moveTel.count { it.isDigit() } < 10 || GnRegMemory.pin.isBlank()) -> REG_MOVE_BAD
            picked == null -> REG_PICK_FIRST
            !unlocked && !regEmailOk(email) -> REG_EMAIL_BAD
            else -> null
        }
        if (localError == null) onSubmit()
    }
    if (submitted && !unlocked) {
        Text(REG_AFTER_PAY, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-reg-after-pay"))
        var code by remember { mutableStateOf("") }
        var codeError by remember { mutableStateOf<String?>(null) }
        OutlinedTextField(
            value = code, onValueChange = { code = it; codeError = null }, label = { Text(PhoneLinkCopy.CODE_LABEL) }, maxLines = 6,
            isError = codeError != null, supportingText = codeError?.let { e -> { Text(e, modifier = Modifier.testTag("kl-reg-code-error")) } },
            modifier = Modifier.fillMaxWidth().testTag("kl-reg-unlock-code"), shape = RoundedCornerShape(16.dp),
        )
        Secondary(PhoneLinkCopy.CODE_UNLOCK, "kl-reg-unlock") { if (code.isNotBlank()) codeError = PhoneLinkCopy.codeError(onCode(code)) }
    }
}
