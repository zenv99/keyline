package pc.android.bridges.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.home.SettingsBackTitle
import pc.android.ui.QrCode
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMediaKind
import pc.bridge.api.BridgeMessage
import pc.bridge.api.MessageDeliveryStatus

/** Short plain-English UI strings for KeyLine Bridges. */
object BridgesCopy {
    const val ROW_TITLE = "Bridges"
    const val ROW_SUB = "iMessage, WhatsApp, and other apps"
    const val HUB_TITLE = "Bridges"
    const val HUB_SUB = "Chat with other apps from KeyLine."
    const val HUB_PRIVACY_NOTE = "Bridges don't touch your KeyLine chats. A bridged chat is only as private as that app. Keep private talks on KeyLine."

    const val IMESSAGE_TITLE = "iMessage"
    const val IMESSAGE_PRIVACY_NOTE = "Needs a Mac that stays on"
    const val IMESSAGE_SETUP_NOTE = "Uses a Mac that stays on. Not KeyLine private chats."

    const val WHATSAPP_TITLE = "WhatsApp"
    const val WHATSAPP_SUB = "Link with QR or phone code"
    const val WHATSAPP_STATUS = "Link"
    const val WHATSAPP_PRIVACY_NOTE = "Uses WhatsApp servers. Not KeyLine private chats."
    const val WHATSAPP_WARN_TITLE = "Before you link WhatsApp"
    const val WHATSAPP_WARN_BAN = "WhatsApp may ban accounts that use unofficial apps."
    const val WHATSAPP_WARN_14D = "Keep WhatsApp installed and open it at least every 14 days."
    const val WHATSAPP_WARN_PRIVACY = "These chats are not KeyLine private chats."
    const val WHATSAPP_WARN_CONTINUE = "I understand, continue"
    const val WHATSAPP_LINK_TITLE = "Link WhatsApp"
    const val WHATSAPP_QR_TAB = "QR code"
    const val WHATSAPP_CODE_TAB = "Phone code"
    const val WHATSAPP_QR_HELP = "In WhatsApp: Linked devices > Link a device."
    const val WHATSAPP_CODE_HELP = "In WhatsApp: Linked devices > Link with phone number."
    const val WHATSAPP_GET_QR = "Get QR code"
    const val WHATSAPP_GET_CODE = "Get pairing code"
    const val WHATSAPP_PHONE_LABEL = "Phone number"
    const val WHATSAPP_PHONE_HINT = "+15551234567"
    const val WHATSAPP_TOR_SUB = "Optional. Turn on if you don't use a VPN."
    const val WHATSAPP_RECONNECT = "Reconnect"
    const val WHATSAPP_OPEN_CHATS = "Open chats"
    const val WHATSAPP_UNLINK = "Unlink WhatsApp"
    const val WHATSAPP_CHATS_TITLE = "WhatsApp chats"
    const val WHATSAPP_NO_CHATS = "No WhatsApp chats yet."
    const val WHATSAPP_COMPOSER_HINT = "WhatsApp..."

    const val SIGNAL_TITLE = "Signal"
    const val SIGNAL_SUB = "Link with QR code"
    const val SIGNAL_STATUS = "Planned"
    const val SIGNAL_LINK_STATUS = "Link"
    const val SIGNAL_PRIVACY_NOTE = "Uses Signal servers. Not KeyLine private chats."
    const val SIGNAL_WARN_TITLE = "Before you link Signal"
    const val SIGNAL_WARN_CLIENT = "This is an unofficial Signal client. Signal may block or disconnect it."
    const val SIGNAL_WARN_30D = "Keep Signal installed and open it on your main phone at least every 30 days."
    const val SIGNAL_WARN_PRIVACY = "These chats are not KeyLine private chats."
    const val SIGNAL_LINK_TITLE = "Link Signal"
    const val SIGNAL_QR_HELP = "In Signal: Linked devices > Link new device."
    const val SIGNAL_NO_TOR = "Signal can't use Tor yet. Turn off Tor to use it."
    const val SIGNAL_UNLINK = "Unlink Signal"
    const val SIGNAL_CHATS_TITLE = "Signal chats"
    const val SIGNAL_NO_CHATS = "No Signal chats yet."
    const val SIGNAL_COMPOSER_HINT = "Signal..."

    const val SETUP_TITLE = "iMessage setup"
    const val FIELD_URL = "Mac server URL"
    const val FIELD_URL_HINT = "https://your-mac.example.com"
    const val FIELD_PASSWORD = "Password"
    const val TOR_TOGGLE_TITLE = "Route through Tor"
    const val TOR_TOGGLE_SUB = "Optional. Turn on if you don't use a VPN."
    const val CONNECT_BUTTON = "Test & Connect"
    const val DISCONNECT_BUTTON = "Disconnect"
    const val CHATS_TITLE = "iMessage chats"
    const val NO_CHATS = "No iMessage chats yet."
    const val COMPOSER_HINT = "iMessage..."
}

