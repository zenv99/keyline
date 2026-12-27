package pc.android.mesh

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors
import pc.android.IdentityRepository
import pc.android.PrivateNumberActivity
import pc.android.ui.QrCode
import pc.android.ui.QrScannerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Native Meshtastic text chat UI using the existing KeyLine theme.
 *
 * Privacy rules:
 * - Nothing scans, connects, or asks for Bluetooth permission until the user taps Find radio or Reconnect.
 * - Regular mesh chats are clearly labeled less private (with an extra public-channel warning).
 * - One-to-one KeyLine extra encryption is labeled private ONLY when active with a verified, unchanged key,
 *   and always notes that radio observers can still see which radios transmit.
 * - If extra encryption fails, KeyLine holds the message instead of sending a regular mesh message.
 */
@Composable
fun MeshChatScreen(
    controller: MeshChatController,
    onBack: () -> Unit,
    onRequestBluetoothAccess: (onGranted: () -> Unit) -> Unit = { it() },
    startConversationId: String? = null,
) {
    androidx.compose.runtime.LaunchedEffect(startConversationId) {
        if (!startConversationId.isNullOrBlank()) controller.openConversation(startConversationId)
    }
    val state by controller.state.collectAsState()
    var showRadioPicker by rememberSaveable { mutableStateOf(false) }
    var showNodePicker by rememberSaveable { mutableStateOf(false) }
    var showMyKey by rememberSaveable { mutableStateOf(false) }
    var showPeerKeyForConv by rememberSaveable { mutableStateOf<String?>(null) }
    val draftsByConv = remember { mutableStateMapOf<String, String>() }

    val active = state.activeConversation
    val peerKeyConv = showPeerKeyForConv?.let { id -> state.conversations.firstOrNull { it.id == id } }

    Box(
        Modifier
            .fillMaxSize()
            .background(KeylineColors.Obsidian)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("kl-mesh-safe-root"),
    ) {
    when {
        showMyKey -> MeshMyKeyView(
            keyCard = state.myKeyCard,
            onClose = { showMyKey = false },
        )
        peerKeyConv != null && peerKeyConv.peerNodeNum != null -> MeshPeerKeyView(
            conversation = peerKeyConv,
            onImportKey = { keyText -> controller.importPeerKey(peerKeyConv.peerNodeNum, keyText) },
            onAcceptChangedKey = { controller.acceptChangedPeerKey(peerKeyConv.peerNodeNum) },
            onToggleExtraEncryption = { enabled -> controller.setExtraEncryption(peerKeyConv.id, enabled) },
            onClose = { showPeerKeyForConv = null },
        )
        showRadioPicker -> MeshRadioPickerView(
            state = state,
            onStartScan = { onRequestBluetoothAccess { controller.startScan() } },
            onStopScan = { controller.stopScan() },
            onConnect = { radio ->
                onRequestBluetoothAccess {
                    controller.connectRadio(radio.name, radio.address)
                    showRadioPicker = false
                }
            },
            onClose = {
                controller.stopScan()
                showRadioPicker = false
            },
        )
        showNodePicker -> MeshNodePickerView(
            nodes = state.nodes.filter { it.nodeNum != state.myNodeNum && !it.isUnmessagable },
            onPick = { node ->
                controller.openOrCreateDirectChat(node.nodeNum)
                showNodePicker = false
            },
            onClose = { showNodePicker = false },
        )
        active != null -> MeshConversationView(
            conversation = active,
            connection = state.connection,
            draft = draftsByConv[active.id] ?: "",
            onDraftChange = { draftsByConv[active.id] = it },
            onBack = { controller.closeConversation() },
            onOpenPeerKey = { showPeerKeyForConv = active.id },
            onSend = { text -> controller.sendMessage(active.id, text) },
            onRetry = { msgId -> controller.retryMessage(active.id, msgId) },
        )
        else -> MeshChatListView(
            state = state,
            onBack = onBack,
            onShowMyKey = { showMyKey = true },
            onFindRadio = { showRadioPicker = true },
            onReconnect = { onRequestBluetoothAccess { controller.reconnectSaved() } },
            onDisconnect = { controller.disconnect() },
            onOpenConversation = { controller.openConversation(it) },
            onNewDirectChat = { showNodePicker = true },
            onDismissError = { controller.dismissError() },
            onRetryStore = { controller.retryOpenStore() },
            onResetStore = { controller.resetUnreadableStore(true) },
        )
    }
    }
}

