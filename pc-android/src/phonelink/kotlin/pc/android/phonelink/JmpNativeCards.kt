package pc.android.phonelink

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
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
 */
object JmpCodeExtract {
    private val TOKEN = Regex("""(?<![A-Za-z0-9_\-])[A-Za-z0-9][A-Za-z0-9_\-]{3,63}(?![A-Za-z0-9_\-])""")
    private val STOP = setOf("your", "code", "codes", "referral", "refer", "friend", "friends", "invite", "share", "with", "this", "that", "from", "have",
        "http", "https", "credit", "month", "months", "account", "sign", "signup", "here", "link", "line", "lines", "subaccount", "please", "enter",
        "true", "false", "none", "null", "when", "they", "will", "give", "gets", "also", "each", "both", "after", "paid", "pays")

    private fun texts(s: CommandStep): List<String> {
        val f = s.form
        val out = ArrayList<String>()
        s.notes.forEach { out += it.text }
        if (f != null) {
            out += f.instructions
            (f.fields + f.reported).forEach { fld -> fld.values.forEach { out += it } }
            f.items.forEach { row -> row.forEach { fld -> fld.values.forEach { out += it } } }
        }
        s.links.forEach { out += it.url }
        return out
    }

    private fun candidates(s: CommandStep): List<String> {
        // Field values first (JMP usually puts codes in fields), then notes and instructions.
        val f = s.form
        val fieldVals = ArrayList<String>()
        if (f != null) {
            (f.fields + f.reported).forEach { fld -> fld.values.forEach { fieldVals += it } }
            f.items.forEach { row -> row.forEach { fld -> fld.values.forEach { fieldVals += it } } }
        }
        val ordered = fieldVals + texts(s)
        return ordered.flatMap { t -> TOKEN.findAll(t).map { it.value }.toList() }
            .filter { it.lowercase() !in STOP && it.any { ch -> ch.isDigit() } || (it.length in 5..20 && it.lowercase() !in STOP && it.none { ch -> ch == '-' }) }
            .distinct()
    }

    /** Referral codes found in JMP's referral result. */
    fun referralCodes(s: CommandStep): List<String> = candidates(s).take(5)

    /** The code for a new line from JMP's subaccount result. */
    fun lineCode(s: CommandStep): String? = candidates(s).firstOrNull()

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
fun ReferFriendCard(codes: List<String>) {
    val ctx = LocalContext.current
    PlCard("kl-jmp-refer-native", KeylineColors.Accent.copy(alpha = 0.6f)) {
        Text(PhoneLinkCopy.REFER_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Small(PhoneLinkCopy.REFER_SUB, "kl-jmp-refer-native-sub")
        if (codes.isEmpty()) Text(PhoneLinkCopy.CODE_NONE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-refer-none"))
        codes.forEachIndexed { i, code ->
            Text(code, color = KeylineColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("kl-jmp-refer-code-" + i))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Secondary(PhoneLinkCopy.NUMLOCK_COPY, "kl-jmp-refer-copy-" + i) { copyText(ctx, code) }
                Secondary(PhoneLinkCopy.SHARE_DOTS, "kl-jmp-refer-share-" + i) { shareText(ctx, PhoneLinkCopy.referShareText(code), PhoneLinkCopy.REFER_TITLE) }
            }
        }
    }
}

@Composable
fun AddLineCard(code: String?) {
    val ctx = LocalContext.current
    PlCard("kl-jmp-addline-native", KeylineColors.Accent.copy(alpha = 0.6f)) {
        Text(PhoneLinkCopy.ADD_LINE_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (code == null) Text(PhoneLinkCopy.CODE_NONE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-jmp-addline-none"))
        else {
            Text(code, color = KeylineColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("kl-jmp-addline-code"))
            Small(PhoneLinkCopy.ADD_LINE_NEXT, "kl-jmp-addline-next")
            Secondary(PhoneLinkCopy.NUMLOCK_COPY, "kl-jmp-addline-copy") { copyText(ctx, code) }
        }
    }
}
