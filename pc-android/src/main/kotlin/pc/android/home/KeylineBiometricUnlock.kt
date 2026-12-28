package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * KeyLine biometric unlock (app lock via the system BiometricPrompt, with device-credential
 * fallback — same as upstream SimpleX Lock in [LAMode.SYSTEM]).
 *
 * Off by default. The Settings control is a single three-way choice: Off, Every open
 * (lock delay 0 / Immediate), or Once a day (24 hours since the last successful unlock).
 * Existing short delays (10 s through 10 min) migrate to Every open. Off-toggle and
 * related copy is 14.1 Legal's pick.
 */
object BioUnlockCopy {
    const val TOGGLE_LABEL = "App lock"

    const val OPTION_OFF = "Off"
    const val OPTION_EVERY_OPEN = "Every open"
    const val OPTION_ONCE_A_DAY = "Once a day"

    /** 2.2.12: the line under App lock is the same for every choice (Off, Every open, Once a day). */
    const val SUB_ALL = "Lock with fingerprint or face"
    const val SUB_OFF = SUB_ALL
    const val SUB_EVERY_OPEN = SUB_ALL
    /**
     * 14.1 once-a-day subtitle, without "You can make it stricter in lock settings."
     * That sentence no longer applies: Off / Every open / Once a day is the only control.
     */
    const val SUB_ONCE_A_DAY = SUB_ALL
    /** Dropped from [SUB_ONCE_A_DAY]. Flag for 14.1 Legal. */
    const val SUB_ONCE_A_DAY_DROPPED = "You can make it stricter in lock settings."

    const val OFF_TITLE = "Turn off biometric unlock?"
    // 14.1 Legal (30 Nov 2026): final off-toggle body.
    const val OFF_BODY = "Turning off App lock also removes your app passcode and self-destruct passcode, if set."
    const val OFF_CONFIRM = "Turn off"
    const val OFF_DISMISS = "Keep on"

    const val NO_CREDENTIAL_TITLE = "Set a screen lock first"
    const val NO_CREDENTIAL_BODY =
        "KeyLine can lock with your fingerprint, face or screen lock. Set one in your phone settings, then turn this on."
    const val NO_CREDENTIAL_OK = "OK"

    /**
     * Unused. The one-time upgrade prompt was removed when biometric unlock became opt-in.
     * Kept so 14.1 Legal can confirm the string is no longer shown.
     */
    const val UPGRADE_TITLE = "Turn on biometric unlock?"
    const val UPGRADE_BODY =
        "Recommended. KeyLine asks for your fingerprint, face or screen lock once a day. Encryption can't protect your chats if someone has your phone unlocked."
    const val UPGRADE_CONFIRM = "Turn on"
    const val UPGRADE_DISMISS = "Not now"

    const val ROW_TAG = "kl-set-biometric-unlock"
    const val VALUE_TAG = "kl-biometric-unlock-value"
    const val MENU_TAG = "kl-biometric-unlock-menu"
    const val OPTION_OFF_TAG = "kl-biometric-unlock-off"
    const val OPTION_EVERY_OPEN_TAG = "kl-biometric-unlock-every-open"
    const val OPTION_ONCE_A_DAY_TAG = "kl-biometric-unlock-once-a-day"
    const val OFF_DIALOG_TAG = "kl-biometric-unlock-off-dialog"
    const val OFF_TITLE_TAG = "kl-biometric-unlock-off-title"
    const val OFF_BODY_TAG = "kl-biometric-unlock-off-body"
    const val OFF_CONFIRM_TAG = "kl-biometric-unlock-off-confirm"
    const val OFF_DISMISS_TAG = "kl-biometric-unlock-off-keep"
    const val NO_CREDENTIAL_TAG = "kl-biometric-unlock-no-credential"
    const val NO_CREDENTIAL_TITLE_TAG = "kl-biometric-unlock-no-credential-title"
    const val NO_CREDENTIAL_BODY_TAG = "kl-biometric-unlock-no-credential-body"
    const val NO_CREDENTIAL_OK_TAG = "kl-biometric-unlock-no-credential-ok"

    const val EVERY_OPEN_SEC = 0
    const val ONCE_A_DAY_SEC = 86_400
    const val ONCE_A_DAY_MS = 86_400_000L

