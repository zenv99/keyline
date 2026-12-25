package pc.android.bridges.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.home.KeylineTheme
import pc.android.home.SettingsBackTitle
import pc.bridge.api.BridgeChat
import pc.bridge.api.BridgeConnectionState
import pc.bridge.api.BridgeKind
import pc.bridge.api.BridgeMessage

/** Short plain-English UI strings for KeyLine Bridges. */
object BridgesCopy {
    const val ROW_TITLE = "Bridges"
    const val ROW_SUB = "iMessage and other apps"
    const val HUB_TITLE = "Bridges"
    const val HUB_SUB = "Chat with other apps from KeyLine."
    const val IMESSAGE_TITLE = "iMessage"
    const val IMESSAGE_PRIVACY_NOTE = "Relayed through your Mac"
    const val IMESSAGE_SETUP_NOTE = "Relayed through your Mac. Not KeyLine E2E."
    const val WHATSAPP_TITLE = "WhatsApp"
    const val WHATSAPP_STATUS = "Coming in 2.2.27"
    const val SIGNAL_TITLE = "Signal"
    const val SIGNAL_STATUS = "Planned"
    const val SETUP_TITLE = "iMessage setup"
    const val FIELD_URL = "Mac server URL"
    const val FIELD_URL_HINT = "https://your-mac.example.com"
    const val FIELD_PASSWORD = "Password"
    const val TOR_TOGGLE_TITLE = "Route through Tor"
    const val TOR_TOGGLE_SUB = "Use KeyLine Tor for remote Mac servers"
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
            when (state.route) {
                BridgesRoute.Hub -> BridgesHubScreen(
                    state = state,
                    onBack = onClose,
                    onOpenImessage = controller::openBlueBubblesCard,
                    onOpenImessageSetup = controller::openBlueBubblesSetup,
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
                BridgesRoute.ChatList -> BridgedChatsScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onOpenSettings = controller::openBlueBubblesSetup,
                    onRefresh = controller::refreshChats,
                    onOpenChat = controller::openChat,
                )
                is BridgesRoute.Conversation -> BridgedConversationScreen(
                    state = state,
                    onBack = { if (!controller.navigateBack()) onClose() },
                    onComposerChange = controller::onComposerChanged,
                    onSend = controller::sendCurrentMessage,
                )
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

        val imessageBadge = when {
            state.isConnected -> "Connected"
            state.account != null -> "Saved"
            else -> "Ready"
        }
        val imessageBadgeColor = if (state.isConnected) KeylineColors.Accent else KeylineColors.Blue

        BridgeCard(
            title = BridgesCopy.IMESSAGE_TITLE,
            subtitle = BridgesCopy.IMESSAGE_PRIVACY_NOTE,
            badgeText = imessageBadge,
            badgeColor = imessageBadgeColor,
            enabled = true,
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

        BridgeCard(
            title = BridgesCopy.WHATSAPP_TITLE,
            subtitle = "Link your phone with a QR code",
            badgeText = BridgesCopy.WHATSAPP_STATUS,
            badgeColor = KeylineColors.Muted,
            enabled = false,
            tag = "kl-bridge-card-whatsapp",
            onClick = {},
        )

        BridgeCard(
            title = BridgesCopy.SIGNAL_TITLE,
            subtitle = "Link as a companion device",
            badgeText = BridgesCopy.SIGNAL_STATUS,
            badgeColor = KeylineColors.Dim,
            enabled = false,
            tag = "kl-bridge-card-signal",
            onClick = {},
        )
    }
}

@Composable
private fun BridgeCard(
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
                BridgesCopy.CHATS_TITLE,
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

        PrivacyNoticeBanner(BridgesCopy.IMESSAGE_PRIVACY_NOTE)

        state.errorMessage?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-bridges-chats-error"))
        }

        if (state.chats.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(BridgesCopy.NO_CHATS, color = KeylineColors.Muted, fontSize = 15.sp, modifier = Modifier.testTag("kl-bridges-chats-empty"))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.chats, key = { it.id }) { chat ->
                    BridgedChatRow(chat = chat, onClick = { onOpenChat(chat.id) })
                }
            }
        }
    }
}

@Composable
private fun BridgedChatRow(chat: BridgeChat, onClick: () -> Unit) {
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
                .background(KeylineColors.Blue.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                chat.title.firstOrNull()?.uppercase() ?: "?",
                color = KeylineColors.Blue,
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
                BridgePill(text = chat.kind.badgeLabel, color = KeylineColors.Blue)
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
) {
    val chat = state.activeChat
    val messages = state.activeMessages
    val kind = chat?.kind ?: BridgeKind.IMESSAGE_BLUEBUBBLES

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("kl-bridges-conversation"),
    ) {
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
            BridgePill(text = kind.badgeLabel, color = KeylineColors.Blue, modifier = Modifier.testTag("kl-bridges-conv-badge"))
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
                BridgedMessageBubble(msg)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.composerText,
                onValueChange = onComposerChange,
                placeholder = { Text(BridgesCopy.COMPOSER_HINT, color = KeylineColors.Dim) },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KeylineColors.Blue,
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
                    .background(if (state.composerText.isNotBlank()) KeylineColors.Blue else KeylineColors.SurfaceHigh)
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
private fun BridgedMessageBubble(message: BridgeMessage) {
    val align = if (message.isFromMe) Alignment.End else Alignment.Start
    val bg = if (message.isFromMe) KeylineColors.Blue else KeylineColors.Surface
    val fg = if (message.isFromMe) KeylineColors.Obsidian else KeylineColors.Text

    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(message.body, color = fg, fontSize = 15.sp)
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
