package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.log2

/**
 * Strength check for the password that locks a Keyline backup.
 * Mirrors SimpleX's existing entropy meter (not a new cipher). SQLCipher does the encryption.
 */
object BackupPassphrase {
    enum class Strength(val label: String) { VERY_WEAK("Very weak"), WEAK("Weak"), REASONABLE("Reasonable"), STRONG("Strong") }

    fun validCharset(s: String): Boolean = s.isNotEmpty() && s.all { it.code in 33..126 } // printable ASCII, no space

    fun entropy(s: String): Double {
        var digits = false; var upper = false; var lower = false; var symbols = false
        for (c in s) {
            when {
                c.isDigit() -> digits = true
                c.isLetter() && c.isUpperCase() -> upper = true
                c.isLetter() -> lower = true
                c.code in 32..126 -> symbols = true
            }
        }
        val pool = (if (digits) 10 else 0) + (if (upper) 26 else 0) + (if (lower) 26 else 0) + (if (symbols) 32 else 0)
        if (pool == 0) return 0.0
        return s.length * log2(pool.toDouble())
    }

    fun strength(s: String): Strength = when {
        entropy(s) > 100 -> Strength.STRONG
        entropy(s) > 70 -> Strength.REASONABLE
        entropy(s) > 40 -> Strength.WEAK
        else -> Strength.VERY_WEAK
    }

    /** Minimum length for a new backup password (Zen, Dec 19, 2026: minimum 8 characters). */
    const val MIN_LENGTH = 8

    const val TOO_SHORT = "Use at least $MIN_LENGTH characters."

    /** Required for a new backup: charset-valid and at least [MIN_LENGTH] characters. */
    fun isStrongEnough(s: String): Boolean = validCharset(s) && s.length >= MIN_LENGTH

    fun mismatch(a: String, b: String): Boolean = a.isNotEmpty() && b.isNotEmpty() && a != b

    fun canExport(pass: String, confirm: String): Boolean = isStrongEnough(pass) && pass == confirm
}

const val RESTORE_EXPLANATION =
    "Moving to a new phone? KeyLine has no logins or passwords on any server. Your account lives only on your device. To bring it over, open KeyLine on your old phone and scan the code shown here, or open a backup file you saved. Everything stays encrypted, and only you can unlock it."

const val BACKUP_EXPLANATION =
    "Saves your chats and My Number into one encrypted file, locked with a password you choose. Keep it somewhere safe. Without the password, nobody can open it, not even us."

@Composable
fun KeylineRestoreScreen(onTransfer: () -> Unit, onOpenBackup: () -> Unit, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(22.dp).testTag("kl-restore"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, modifier = Modifier.testTag("kl-restore-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Restore", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.weight(1f))
        }
        Text(RESTORE_EXPLANATION, color = KeylineColors.Muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.testTag("kl-restore-explain"))
        RestoreChoice(Icons.Default.Phone, "Transfer from old phone",
            "Open KeyLine on your old phone and scan the code shown next.", "kl-restore-transfer", onTransfer)
        RestoreChoice(Icons.Default.Lock, "Open a backup file",
            "Choose an encrypted backup you saved, then enter the password.", "kl-restore-open-backup", onOpenBackup)
    }
}

