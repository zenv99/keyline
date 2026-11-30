package pc.android.home

import androidx.compose.runtime.Composable

/**
 * KeyLine biometric unlock (app lock via the system BiometricPrompt, with device-credential
 * fallback — same as upstream SimpleX Lock in [LAMode.SYSTEM]).
 *
 * Default-on for new installs when the phone already has a biometric or screen lock. Existing
 * users are asked once, never silently forced. Off-toggle copy is a placeholder until 14.1 Legal
 * picks the final line.
 */
object BioUnlockCopy {
    const val TOGGLE_LABEL = "Biometric unlock"
    const val TOGGLE_SUB = "Locks KeyLine when you leave the app."

    const val OFF_TITLE = "Turn off biometric unlock?"
    // Placeholder, option 1 of the 14.1 set. Swap this string if Legal picks another option.
    const val OFF_BODY = "Keep this on. Strong encryption can't protect an unlocked phone."
    const val OFF_CONFIRM = "Turn off"
    const val OFF_DISMISS = "Keep on"

    const val NO_CREDENTIAL_TITLE = "Set a screen lock first"
    const val NO_CREDENTIAL_BODY =
        "KeyLine can lock with your fingerprint, face or screen lock. Set one in your phone settings, then turn this on."
    const val NO_CREDENTIAL_OK = "OK"

    const val UPGRADE_TITLE = "Turn on biometric unlock?"
    const val UPGRADE_BODY =
        "Recommended. It locks KeyLine when you leave the app. Encryption can't protect an unlocked phone."
    const val UPGRADE_CONFIRM = "Turn on"
    const val UPGRADE_DISMISS = "Not now"

    const val ROW_TAG = "kl-set-biometric-unlock"
    const val SWITCH_TAG = "kl-biometric-unlock-switch"
    const val OFF_DIALOG_TAG = "kl-biometric-unlock-off-dialog"
    const val OFF_TITLE_TAG = "kl-biometric-unlock-off-title"
    const val OFF_BODY_TAG = "kl-biometric-unlock-off-body"
    const val OFF_CONFIRM_TAG = "kl-biometric-unlock-off-confirm"
    const val OFF_DISMISS_TAG = "kl-biometric-unlock-off-keep"
    const val NO_CREDENTIAL_TAG = "kl-biometric-unlock-no-credential"
    const val NO_CREDENTIAL_TITLE_TAG = "kl-biometric-unlock-no-credential-title"
    const val NO_CREDENTIAL_BODY_TAG = "kl-biometric-unlock-no-credential-body"
    const val NO_CREDENTIAL_OK_TAG = "kl-biometric-unlock-no-credential-ok"
    const val UPGRADE_TAG = "kl-biometric-unlock-upgrade"
    const val UPGRADE_TITLE_TAG = "kl-biometric-unlock-upgrade-title"
    const val UPGRADE_BODY_TAG = "kl-biometric-unlock-upgrade-body"
    const val UPGRADE_CONFIRM_TAG = "kl-biometric-unlock-upgrade-confirm"
    const val UPGRADE_DISMISS_TAG = "kl-biometric-unlock-upgrade-later"

    const val KIND_NEW = "new"
    const val KIND_UPGRADE = "upgrade"
}

enum class BioUnlockLaunchAction {
    /** Already handled, or lock is already on. */
    NONE,
    /** New install, and the phone can already authenticate: turn SYSTEM lock on. */
    ENABLE_SYSTEM,
    /** New install, but no biometric or screen lock is enrolled. Don't lock the user out. */
    PROMPT_NO_CREDENTIAL,
    /** Existing user with lock still off: ask once, never silently enable. */
    PROMPT_UPGRADE,
}

object BioUnlockPolicy {
    /** "new" if this is the first run of the app on this phone; "upgrade" if a previous version already ran. */
    fun installKind(lastMigratedVersionCode: Int): String =
        if (lastMigratedVersionCode > 0) BioUnlockCopy.KIND_UPGRADE else BioUnlockCopy.KIND_NEW

    fun decide(
        policyDone: Boolean,
        lockOn: Boolean,
        installKind: String,
        canUseSystemAuth: Boolean,
    ): BioUnlockLaunchAction {
        if (policyDone || lockOn) return BioUnlockLaunchAction.NONE
        return if (installKind != BioUnlockCopy.KIND_UPGRADE) {
            if (canUseSystemAuth) BioUnlockLaunchAction.ENABLE_SYSTEM
            else BioUnlockLaunchAction.PROMPT_NO_CREDENTIAL
        } else {
            BioUnlockLaunchAction.PROMPT_UPGRADE
        }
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
fun BioUnlockUpgradeDialog(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    ConfirmOverlay(
        tag = BioUnlockCopy.UPGRADE_TAG,
        title = BioUnlockCopy.UPGRADE_TITLE,
        titleTag = BioUnlockCopy.UPGRADE_TITLE_TAG,
        body = BioUnlockCopy.UPGRADE_BODY,
        bodyTag = BioUnlockCopy.UPGRADE_BODY_TAG,
        confirm = BioUnlockCopy.UPGRADE_CONFIRM,
        confirmTag = BioUnlockCopy.UPGRADE_CONFIRM_TAG,
        confirmDestructive = false,
        dismiss = BioUnlockCopy.UPGRADE_DISMISS,
        dismissTag = BioUnlockCopy.UPGRADE_DISMISS_TAG,
        onConfirm = onTurnOn,
        onDismiss = onNotNow,
    )
}