    fun subtitle(choice: BioUnlockChoice): String = when (choice) {
        BioUnlockChoice.OFF -> SUB_OFF
        BioUnlockChoice.EVERY_OPEN -> SUB_EVERY_OPEN
        BioUnlockChoice.ONCE_A_DAY -> SUB_ONCE_A_DAY
    }

    fun optionTag(choice: BioUnlockChoice): String = when (choice) {
        BioUnlockChoice.OFF -> OPTION_OFF_TAG
        BioUnlockChoice.EVERY_OPEN -> OPTION_EVERY_OPEN_TAG
        BioUnlockChoice.ONCE_A_DAY -> OPTION_ONCE_A_DAY_TAG
    }
}

enum class BioUnlockChoice {
    OFF,
    EVERY_OPEN,
    ONCE_A_DAY,
    ;

    val label: String
        get() = when (this) {
            OFF -> BioUnlockCopy.OPTION_OFF
            EVERY_OPEN -> BioUnlockCopy.OPTION_EVERY_OPEN
            ONCE_A_DAY -> BioUnlockCopy.OPTION_ONCE_A_DAY
        }
}

object BioUnlockPolicy {
    /**
     * Map stored lock state to the three-way choice. Any on + short or unknown delay
     * (including leftover 10 s–10 min values) is Every open.
     */
    fun fromPrefs(lockOn: Boolean, delaySec: Int): BioUnlockChoice =
        when {
            !lockOn -> BioUnlockChoice.OFF
            delaySec == BioUnlockCopy.ONCE_A_DAY_SEC -> BioUnlockChoice.ONCE_A_DAY
            else -> BioUnlockChoice.EVERY_OPEN
        }

    fun delaySec(choice: BioUnlockChoice): Int? = when (choice) {
        BioUnlockChoice.OFF -> null
        BioUnlockChoice.EVERY_OPEN -> BioUnlockCopy.EVERY_OPEN_SEC
        BioUnlockChoice.ONCE_A_DAY -> BioUnlockCopy.ONCE_A_DAY_SEC
    }

    /**
     * If lock is on and the stored delay is a short leftover (not Immediate, not Once a day),
     * migrate it to Every open (0). Returns the new delay, or null when no write is needed.
     */
    fun migrateShortDelay(lockOn: Boolean, delaySec: Int): Int? =
        if (lockOn && delaySec != BioUnlockCopy.EVERY_OPEN_SEC && delaySec != BioUnlockCopy.ONCE_A_DAY_SEC)
            BioUnlockCopy.EVERY_OPEN_SEC
        else null

    /**
     * Once-a-day lock: 24 hours since the last successful unlock.
     *
     * [lastUnlockElapsedMs] and [nowElapsedMs] are monotonic elapsed-realtime milliseconds
     * since boot (Android [android.os.SystemClock.elapsedRealtime]). They are persisted in
     * SharedPreferences, so the timer survives app restarts and process death on the same boot.
     *
     * A device reboot resets elapsed-realtime, so [nowElapsedMs] is smaller than the persisted
     * last-unlock value: we ask for unlock again. Wall-clock time is a second signal so a
     * 24-hour jump still locks if elapsed-realtime did not (and cannot skip a lock by setting
     * the clock back on the same boot).
     *
     * Missing or zero last-unlock values mean we have never recorded an unlock: ask again.
     */
    fun shouldAskOnceADay(
        lastUnlockElapsedMs: Long,
        lastUnlockWallMs: Long,
        nowElapsedMs: Long,
        nowWallMs: Long,
        windowMs: Long = BioUnlockCopy.ONCE_A_DAY_MS,
    ): Boolean {
        if (lastUnlockElapsedMs <= 0L) return true
        if (nowElapsedMs < lastUnlockElapsedMs) return true
        if (nowElapsedMs - lastUnlockElapsedMs >= windowMs) return true
        if (lastUnlockWallMs > 0L && nowWallMs - lastUnlockWallMs >= windowMs) return true
        return false
    }
}

