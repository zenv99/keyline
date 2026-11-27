package pc.android.net

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telephony.euicc.EuiccManager

/**
 * What a non-carrier app can do to help install an eSIM, without inventing a one-tap flow.
 *
 * Findings (document, do not fake):
 *
 * 1) [EuiccManager.downloadSubscription] can start a download from an activation code
 *    ([android.telephony.euicc.DownloadableSubscription.forActivationCode]). Without
 *    WRITE_EMBEDDED_SUBSCRIPTIONS or carrier privileges the system returns
 *    EMBEDDED_SUBSCRIPTION_RESULT_RESOLVABLE_ERROR and can show a user prompt
 *    (https://developer.android.com/reference/android/telephony/euicc/EuiccManager#downloadSubscription).
 *    Keyline never receives that activation code from a Custom Tab purchase (no partner SDK,
 *    no tracker, no return deep link), so we do not call this API.
 *
 * 2) [EuiccManager.ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS] is the documented intent for a
 *    non-LPA app to open the system eSIM management UI, where the user can add a profile
 *    from a QR code or activation code
 *    (https://developer.android.com/reference/android/telephony/euicc/EuiccManager#ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS).
 *    This is what "Open eSIM settings" uses, when [isEnabled] is true.
 *
 * 3) [EuiccManager.ACTION_START_EUICC_ACTIVATION] is for a *carrier app*. The LPA "needs
 *    to check if caller's package name is allowed to perform this action." Keyline is not
 *    a carrier app and is not on that allowlist, so we do not launch this intent.
 *    (https://developer.android.com/reference/android/telephony/euicc/EuiccManager#ACTION_START_EUICC_ACTIVATION)
 *
 * 4) An LPA:1$SM-DP+$matchingId activation code (SGP.22) is what the user scans or types
 *    into the system LPA. There is no official public Intent for a third-party app to pass
 *    that string in and silently provision the profile. We do not invent one.
 *
 * 5) After the partner purchase in a Custom Tab, one-tap install is therefore not possible
 *    without a partner SDK, a return URL that hands us the code, or carrier privileges.
 */
object EsimActivation {
    fun isEsimAvailable(context: Context): Boolean {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC)) return false
        val mgr = context.getSystemService(Context.EUICC_SERVICE) as? EuiccManager ?: return false
        return runCatching { mgr.isEnabled }.getOrDefault(false)
    }

    /** Opens the system eSIM management settings. Returns true if an activity was started. */
    fun openSystemEsimSettings(context: Context): Boolean {
        val intent = Intent(EuiccManager.ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }
}
