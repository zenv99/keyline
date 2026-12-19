package chat.simplex.common.views.keyline

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import chat.simplex.common.KeylineDeliveryLog
import chat.simplex.common.helpers.requiresIgnoringBattery
import chat.simplex.common.model.ChatController
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.model.NotificationsMode
import chat.simplex.common.model.SMPServerSubs
import chat.simplex.common.platform.*
import chat.simplex.common.views.helpers.ModalManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.android.home.DeliveryCheckScreen
import pc.android.home.DeliveryRow
import pc.android.home.KeylineTheme

/** KeyLine 2.2.17: Settings > Notifications > Delivery check. Green/red per link in the alert chain, a test alert and the log. */
private const val MESSAGE_CHANNEL = "chat.simplex.app.MESSAGE_NOTIFICATION_V2"
private const val CALL_CHANNEL = "chat.simplex.app.CALL_NOTIFICATION_2"

internal fun keylineAgo(at: Long, now: Long = System.currentTimeMillis()): String {
  if (at <= 0L) return "none"
  val m = (now - at) / 60_000L
  return when { m < 1 -> "now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / (24 * 60)} d ago" }
}

private fun channelImportance(id: String): Int? = runCatching {
  (androidAppContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).getNotificationChannel(id)?.importance
}.getOrNull()

internal fun keylineDeliveryRows(subs: Pair<SMPServerSubs, Boolean>?, subsKnown: Boolean): List<DeliveryRow> {
  val now = System.currentTimeMillis()
  val mode = appPrefs.notificationsMode.get()
  val msg = channelImportance(MESSAGE_CHANNEL)
  val call = channelImportance(CALL_CHANNEL)
  val channelsOk = msg != null && msg >= NotificationManager.IMPORTANCE_DEFAULT && (call == null || call >= NotificationManager.IMPORTANCE_DEFAULT)
  val relayOk = if (!subsKnown) null else subs != null && subs.second && subs.first.ssActive > 0 && subs.first.ssPending == 0
  val relayDetail = if (subs == null) (if (subsKnown) "off" else "") else "${subs.first.ssActive} on" + (if (subs.first.ssPending > 0) ", ${subs.first.ssPending} waiting" else "")
  val wake = KeylineDeliveryLog.lastIdleWakeAt
  return listOf(
    DeliveryRow("Instant", mode == NotificationsMode.SERVICE, if (mode == NotificationsMode.SERVICE) "" else mode.name.lowercase(), "kl-dc-instant"),
    DeliveryRow("Service running", KeylineDeliveryLog.serviceRunning, tag = "kl-dc-service"),
    DeliveryRow("Unrestricted", keylineBatteryUnrestricted() || !mode.requiresIgnoringBattery, tag = "kl-dc-battery"),
    DeliveryRow("Notifications allowed", keylineNotificationsAllowed(), tag = "kl-dc-allowed"),
    DeliveryRow("Channels on", channelsOk, if (msg == null) "missing" else "", "kl-dc-channels"),
    DeliveryRow("Relay connected", relayOk, relayDetail, "kl-dc-relay"),
    DeliveryRow("Last message", null, keylineAgo(KeylineDeliveryLog.lastMessageAt, now), "kl-dc-last-msg"),
    DeliveryRow("Last alert", if (KeylineDeliveryLog.lastAlertAt == 0L && KeylineDeliveryLog.lastAlertError == null) null else KeylineDeliveryLog.lastAlertError == null,
      KeylineDeliveryLog.lastAlertError ?: keylineAgo(KeylineDeliveryLog.lastAlertAt, now), "kl-dc-last-alert"),
    DeliveryRow("Last idle wake", if (wake == 0L) null else now - wake < 40 * 60_000L, keylineAgo(wake, now), "kl-dc-wake"),
  )
}

private suspend fun loadSubs(): Pair<Pair<SMPServerSubs, Boolean>?, Boolean> = withContext(Dispatchers.IO) {
  if (chatModel.chatRunning.value != true) null to true
  else runCatching { ChatController.getAgentSubsTotal(null) to true }.getOrDefault(null to false)
}

fun shareKeylineDeliveryLog() = shareDeliveryLog(keylineDeliveryRows(null, false))

private fun shareDeliveryLog(rows: List<DeliveryRow>) {
  val header = listOf("KeyLine ${chat.simplex.common.PcBranding.VERSION_NAME}, Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER}") +
    rows.map { r -> "${r.label}: " + (when (r.ok) { true -> "OK"; false -> "NO"; null -> "-" }) + (if (r.detail.isNotEmpty()) " (${r.detail})" else "") }
  val text = KeylineDeliveryLog.export(header)
  val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "KeyLine delivery log").putExtra(Intent.EXTRA_TEXT, text)
  runCatching { androidAppContext.startActivity(Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

internal fun openKeylineDeliveryCheck() = ModalManager.fullscreen.showCustomModal { close ->
  var rows by remember { mutableStateOf(keylineDeliveryRows(null, false)) }
  val scope = rememberCoroutineScope()
  fun refresh() { scope.launch { val (s, known) = loadSubs(); rows = keylineDeliveryRows(s, known) } }
  LaunchedEffect(Unit) { refresh() }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh() }
    lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
  }
  KeylineTheme {
    DeliveryCheckScreen(rows,
      onTest = {
        KeylineDeliveryLog.log("ntf", "test alert")
        ntfManager.showMessage("KeyLine", "Test alert")
        scope.launch { delay(1200); refresh() }
      },
      onShare = { shareDeliveryLog(rows) },
      onRefresh = { refresh() },
      onBack = close)
  }
}