/** Root Compose entry point for the KeyLine Bridges flow. Reuses KeyLine's obsidian theme. */
@Composable
fun BridgesFlowScreen(
    controller: BridgesController,
    onClose: () -> Unit,
    /** 2.2.41 Add contact: opened straight on one platform, so system back on that first screen closes (no Bridges hub). */
    closeOnBack: Boolean = false,
) {
    val state by controller.ui.collectAsState()
    // The first screen shown after the start request is applied; back there closes.
    val landed = remember { mutableStateOf<BridgesRoute?>(null) }
    if (landed.value == null && state.route != BridgesRoute.Hub) landed.value = state.route
    val context = LocalContext.current
    val openConversation = state.route as? pc.android.bridges.ui.BridgesRoute.Conversation
    val bridgeLifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    val bridgeKind = state.activeKind
    val bridgeChat = openConversation?.chatId
    androidx.compose.runtime.DisposableEffect(bridgeLifecycle, bridgeKind, bridgeChat) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && bridgeKind != null && bridgeChat != null &&
                (context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isKeyguardLocked != true) {
                pc.android.KeylineNotificationClearing.clear(pc.android.KeylineNotificationClearing.Event.BridgeChat(bridgeKind.id, bridgeChat))
            }
        }
        bridgeLifecycle.addObserver(observer)
        onDispose { bridgeLifecycle.removeObserver(observer) }
    }
    LaunchedEffect(openConversation?.chatId, state.activeKind) {
        val chatId = openConversation?.chatId ?: return@LaunchedEffect
        val accountId = when (state.activeKind) {
            pc.bridge.api.BridgeKind.WHATSAPP -> state.whatsappAccount?.id
            pc.bridge.api.BridgeKind.SIGNAL -> state.signalAccount?.id
            else -> state.account?.id
        } ?: return@LaunchedEffect
        pc.android.bridgesentry.BridgesEntry.markChatRead(context, accountId, chatId)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    controller.sendCurrentImage(bytes, mime, caption = state.composerText.trim())
                    controller.onComposerChanged("")
                }
            }
        }
    }

    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "audio/ogg"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    controller.sendCurrentVoice(bytes, mime, durationSec = 5)
                }
            }
        }
    }

    BackHandler {
        if (closeOnBack && (landed.value == null || state.route == landed.value || state.route == BridgesRoute.Hub)) onClose()
        else if (!controller.navigateBack()) onClose()
    }
    KeylineTheme {
        Surface(
            modifier = Modifier.fillMaxSize().testTag("kl-bridges-root"),
            color = KeylineColors.Obsidian,
            contentColor = KeylineColors.Text,
        ) {
          // 2.2.45: keep every bridged screen below the status bar and display cutout (Add contact opens them over the full screen).
          Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            when (state.route) {
                BridgesRoute.Hub -> BridgesHubScreen(
                    state = state,
                    onBack = onClose,
                    onOpenImessage = controller::openBlueBubblesCard,
                    onOpenImessageSetup = controller::openBlueBubblesSetup,
                    onOpenWhatsApp = controller::openWhatsAppCard,
                    onOpenWhatsAppSetup = controller::openWhatsAppSettings,
                    onOpenSignal = controller::openSignalCard,
                    onOpenSignalSetup = controller::openSignalSettings,
                    onOpenExtra = controller::openExtraBridgeCard,
                    onOpenExtraSetup = controller::openExtraBridgeSettings,
                    onOpenAllMessages = controller::openAllMessages,
                )
                BridgesRoute.AllMessages -> BridgesAllMessagesScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onRefresh = controller::refreshAllMessages,
                    onFilter = controller::setAllMessagesFilter,
                    onOpenChat = controller::openChatFromAllMessages,
                )
                BridgesRoute.BlueBubblesSetup -> BlueBubblesSetupScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onUrlChange = controller::onServerUrlChanged,
                    onPasswordChange = controller::onPasswordChanged,
                    onTorChange = controller::onUseTorChanged,
                    onConnect = controller::testAndConnect,
                    onDisconnect = controller::disconnectBlueBubbles,
                )
                BridgesRoute.WhatsAppWarning -> WhatsAppWarningScreen(
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onContinue = controller::acceptWhatsAppWarning,
                )
                BridgesRoute.WhatsAppLink -> WhatsAppLinkScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onModeChange = controller::onWhatsAppPairingModeChanged,
                    onPhoneChange = controller::onWhatsAppPhoneChanged,
                    onTorChange = controller::onWhatsAppUseTorChanged,
                    onStartQr = controller::startWhatsAppQrPairing,
                    onRequestCode = controller::requestWhatsAppPairingCode,
                    onReconnect = controller::reconnectWhatsApp,
                    onOpenChats = controller::openWhatsAppCard,
                    onUnlink = controller::unlinkWhatsApp,
                )
                BridgesRoute.SignalWarning -> SignalWarningScreen(
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onContinue = controller::acceptSignalWarning,
                )
                BridgesRoute.SignalLink -> SignalLinkScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onStartQr = controller::startSignalQrPairing,
                    onReconnect = controller::reconnectSignal,
                    onOpenChats = controller::openSignalCard,
                    onUnlink = controller::unlinkSignal,
                )
                is BridgesRoute.ExtraSetup -> {
                    val kind = (state.route as BridgesRoute.ExtraSetup).kind
                    ExtraBridgeSetupScreen(
                        kind = kind,
                        extra = state.extraBridges[kind] ?: ExtraBridgeState(kind),
                        state = state,
                        onBack = { if (!controller.navigateBack()) onClose() },
                        onEndpointChange = { controller.onExtraEndpointChanged(kind, it) },
                        onSecretChange = { controller.onExtraSecretChanged(kind, it) },
                        onSecondaryChange = { controller.onExtraSecondaryChanged(kind, it) },
                        onTorChange = { controller.onExtraUseTorChanged(kind, it) },
                        onConnect = { controller.connectExtraBridge(kind) },
                        onSubmitTelegramCode = controller::submitTelegramCode,
                        onSubmitTelegramPassword = controller::submitTelegramPassword,
                        onOpenChats = { controller.openExtraBridgeCard(kind) },
                        onUnlink = { controller.unlinkExtraBridge(kind) },
                    )
                }
                BridgesRoute.ChatList -> BridgedChatsScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onOpenSettings = controller::openActiveSettings,
                    onRefresh = controller::refreshChats,
                    onOpenChat = controller::openChat,
                )
                is BridgesRoute.Conversation -> BridgedConversationScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onComposerChange = controller::onComposerChanged,
                    onSend = controller::sendCurrentMessage,
                    onPickImage = if (state.activeKind == BridgeKind.WHATSAPP || state.activeKind == BridgeKind.SIGNAL) ({ imagePicker.launch("image/*") }) else null,
                    onPickVoice = if (state.activeKind == BridgeKind.WHATSAPP || state.activeKind == BridgeKind.SIGNAL) ({ voicePicker.launch("audio/*") }) else null,
                    loadMediaBytes = controller::loadMediaBytes,
                    onInvite = controller::inviteToKeyLine,
                )
            }
          }
        }
    }
}