@Composable
private fun MeshChatListView(
    state: MeshChatUiState,
    onBack: () -> Unit,
    onShowMyKey: () -> Unit,
    onFindRadio: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onNewDirectChat: () -> Unit,
    onDismissError: () -> Unit,
    onRetryStore: () -> Unit = {},
    onResetStore: () -> Unit = {},
) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-mesh-chat")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("kl-mesh-chat-back")) {
                Text("Back", color = KeylineColors.Accent, fontSize = 14.sp)
            }
            Spacer(Modifier.width(4.dp))
            Text("Mesh chat", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onShowMyKey, modifier = Modifier.testTag("kl-mesh-my-key")) {
                Text("My key", color = KeylineColors.Accent, fontSize = 13.sp)
            }
            if (state.totalUnreadCount > 0) {
                UnreadBadge(state.totalUnreadCount, tag = "kl-mesh-total-unread")
            }
        }


        if (state.storeUnreadable) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface)
                    .border(1.dp, KeylineColors.Red, RoundedCornerShape(12.dp))
                    .padding(12.dp).testTag("kl-mesh-store-locked"),
            ) {
                Text("Mesh data can't be opened. Sending is paused.", color = KeylineColors.Red, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                if (!confirmReset) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MeshPillButton("Try again", "kl-mesh-store-retry", primary = true, onClick = onRetryStore, modifier = Modifier.weight(1f))
                        MeshPillButton("Reset", "kl-mesh-store-reset", primary = false, onClick = { confirmReset = true }, modifier = Modifier.weight(1f))
                    }
                } else {
                    Text("Reset mesh data? Saved mesh keys will be deleted.", color = KeylineColors.Text, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MeshPillButton("Cancel", "kl-mesh-store-reset-cancel", primary = false, onClick = { confirmReset = false }, modifier = Modifier.weight(1f))
                        MeshPillButton("Reset", "kl-mesh-store-reset-confirm", primary = true, onClick = { confirmReset = false; onResetStore() }, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Amber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("kl-mesh-privacy-banner"),
        ) {
            Text(MeshChatCopy.LESS_PRIVATE_WARNING, color = KeylineColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
                .padding(12.dp).testTag("kl-mesh-conn-card"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dotColor = when (state.connection) {
                    is MeshConnectionState.Connected -> KeylineColors.Accent
                    is MeshConnectionState.Scanning, is MeshConnectionState.Connecting, is MeshConnectionState.Syncing -> KeylineColors.Amber
                    is MeshConnectionState.Error -> KeylineColors.Red
                    MeshConnectionState.Disconnected -> KeylineColors.Dim
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(8.dp))
                Text(
                    state.connection.shortLabel,
                    color = KeylineColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag("kl-mesh-conn-label"),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.connection.isConnected || state.connection.isBusy) {
                    MeshPillButton("Disconnect", "kl-mesh-disconnect", primary = false, onClick = onDisconnect, modifier = Modifier.weight(1f))
                } else {
                    MeshPillButton("Find radio", "kl-mesh-find-radio", primary = true, onClick = onFindRadio, modifier = Modifier.weight(1f))
                    if (state.savedRadio != null) {
                        MeshPillButton("Reconnect", "kl-mesh-reconnect", primary = false, onClick = onReconnect, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        state.errorBanner?.let { err ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp)).background(KeylineColors.SurfaceHigh)
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("kl-mesh-error"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(err, color = KeylineColors.Red, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissError) { Text("OK", color = KeylineColors.Accent, fontSize = 12.sp) }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Chats", color = KeylineColors.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            val messagableNodes = state.nodes.count { it.nodeNum != state.myNodeNum && !it.isUnmessagable }
            if (messagableNodes > 0) {
                Text(
                    "New direct chat ($messagableNodes)",
                    color = KeylineColors.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onNewDirectChat).padding(4.dp).testTag("kl-mesh-new-dm"),
                )
            }
        }

        if (state.conversations.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp).testTag("kl-mesh-empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No mesh chats yet", color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Tap Find radio to connect your Meshtastic radio over Bluetooth.", color = KeylineColors.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text(MeshChatCopy.NO_RADIO_SETTINGS_NOTE, color = KeylineColors.Dim, fontSize = 12.sp)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().testTag("kl-mesh-chat-list"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.conversations, key = { it.id }) { conv ->
                    MeshConversationRow(conv, onClick = { onOpenConversation(conv.id) })
                }
            }
        }
    }
}

@Composable
private fun MeshConversationRow(conv: MeshConversation, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KeylineColors.Surface)
            .border(1.dp, KeylineColors.Outline, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(12.dp).testTag("kl-mesh-row-${conv.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                when {
                    conv.isActivelyKeylineEncrypted -> "KL"
                    conv.isChannel -> "#"
                    else -> "DM"
                },
                color = when {
                    conv.peerKeyChanged -> KeylineColors.Red
                    conv.isActivelyKeylineEncrypted -> KeylineColors.Accent
                    conv.isDefaultPublic -> KeylineColors.Amber
                    else -> KeylineColors.Accent
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(conv.title, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                val (badgeLabel, badgeColor) = when {
                    conv.peerKeyChanged -> "Key changed" to KeylineColors.Red
                    conv.isActivelyKeylineEncrypted -> MeshChatCopy.EXTRA_ENCRYPTED_BADGE to KeylineColors.Accent
                    conv.isDefaultPublic -> "Public" to KeylineColors.Amber
                    else -> MeshChatCopy.PLATFORM_LABEL to KeylineColors.Dim
                }
                Text(badgeLabel, color = badgeColor, fontSize = 11.sp)
            }
            Text(
                conv.messages.lastOrNull()?.takeIf { it.notKeylineEncrypted }?.let { "Not KeyLine encrypted: ${it.body}" }
                    ?: conv.lastMessagePreview.ifBlank { if (conv.isChannel) "Channel chat" else "Direct chat" },
                color = KeylineColors.Muted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (conv.unreadCount > 0) {
            Spacer(Modifier.width(8.dp))
            UnreadBadge(conv.unreadCount, tag = "kl-mesh-unread-${conv.id}")
        }
    }
}

@Composable
private fun MeshConversationView(
    conversation: MeshConversation,
    connection: MeshConnectionState,
    draft: String,
    onDraftChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenPeerKey: () -> Unit,
    onSend: (String) -> MeshChatController.SendResult,
    onRetry: (String) -> MeshChatController.SendResult,
) {
    var sendError by remember(conversation.id) { mutableStateOf<String?>(null) }
    val maxBytes = if (!conversation.isChannel && conversation.extraEncryptionEnabled) {
        KeylineMeshE2e.MAX_E2E_PLAINTEXT_BYTES
    } else {
        MeshtasticProtocol.MAX_TEXT_PAYLOAD_BYTES
    }
    val byteCount = remember(draft) { MeshtasticProtocol.utf8ByteLength(draft.trim()) }
    val overLimit = byteCount > maxBytes

    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-mesh-thread")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.testTag("kl-mesh-thread-back")) {
                Text("Back", color = KeylineColors.Accent, fontSize = 14.sp)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(conversation.title, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("kl-mesh-thread-title"))
                val subtitle = when {
                    conversation.isActivelyKeylineEncrypted && conversation.boundContactVerified ->
                        "${MeshChatCopy.EXTRA_ENCRYPTED_BADGE} · Verified"
                    conversation.isActivelyKeylineEncrypted -> MeshChatCopy.EXTRA_ENCRYPTED_BADGE
                    conversation.isChannel -> MeshChatCopy.LESS_PRIVATE_WARNING
                    else -> MeshChatCopy.DIRECT_CHAT_NOTE
                }
                Text(
                    subtitle,
                    color = if (conversation.isActivelyKeylineEncrypted) KeylineColors.Accent else KeylineColors.Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("kl-mesh-thread-status"),
                )
            }
            if (!conversation.isChannel) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onOpenPeerKey, modifier = Modifier.testTag("kl-mesh-peer-key-btn")) {
                    Text(
                        if (conversation.peerHasE2eKey) "Key" else "Add key",
                        color = if (conversation.peerKeyChanged) KeylineColors.Red else KeylineColors.Accent,
                        fontSize = 13.sp,
                    )
                }
            }
        }

        when {
            conversation.peerKeyChanged -> {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Red, RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenPeerKey)
                        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("kl-mesh-key-changed-warning"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(MeshChatCopy.KEY_CHANGED_WARNING, color = KeylineColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text("Verify", color = KeylineColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            conversation.isActivelyKeylineEncrypted -> {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Accent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("kl-mesh-e2e-banner"),
                ) {
                    Text(MeshChatCopy.EXTRA_ENCRYPTED_NOTE, color = KeylineColors.Accent, fontSize = 12.sp)
                }
            }
            conversation.isChannel && conversation.isDefaultPublic -> {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Amber, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("kl-mesh-public-warning"),
                ) {
                    Text(MeshChatCopy.PUBLIC_CHANNEL_WARNING, color = KeylineColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        if (!connection.isConnected) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp)).background(KeylineColors.SurfaceHigh)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Radio not connected. Connect to send.", color = KeylineColors.Muted, fontSize = 12.sp)
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("kl-mesh-messages"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(conversation.messages, key = { it.id }) { msg ->
                MeshMessageBubble(msg, onRetry = { onRetry(msg.id) })
            }
        }

        sendError?.let { err ->
            Text(err, color = KeylineColors.Red, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp).testTag("kl-mesh-send-error"))
        }

        Column(Modifier.fillMaxWidth().background(KeylineColors.Surface).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(KeylineColors.SurfaceHigh)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            if (conversation.isActivelyKeylineEncrypted) "Encrypted mesh message" else "Message over radio",
                            color = KeylineColors.Dim,
                            fontSize = 15.sp,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { onDraftChange(it); sendError = null },
                        textStyle = TextStyle(color = KeylineColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(KeylineColors.Accent),
                        modifier = Modifier.fillMaxWidth().testTag("kl-mesh-input"),
                    )
                }
                Spacer(Modifier.width(8.dp))
                val canSend = connection.isConnected && draft.isNotBlank() && !overLimit
                Box(
                    Modifier.height(40.dp).clip(CircleShape)
                        .background(if (canSend) KeylineColors.Accent else KeylineColors.SurfaceHigh)
                        .clickable(enabled = canSend) {
                            when (val res = onSend(draft)) {
                                is MeshChatController.SendResult.Queued -> { onDraftChange(""); sendError = null }
                                is MeshChatController.SendResult.Rejected -> { sendError = res.reason }
                                is MeshChatController.SendResult.Blocked -> { sendError = res.reason }
                            }
                        }
                        .padding(horizontal = 16.dp).testTag("kl-mesh-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Send", color = if (canSend) KeylineColors.AccentInk else KeylineColors.Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 6.dp, end = 6.dp), horizontalArrangement = Arrangement.End) {
                Text(
                    "$byteCount/$maxBytes bytes",
                    color = if (overLimit) KeylineColors.Red else KeylineColors.Dim,
                    fontSize = 11.sp,
                    modifier = Modifier.testTag("kl-mesh-byte-count"),
                )
            }
        }
    }
}

