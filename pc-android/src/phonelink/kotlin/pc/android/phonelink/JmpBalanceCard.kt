package pc.android.phonelink

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpBalance
import pc.android.phonelink.jmp.JmpBalanceCheck
import pc.android.phonelink.jmp.JmpBalanceState
import java.util.Calendar

/** KeyLine 2.2.58: short, plain words for the Balance card. */
object JmpBalanceCopy {
    const val TITLE = "Balance"
    const val ADD_CREDIT = "Add credit"
    const val LOW = "Low balance. Add credit so calls and texts don't stop."
    const val UNKNOWN = "Balance not available right now."
    const val LOADING = "Loading…"
    const val AUTO_TOP_UP = "Auto top-up on"
    const val NOTIF_TITLE = "Low balance"

    /** "Renews Jan 15 · $4.99", "Expired Jan 15 · $4.99", or null when JMP gave no date. This line's own date and price only. */
    fun renews(s: JmpBalanceState, thisYear: Int = Calendar.getInstance().get(Calendar.YEAR)): String? {
        val i = s.info ?: return null
        val d = i.renewalDate ?: return null
        val price = i.renewalPrice
        return (if (i.expired) "Expired " else "Renews ") + JmpBalance.shortDate(d, thisYear) +
            (price?.let { " · " + JmpBalance.format(it) } ?: "")
    }
}

/**
 * KeyLine 2.2.58: Balance card at the top of Line settings (the My Number account menu).
 * [state] null while loading. Uses only existing card, text and button styles.
 */
@Composable
fun JmpBalanceCard(state: JmpBalanceState?, loading: Boolean, onAddCredit: () -> Unit) {
    PlCard("kl-jmp-balance-card", if (state?.low == true) KeylineColors.Amber else KeylineColors.Outline.copy(alpha = 0.6f)) {
        Text(JmpBalanceCopy.TITLE, color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("kl-jmp-balance-title"))
        val info = state?.info
        val bal = info?.balance
        when {
            bal != null -> Text(JmpBalance.format(bal), color = KeylineColors.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("kl-jmp-balance-amount"))
            loading || state == null -> Text(JmpBalanceCopy.LOADING, color = KeylineColors.Muted, fontSize = 15.sp,
                modifier = Modifier.testTag("kl-jmp-balance-loading"))
            else -> Text(JmpBalanceCopy.UNKNOWN, color = KeylineColors.Muted, fontSize = 15.sp,
                modifier = Modifier.testTag("kl-jmp-balance-unknown"))
        }
        if (bal != null) {
            JmpBalanceCopy.renews(state!!)?.let { Small(it, "kl-jmp-balance-renews") }
            if (info.autoTopUp == true) Small(JmpBalanceCopy.AUTO_TOP_UP, "kl-jmp-balance-auto")
        }
        if (state?.low == true) {
            Text(JmpBalanceCopy.LOW, color = KeylineColors.Amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("kl-jmp-balance-low"))
        }
        Secondary(JmpBalanceCopy.ADD_CREDIT, "kl-jmp-balance-add", onClick = onAddCredit)
    }
}

/**
 * KeyLine 2.2.58: one local notification when a refresh first finds a low balance, once per renewal period.
 * Only runs after a refresh the user caused (opening Line settings or pulling to refresh). No background work.
 * Uses its own Account channel, which never shows a launcher badge. The existing service channels are only for ongoing services and calls.
 */
object JmpBalanceNotifier {
    const val PREFS = "kl-jmp-balance"
    private const val KEY_PERIOD = "notified_period"
    const val ACCOUNT_CHANNEL = "tech.keyline.app.ACCOUNT_NOTIFICATION"
    const val NOTIF_ID = 0x4A4D42

    fun onRefreshed(ctx: Context, state: JmpBalanceState) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // One stored period per account, so switching lines never repeats or hides another account's warning.
        val key = KEY_PERIOD + ":" + (state.accountKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "line")
        if (!JmpBalanceCheck.shouldNotify(state, prefs.getString(key, null))) return
        if (post(ctx)) prefs.edit().putString(key, JmpBalanceCheck.periodKey(state.info)).apply()
    }

    private fun post(ctx: Context): Boolean = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(ACCOUNT_CHANNEL) == null) {
                nm.createNotificationChannel(android.app.NotificationChannel(ACCOUNT_CHANNEL, "Account", NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(false) })
            }
            val channel = nm.getNotificationChannel(ACCOUNT_CHANNEL) ?: return false
            if (channel.canShowBadge()) return false
        }
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pi = open?.let { PendingIntent.getActivity(ctx, NOTIF_ID, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, ACCOUNT_CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(ctx)
        b.setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(JmpBalanceCopy.NOTIF_TITLE)
            .setContentText(JmpBalanceCopy.LOW)
            .setStyle(Notification.BigTextStyle().bigText(JmpBalanceCopy.LOW))
            .setAutoCancel(true)
            .setNumber(0)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (Build.VERSION.SDK_INT >= 26) b.setBadgeIconType(Notification.BADGE_ICON_NONE)
        if (pi != null) b.setContentIntent(pi)
        nm.notify(NOTIF_ID, b.build())
        true
    }.getOrDefault(false)
}