@Composable
fun BridgesHubScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onOpenImessage: () -> Unit,
    onOpenImessageSetup: () -> Unit,
    onOpenWhatsApp: () -> Unit = {},
    onOpenWhatsAppSetup: () -> Unit = {},
    onOpenSignal: () -> Unit = {},
    onOpenSignalSetup: () -> Unit = {},
    onOpenExtra: (BridgeKind) -> Unit = {},
    onOpenExtraSetup: (BridgeKind) -> Unit = {},
    onOpenAllMessages: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-bridges-hub"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsBackTitle(BridgesCopy.HUB_TITLE, onBack = onBack, backTag = "kl-bridges-back")
        Text(BridgesCopy.HUB_SUB, color = KeylineColors.Muted, fontSize = 14.sp)
        // 2.2.55: short privacy note at the top of the Bridges page, same plain style as the line above.
        Text(BridgesCopy.HUB_PRIVACY_NOTE, color = KeylineColors.Muted, fontSize = 14.sp, modifier = Modifier.testTag("kl-bridges-hub-privacy-note"))
        // 2.2.55: All messages, one list of chats from every connected bridge.
        AllMessagesEntry(onClick = onOpenAllMessages)

        val imessageBadge = when {
            state.isConnected -> "Connected"
            state.account != null -> "Saved"
            else -> "Set up"
        }
        val imessageBadgeColor = if (state.isConnected) KeylineColors.Accent else KeylineColors.Blue

        BridgeCard(
            title = BridgesCopy.IMESSAGE_TITLE,
            subtitle = BridgesCopy.IMESSAGE_PRIVACY_NOTE,
            badgeText = imessageBadge,
            badgeColor = imessageBadgeColor,
            enabled = true,
            kind = BridgeKind.IMESSAGE_BLUEBUBBLES,
            tag = "kl-bridge-card-imessage",
            onClick = onOpenImessage,
            trailing = if (state.account != null) {
                {
                    IconButton(onClick = onOpenImessageSetup, modifier = Modifier.testTag("kl-bridge-imessage-gear")) {
                        Icon(Icons.Default.Settings, contentDescription = "iMessage settings", tint = KeylineColors.Muted)
                    }
                }
            } else null,
        )

        val waBadge = when {
            !state.whatsappAvailable -> "Disabled"
            state.isWhatsAppConnected -> "Connected"
            state.whatsappAccount != null -> "Linked"
            else -> BridgesCopy.WHATSAPP_STATUS
        }
        val waBadgeColor = when {
            !state.whatsappAvailable -> KeylineColors.Muted
            state.isWhatsAppConnected -> KeylineColors.Accent
            else -> KeylineColors.Accent
        }

        BridgeCard(
            title = BridgesCopy.WHATSAPP_TITLE,
            subtitle = BridgesCopy.WHATSAPP_SUB,
            badgeText = waBadge,
            badgeColor = waBadgeColor,
            enabled = state.whatsappAvailable,
            kind = BridgeKind.WHATSAPP,
            tag = "kl-bridge-card-whatsapp",
            onClick = onOpenWhatsApp,
            trailing = if (state.whatsappAccount != null) {
                {
                    IconButton(onClick = onOpenWhatsAppSetup, modifier = Modifier.testTag("kl-bridge-whatsapp-gear")) {
                        Icon(Icons.Default.Settings, contentDescription = "WhatsApp settings", tint = KeylineColors.Muted)
                    }
                }
            } else null,
        )

        val sigBadge = when {
            !state.signalAvailable -> BridgesCopy.SIGNAL_STATUS
            state.isSignalConnected -> "Connected"
            state.signalAccount != null -> "Linked"
            else -> BridgesCopy.SIGNAL_LINK_STATUS
        }
        val sigBadgeColor = if (!state.signalAvailable) KeylineColors.Dim else KeylineColors.Blue

        BridgeCard(
            title = BridgesCopy.SIGNAL_TITLE,
            subtitle = BridgesCopy.SIGNAL_SUB,
            badgeText = sigBadge,
            badgeColor = sigBadgeColor,
            enabled = state.signalAvailable,
            kind = BridgeKind.SIGNAL,
            tag = "kl-bridge-card-signal",
            onClick = onOpenSignal,
            trailing = if (state.signalAccount != null) {
                {
                    IconButton(onClick = onOpenSignalSetup, modifier = Modifier.testTag("kl-bridge-signal-gear")) {
                        Icon(Icons.Default.Settings, contentDescription = "Signal settings", tint = KeylineColors.Muted)
                    }
                }
            } else null,
        )

        val extraOrder = listOf(
            BridgeKind.TELEGRAM,
            BridgeKind.MESSENGER,
            BridgeKind.INSTAGRAM,
            BridgeKind.GOOGLE_MESSAGES,
            BridgeKind.SLACK,
            BridgeKind.MESHCORE,
            BridgeKind.X,
            BridgeKind.DISCORD,
            BridgeKind.LINKEDIN,
        )
        extraOrder.forEach { kind ->
            val ex = state.extraBridges[kind]
            if (ex != null && ex.available) {
                val badge = when {
                    ex.isConnected -> "Connected"
                    ex.account != null -> "Linked"
                    else -> "Set up"
                }
                BridgeCard(
                    title = kind.displayName,
                    subtitle = kind.privacyNote,
                    badgeText = badge,
                    badgeColor = if (ex.isConnected) KeylineColors.Accent else badgeColorFor(kind),
                    enabled = true,
                    kind = kind,
                    tag = "kl-bridge-card-${kind.id}",
                    onClick = { onOpenExtra(kind) },
                    trailing = if (ex.account != null) {
                        {
                            IconButton(
                                onClick = { onOpenExtraSetup(kind) },
                                modifier = Modifier.testTag("kl-bridge-${kind.id}-gear"),
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = "${kind.displayName} settings", tint = KeylineColors.Muted)
                            }
                        }
                    } else null,
                )
            }
        }
    }
}