@Composable
private fun MeshMyKeyView(keyCard: String, onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-mesh-my-key-sheet"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("My mesh key", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = KeylineColors.Accent) }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Share this QR or code in person or over the internet to turn on extra KeyLine encryption for mesh direct chats.",
            color = KeylineColors.Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(16.dp))
        if (keyCard.isNotBlank()) {
            QrCode(text = keyCard, label = "KeyLine mesh key QR", size = 200.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                keyCard,
                color = KeylineColors.Text,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface).padding(12.dp).testTag("kl-mesh-my-key-text"),
            )
            Spacer(Modifier.height(12.dp))
            MeshPillButton(
                label = if (copied) "Copied" else "Copy key",
                tag = "kl-mesh-copy-key",
                primary = true,
                onClick = {
                    clipboard.setText(AnnotatedString(keyCard))
                    copied = true
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MeshPeerKeyView(
    conversation: MeshConversation,
    onImportKey: (String) -> MeshChatController.KeyImportResult,
    onAcceptChangedKey: () -> Boolean,
    onToggleExtraEncryption: (Boolean) -> Boolean,
    onClose: () -> Unit,
) {
    var pasted by rememberSaveable(conversation.id) { mutableStateOf("") }
    var scanning by rememberSaveable(conversation.id) { mutableStateOf(false) }
    var statusMsg by remember(conversation.id) { mutableStateOf<String?>(null) }

    fun importAndReport(raw: String) {
        when (val r = onImportKey(raw)) {
            is MeshChatController.KeyImportResult.Added -> { pasted = ""; statusMsg = "Key saved. Extra encryption is on." }
            is MeshChatController.KeyImportResult.Unchanged -> { pasted = ""; statusMsg = "Key matches." }
            is MeshChatController.KeyImportResult.KeyChanged -> { pasted = ""; statusMsg = MeshChatCopy.KEY_CHANGED_WARNING }
            is MeshChatController.KeyImportResult.Invalid -> { statusMsg = r.reason }
        }
    }

    Column(
        Modifier.fillMaxSize().background(KeylineColors.Obsidian).verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-mesh-peer-key-sheet"),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Extra encryption", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = KeylineColors.Accent) }
        }
        Spacer(Modifier.height(8.dp))
        Text(MeshChatCopy.EXTRA_ENCRYPTED_NOTE, color = KeylineColors.Muted, fontSize = 12.sp)
        conversation.boundContactName?.let { name ->
            Spacer(Modifier.height(8.dp))
            Text(
                if (conversation.boundContactVerified) "Verified KeyLine contact: $name" else "KeyLine contact: $name (unverified)",
                color = if (conversation.boundContactVerified) KeylineColors.Accent else KeylineColors.Amber,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("kl-mesh-bound-contact"),
            )
        }
        Spacer(Modifier.height(12.dp))

        if (conversation.peerKeyChanged) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
                    .border(1.dp, KeylineColors.Red, RoundedCornerShape(14.dp)).padding(12.dp),
            ) {
                Text(MeshChatCopy.KEY_CHANGED_WARNING, color = KeylineColors.Red, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                MeshPillButton("Accept new key", "kl-mesh-accept-key", primary = true, onClick = {
                    if (onAcceptChangedKey()) statusMsg = "New key accepted."
                }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
        }

        if (conversation.peerHasE2eKey) {
            MeshPillButton(
                label = if (conversation.extraEncryptionEnabled) "Turn extra encryption off" else "Turn extra encryption on",
                tag = "kl-mesh-toggle-e2e",
                primary = !conversation.extraEncryptionEnabled,
                onClick = { onToggleExtraEncryption(!conversation.extraEncryptionEnabled) },
                modifier = Modifier.fillMaxWidth(),
            )
            conversation.safetyCode?.let { code ->
                Spacer(Modifier.height(12.dp))
                Text("Safety code", color = KeylineColors.Dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    code,
                    color = KeylineColors.Text,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.Surface).padding(12.dp).testTag("kl-mesh-safety-code"),
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        if (scanning) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface).padding(12.dp).testTag("kl-mesh-qr-scanner-box"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Point camera at contact's key QR", color = KeylineColors.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                QrScannerView(onResult = { scanned ->
                    scanning = false
                    importAndReport(scanned)
                })
                Spacer(Modifier.height(10.dp))
                MeshPillButton("Cancel scan", "kl-mesh-scan-cancel", primary = false, onClick = { scanning = false }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
        } else {
            MeshPillButton("Scan QR", "kl-mesh-scan-peer-key", primary = true, onClick = {
                statusMsg = null
                scanning = true
            }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
        }

        Text("Or paste contact's key", color = KeylineColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KeylineColors.SurfaceHigh).padding(12.dp),
        ) {
            if (pasted.isEmpty()) Text("klmesh1:...", color = KeylineColors.Dim, fontSize = 14.sp)
            BasicTextField(
                value = pasted,
                onValueChange = { pasted = it; statusMsg = null },
                textStyle = TextStyle(color = KeylineColors.Text, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(KeylineColors.Accent),
                modifier = Modifier.fillMaxWidth().testTag("kl-mesh-peer-key-input"),
            )
        }
        Spacer(Modifier.height(10.dp))
        MeshPillButton("Save key", "kl-mesh-save-peer-key", primary = false, onClick = {
            importAndReport(pasted)
        }, modifier = Modifier.fillMaxWidth())

        statusMsg?.let { m ->
            Spacer(Modifier.height(10.dp))
            Text(m, color = KeylineColors.Accent, fontSize = 13.sp, modifier = Modifier.testTag("kl-mesh-peer-key-status"))
        }
    }
}

@Composable
private fun MeshMessageBubble(msg: MeshChatMessage, onRetry: () -> Unit) {
    val align = if (msg.isFromMe) Alignment.End else Alignment.Start
    val bg = if (msg.isFromMe) KeylineColors.Accent.copy(alpha = 0.22f) else KeylineColors.Surface
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Column(
            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(bg)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (!msg.isFromMe) {
                Text(msg.senderName, color = KeylineColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
            }
            Text(msg.body, color = KeylineColors.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(formatShortTime(msg.timestampMs), color = KeylineColors.Dim, fontSize = 10.sp)
                if (msg.isKeylineEncrypted) {
                    Text("KL", color = KeylineColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                if (msg.notKeylineEncrypted) {
                    Text("Not KeyLine encrypted", color = KeylineColors.Amber, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("kl-mesh-not-encrypted-${msg.id}"))
                }
                if (msg.isFromMe) {
                    val (statusText, statusColor) = when (msg.status) {
                        MeshDeliveryStatus.SENDING -> "Sending" to KeylineColors.Muted
                        MeshDeliveryStatus.SENT_TO_RADIO -> "Sent" to KeylineColors.Muted
                        MeshDeliveryStatus.DELIVERED -> "Delivered" to KeylineColors.Accent
                        MeshDeliveryStatus.FAILED -> (msg.failureReason ?: "Failed") to KeylineColors.Red
                    }
                    Text(statusText, color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    if (msg.status == MeshDeliveryStatus.FAILED) {
                        Text(
                            "Retry",
                            color = KeylineColors.Accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable(onClick = onRetry).testTag("kl-mesh-retry-${msg.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MeshRadioPickerView(
    state: MeshChatUiState,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (MeshDiscoveredRadio) -> Unit,
    onClose: () -> Unit,
) {
    val isScanning = state.connection is MeshConnectionState.Scanning
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-mesh-radio-picker")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Find radio", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = KeylineColors.Accent) }
        }
        Text(
            "Turn on your Meshtastic radio and keep it nearby. Bluetooth is used only when you tap Search.",
            color = KeylineColors.Muted,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
        )
        Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            MeshPillButton(
                label = if (isScanning) "Stop search" else "Search for radios",
                tag = "kl-mesh-scan-btn",
                primary = !isScanning,
                onClick = { if (isScanning) onStopScan() else onStartScan() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.discoveredRadios, key = { it.address }) { radio ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp))
                        .clickable { onConnect(radio) }.padding(14.dp).testTag("kl-mesh-radio-${radio.address}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(radio.name, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (radio.isBonded) "Paired · ${radio.address}" else "${radio.address} · ${radio.rssi} dBm",
                            color = KeylineColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Text("Connect", color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MeshNodePickerView(
    nodes: List<MeshRadioNode>,
    onPick: (MeshRadioNode) -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).testTag("kl-mesh-node-picker")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Direct chat", color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = KeylineColors.Accent) }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(nodes, key = { it.nodeNum }) { node ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.Surface)
                        .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp))
                        .clickable { onPick(node) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(node.displayName, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        val hopsText = node.hopsAway?.let { if (it == 0) "Direct" else "$it hops" } ?: "Mesh node"
                        Text(hopsText, color = KeylineColors.Muted, fontSize = 12.sp)
                    }
                    Text("Chat", color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun UnreadBadge(count: Int, tag: String) {
    Box(
        Modifier.defaultMinSize(minWidth = 22.dp, minHeight = 22.dp).clip(CircleShape)
            .background(KeylineColors.Accent).padding(horizontal = 6.dp).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", color = KeylineColors.AccentInk, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MeshPillButton(label: String, tag: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(40.dp).clip(CircleShape)
            .background(if (primary) KeylineColors.Accent else KeylineColors.SurfaceHigh)
            .clickable(onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (primary) KeylineColors.AccentInk else KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatShortTime(ms: Long): String {
    if (ms <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
}

/** App-wired Mesh Chat screen. Performs zero Bluetooth access until the user taps Search or Connect. */
@Composable
fun MeshChatScreenForApp(onBack: () -> Unit, startConversationId: String? = null) {
    val ctx = LocalContext.current.applicationContext
    val controllerState = produceState<MeshChatController?>(initialValue = null, ctx) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val contactBinding = runCatching {
                val idRepo = IdentityRepository(File(ctx.noBackupFilesDir, "pc-identity"), PrivateNumberActivity.wrapperFactory(ctx))
                IdentityRepositoryContactBindingProvider(idRepo)
            }.getOrElse { object : KeylineContactBindingProvider {} }
            MeshChatController(
                transport = AndroidBleMeshTransport(ctx),
                store = EncryptedMeshStore.forContext(ctx),
                contactBinding = contactBinding,
                persistDispatcher = kotlinx.coroutines.Dispatchers.IO,
            )
        }
    }
    val controller = controllerState.value
    if (controller == null) {
        Box(
            Modifier
                .fillMaxSize()
                .background(KeylineColors.Obsidian)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        )
        return
    }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val action = pendingAction
        pendingAction = null
        if (results.values.all { it }) {
            action?.invoke()
        } else {
            controller.handleTransportEvent(MeshTransportEvent.Error(MeshBluetoothPermissions.permissionHelpText()))
        }
    }
    MeshChatScreen(
        controller = controller,
        onBack = onBack,
        startConversationId = startConversationId,
        onRequestBluetoothAccess = { onGranted ->
            if (MeshBluetoothPermissions.hasScanAndConnectPermissions(ctx)) {
                onGranted()
            } else {
                pendingAction = onGranted
                launcher.launch(MeshBluetoothPermissions.requiredPermissions())
            }
        },
    )
}
