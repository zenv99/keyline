package pc.android.phonelink

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.CommandStep
import pc.android.phonelink.jmp.JmpNodes

/**
 * KeyLine 2.2.33 (HOSS P1-9 / P1-10): native Refer a friend and Add line cards built from JMP's command result,
 * so JMP's raw form text is not shown.
 *
 * 2.2.38: a code is shown only when it has the exact shape JMP makes (read from sgx-jmp):
 *  - Reusable referral code (invites_repo.rb find_or_create_group_code): Multibases base32upper of 4 random bytes, so
 *    "B" and 7 characters A-Z or 2-7. It is found in JMP's sentence ("...after they sign up and pay: BXXXXXXX").
 *  - One-time codes (forms/codes.rb): only the "code" column of JMP's table. JMP's database makes them; no other shape is assumed.
 *  - Extra-line code (parent_code_repo.rb, forms/subaccount.rb): the form field "code", "p" and the same 8 characters.
 * Nothing else is ever treated as a code. An error note means no code at all, and JMP's own words are shown instead.
 */
object JmpCodeExtract {
    private val REUSABLE = Regex("""(?<![A-Za-z0-9])B[A-Z2-7]{7}(?![A-Za-z0-9])""")
    private val EXTRA_LINE = Regex("""^pB[A-Z2-7]{7}$""")
    private val ONE_TIME = Regex("""^[A-Za-z0-9_\-]{4,40}$""")

    /** What JMP's referral result holds: the reusable code (if any), single-use codes (if any), and JMP's own words. */
    data class Referral(val reusable: String?, val oneTime: List<String>, val message: String?) {
        val hasCode: Boolean get() = reusable != null || oneTime.isNotEmpty()
    }

    private fun isError(s: CommandStep) = s.notes.any { it.type == "error" }

    /** JMP's sentences (notes and form instructions), without any code logic. */
    private fun sentences(s: CommandStep): List<String> = s.notes.map { it.text } + (s.form?.instructions ?: emptyList())

    /** JMP's message as plain words (no links), or null. */
    fun message(s: CommandStep): String? = sentences(s).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n").ifEmpty { null }

    fun referral(s: CommandStep): Referral {
        if (isError(s)) return Referral(null, emptyList(), message(s))
        val reusable = sentences(s).firstNotNullOfOrNull { REUSABLE.find(it)?.value }
        val rows = s.form?.items ?: emptyList()
        val oneTime = rows.flatMap { row -> row.filter { it.name == "code" }.flatMap { it.values } }.map { it.trim() }
            .filter { ONE_TIME.matches(it) && it != reusable }.distinct()
        return Referral(reusable, oneTime, if (reusable != null || oneTime.isNotEmpty()) null else message(s))
    }

    /** All codes found (reusable first). */
    fun referralCodes(s: CommandStep): List<String> = referral(s).let { listOfNotNull(it.reusable) + it.oneTime }

    /** The reusable referral code from JMP's referral result, else null. */
    fun reusableCode(s: CommandStep): String? = referral(s).reusable

    /** The code for a new line: only from the form field "code" of JMP's subaccount result, in JMP's exact shape. */
    fun lineCode(s: CommandStep): String? {
        if (isError(s)) return null
        return s.form?.fields?.firstOrNull { it.name == "code" }?.values?.firstOrNull()?.trim()?.takeIf { EXTRA_LINE.matches(it) }
    }

    /** JMP's words for the subaccount result when there is no code (an error note, or no code field). */
    fun lineMessage(s: CommandStep): String? = if (lineCode(s) != null) null else message(s)

    fun isCodeCommand(node: String): Boolean = node == JmpNodes.REFERRAL_CODES || node == JmpNodes.SUBACCOUNT
}

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("KeyLine", text))
}

private fun shareText(ctx: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
    runCatching { ctx.startActivity(Intent.createChooser(send, title)) }
}

@Composable
fun ReferFriendCard(reusable: String?, oneTime: List<String> = emptyList(), message: String? = null, lineNew: Boolean = false) {
    val ctx = LocalContext.current
    PlCard("kl-jmp-refer-native", KeylineColors.Accent.copy(alpha = 0.6f)) {
        Text(PhoneLinkCopy.REFER_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (reusable != null) {
            Small(PhoneLinkCopy.REFER_SUB, "kl-jmp-refer-native-sub")
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text(reusable, color = KeylineColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                    maxLines = 1, softWrap = false, modifier = Modifier.testTag("kl-jmp-refer-code-0"))
            }
            // 2.2.38: one invite text, the same for Copy and Share. Both exist only with a valid reusable code.
            Primary(PhoneLinkCopy.REFER_COPY_INVITE, "kl-jmp-refer-copy-0") { copyText(ctx, PhoneLinkCopy.referShareText(reusable)) }
            Secondary(PhoneLinkCopy.REFER_SHARE, "kl-jmp-refer-share-0") { shareText(ctx, PhoneLinkCopy.referShareText(reusable), PhoneLinkCopy.REFER_TITLE) }
        }
        if (oneTime.isNotEmpty()) {
            Small(PhoneLinkCopy.REFER_ONE_TIME, "kl-jmp-refer-onetime-title")
            oneTime.forEachIndexed { i, code ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).testTag("kl-jmp-refer-onetime-scroll-" + i).horizontalScroll(rememberScrollState())) {
                        Text(code, color = KeylineColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                            maxLines = 1, softWrap = false, modifier = Modifier.testTag("kl-jmp-refer-onetime-" + i))
                    }
                    Secondary(PhoneLinkCopy.NUMLOCK_COPY, "kl-jmp-refer-onetime-copy-" + i, compact = true) { copyText(ctx, code) }
                }
            }
        }
        if (reusable == null && oneTime.isEmpty()) {
            // No valid code: JMP's own words, no Copy, no Share.
            Text(message ?: PhoneLinkCopy.CODE_NONE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-refer-none"))
            if (lineNew) Text(PhoneLinkCopy.CODE_NEW_LINE_STEP, color = KeylineColors.Amber, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-refer-one-text"))
        }
    }
}

@Composable
fun AddLineCard(code: String?, message: String? = null, lineNew: Boolean = false) {
    val ctx = LocalContext.current
    PlCard("kl-jmp-addline-native", KeylineColors.Accent.copy(alpha = 0.6f)) {
        Text(PhoneLinkCopy.ADD_LINE_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (code == null) {
            // 2.2.38: no code field or an error note: JMP's message, no code, no Copy, no sign-in line. A still-new line gets the one-text step.
            Text(message ?: PhoneLinkCopy.CODE_NONE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-addline-none"))
            if (lineNew) Text(PhoneLinkCopy.CODE_NEW_LINE_STEP, color = KeylineColors.Amber, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-addline-one-text"))
        } else {
            Text(code, color = KeylineColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("kl-jmp-addline-code"))
            Small(PhoneLinkCopy.ADD_LINE_NEXT, "kl-jmp-addline-next")
            Secondary(PhoneLinkCopy.NUMLOCK_COPY, "kl-jmp-addline-copy") { copyText(ctx, code) }
        }
    }
}