@Composable
fun WhatsAppWarningScreen(
    onBack: () -> Unit,
    onContinue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-wa-warning"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsBackTitle(BridgesCopy.WHATSAPP_WARN_TITLE, onBack = onBack, backTag = "kl-wa-warn-back")

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WarningBullet(BridgesCopy.WHATSAPP_WARN_BAN)
            WarningBullet(BridgesCopy.WHATSAPP_WARN_14D)
            WarningBullet(BridgesCopy.WHATSAPP_WARN_PRIVACY)
        }

        Button(
            onClick = onContinue,
            colors = ButtonDefaults.buttonColors(
                containerColor = KeylineColors.Accent,
                contentColor = KeylineColors.AccentInk,
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-wa-warn-continue"),
        ) {
            Text(BridgesCopy.WHATSAPP_WARN_CONTINUE, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }

        OutlinedButton(
            onClick = onBack,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Muted),
            modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-wa-warn-cancel"),
        ) {
            Text("Cancel", fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun SignalWarningScreen(
    onBack: () -> Unit,
    onContinue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-sig-warning"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsBackTitle(BridgesCopy.SIGNAL_WARN_TITLE, onBack = onBack, backTag = "kl-sig-warn-back")

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WarningBullet(BridgesCopy.SIGNAL_WARN_CLIENT)
            WarningBullet(BridgesCopy.SIGNAL_WARN_30D)
            WarningBullet(BridgesCopy.SIGNAL_WARN_PRIVACY)
        }

        Button(
            onClick = onContinue,
            colors = ButtonDefaults.buttonColors(
                containerColor = KeylineColors.Accent,
                contentColor = KeylineColors.AccentInk,
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-sig-warn-continue"),
        ) {
            Text(BridgesCopy.WHATSAPP_WARN_CONTINUE, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }

        OutlinedButton(
            onClick = onBack,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Muted),
            modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-sig-warn-cancel"),
        ) {
            Text("Cancel", fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun SignalLinkScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onStartQr: () -> Unit,
    onReconnect: () -> Unit,
    onOpenChats: () -> Unit,
    onUnlink: () -> Unit,
) {
    val isLinked = state.signalAccount != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-sig-link"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsBackTitle(
            if (isLinked) BridgesCopy.SIGNAL_TITLE else BridgesCopy.SIGNAL_LINK_TITLE,
            onBack = onBack,
            backTag = "kl-sig-link-back",
        )

        PrivacyNoticeBanner(BridgesCopy.SIGNAL_PRIVACY_NOTE)

        Text(
            BridgesCopy.SIGNAL_NO_TOR,
            color = KeylineColors.Muted,
            fontSize = 13.sp,
            modifier = Modifier.testTag("kl-sig-no-tor"),
        )

        if (!isLinked) {
            Text(BridgesCopy.SIGNAL_QR_HELP, color = KeylineColors.Muted, fontSize = 13.sp)
            state.signalQrData?.let { qr ->
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("kl-sig-qr-box"),
                    contentAlignment = Alignment.Center,
                ) {
                    QrCode(text = qr, label = "Signal linking QR code", size = 210.dp)
                }
            }
            Button(
                onClick = onStartQr,
                enabled = !state.isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KeylineColors.Accent,
                    contentColor = KeylineColors.AccentInk,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-sig-get-qr-btn"),
            ) {
                if (state.isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = KeylineColors.AccentInk, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (state.signalQrData != null) "Refresh QR code" else BridgesCopy.WHATSAPP_GET_QR,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(KeylineColors.Surface)
                    .padding(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (state.isSignalConnected) "Connected" else "Linked (offline)",
                        color = if (state.isSignalConnected) KeylineColors.Accent else KeylineColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Open Signal on your main phone at least every 30 days.",
                        color = KeylineColors.Muted,
                        fontSize = 12.sp,
                    )
                }
            }

            Button(
                onClick = onOpenChats,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KeylineColors.Accent,
                    contentColor = KeylineColors.AccentInk,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-sig-open-chats-btn"),
            ) {
                Text(BridgesCopy.WHATSAPP_OPEN_CHATS, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }

            OutlinedButton(
                onClick = onReconnect,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-sig-reconnect-btn"),
            ) {
                Text(BridgesCopy.WHATSAPP_RECONNECT, fontWeight = FontWeight.Medium)
            }

            OutlinedButton(
                onClick = onUnlink,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Red),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-sig-unlink-btn"),
            ) {
                Text(BridgesCopy.SIGNAL_UNLINK, fontWeight = FontWeight.Medium)
            }
        }

        state.statusMessage?.let { msg ->
            Text(msg, color = KeylineColors.Accent, fontSize = 13.sp, modifier = Modifier.testTag("kl-sig-status"))
        }

        state.errorMessage?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-sig-error"))
        }
    }
}

@Composable
private fun WarningBullet(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(KeylineColors.Accent),
        )
        Text(text, color = KeylineColors.Text, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

@Composable
fun WhatsAppLinkScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onModeChange: (WhatsAppPairingMode) -> Unit,
    onPhoneChange: (String) -> Unit,
    onTorChange: (Boolean) -> Unit,
    onStartQr: () -> Unit,
    onRequestCode: () -> Unit,
    onReconnect: () -> Unit,
    onOpenChats: () -> Unit,
    onUnlink: () -> Unit,
) {
    val isLinked = state.whatsappAccount != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-wa-link"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsBackTitle(
            if (isLinked) BridgesCopy.WHATSAPP_TITLE else BridgesCopy.WHATSAPP_LINK_TITLE,
            onBack = onBack,
            backTag = "kl-wa-link-back",
        )

        PrivacyNoticeBanner(BridgesCopy.WHATSAPP_PRIVACY_NOTE)

        // Tor toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(KeylineColors.Surface)
                .clickable { onTorChange(!state.whatsappUseTorProxy) }
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("kl-wa-tor-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(BridgesCopy.TOR_TOGGLE_TITLE, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(BridgesCopy.WHATSAPP_TOR_SUB, color = KeylineColors.Muted, fontSize = 12.sp)
            }
            Switch(
                checked = state.whatsappUseTorProxy,
                onCheckedChange = onTorChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = KeylineColors.AccentInk,
                    checkedTrackColor = KeylineColors.Accent,
                ),
                modifier = Modifier.testTag("kl-wa-tor-switch"),
            )
        }

        if (!isLinked) {
            // Mode selector: QR code vs Phone pairing code
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModePill(
                    label = BridgesCopy.WHATSAPP_QR_TAB,
                    selected = state.whatsappPairingMode == WhatsAppPairingMode.QR,
                    tag = "kl-wa-tab-qr",
                    modifier = Modifier.weight(1f),
                    onClick = { onModeChange(WhatsAppPairingMode.QR) },
                )
                ModePill(
                    label = BridgesCopy.WHATSAPP_CODE_TAB,
                    selected = state.whatsappPairingMode == WhatsAppPairingMode.PHONE_CODE,
                    tag = "kl-wa-tab-code",
                    modifier = Modifier.weight(1f),
                    onClick = { onModeChange(WhatsAppPairingMode.PHONE_CODE) },
                )
            }

            if (state.whatsappPairingMode == WhatsAppPairingMode.QR) {
                Text(BridgesCopy.WHATSAPP_QR_HELP, color = KeylineColors.Muted, fontSize = 13.sp)
                state.whatsappQrData?.let { qr ->
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("kl-wa-qr-box"),
                        contentAlignment = Alignment.Center,
                    ) {
                        QrCode(text = qr, label = "WhatsApp pairing QR code", size = 210.dp)
                    }
                }
                Button(
                    onClick = onStartQr,
                    enabled = !state.isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KeylineColors.Accent,
                        contentColor = KeylineColors.AccentInk,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-wa-get-qr-btn"),
                ) {
                    if (state.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = KeylineColors.AccentInk, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (state.whatsappQrData != null) "Refresh QR code" else BridgesCopy.WHATSAPP_GET_QR,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                }
            } else {
                BridgeConnectHelp(BridgeKind.WHATSAPP)
                OutlinedTextField(
                    value = state.whatsappPhoneInput,
                    onValueChange = onPhoneChange,
                    label = { Text(BridgesCopy.WHATSAPP_PHONE_LABEL) },
                    placeholder = { Text(BridgesCopy.WHATSAPP_PHONE_HINT, color = KeylineColors.Dim) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = KeylineColors.Accent,
                        unfocusedBorderColor = KeylineColors.Outline,
                        focusedContainerColor = KeylineColors.Surface,
                        unfocusedContainerColor = KeylineColors.Surface,
                        focusedTextColor = KeylineColors.Text,
                        unfocusedTextColor = KeylineColors.Text,
                        focusedLabelColor = KeylineColors.Accent,
                        unfocusedLabelColor = KeylineColors.Muted,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("kl-wa-phone-input"),
                )
                state.whatsappPairingCode?.let { code ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(KeylineColors.Surface)
                            .border(1.dp, KeylineColors.Accent, RoundedCornerShape(14.dp))
                            .padding(vertical = 16.dp)
                            .testTag("kl-wa-pairing-code"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            code,
                            color = KeylineColors.Accent,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 3.sp,
                        )
                    }
                }
                Button(
                    onClick = onRequestCode,
                    enabled = !state.isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KeylineColors.Accent,
                        contentColor = KeylineColors.AccentInk,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-wa-get-code-btn"),
                ) {
                    if (state.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = KeylineColors.AccentInk, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(BridgesCopy.WHATSAPP_GET_CODE, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        } else {
            // Linked account controls
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(KeylineColors.Surface)
                    .padding(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (state.isWhatsAppConnected) "Connected" else "Linked (offline)",
                        color = if (state.isWhatsAppConnected) KeylineColors.Accent else KeylineColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Keep WhatsApp open on your phone at least every 14 days.",
                        color = KeylineColors.Muted,
                        fontSize = 12.sp,
                    )
                }
            }

            Button(
                onClick = onOpenChats,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KeylineColors.Accent,
                    contentColor = KeylineColors.AccentInk,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-wa-open-chats-btn"),
            ) {
                Text(BridgesCopy.WHATSAPP_OPEN_CHATS, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }

            OutlinedButton(
                onClick = onReconnect,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Text),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-wa-reconnect-btn"),
            ) {
                Text(BridgesCopy.WHATSAPP_RECONNECT, fontWeight = FontWeight.Medium)
            }

            OutlinedButton(
                onClick = onUnlink,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Red),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-wa-unlink-btn"),
            ) {
                Text(BridgesCopy.WHATSAPP_UNLINK, fontWeight = FontWeight.Medium)
            }
        }

        state.statusMessage?.let { msg ->
            Text(msg, color = KeylineColors.Accent, fontSize = 13.sp, modifier = Modifier.testTag("kl-wa-status"))
        }

        state.errorMessage?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-wa-error"))
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (selected) KeylineColors.Accent else KeylineColors.Surface
    val fg = if (selected) KeylineColors.AccentInk else KeylineColors.Muted
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, if (selected) KeylineColors.Accent else KeylineColors.Outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun BridgeCard(
    kind: BridgeKind,
    title: String,
    subtitle: String,
    badgeText: String,
    badgeColor: Color,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val bg = if (enabled) KeylineColors.Surface else KeylineColors.Surface.copy(alpha = 0.6f)
    val borderColor = if (enabled) KeylineColors.Outline else KeylineColors.Outline.copy(alpha = 0.4f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .let { if (enabled) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BridgeLogo(kind)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    color = if (enabled) KeylineColors.Text else KeylineColors.Muted,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                BridgePill(text = badgeText, color = badgeColor)
            }
            Text(subtitle, color = KeylineColors.Muted, fontSize = 13.sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun BridgePill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun BlueBubblesSetupScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onUrlChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTorChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-bridges-bb-setup"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsBackTitle(BridgesCopy.SETUP_TITLE, onBack = onBack, backTag = "kl-bb-setup-back")

        PrivacyNoticeBanner(BridgesCopy.IMESSAGE_SETUP_NOTE)

        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = KeylineColors.Accent,
            unfocusedBorderColor = KeylineColors.Outline,
            focusedContainerColor = KeylineColors.Surface,
            unfocusedContainerColor = KeylineColors.Surface,
            focusedTextColor = KeylineColors.Text,
            unfocusedTextColor = KeylineColors.Text,
            focusedLabelColor = KeylineColors.Accent,
            unfocusedLabelColor = KeylineColors.Muted,
        )

        BridgeConnectHelp(BridgeKind.IMESSAGE_BLUEBUBBLES)

        OutlinedTextField(
            value = state.serverUrlInput,
            onValueChange = onUrlChange,
            label = { Text(BridgesCopy.FIELD_URL) },
            placeholder = { Text(BridgesCopy.FIELD_URL_HINT, color = KeylineColors.Dim) },
            singleLine = true,
            colors = fieldColors,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("kl-bb-url-input"),
        )

        OutlinedTextField(
            value = state.passwordInput,
            onValueChange = onPasswordChange,
            label = { Text(BridgesCopy.FIELD_PASSWORD) },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Hide" else "Show", color = KeylineColors.Muted, fontSize = 12.sp)
                }
            },
            colors = fieldColors,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("kl-bb-password-input"),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(KeylineColors.Surface)
                .clickable { onTorChange(!state.useTorProxy) }
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("kl-bb-tor-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(BridgesCopy.TOR_TOGGLE_TITLE, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(BridgesCopy.TOR_TOGGLE_SUB, color = KeylineColors.Muted, fontSize = 12.sp)
            }
            Switch(
                checked = state.useTorProxy,
                onCheckedChange = onTorChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = KeylineColors.AccentInk,
                    checkedTrackColor = KeylineColors.Accent,
                ),
                modifier = Modifier.testTag("kl-bb-tor-switch"),
            )
        }

        state.statusMessage?.let { msg ->
            Text(
                msg,
                color = KeylineColors.Accent,
                fontSize = 13.sp,
                modifier = Modifier.testTag("kl-bb-status"),
            )
        }

        state.errorMessage?.let { err ->
            Text(
                err,
                color = KeylineColors.Red,
                fontSize = 13.sp,
                modifier = Modifier.testTag("kl-bb-error"),
            )
        }

        Button(
            onClick = onConnect,
            enabled = !state.isBusy,
            colors = ButtonDefaults.buttonColors(
                containerColor = KeylineColors.Accent,
                contentColor = KeylineColors.AccentInk,
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-bb-connect-btn"),
        ) {
            if (state.isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = KeylineColors.AccentInk,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(BridgesCopy.CONNECT_BUTTON, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }

        if (state.account != null) {
            OutlinedButton(
                onClick = onDisconnect,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = KeylineColors.Red),
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-bb-disconnect-btn"),
            ) {
                Text(BridgesCopy.DISCONNECT_BUTTON, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun BridgedChatsScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    val title = when (state.activeKind) {
        BridgeKind.WHATSAPP -> BridgesCopy.WHATSAPP_CHATS_TITLE
        BridgeKind.SIGNAL -> BridgesCopy.SIGNAL_CHATS_TITLE
        else -> BridgesCopy.CHATS_TITLE
    }
    val privacy = when (state.activeKind) {
        BridgeKind.WHATSAPP -> BridgesCopy.WHATSAPP_PRIVACY_NOTE
        BridgeKind.SIGNAL -> BridgesCopy.SIGNAL_PRIVACY_NOTE
        else -> BridgesCopy.IMESSAGE_PRIVACY_NOTE
    }
    val emptyText = when (state.activeKind) {
        BridgeKind.WHATSAPP -> BridgesCopy.WHATSAPP_NO_CHATS
        BridgeKind.SIGNAL -> BridgesCopy.SIGNAL_NO_CHATS
        else -> BridgesCopy.NO_CHATS
    }
    val chats = state.visibleChats

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-bridges-chats"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("kl-bridges-chats-back")) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = KeylineColors.Text)
            }
            Text(
                title,
                color = KeylineColors.Text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRefresh, modifier = Modifier.testTag("kl-bridges-chats-refresh")) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = KeylineColors.Muted)
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("kl-bridges-chats-settings")) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = KeylineColors.Muted)
            }
        }

        PrivacyNoticeBanner(privacy)

        state.errorMessage?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-bridges-chats-error"))
        }

        if (chats.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(emptyText, color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-bridges-chats-empty"))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chats, key = { it.id }) { chat ->
                    BridgedChatRow(chat = chat, onClick = { onOpenChat(chat.id) })
                }
            }
        }
    }
}