@Composable
private fun RestoreChoice(icon: ImageVector, title: String, sub: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(16.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = KeylineColors.Accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(sub, color = KeylineColors.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
fun KeylineBackupScreen(
    passphrase: String,
    confirm: String,
    onPassphrase: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    logText: String = "",
) {
    val strong = BackupPassphrase.isStrongEnough(passphrase)
    val match = passphrase.isNotEmpty() && passphrase == confirm
    val enabled = BackupPassphrase.canExport(passphrase, confirm) && !busy
    val strength = if (passphrase.isEmpty()) null else BackupPassphrase.strength(passphrase)
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(22.dp).testTag("kl-backup"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, modifier = Modifier.testTag("kl-backup-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Back up my account", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.weight(1f))
        }
        Text(BACKUP_EXPLANATION, color = KeylineColors.Muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.testTag("kl-backup-explain"))
        PassField("Password", passphrase, onPassphrase, "kl-backup-pass")
        if (strength != null) {
            val color = if (strong) KeylineColors.Accent else when (strength) {
                BackupPassphrase.Strength.STRONG -> KeylineColors.Accent
                BackupPassphrase.Strength.REASONABLE -> KeylineColors.Amber
                BackupPassphrase.Strength.WEAK -> Color(0xFFFF9800)
                BackupPassphrase.Strength.VERY_WEAK -> KeylineColors.Red
            }
            Text(if (strong) "OK" else strength.label, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-backup-strength"))
        }
        PassField("Type it again", confirm, onConfirm, "kl-backup-confirm")
        when {
            passphrase.isNotEmpty() && !BackupPassphrase.validCharset(passphrase) ->
                Text("Use only letters, numbers, and symbols. No spaces.", color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-backup-error"))
            passphrase.isNotEmpty() && !strong ->
                Text(BackupPassphrase.TOO_SHORT, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-backup-error"))
            BackupPassphrase.mismatch(passphrase, confirm) ->
                Text("The two passwords don't match.", color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-backup-error"))
            error != null ->
                Text(error, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-backup-error"))
        }
        Button(onSave, Modifier.fillMaxWidth().height(56.dp).testTag("kl-backup-save"), enabled = enabled, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk, disabledContainerColor = KeylineColors.SurfaceHigh, disabledContentColor = KeylineColors.Dim)) {
            Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(if (busy) "Saving…" else "Save encrypted backup", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (logText.isNotEmpty()) {
            val clipboard = LocalClipboardManager.current
            var copied by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            Text("Log", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-backup-log-title"))
            Text(logText.trim(), color = KeylineColors.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("kl-backup-log"))
            Button({ clipboard.setText(AnnotatedString(logText)); copied = true }, Modifier.fillMaxWidth().height(48.dp).testTag("kl-backup-copy-log"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(KeylineColors.SurfaceHigh, KeylineColors.Text)) {
                Text(if (copied) "Copied" else "Copy log", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun KeylineUnlockBackupScreen(
    passphrase: String,
    onPassphrase: (String) -> Unit,
    onUnlock: () -> Unit,
    onBack: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
) {
    val enabled = BackupPassphrase.validCharset(passphrase) && !busy
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(22.dp).testTag("kl-unlock-backup"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, modifier = Modifier.testTag("kl-unlock-back")) { Icon(Icons.Default.ArrowBack, "Back", tint = KeylineColors.Text) }
            Text("Open a backup file", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = KeylineColors.Text, modifier = Modifier.weight(1f))
        }
        Text("Enter the password you chose when you saved this backup. Without it, the file cannot be opened.",
            color = KeylineColors.Muted, fontSize = 15.sp, lineHeight = 22.sp)
        PassField("Password", passphrase, onPassphrase, "kl-unlock-pass")
        if (error != null) Text(error, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-unlock-error"))
        Button(onUnlock, Modifier.fillMaxWidth().height(56.dp).testTag("kl-unlock-open"), enabled = enabled, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(KeylineColors.Accent, KeylineColors.AccentInk, disabledContainerColor = KeylineColors.SurfaceHigh, disabledContentColor = KeylineColors.Dim)) {
            Text(if (busy) "Restoring…" else "Unlock and restore", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PassField(label: String, value: String, onValue: (String) -> Unit, tag: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp, start = 4.dp))
        BasicTextField(
            value, onValue, singleLine = true,
            textStyle = LocalTextStyle.current.copy(color = KeylineColors.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(KeylineColors.Accent),
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh)
                .padding(horizontal = 14.dp, vertical = 14.dp).testTag(tag),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text("••••••••", color = KeylineColors.Dim, fontSize = 15.sp); inner() } }
        )
    }
}

/**
 * Next release: one backup at a time. The first tap starts it; later taps are ignored until the save screen
 * returns (saved or cancelled) or the backup fails.
 */
object KeylineBackupRun {
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    /** True when this tap may start a backup. */
    fun tryStart(): Boolean = running.compareAndSet(false, true)

    fun finish() {
        running.set(false)
        val p = progress
        progress = null
        if (p != null) android.os.Handler(android.os.Looper.getMainLooper()).post { p.value = false }
    }

    fun isRunning(): Boolean = running.get()

    @Volatile private var progress: androidx.compose.runtime.MutableState<Boolean>? = null

    /** The backup screen's progress flag, so a cancelled unlock prompt can clear it. */
    fun watch(p: androidx.compose.runtime.MutableState<Boolean>) { progress = p }
}