@Composable
fun BioUnlockOffConfirmDialog(onTurnOff: () -> Unit, onKeepOn: () -> Unit) {
    ConfirmOverlay(
        tag = BioUnlockCopy.OFF_DIALOG_TAG,
        title = BioUnlockCopy.OFF_TITLE,
        titleTag = BioUnlockCopy.OFF_TITLE_TAG,
        body = BioUnlockCopy.OFF_BODY,
        bodyTag = BioUnlockCopy.OFF_BODY_TAG,
        confirm = BioUnlockCopy.OFF_CONFIRM,
        confirmTag = BioUnlockCopy.OFF_CONFIRM_TAG,
        confirmDestructive = true,
        dismiss = BioUnlockCopy.OFF_DISMISS,
        dismissTag = BioUnlockCopy.OFF_DISMISS_TAG,
        onConfirm = onTurnOff,
        onDismiss = onKeepOn,
    )
}

@Composable
fun BioUnlockNoCredentialDialog(onOk: () -> Unit) {
    ConfirmOverlay(
        tag = BioUnlockCopy.NO_CREDENTIAL_TAG,
        title = BioUnlockCopy.NO_CREDENTIAL_TITLE,
        titleTag = BioUnlockCopy.NO_CREDENTIAL_TITLE_TAG,
        body = BioUnlockCopy.NO_CREDENTIAL_BODY,
        bodyTag = BioUnlockCopy.NO_CREDENTIAL_BODY_TAG,
        confirm = BioUnlockCopy.NO_CREDENTIAL_OK,
        confirmTag = BioUnlockCopy.NO_CREDENTIAL_OK_TAG,
        confirmDestructive = false,
        onConfirm = onOk,
        onDismiss = onOk,
    )
}

@Composable
fun BioUnlockChoiceDialog(current: BioUnlockChoice, onPick: (BioUnlockChoice) -> Unit, onDismiss: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian.copy(alpha = 0.72f)).testTag(BioUnlockCopy.MENU_TAG)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp).clip(RoundedCornerShape(22.dp)).background(KeylineColors.Surface).padding(20.dp)
                .clickable(enabled = false, onClick = {}),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                BioUnlockCopy.TOGGLE_LABEL,
                color = KeylineColors.Text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            for (c in BioUnlockChoice.entries) {
                val selected = c == current
                Text(
                    c.label,
                    color = if (selected) KeylineColors.Accent else KeylineColors.Text,
                    fontSize = 16.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(c) }
                        .padding(vertical = 12.dp, horizontal = 4.dp).testTag(BioUnlockCopy.optionTag(c)),
                )
            }
        }
    }
}

/**
 * One-time App lock question at the end of KeyLine setup (approved Dec 28, 2026).
 * Asked once, only on a fresh install (after setup, or after a restore on that fresh install).
 * App lock stays off unless the user taps Turn on. Both choices look and work the same.
 */
object AppLockSetupAsk {
    const val PENDING = "pending"
    const val DONE = "done"

    const val TITLE = "Lock KeyLine?"
    const val BODY = "Ask for your fingerprint, face or screen lock when KeyLine opens. You can change this in Settings."
    const val TURN_ON = "Turn on"
    const val SKIP = "Skip"

    const val TAG = "kl-app-lock-setup"
    const val TITLE_TAG = "kl-app-lock-setup-title"
    const val TURN_ON_TAG = "kl-app-lock-setup-turn-on"
    const val SKIP_TAG = "kl-app-lock-setup-skip"

    /** Show only while the one-time question is pending and setup is finished. */
    fun shouldShow(state: String?, setupComplete: Boolean): Boolean = state == PENDING && setupComplete

    /** First decision, made once before the install is marked as having run. */
    fun initialState(appRanBefore: Boolean): String = if (appRanBefore) DONE else PENDING
}

@Composable
fun AppLockSetupAskScreen(onTurnOn: () -> Unit, onSkip: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag(AppLockSetupAsk.TAG),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp).clip(RoundedCornerShape(22.dp)).background(KeylineColors.Surface).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(AppLockSetupAsk.TITLE, color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag(AppLockSetupAsk.TITLE_TAG))
            Text(AppLockSetupAsk.BODY, color = KeylineColors.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            for ((label, tag, action) in listOf(
                Triple(AppLockSetupAsk.TURN_ON, AppLockSetupAsk.TURN_ON_TAG, onTurnOn),
                Triple(AppLockSetupAsk.SKIP, AppLockSetupAsk.SKIP_TAG, onSkip),
            )) {
                Button(
                    onClick = action,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag(tag),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
                ) { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
            }
        }
    }
}