private fun badgeColorFor(kind: BridgeKind): Color = when (kind) {
    BridgeKind.WHATSAPP, BridgeKind.MESHCORE -> KeylineColors.Accent
    else -> KeylineColors.Blue
}

@Composable
private fun BridgedChatRow(chat: BridgeChat, onClick: () -> Unit) {
    val accent = badgeColorFor(chat.kind)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KeylineColors.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("kl-bridge-chat-${chat.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                chat.title.firstOrNull()?.uppercase() ?: "?",
                color = accent,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    chat.title,
                    color = KeylineColors.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                BridgePill(text = chat.kind.badgeLabel, color = accent)
                if (chat.isGroup) {
                    BridgePill(text = "Group", color = KeylineColors.Muted)
                }
            }
            if (chat.lastMessagePreview.isNotBlank()) {
                Text(
                    chat.lastMessagePreview,
                    color = KeylineColors.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun BridgedConversationScreen(
    state: BridgesUiState,
    onBack: () -> Unit,
    onComposerChange: (String) -> Unit,
    onSend: () -> Unit,
    onPickImage: (() -> Unit)? = null,
    onPickVoice: (() -> Unit)? = null,
    loadMediaBytes: ((accountId: String, mediaId: String) -> ByteArray?)? = null,
    onInvite: (() -> Unit)? = null,
) {
    val chat = state.activeChat
    val messages = state.activeMessages
    val kind = chat?.kind ?: state.activeKind
    val accent = badgeColorFor(kind)
    val hint = when (kind) {
        BridgeKind.WHATSAPP -> BridgesCopy.WHATSAPP_COMPOSER_HINT
        BridgeKind.SIGNAL -> BridgesCopy.SIGNAL_COMPOSER_HINT
        else -> BridgesCopy.COMPOSER_HINT
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("kl-bridges-conversation"),
    ) {
        // Header: no call buttons (WhatsApp whatsmeow has no calls)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("kl-bridges-conv-back")) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = KeylineColors.Text)
            }
            Text(
                chat?.title ?: kind.displayName,
                color = KeylineColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BridgePill(text = kind.badgeLabel, color = accent, modifier = Modifier.testTag("kl-bridges-conv-badge"))
        }

        Spacer(Modifier.height(6.dp))
        PrivacyNoticeBanner(kind.privacyNote)
        Spacer(Modifier.height(8.dp))

        state.errorMessage?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages, key = { it.id }) { msg ->
                BridgedMessageBubble(
                    message = msg,
                    showSender = (chat?.isGroup == true) && !msg.isFromMe,
                    accent = accent,
                    loadMediaBytes = loadMediaBytes,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // 2.2.42: puts an invite with the user's permanent KeyLine link into the box. Never sends.
        if (onInvite != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = onInvite,
                    enabled = !state.inviteMaking && !state.isSending,
                    modifier = Modifier.testTag("kl-bridges-invite-btn"),
                ) {
                    Text(KeylineBridgeInvite.BUTTON, color = accent, fontSize = 14.sp)
                }
                if (state.inviteMaking) {
                    Text(KeylineBridgeInvite.MAKING, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-bridges-invite-making"))
                }
            }
            if (state.inviteMadeNote) {
                Text(KeylineBridgeInvite.MADE_NOTE, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-bridges-invite-made"))
            }
            if (state.inviteAutoAcceptNote) {
                Text(KeylineBridgeInvite.AUTO_ACCEPT_NOTE, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-bridges-invite-autoaccept"))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onPickImage != null) {
                IconButton(
                    onClick = onPickImage,
                    enabled = !state.isSending,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(KeylineColors.Surface)
                        .testTag("kl-bridges-attach-image"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Attach picture", tint = KeylineColors.Muted)
                }
            }
            if (onPickVoice != null) {
                IconButton(
                    onClick = onPickVoice,
                    enabled = !state.isSending,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(KeylineColors.Surface)
                        .testTag("kl-bridges-attach-voice"),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Send voice message", tint = KeylineColors.Muted)
                }
            }
            OutlinedTextField(
                value = state.composerText,
                onValueChange = onComposerChange,
                placeholder = { Text(hint, color = KeylineColors.Dim) },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = KeylineColors.Outline,
                    focusedContainerColor = KeylineColors.Surface,
                    unfocusedContainerColor = KeylineColors.Surface,
                    focusedTextColor = KeylineColors.Text,
                    unfocusedTextColor = KeylineColors.Text,
                ),
                modifier = Modifier.weight(1f).testTag("kl-bridges-composer"),
            )
            IconButton(
                onClick = onSend,
                enabled = state.composerText.isNotBlank() && !state.isSending,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (state.composerText.isNotBlank()) accent else KeylineColors.SurfaceHigh)
                    .testTag("kl-bridges-send-btn"),
            ) {
                Icon(
                    Icons.Default.Send,
                    contentDescription = "Send",
                    tint = if (state.composerText.isNotBlank()) KeylineColors.Obsidian else KeylineColors.Muted,
                )
            }
        }
    }
}

@Composable
private fun BridgedMessageBubble(
    message: BridgeMessage,
    showSender: Boolean,
    accent: Color,
    loadMediaBytes: ((accountId: String, mediaId: String) -> ByteArray?)?,
) {
    val align = if (message.isFromMe) Alignment.End else Alignment.Start
    val bg = if (message.isFromMe) accent else KeylineColors.Surface
    val fg = if (message.isFromMe) KeylineColors.Obsidian else KeylineColors.Text
    val subFg = if (message.isFromMe) KeylineColors.Obsidian.copy(alpha = 0.72f) else KeylineColors.Muted

    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        if (showSender && message.senderLabel.isNotBlank()) {
            Text(
                message.senderLabel,
                color = KeylineColors.Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (message.mediaKind == BridgeMediaKind.IMAGE) {
                    val bmp = remember(message.accountId, message.mediaId) {
                        val id = message.mediaId ?: return@remember null
                        val bytes = loadMediaBytes?.invoke(message.accountId, id) ?: return@remember null
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Picture",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        )
                    } else {
                        Text("Picture", color = subFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else if (message.mediaKind == BridgeMediaKind.VOICE) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "Voice message",
                            tint = fg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(message.body, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }

                if (message.mediaKind != BridgeMediaKind.VOICE && message.body.isNotBlank()) {
                    Text(message.body, color = fg, fontSize = 15.sp)
                }

                if (message.isFromMe) {
                    val statusGlyph = when (message.status) {
                        MessageDeliveryStatus.SENDING -> "..."
                        MessageDeliveryStatus.SENT -> "✓"
                        MessageDeliveryStatus.DELIVERED -> "✓✓"
                        MessageDeliveryStatus.READ -> "✓✓ Read"
                        MessageDeliveryStatus.FAILED -> "Failed"
                    }
                    Text(
                        statusGlyph,
                        color = if (message.status == MessageDeliveryStatus.FAILED) KeylineColors.Red else subFg,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacyNoticeBanner(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KeylineColors.SurfaceHigh)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag("kl-bridges-privacy-note"),
    ) {
        Text(text, color = KeylineColors.Muted, fontSize = 12.sp)
    }
}


/** Manual paste fields and steps, shown under "Paste manually instead". */
@Composable
private fun ExtraBridgeManualFields(
    kind: BridgeKind,
    extra: ExtraBridgeState,
    onEndpointChange: (String) -> Unit,
    onSecretChange: (String) -> Unit,
    onSecondaryChange: (String) -> Unit,
) {
    when (kind) {
    BridgeKind.MESSENGER, BridgeKind.INSTAGRAM -> {
        BridgeConnectHelp(kind)
        OutlinedTextField(
            value = extra.secretInput,
            onValueChange = onSecretChange,
            label = { Text("Session cookies JSON") },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().testTag("kl-${kind.id}-cookies-input"),
        )
    }
    BridgeKind.SLACK -> {
        BridgeConnectHelp(BridgeKind.SLACK)
        OutlinedTextField(
            value = extra.secretInput,
            onValueChange = onSecretChange,
            label = { Text("Token") },
            placeholder = { Text("xoxp-... or xoxc-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kl-slack-token-input"),
        )
        OutlinedTextField(
            value = extra.secondaryInput,
            onValueChange = onSecondaryChange,
            label = { Text("Cookie d (optional)") },
            placeholder = { Text("xoxd-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kl-slack-cookie-input"),
        )
    }
    BridgeKind.X -> {
        BridgeConnectHelp(BridgeKind.X)
        OutlinedTextField(
            value = extra.secretInput,
            onValueChange = onSecretChange,
            label = { Text("Session cookies") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag("kl-x-cookies-input"),
        )
    }
    BridgeKind.DISCORD -> {
        BridgeConnectHelp(BridgeKind.DISCORD)
        OutlinedTextField(
            value = extra.secretInput,
            onValueChange = onSecretChange,
            label = { Text("Token") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("kl-discord-token-input"),
        )
    }
    BridgeKind.LINKEDIN -> {
        BridgeConnectHelp(BridgeKind.LINKEDIN)
        OutlinedTextField(
            value = extra.secretInput,
            onValueChange = onSecretChange,
            label = { Text("Session cookies") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag("kl-linkedin-cookies-input"),
        )
    }
        else -> Unit
    }
}

@Composable
fun ExtraBridgeSetupScreen(
    kind: BridgeKind,
    extra: ExtraBridgeState,
    state: BridgesUiState,
    onBack: () -> Unit,
    onEndpointChange: (String) -> Unit,
    onSecretChange: (String) -> Unit,
    onSecondaryChange: (String) -> Unit,
    onTorChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onSubmitTelegramCode: (String) -> Unit = {},
    onSubmitTelegramPassword: (String) -> Unit = {},
    onOpenChats: () -> Unit = {},
    onUnlink: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("kl-bridge-setup-${kind.id}"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsBackTitle(kind.displayName, onBack = onBack, backTag = "kl-bridge-setup-back")
        PrivacyNoticeBanner(kind.privacyNote)

        if (bridgeSupportsPhoneSignIn(kind)) {
            // In-app sign-in connects directly and stays available when extra.useTorProxy is on.
            BridgePhoneSignIn(
                kind = kind,
                busy = state.isBusy,
                onSignedIn = { r ->
                    onSecretChange(r.secret)
                    if (kind == BridgeKind.SLACK) onSecondaryChange(r.secondary)
                    onConnect()
                },
            ) {
                ExtraBridgeManualFields(kind, extra, onEndpointChange, onSecretChange, onSecondaryChange)
                Button(
                    onClick = onConnect,
                    enabled = !state.isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-${kind.id}-connect-btn"),
                ) { Text(if (state.isBusy) "Connecting..." else "Connect", fontWeight = FontWeight.SemiBold) }
            }
        } else {
        when (kind) {
            BridgeKind.TELEGRAM -> {
                Text("Sign in with QR code or phone.", color = KeylineColors.Muted, fontSize = 14.sp)
                extra.qrData?.let { qr ->
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("kl-tg-qr-box"), contentAlignment = Alignment.Center) {
                        QrCode(text = qr, label = "Telegram QR code", size = 210.dp)
                    }
                }
                OutlinedTextField(
                    value = extra.endpointInput,
                    onValueChange = onEndpointChange,
                    label = { Text("Phone (optional for QR)") },
                    placeholder = { Text("+1 555 0100") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("kl-tg-phone-input"),
                )
                if (extra.account != null) {
                    OutlinedTextField(
                        value = extra.secretInput,
                        onValueChange = onSecretChange,
                        label = { Text("Login code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("kl-tg-code-input"),
                    )
                    Button(
                        onClick = { onSubmitTelegramCode(extra.secretInput) },
                        enabled = extra.secretInput.isNotBlank() && !state.isBusy,
                        modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-tg-code-btn"),
                    ) { Text("Verify code") }
                    OutlinedTextField(
                        value = extra.secondaryInput,
                        onValueChange = onSecondaryChange,
                        label = { Text("Two-step password (if set)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("kl-tg-2fa-input"),
                    )
                    Button(
                        onClick = { onSubmitTelegramPassword(extra.secondaryInput) },
                        enabled = extra.secondaryInput.isNotBlank() && !state.isBusy,
                        modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-tg-2fa-btn"),
                    ) { Text("Submit password") }
                }
            }
            BridgeKind.MESSENGER, BridgeKind.INSTAGRAM -> {
                BridgeConnectHelp(kind)
                OutlinedTextField(
                    value = extra.secretInput,
                    onValueChange = onSecretChange,
                    label = { Text("Session cookies JSON") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("kl-${kind.id}-cookies-input"),
                )
            }
            BridgeKind.GOOGLE_MESSAGES -> {
                Text("Open Google Messages > Device pairing and scan this QR code.", color = KeylineColors.Muted, fontSize = 14.sp)
                extra.qrData?.let { qr ->
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("kl-gm-qr-box"), contentAlignment = Alignment.Center) {
                        QrCode(text = qr, label = "Google Messages QR code", size = 210.dp)
                    }
                }
            }
            BridgeKind.SLACK -> {
                BridgeConnectHelp(BridgeKind.SLACK)
                OutlinedTextField(
                    value = extra.secretInput,
                    onValueChange = onSecretChange,
                    label = { Text("Token") },
                    placeholder = { Text("xoxp-... or xoxc-...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("kl-slack-token-input"),
                )
                OutlinedTextField(
                    value = extra.secondaryInput,
                    onValueChange = onSecondaryChange,
                    label = { Text("Cookie d (optional)") },
                    placeholder = { Text("xoxd-...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("kl-slack-cookie-input"),
                )
            }
            BridgeKind.X -> {
                BridgeConnectHelp(BridgeKind.X)
                OutlinedTextField(
                    value = extra.secretInput,
                    onValueChange = onSecretChange,
                    label = { Text("Session cookies") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("kl-x-cookies-input"),
                )
            }
            BridgeKind.DISCORD -> {
                BridgeConnectHelp(BridgeKind.DISCORD)
                OutlinedTextField(
                    value = extra.secretInput,
                    onValueChange = onSecretChange,
                    label = { Text("Token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("kl-discord-token-input"),
                )
            }
            BridgeKind.LINKEDIN -> {
                BridgeConnectHelp(BridgeKind.LINKEDIN)
                OutlinedTextField(
                    value = extra.secretInput,
                    onValueChange = onSecretChange,
                    label = { Text("Session cookies") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("kl-linkedin-cookies-input"),
                )
            }
            BridgeKind.MESHCORE -> {
                BridgeConnectHelp(BridgeKind.MESHCORE)
                OutlinedTextField(
                    value = extra.endpointInput,
                    onValueChange = onEndpointChange,
                    label = { Text("Radio address") },
                    placeholder = { Text("ble:AA:BB:CC:DD:EE:FF, usb:auto, or 127.0.0.1:4403") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("kl-meshcore-endpoint-input"),
                )
            }
            else -> Unit
        }

        }

        if (kind != BridgeKind.MESHCORE) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Route through Tor", color = KeylineColors.Text, fontSize = 14.sp)
                    Text("Optional. Turn on if you don't use a VPN.", color = KeylineColors.Muted, fontSize = 12.sp)
                }
                Switch(
                    checked = extra.useTorProxy,
                    onCheckedChange = onTorChange,
                    modifier = Modifier.testTag("kl-${kind.id}-tor-switch"),
                )
            }
        }

        state.statusMessage?.let { Text(it, color = KeylineColors.Accent, fontSize = 13.sp) }
        state.errorMessage?.let { Text(it, color = KeylineColors.Red, fontSize = 13.sp) }

        if (!bridgeSupportsPhoneSignIn(kind)) Button(
            onClick = onConnect,
            enabled = !state.isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.Obsidian),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("kl-${kind.id}-connect-btn"),
        ) {
            Text(
                when {
                    state.isBusy -> "Connecting..."
                    kind == BridgeKind.GOOGLE_MESSAGES && extra.account == null -> "Get QR code"
                    extra.account != null -> "Reconnect"
                    else -> "Connect"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (extra.account != null) {
            OutlinedButton(
                onClick = onOpenChats,
                modifier = Modifier.fillMaxWidth().height(46.dp).testTag("kl-${kind.id}-chats-btn"),
            ) { Text("Open chats", color = KeylineColors.Text) }
            TextButton(
                onClick = onUnlink,
                modifier = Modifier.fillMaxWidth().testTag("kl-${kind.id}-unlink-btn"),
            ) { Text("Disconnect", color = KeylineColors.Red) }
        }
    }
}
