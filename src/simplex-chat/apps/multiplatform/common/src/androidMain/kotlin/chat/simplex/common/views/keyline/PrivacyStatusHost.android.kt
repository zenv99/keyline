package chat.simplex.common.views.keyline

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.core.app.NotificationManagerCompat
import chat.simplex.common.AppLock
import chat.simplex.common.model.ChatController.appPrefs
import chat.simplex.common.model.ChatInfo
import chat.simplex.common.model.ChatModel
import chat.simplex.common.model.NotificationPreviewMode
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.platform.chatModel
import chat.simplex.common.views.call.PcCallFlow
import chat.simplex.common.model.PresentedServersSummary
import chat.simplex.common.views.chatlist.ServersSummaryView
import chat.simplex.common.views.helpers.ModalManager
import chat.simplex.common.views.usersettings.PrivacySettingsView
import chat.simplex.common.views.usersettings.networkAndServers.NetworkAndServersView
import pc.android.ui.PcTheme
import pc.android.ui.PrivacyExplainer
import pc.android.ui.PrivacyStatusChip
import pc.android.ui.PrivacyStatusSheet
import pc.security.PrivacyStatus as PS

/**
 * Live privacy-status control for the chat-list title.
 *
 * VPN uses ConnectivityManager + NetworkCapabilities.TRANSPORT_VPN (ACCESS_NETWORK_STATE only).
 * Battery and notification-allowed flags reuse PC-69's read-only checks
 * (PowerManager.isIgnoringBatteryOptimizations, NotificationManagerCompat.areNotificationsEnabled).
 * Tor reflects KeylineTor.isOn(), the embedded Tor ready flag, and the 1.0.5 Tor-only voice-call policy.
 */
@Composable
fun PrivacyStatusTitleControl() {
    val snapshot = rememberPrivacySnapshot()
    val largeFont = LocalDensity.current.fontScale >= 1.6f
    // Keyline 2.0: the amber "no VPN, relay off" state opens the same no-VPN prompt (Always use relay / Not now)
    PrivacyStatusChip(snapshot, onOpen = { if (snapshotCallIpExposed) chat.simplex.common.views.call.KeylineNoVpnPrompt.show() else openPrivacySheet() }, largeFont = largeFont)
}

private fun openPrivacySheet() {
    ModalManager.start.showCustomModal { close ->
        val snapshot = rememberPrivacySnapshot()
        var explainer by remember { mutableStateOf<PS.Row?>(null) }
        PcTheme(dark = true, dynamic = false) { KlSystemBarsFrame {
            val row = explainer
            if (row == null) {
                PrivacyStatusSheet(
                    snapshot,
                    onRow = { if (it.id == PS.RowId.VPN && snapshotCallIpExposed) { close(); chat.simplex.common.views.call.KeylineNoVpnPrompt.show() } else explainer = it },
                    onFix = { fixPrivacyRow(it); close() },
                )
            } else {
                PrivacyExplainer(row, onFix = row.fixLabel?.let { { fixPrivacyRow(row); close() } })
            }
        } }
    }
}

/** 2.2.12: full-screen KeyLine sheets keep clear of the status bar (clock) and the navigation bar. */
@androidx.compose.runtime.Composable
private fun KlSystemBarsFrame(content: @androidx.compose.runtime.Composable () -> Unit) =
    androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0xFF141923))
            .systemBarsPadding()
    ) { content() }

/** Keyline 2.0: last evaluated "call IP exposed" (no VPN + relay off + no Tor voice), for the chip / VPN-row tap. */
@Volatile internal var snapshotCallIpExposed = false

@Composable
internal fun rememberPrivacySnapshot(): PS.Snapshot {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1_000)
            tick++
        }
    }
    val vpn = remember(tick) { detectVpn() }
    LaunchedEffect(vpn) { chat.simplex.common.views.call.KeylineNoVpnPrompt.observe(vpn == PS.Vpn.ON) }
    val relayOn = remember(tick) { appPrefs.webrtcPolicyRelay.get() }
    val torCalls = PcCallFlow.torOnlyActive() // installed && KeylineTor.isOn(); voice is fail-closed Tor-only on this 1.0.5 branch
    // 2.2.6: "on" only when the proxy the core really uses is a working Tor port (pc.security.TorRouteStatus), not
    // just "the embedded Tor is up": a proxy pointed elsewhere (e.g. 127.0.0.1:9050 with no Orbot) showed Tor on before.
    val route = remember(tick) { pc.security.TorRouteStatus.decide(KeylineTor.routeInputs(androidAppContext)) }
    val torState = when (route) {
        pc.security.TorRouteStatus.State.OFF -> PS.Tor.OFF
        pc.security.TorRouteStatus.State.NOT_RUNNING -> PS.Tor.CONFIGURED_NOT_CONNECTED
        pc.security.TorRouteStatus.State.STARTING -> PS.Tor.CONNECTING
        pc.security.TorRouteStatus.State.CONNECTED -> if (torCalls) PS.Tor.ON_MESSAGES_AND_CALLS else PS.Tor.ON_MESSAGES_ONLY
    }
    val callPath = PrivacyCallBridge.path
    val codeChanged = PrivacyCallBridge.codeChanged
    val chat = chatModel.chatId.value?.let { chatModel.getChat(it) }
    val contact = (chat?.chatInfo as? ChatInfo.Direct)?.contact
    val verified = when {
        contact == null -> PS.Verified.NOT_IN_CHAT
        codeChanged -> PS.Verified.CODE_CHANGED
        contact.verified -> PS.Verified.VERIFIED
        else -> PS.Verified.NOT_YET
    }
    val ttl = chat?.chatInfo?.timedMessagesTTL
    val disappearing = when {
        chat == null -> PS.Disappear.NOT_IN_CHAT
        ttl != null && ttl > 0 -> PS.Disappear.ON
        else -> PS.Disappear.OFF
    }
    val preview = when (
        runCatching { NotificationPreviewMode.valueOf(appPrefs.notificationPreviewMode.get() ?: NotificationPreviewMode.HIDDEN.name) }
            .getOrDefault(NotificationPreviewMode.HIDDEN)
    ) {
        NotificationPreviewMode.HIDDEN -> PS.Preview.HIDDEN
        NotificationPreviewMode.CONTACT -> PS.Preview.NAME_ONLY
        NotificationPreviewMode.MESSAGE -> PS.Preview.MESSAGE_TEXT
    }
    val delivery = keylineDeliveryStatus()
    val inputs = PS.Inputs(
        vpn = vpn,
        tor = torState,
        call = callPath,
        verified = verified,
        securityCodeChanged = codeChanged,
        battery = if (delivery.batteryUnrestricted) PS.Battery.UNRESTRICTED else PS.Battery.OPTIMIZED,
        notificationsAllowed = delivery.notificationsAllowed,
        disappearing = disappearing,
        disappearDuration = ttl?.let { disappearDuration(it) },
        contactName = contact?.displayName,
        appLock = appPrefs.performLA.get(),
        screenSecurityOn = appPrefs.privacyProtectScreen.get(),
        preview = preview,
        servers = PS.Servers.CONNECTED,
        relayOn = relayOn,
    )
    snapshotCallIpExposed = PS.callIpExposed(inputs)
    return PS.evaluate(inputs)
}

private fun disappearDuration(sec: Int): String = when (sec) {
    30 -> "30 seconds"; 300 -> "5 minutes"; 3600 -> "1 hour"; 86400 -> "1 day"
    604800 -> "1 week"; 2592000 -> "1 month"; else -> "$sec seconds"
}

// 1.0.5 combined: notification/battery checks come from PC-69 (KeylineAppUi.android.kt keylineDeliveryStatus()).

fun detectVpn(): PS.Vpn {
    val cm = androidAppContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return PS.Vpn.UNKNOWN
    return runCatching {
        val nets = cm.allNetworks
        val caps = if (nets.isEmpty()) listOf(cm.getNetworkCapabilities(cm.activeNetwork)) else nets.map { cm.getNetworkCapabilities(it) }
        when {
            caps.all { it == null } -> PS.Vpn.UNKNOWN
            caps.any { it?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } -> PS.Vpn.ON
            else -> PS.Vpn.OFF
        }
    }.getOrDefault(PS.Vpn.UNKNOWN)
}

@SuppressLint("BatteryLife")
private fun batteryIntent() = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
    data = Uri.parse("package:${androidAppContext.packageName}")
}

private fun openSystem(intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { androidAppContext.startActivity(intent) }.onFailure {
        runCatching {
            androidAppContext.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${androidAppContext.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

internal fun fixPrivacyRow(row: PS.Row) {
    val showSettingsModal: (@Composable (ChatModel) -> Unit) -> (() -> Unit) = { modalView ->
        { ModalManager.start.showModal(settings = true, cardScreen = true) { modalView(chatModel) } }
    }
    when (row.id) {
        // Keyline 2.0: amber VPN row (no VPN, relay off) offers Always use relay first; otherwise Android's VPN settings
        PS.RowId.VPN -> if (snapshotCallIpExposed) chat.simplex.common.views.call.KeylineNoVpnPrompt.show() else openSystem(Intent(Settings.ACTION_VPN_SETTINGS))
        PS.RowId.TOR -> ModalManager.start.showCustomModal { close -> NetworkAndServersView(close) }
        PS.RowId.BATTERY -> openSystem(batteryIntent())
        PS.RowId.NOTIFICATIONS -> openSystem(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, androidAppContext.packageName)
        )
        PS.RowId.APP_LOCK, PS.RowId.SCREEN_SECURITY, PS.RowId.PREVIEW, PS.RowId.DISAPPEARING, PS.RowId.VERIFIED, PS.RowId.CODE_CHANGED ->
            ModalManager.start.showModal(settings = true, cardScreen = true) {
                PrivacySettingsView(chatModel, showSettingsModal, AppLock::setPerformLA)
            }
        PS.RowId.SERVERS -> ModalManager.start.showModalCloseable { ServersSummaryView(chatModel.currentRemoteHost.value, mutableStateOf<PresentedServersSummary?>(null)) }
        PS.RowId.CALL_PATH -> {}
    }
}

/** Filled by the call overlay so the sheet and roll-up see the live call path and key-change alert. */
object PrivacyCallBridge {
    var path by mutableStateOf(PS.CallPath.NONE)
    var codeChanged by mutableStateOf(false)
}

fun openVpnExplainer() {
    val row = PS.evaluate(PS.Inputs(vpn = detectVpn())).now.single { it.id == PS.RowId.VPN }
    ModalManager.start.showCustomModal { close ->
        PcTheme(dark = true, dynamic = false) { KlSystemBarsFrame {
            PrivacyExplainer(row, onFix = row.fixLabel?.let { { fixPrivacyRow(row); close() } })
        } }
    }
}
