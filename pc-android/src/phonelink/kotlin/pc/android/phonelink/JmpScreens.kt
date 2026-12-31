package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pc.android.home.KeylineColors
import pc.android.net.AffiliateLinks
import pc.android.phonelink.jmp.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Built-in JMP screens (phase 1): sign-in card, Texts list, thread, JMP account menu and the generic XEP-0050/0004
 * form screen. Existing KeyLine theme and helpers only. Every JMP screen names JMP as the provider ("By JMP" + the 14.1
 * provider notice). JMP's forms are shown as JMP sends them; the user submits each one. Payment links open JMP's page.
 */

@Composable
// 2.2.33 HOSS P0-3: pages open in KeyLine's in-app sheet, never the system browser.
internal fun rememberJmpBrowser(): LinkOpener = rememberInAppOpener()

private val SentBubble = Color(0xFF0F3B28)   // KeylineScheme.primaryContainer (sent messages)

/** "By JMP" header row under the screen title. */
@Composable
internal fun ByJmp() = Text(PhoneLinkCopy.JMP_BY, color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.clip(CircleShape).background(KeylineColors.SurfaceHigh).padding(horizontal = 10.dp, vertical = 3.dp).testTag("kl-jmp-by"))

/** 14.1 notices; collapsible "Details" keeps the setup screen short. */
@Composable
fun JmpLegalDetails(opener: LinkOpener, startOpen: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    PlCard("kl-jmp-details", KeylineColors.Outline.copy(alpha = 0.6f)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.testTag("kl-jmp-details-toggle"), verticalAlignment = Alignment.CenterVertically) {
            Text(PhoneLinkCopy.DETAILS, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (open) "−" else "+", color = KeylineColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        if (open) {
            Text(PhoneLinkCopy.JMP_PROVIDER, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-provider"))
            ConsentLine(opener)
            Text(PhoneLinkCopy.JMP_NOT_E2E, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-not-e2e"))
            Text(PhoneLinkCopy.UNLOCK_SOFTWARE_ONLY, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-unlock-only"))
        }
    }
}

/** "By continuing, you sign up with JMP ..." with links to jmp.chat and jmp.chat/privacy. */
@Composable
internal fun ConsentLine(opener: LinkOpener) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(PhoneLinkCopy.JMP_CONSENT, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-consent"))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(PhoneLinkCopy.JMP_TERMS_LINK, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable { opener.open(PhoneLinkCopy.JMP_URL) }.testTag("kl-jmp-terms"))
        Text(PhoneLinkCopy.JMP_PRIVACY_LINK, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable { opener.open(PhoneLinkCopy.JMP_PRIVACY_URL) }.testTag("kl-jmp-privacy"))
    }
}

internal val JmpCodeKeyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
)

@Composable
private fun field(value: String, onChange: (String) -> Unit, label: String, tag: String, secret: Boolean = false, error: String? = null,
                  singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, imeAction: ImeAction = ImeAction.Default, code: Boolean = false) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = singleLine, maxLines = if (singleLine) 1 else 6,
    isError = error != null, supportingText = error?.let { e -> { Text(e, modifier = Modifier.testTag("$tag-error")) } },
    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions = if (code) JmpCodeKeyboardOptions.copy(imeAction = imeAction) else KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard, imeAction = imeAction),
    modifier = Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(16.dp),
    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = KeylineColors.Accent, unfocusedBorderColor = KeylineColors.Outline,
        focusedTextColor = KeylineColors.Text, unfocusedTextColor = KeylineColors.Text, cursorColor = KeylineColors.Accent,
        focusedLabelColor = KeylineColors.Accent, unfocusedLabelColor = KeylineColors.Muted),
)

fun jmpStatusText(s: JmpClient.Status): String? = when (s) {
    JmpClient.Status.ONLINE -> PhoneLinkCopy.ST_ONLINE
    JmpClient.Status.CONNECTING -> PhoneLinkCopy.ST_CONNECTING
    JmpClient.Status.OFFLINE -> PhoneLinkCopy.ST_OFFLINE
    JmpClient.Status.BAD_LOGIN -> PhoneLinkCopy.ST_BAD_LOGIN
    JmpClient.Status.LOCKED -> PhoneLinkCopy.ST_LOCKED
    JmpClient.Status.SIGNED_OUT -> null
}

/** 2.2.39: one colour rule for every status line: Connected is green, sign-in problems red, the rest yellow. */
fun jmpStatusColor(s: JmpClient.Status): Color = when (s) {
    JmpClient.Status.ONLINE -> KeylineColors.Accent
    JmpClient.Status.BAD_LOGIN, JmpClient.Status.LOCKED -> KeylineColors.Red
    else -> KeylineColors.Amber
}

@Composable
private fun StatusLine(s: JmpClient.Status) {
    val t = jmpStatusText(s) ?: return
    val c = jmpStatusColor(s)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("kl-jmp-status")) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp))
        Text(t, color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Step 3: sign in (Jabber ID + password, Keystore-encrypted on the phone), then Texts / JMP account / Sign out. */
@Composable
fun JmpConnectCard(
    status: JmpClient.Status, signedInAs: String?, onSignIn: (String, String) -> Unit,
    onTexts: () -> Unit, onMenu: () -> Unit, onSignOut: () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (signedInAs == null || status == JmpClient.Status.SIGNED_OUT || status == JmpClient.Status.BAD_LOGIN) {
        var jid by rememberSaveable { mutableStateOf(signedInAs ?: "") }
        var pw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        if (status == JmpClient.Status.BAD_LOGIN) StatusLine(status)
        field(jid, { jid = it; err = null }, PhoneLinkCopy.SIGNIN_JID, "kl-jmp-jid", error = err, keyboard = KeyboardType.Email)
        field(pw, { pw = it }, PhoneLinkCopy.SIGNIN_PW, "kl-jmp-pw", secret = true)
        Small(PhoneLinkCopy.SIGNIN_NOTE, "kl-jmp-signin-note")
        Primary(PhoneLinkCopy.SIGNIN, "kl-jmp-signin", enabled = jid.isNotBlank() && pw.isNotEmpty()) {
            if (!JmpAccount.isValidJid(jid)) err = PhoneLinkCopy.SIGNIN_BAD_JID else { onSignIn(jid.trim(), pw); pw = "" }
        }
    } else {
        Text(PhoneLinkCopy.SIGNED_IN, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-signed-in"))   // 2.2.33 HOSS P0-4: no raw account ID
        StatusLine(status)
        Primary(PhoneLinkCopy.TEXTS, "kl-jmp-texts", onClick = onTexts)
        Secondary(PhoneLinkCopy.JMP_MENU, "kl-jmp-menu", onClick = onMenu)
        TextButton(onSignOut, Modifier.testTag("kl-jmp-signout")) { Text(PhoneLinkCopy.SIGN_OUT, color = KeylineColors.Muted) }
    }
}

/** 2.2.16 in-app sign-up wiring. [state] from JmpSignup; [onGet]/[onBring] are one user tap each. */
class JmpOnboardUi(
    val state: pc.android.phonelink.jmp.JmpSignupState,
    val onGet: () -> Unit, val onBring: () -> Unit,
    val onShareLog: (() -> Unit)? = null,
)

/**
 * Step 3 with the in-app sign-up. Not signed in: "Get a number" makes one Jabber account (one tap = at most one account)
 * and then opens JMP's own register form; "Bring my number" does the same, then JMP's port form. Signed in: the 2.2.15
 * card plus "Bring my number". "I have a Jabber account" keeps the manual sign-in.
 */
@Composable
fun JmpOnboardCard(jmp: JmpStepUi, ui: JmpOnboardUi) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val signedIn = jmp.signedInAs != null && jmp.status != JmpClient.Status.SIGNED_OUT && jmp.status != JmpClient.Status.BAD_LOGIN
    val working = ui.state.phase == pc.android.phonelink.jmp.JmpSignupState.Phase.WORKING
    if (signedIn) {
        JmpConnectCard(jmp.status, jmp.signedInAs, jmp.onSignIn, jmp.onTexts, jmp.onMenu, jmp.onSignOut)
        Secondary(PhoneLinkCopy.ONB_BRING, "kl-jmp-onb-bring", onClick = ui.onBring)
        return@Column
    }
    var manual by rememberSaveable { mutableStateOf(jmp.status == JmpClient.Status.BAD_LOGIN) }
    PlCard("kl-jmp-onb", KeylineColors.Accent.copy(alpha = 0.6f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(PhoneLinkCopy.GET_NUMBER, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            ByJmp()
        }
        Small(PhoneLinkCopy.ONB_SUB, "kl-jmp-onb-sub")
        if (working) Text(PhoneLinkCopy.ONB_WORKING, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-onb-working"))
        ui.state.reason?.takeIf { ui.state.phase == pc.android.phonelink.jmp.JmpSignupState.Phase.FAILED }?.let {
            Text(PhoneLinkCopy.onboardError(it), color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-onb-error"))
            ui.state.errorCode?.takeIf { pc.android.BuildConfig.DEBUG }?.let { code ->
                Text("Code: $code", color = KeylineColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-onb-code"))
            }
            ui.onShareLog?.takeIf { pc.android.BuildConfig.DEBUG }?.let { share ->
                TextButton(share, Modifier.testTag("kl-jmp-onb-share-log")) {
                    Text(PhoneLinkCopy.ONB_SHARE_LOG, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        // Dec 19, 2026: the duplicate "Get a number" button is removed from step 3 (step 2 keeps "Get a number").
        Secondary(PhoneLinkCopy.ONB_BRING, "kl-jmp-onb-bring") { if (!working) ui.onBring() }
        Small(PhoneLinkCopy.ONB_BRING_NOTE, "kl-jmp-onb-bring-note")
        Small(PhoneLinkCopy.ONB_SERVER, "kl-jmp-onb-server")
        Text(PhoneLinkCopy.JMP_PROVIDER, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-onb-provider"))
        Text(PhoneLinkCopy.JMP_NOT_E2E, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-onb-not-e2e"))
    }
    TextButton({ manual = !manual }, Modifier.testTag("kl-jmp-onb-have")) { Text(PhoneLinkCopy.ONB_HAVE_JABBER, color = KeylineColors.Accent, fontWeight = FontWeight.SemiBold) }
    if (manual) JmpConnectCard(jmp.status, jmp.signedInAs, jmp.onSignIn, jmp.onTexts, jmp.onMenu, jmp.onSignOut)
}

private fun timeOf(ms: Long): String = SimpleDateFormat(if (System.currentTimeMillis() - ms < 86_400_000L) "HH:mm" else "MMM d", Locale.US).format(Date(ms))
private fun threadTitle(t: String) = when {
    t == JmpAddress.SERVICE_THREAD -> "JMP"
    pc.android.phonelink.jmp.JmpGroupThread.isGroup(t) -> pc.android.phonelink.jmp.JmpGroupThread.displayTitle(t)
    else -> JmpAddress.pretty(t)
}

@Composable
internal fun JmpTop(title: String, tag: String, onBack: () -> Unit, status: JmpClient.Status? = null, titleModifier: Modifier? = null) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Header(title, tag, onBack, titleModifier)
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ByJmp(); if (status != null && status != JmpClient.Status.ONLINE) StatusLine(status)
    }
}


/** 2.2.32: short notice when this line has no phone number yet, with a button to pick one. */
@Composable
fun NeedNumberBanner(onPickNumber: (() -> Unit)?, text: String = PhoneLinkCopy.NEED_NUMBER) = PlCard("kl-jmp-need-number", KeylineColors.Amber) {
    Text(text, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-need-number-text"))
    if (onPickNumber != null) Secondary(PhoneLinkCopy.PICK_NUMBER, "kl-jmp-need-number-pick", onClick = onPickNumber)
}

/** Texts: threads newest first, plus a new-text box. */
@Composable
fun JmpTextsScreen(texts: List<JmpText>, status: JmpClient.Status, onOpen: (String) -> Unit, onBack: () -> Unit, onCall: ((String) -> Unit)? = null,
                   /** 2.2.18: "Choose contact" under the number box (fills it in). null = hidden. */
                   chooseContact: (@Composable (onNumber: (String) -> Unit) -> Unit)? = null,
                   /** 2.2.23: active phone number / line shown when viewing a specific number's texting window. */
                   lineLabel: String? = null,
                   /** 2.2.32: this line has no phone number yet: calls are refused and the notice is shown. */
                   noNumber: Boolean = false, onPickNumber: (() -> Unit)? = null) {
    val names = LocalContactNames.current
    val threads = remember(texts) { texts.groupBy { it.thread }.map { (k, v) -> k to v.maxBy { it.atMs } }.sortedByDescending { it.second.atMs } }
    var number by rememberSaveable { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().padding(16.dp).testTag("kl-jmp-texts-screen"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        JmpTop(PhoneLinkCopy.TEXTS, "kl-jmp-texts", onBack, status)
        if (!lineLabel.isNullOrBlank()) {
            Text(lineLabel, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-line-label"))
        }
        // 2.2.33 HOSS P1-7: one short line; the full notice is under Details.
        Text(PhoneLinkCopy.NO_911_SHORT, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-texts-notice"))
        if (noNumber) NeedNumberBanner(onPickNumber)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { field(number, { number = it; err = null }, PhoneLinkCopy.NEW_TEXT_HINT, "kl-jmp-new-number", error = err, keyboard = KeyboardType.Phone) }
            Button({ val n = JmpAddress.normalize(number); if (n == null) err = PhoneLinkCopy.BAD_NUMBER else { number = ""; onOpen(n) } },
                modifier = Modifier.height(52.dp).testTag("kl-jmp-new"), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) { Text(PhoneLinkCopy.NEW_TEXT, fontWeight = FontWeight.Bold) }
            if (onCall != null && !noNumber) Box(Modifier.size(52.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh)
                .clickable { val n = JmpAddress.normalize(number); if (n == null) err = PhoneLinkCopy.BAD_NUMBER else { number = ""; onCall(n) } }.testTag("kl-jmp-new-call"),
                contentAlignment = Alignment.Center) { Icon(CallIcons.Call, PhoneLinkCopy.CALL, tint = KeylineColors.Accent, modifier = Modifier.size(24.dp)) }
        }
        chooseContact?.invoke { picked -> number = picked; err = null }
        if (threads.isEmpty()) Small(PhoneLinkCopy.NO_TEXTS, "kl-jmp-no-texts")
        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(threads, key = { it.first }) { (t, last) ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(t) }.padding(vertical = 10.dp, horizontal = 4.dp).testTag("kl-jmp-thread-$t"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                        // 2.2.53: same as the call screen: contact initials, or a person icon when there is no name. Never digits.
                        val avatarName = when {
                            t == JmpAddress.SERVICE_THREAD -> null
                            pc.android.phonelink.jmp.JmpGroupThread.isGroup(t) -> pc.android.phonelink.jmp.JmpGroupThread.displayTitle(t)
                            else -> JmpContacts.nameFor(t, names)
                        }
                        val initials = if (t == JmpAddress.SERVICE_THREAD) "J" else callAvatarInitials(avatarName)
                        if (initials != null) Text(initials, color = KeylineColors.Accent, fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("kl-jmp-thread-avatar-initials"))
                        else Icon(CallIcons.Person, null, tint = KeylineColors.Accent,
                            modifier = Modifier.size(24.dp).testTag("kl-jmp-thread-avatar-person"))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (pc.android.phonelink.jmp.JmpGroupThread.isGroup(t)) pc.android.phonelink.jmp.JmpGroupThread.displayTitle(t) else JmpContacts.title(t, names), color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text((if (last.out) "You: " else "") + last.previewSnippet(texts), color = KeylineColors.Muted, fontSize = 14.sp, maxLines = 1)
                    }
                    Text(timeOf(last.atMs), color = KeylineColors.Dim, fontSize = 12.sp)
                }
            }
        }
    }
}

/** One thread, chat-bubble layout like KeyLine chats: sent on the right (mint-dark), received on the left (raised surface). */
@Composable
fun JmpThreadScreen(thread: String, texts: List<JmpText>, status: JmpClient.Status, onSend: (String) -> Unit, onRetry: (String) -> Unit, onBack: () -> Unit, onCall: (() -> Unit)? = null, lineLabel: String? = null,
    /** 2.2.32: this line has no phone number yet: sending and calling are refused, never a fake "sent". */
    noNumber: Boolean = false, onPickNumber: (() -> Unit)? = null,
    /** 2.2.33: opens the share sheet with the KeyLine invite. Never sends a text. */
    onInviteKeyline: (() -> Unit)? = null,
    /** 2.2.38: why JMP refused each failed text (text id to reason), shown in plain words. */
    failReasons: Map<String, pc.android.phonelink.jmp.JmpSendFail.Reason> = emptyMap(),
    /** 2.2.41: picture & voice sending, media loading/saving/sharing, and tappable https links. */
    onSendImage: ((android.net.Uri, String) -> Unit)? = null,
    onSendVoice: ((java.io.File, Long) -> Unit)? = null,
    onLoadMedia: ((String) -> Unit)? = null,
    onSaveMedia: ((JmpText) -> Unit)? = null,
    onShareMedia: ((JmpText) -> Unit)? = null,
    onOpenLink: ((String) -> Unit)? = null,
    downloadingMedia: Set<String> = emptySet(),
    ownDomain: String? = null,
    uploadHost: String? = null,
    mediaDir: java.io.File? = null,
    onDeleteText: ((JmpText) -> Unit)? = null,
    swipePreview: androidx.compose.material3.SwipeToDismissBoxValue? = null,
    onSendCapturedPhoto: ((java.io.File, String) -> Unit)? = null,
    onSendFile: ((android.net.Uri, String, (String?) -> Unit) -> Unit)? = null) {
    val ctx = LocalContext.current
    val isGroup = pc.android.phonelink.jmp.JmpGroupThread.isGroup(thread)
    val list = remember(texts, thread) { texts.filter { it.thread == thread }.sortedBy { it.atMs } }
    // 2.2.41: a caption is shown once, under its picture. Its separate record stays saved; the banner above still sees it.
    val hiddenCaptions = remember(list) { hiddenCaptionIds(list) }
    val shown = remember(list, hiddenCaptions) { if (hiddenCaptions.isEmpty()) list else list.filter { it.id !in hiddenCaptions } }
    var msg by rememberSaveable { mutableStateOf("") }
    var pendingText by remember { mutableStateOf<JmpText?>(null) }
    // 2.2.55: the picture shown full screen (tap a picture in a text).
    var viewingImageId by rememberSaveable(thread) { mutableStateOf<String?>(null) }
    var viewingImageOut by rememberSaveable(thread) { mutableStateOf(false) }
    val saveScope = rememberCoroutineScope()
    var replyTick by remember { mutableStateOf(0) }
    val state = rememberLazyListState()
    val openLink: (String) -> Unit = onOpenLink ?: { url -> JmpMediaActions.openWebLink(ctx, url) }
    val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && onSendImage != null) {
            val caption = msg.trim()
            onSendImage(uri, caption)
            msg = ""
        }
    }
    var fileError by remember(thread) { mutableStateOf<String?>(null) }
    val filePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && onSendFile != null) {
            val caption = msg.trim()
            fileError = null
            onSendFile(uri, caption) { error ->
                fileError = error
                if (error == null && msg.trim() == caption) msg = ""
            }
        }
    }
    val takePhoto = rememberJmpCamera(thread) { file, uri ->
        val caption = msg.trim()
        if (onSendCapturedPhoto != null) onSendCapturedPhoto(file, caption)
        else if (onSendImage != null) onSendImage(uri, caption)
        msg = ""
    }
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.scrollToItem(list.size - 1) }
    // Pictures decode after the first scroll. If the newest message was showing, stay there when a picture grows.
    // If the user scrolled up to read older messages, leave their position alone.
    val followNewest = remember { mutableStateOf(true) }
    LaunchedEffect(state) {
        var lastIndex = state.firstVisibleItemIndex
        var lastOffset = state.firstVisibleItemScrollOffset
        snapshotFlow {
            Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, threadContentStamp(state)) to threadAtNewest(state)
        }.collect { (pos, atNewest) ->
            val (index, offset, _) = pos
            val moved = index != lastIndex || offset != lastOffset
            if (moved) {
                // A scroll moves the first visible message. Follow the newest message only if that scroll ended there.
                followNewest.value = atNewest
                lastIndex = index
                lastOffset = offset
            } else if (followNewest.value && !atNewest && state.layoutInfo.totalItemsCount > 0) {
                // A picture finished loading and grew. Stay on the newest message.
                state.scrollToItem(state.layoutInfo.totalItemsCount - 1)
                lastIndex = state.firstVisibleItemIndex
                lastOffset = state.firstVisibleItemScrollOffset
            }
        }
    }
    CompositionLocalProvider(LocalCopyNumber provides rememberCopyNumber()) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 16.dp).testTag("kl-jmp-thread-screen"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Column {
                JmpTop(if (isGroup) pc.android.phonelink.jmp.JmpGroupThread.displayTitle(thread) else JmpContacts.title(thread, LocalContactNames.current), "kl-jmp-thread", onBack, status,
                    titleModifier = if (isGroup) null else Modifier.holdToCopyNumber(thread).testTag("kl-jmp-thread-title-hold"))
                if (!lineLabel.isNullOrBlank()) {
                    Text(lineLabel, color = KeylineColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-line-label"))
                }
            }
            if (thread != JmpAddress.SERVICE_THREAD && !isGroup) Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
                if (onCall != null && !noNumber) Box(Modifier.size(48.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh)
                    .clickable(onClick = onCall).testTag("kl-jmp-call"), contentAlignment = Alignment.Center) {
                    Icon(CallIcons.Call, PhoneLinkCopy.CALL, tint = KeylineColors.Accent, modifier = Modifier.size(24.dp))
                }
                if (onInviteKeyline != null) {
                    // 2.2.33 HOSS P0-5.5: overflow with "Invite to KeyLine" (share sheet; never sends a text).
                    var more by remember { mutableStateOf(false) }
                    Box {
                        Box(Modifier.size(48.dp).clip(CircleShape).clickable { more = true }.testTag("kl-jmp-thread-more"), contentAlignment = Alignment.Center) {
                            Text("⋯", color = KeylineColors.Muted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(PhoneLinkCopy.INVITE_KEYLINE) },
                                onClick = { more = false; onInviteKeyline() },
                                modifier = Modifier.testTag("kl-jmp-invite-keyline"),
                            )
                        }
                    }
                }
            }
        }
        if (noNumber) NeedNumberBanner(onPickNumber)
        // 2.2.52: the top banner follows the newest outgoing text only. Once a newer text goes through, the banner clears;
        // an older failed bubble keeps its own note and tap-to-retry.
        else if (newestOutFailed(list, hiddenCaptions)) {
            val lastOut = newestOutgoing(list, hiddenCaptions)!!
            // 2.2.38: the refused text's reason replaces the generic banner.
            val why = failReasons[lastOut.id] ?: captionRecordOf(list, lastOut.id)?.takeIf { it.id in hiddenCaptions && it.state == JmpText.State.FAILED }?.let { failReasons[it.id] }
            if (!(lastOut.media?.kind == JmpMedia.Kind.FILE && lastOut.state == JmpText.State.FAILED)) {
                Text(why?.let { PhoneLinkCopy.blockedText(it) } ?: PhoneLinkCopy.TEXT_FAILED_BANNER, color = KeylineColors.Red, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-send-failed"))
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { (if (it.out) "o" else "i") + it.id }) { t ->
                pc.android.phonelink.PhoneHistorySwipe(
                    enabled = onDeleteText != null,
                    onDelete = { pendingText = t },
                    onReply = { replyTick++ },
                    initialReveal = swipePreview ?: androidx.compose.material3.SwipeToDismissBoxValue.Settled,
                ) {
                Row(Modifier.fillMaxWidth().background(KeylineColors.Obsidian), horizontalArrangement = if (t.out) Arrangement.End else Arrangement.Start) {
                    val copyable = t.body.ifBlank { t.media?.transcript.orEmpty() }
                    // A caption that failed to send shows its failure on the picture, and a tap there tries the caption again.
                    val failedCaption = if (t.out && t.media != null && t.id + JMP_CAPTION_SUFFIX in hiddenCaptions)
                        captionRecordOf(list, t.id)?.takeIf { it.state == JmpText.State.FAILED } else null
                    val bubbleFailed = t.state == JmpText.State.FAILED || failedCaption != null
                    HoldTextMenu(copyable, t.id, modifier = Modifier.testTag("kl-jmp-msg-" + t.id), onTap = { onRetry(if (t.state != JmpText.State.FAILED && failedCaption != null) failedCaption.id else t.id) }, tapEnabled = (bubbleFailed || (t.out && t.media != null && t.state == JmpText.State.SENDING && failReasons[t.id] != null)) && !noNumber) { selecting ->
                    Column(Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(18.dp)).background(if (t.out) SentBubble else KeylineColors.SurfaceHigh)
                        .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!t.groupSender.isNullOrBlank()) {
                            Text(t.groupSender, color = KeylineColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (t.media != null) {
                            val trusted = pc.android.phonelink.jmp.JmpMediaPolicy.isTrustedHost(t.media.url, ownDomain, uploadHost)
                            JmpMediaBubble(
                                text = t, media = t.media, isDownloading = t.id in downloadingMedia, isTrusted = trusted,
                                onLoadMedia = { onLoadMedia?.invoke(t.id) },
                                onSaveMedia = onSaveMedia?.let { fn -> { fn(t) } },
                                onShareMedia = onShareMedia?.let { fn -> { fn(t) } },
                                onRetryFile = if (!noNumber && t.out && t.media.kind == JmpMedia.Kind.FILE &&
                                    (t.state == JmpText.State.FAILED || (t.state == JmpText.State.SENDING && failReasons[t.id] != null)))
                                    ({ onRetry(t.id) }) else null,
                                onOpenImage = { viewingImageId = t.id; viewingImageOut = t.out },
                            )
                        }
                        if (t.body.isNotBlank() && t.body != t.media?.url) {
                            if (selecting) SelectableBody(t.body, t.id) else JmpLinkText(t.body, openLink)
                        }
                        val shownState = if (failedCaption != null && t.state != JmpText.State.FAILED) JmpText.State.FAILED else t.state
                        val statusLabel = when (shownState) {
                            JmpText.State.SENDING -> PhoneLinkCopy.TEXT_SENDING
                            JmpText.State.SENT -> if (t.out) PhoneLinkCopy.TEXT_SENT + " · " + timeOf(t.atMs) else timeOf(t.atMs)
                            JmpText.State.DELIVERED -> PhoneLinkCopy.TEXT_DELIVERED + " · " + timeOf(t.atMs)
                            JmpText.State.FAILED -> PhoneLinkCopy.TEXT_FAILED
                            JmpText.State.RECEIVED -> timeOf(t.atMs)
                        }
                        // One failure line on the message: JMP's reason when there is one, else "Not sent. Tap to try again."
                        val pendingMediaError = t.out && t.media != null && t.state == JmpText.State.SENDING && failReasons[t.id] != null
                        val failLine: Pair<String, String>? = when {
                            pendingMediaError -> (failReasons[t.id]?.let { PhoneLinkCopy.blockedText(it) } ?: PhoneLinkCopy.TEXT_FAILED) to ("kl-jmp-fail-reason-" + t.id)
                            t.state == JmpText.State.FAILED -> (failReasons[t.id]?.let { PhoneLinkCopy.blockedText(it) } ?: PhoneLinkCopy.TEXT_FAILED) to ("kl-jmp-fail-reason-" + t.id)
                            failedCaption != null -> (failReasons[failedCaption.id]?.let { PhoneLinkCopy.blockedText(it) } ?: PhoneLinkCopy.TEXT_FAILED) to ("kl-jmp-caption-failed-" + t.id)
                            else -> null
                        }
                        val fileFailed = t.out && t.media?.kind == JmpMedia.Kind.FILE && failLine != null && failLine.second != "kl-jmp-caption-failed-" + t.id
                        if (fileFailed) {
                            val why = failReasons[t.id]
                            if (why?.kind == pc.android.phonelink.jmp.JmpSendFail.Kind.MEDIA_TOO_LARGE) {
                                Text(why.jmpText ?: PhoneLinkCopy.FAIL_MEDIA_TOO_LARGE, color = KeylineColors.Red, fontSize = 11.sp,
                                    modifier = Modifier.align(Alignment.End))
                            }
                            Text(pc.android.phonelink.jmp.JmpFiles.SEND_FAILED, color = KeylineColors.Red, fontSize = 11.sp,
                                modifier = Modifier.align(Alignment.End).clickable(enabled = !noNumber) { onRetry(t.id) }
                                    .testTag("kl-jmp-fail-reason-" + t.id))
                        } else if (failLine == null) Text(statusLabel,
                            color = KeylineColors.Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.End).testTag("kl-jmp-status-" + t.id))
                        else Text(failLine.first + " · " + timeOf(t.atMs),
                            color = KeylineColors.Red, fontSize = 11.sp,
                            // 2.2.55: the failure line itself tries again, so a failed picture can still be retried
                            // after a tap on the picture opens it full screen. (A plain tap watcher, not clickable:
                            // a clickable here moved the hold menu off screen in tests.)
                            modifier = Modifier.align(Alignment.End)
                                .then(if (!noNumber && bubbleFailed) Modifier.tapPicture("fail-" + t.id) {
                                    onRetry(if (t.state != JmpText.State.FAILED && failedCaption != null) failedCaption.id else t.id)
                                } else Modifier)
                                .testTag(failLine.second))
                    }
                    }
                }
                }
            }
        }
        pendingText?.let { item ->
            pc.android.phonelink.PhoneDeleteConfirm("Delete this text?", onConfirm = { onDeleteText?.invoke(item); pendingText = null }, onCancel = { pendingText = null })
        }
        // 2.2.33 HOSS P0-5.5: the invite moved out of the thread into the header overflow (see below).
        if (isGroup) {
            Text(PhoneLinkCopy.GROUP_READ_ONLY, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("kl-jmp-group-readonly"))
        } else if (thread != JmpAddress.SERVICE_THREAD && !noNumber) {
            fileError?.let { error ->
                Text(error, color = KeylineColors.Red, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 8.dp).testTag("kl-jmp-file-error"))
            }
            JmpComposeBar(
                onPickFile = onSendFile?.let { ({
                    fileError = null
                    try { filePicker.launch(arrayOf("*/*")) }
                    catch (_: Exception) { fileError = "Couldn't open files." }
                }) },
                msg = msg,
                onMsgChange = { msg = it },
                onSendText = { if (msg.isNotBlank()) { onSend(msg); msg = "" } },
                onPickPhoto = onSendImage?.let { { try { photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) } catch (_: Exception) { JmpPhotoSend.toast(ctx, "Couldn't open photos.") } } },
                onTakePhoto = takePhoto,
                onSendVoice = onSendVoice,
                mediaDir = mediaDir ?: java.io.File(ctx.noBackupFilesDir, "jmp-media"),
                focusTick = replyTick,
            )
        }
    }
    // 2.2.55: full-screen picture viewer, drawn over the thread and below the status bar.
    val viewing = viewingImageId?.let { id -> texts.firstOrNull { it.id == id && it.out == viewingImageOut && it.thread == thread } }
    val viewingFile = viewing?.media?.takeIf { it.kind == JmpMedia.Kind.IMAGE }?.localPath?.let { java.io.File(it) }?.takeIf { it.isFile }
    if (viewing != null && viewingFile != null) {
        // Its own full-screen window, so the thread layout (and its hold menus) stays exactly as before.
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewingImageId = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
        val cap = viewing.body.takeIf { it.isNotBlank() && it != viewing.media?.url }
        JmpImageViewer(
            file = viewingFile,
            caption = cap,
            onSave = { val fn = onSaveMedia; if (fn != null) fn(viewing) else saveScope.launch { JmpMediaActions.saveToDeviceOffMain(ctx, viewing) } },
            onShare = onShareMedia?.let { fn -> { fn(viewing) } } ?: { JmpMediaActions.shareFile(ctx, viewing) },
            onClose = { viewingImageId = null },
        )
        }
    }
    }
}

/**
 * 2.2.30: Number Lock (SIM-swap / port-out protection) card in Phone Link settings.
 * Turning ON generates a SecureRandom PIN and submits set-port-out-pin to JMP; persists ONLY after JMP confirms.
 * JMP does not support removing a port-out PIN once set, so toggling OFF keeps the switch ON and explains honestly.
 * PIN is masked by default and NEVER logged.
 */
@Composable
fun NumberLockCard(ui: NumberLockUi) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(ui.state) { mutableStateOf(ui.state) }
    var busy by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var offNote by remember { mutableStateOf<String?>(null) }
    var saveNote by remember { mutableStateOf<String?>(null) }
    val locked = state?.locked == true
    val pin = state?.pin.orEmpty()

    fun runSetPin() {
        if (busy) return
        busy = true; err = null; offNote = null; saveNote = null; copied = false
        scope.launch {
            when (val res = ui.onEnableOrRotate()) {
                is pc.android.phonelink.jmp.NumberLockResult.Locked -> { state = res.state; reveal = false; saveNote = res.saveNote }
                is pc.android.phonelink.jmp.NumberLockResult.Failed -> err = res.message
            }
            busy = false
        }
    }

    PlCard("kl-numlock-card", if (locked) KeylineColors.Accent else KeylineColors.Outline.copy(alpha = 0.6f)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(PhoneLinkCopy.NUMLOCK_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-numlock-title"))
                Small(if (locked) PhoneLinkCopy.NUMLOCK_SUB_ON else PhoneLinkCopy.NUMLOCK_SUB_OFF, "kl-numlock-sub")
            }
            Switch(
                checked = locked,
                enabled = !busy,
                onCheckedChange = { wantOn ->
                    if (wantOn) {
                        runSetPin()
                    } else if (locked) {
                        // JMP's set-port-out-pin rejects empty PINs and has no remove command; never fake server state.
                        offNote = PhoneLinkCopy.NUMLOCK_CANNOT_CLEAR
                    }
                },
                modifier = Modifier.testTag("kl-numlock-switch"),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = KeylineColors.AccentInk,
                    checkedTrackColor = KeylineColors.Accent,
                    uncheckedThumbColor = KeylineColors.Muted,
                    uncheckedTrackColor = KeylineColors.SurfaceHigh,
                ),
            )
        }
        if (busy) Small(PhoneLinkCopy.NUMLOCK_WORKING, "kl-numlock-busy")
        if (locked && pin.isNotBlank()) {
            val shownPin = if (reveal) pin else "•".repeat(pin.length)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("PIN: $shownPin", color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).testTag("kl-numlock-pin"))
                TextButton({ reveal = !reveal }, Modifier.testTag("kl-numlock-reveal")) {
                    Text(if (reveal) PhoneLinkCopy.NUMLOCK_HIDE else PhoneLinkCopy.NUMLOCK_SHOW, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton({
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    if (cm != null) {
                        val clip = android.content.ClipData.newPlainText("Number Lock PIN", pin)
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        }
                        cm.setPrimaryClip(clip)
                        copied = true
                    }
                }, Modifier.testTag("kl-numlock-copy")) {
                    Text(if (copied) PhoneLinkCopy.NUMLOCK_COPIED else PhoneLinkCopy.NUMLOCK_COPY, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton({ runSetPin() }, enabled = !busy, modifier = Modifier.testTag("kl-numlock-rotate")) {
                    Text(PhoneLinkCopy.NUMLOCK_ROTATE, color = KeylineColors.Muted, fontSize = 13.sp)
                }
            }
        }
        if (err != null) Text(err!!, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-numlock-error"))
        if (offNote != null) Text(offNote!!, color = KeylineColors.Amber, fontSize = 12.sp, modifier = Modifier.testTag("kl-numlock-note"))
        if (saveNote != null) Text(saveNote!!, color = KeylineColors.Amber, fontSize = 12.sp, modifier = Modifier.testTag("kl-numlock-save-note"))
    }
}

/** JMP account: quick actions plus the gateway's full command list. */
/** 2.2.30: Number Lock (JMP port-out PIN) UI contract for an active JMP line. */
data class NumberLockUi(
    val state: pc.android.phonelink.jmp.JmpNumberLockState?,
    val onEnableOrRotate: suspend () -> pc.android.phonelink.jmp.NumberLockResult,
)

@Composable
fun ShareLineCard(shareCode: String, onStopSharing: (suspend () -> JmpClient.PasswordChangeResult)? = null, stopPending: Boolean = false, originUnknown: Boolean = false) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var stopBusy by remember { mutableStateOf(false) }
    var stopMsg by remember { mutableStateOf<String?>(if (stopPending) PhoneLinkCopy.STOP_SHARING_PENDING else null) }
    val stopScope = rememberCoroutineScope()
    PlCard("kl-jmp-share-card", KeylineColors.Outline.copy(alpha = 0.6f)) {
        Text(PhoneLinkCopy.SHARE_LINE_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-share-title"))
        Small(PhoneLinkCopy.SHARE_LINE_SUB, "kl-jmp-share-sub")
        Text(PhoneLinkCopy.SHARE_LINE_WARN, color = KeylineColors.Amber, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-share-warn"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Secondary(PhoneLinkCopy.SHARE_LINE_COPY, "kl-jmp-share-copy") {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                if (cm != null) {
                    val clip = android.content.ClipData.newPlainText(ShareClipboard.LABEL, shareCode)
                    // Marked sensitive on every Android version: the constant exists from API 33, the same key name works as a plain string below it.
                    clip.description.extras = android.os.PersistableBundle().apply {
                        putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) android.content.ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
                    }
                    cm.setPrimaryClip(clip)
                    ShareClipboard.scheduleClear(ctx, shareCode)
                    copied = true
                }
            }
        }
        TextButton({
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, shareCode)
            }
            val chooser = android.content.Intent.createChooser(send, PhoneLinkCopy.SHARE_LINE_TITLE)
            if (ctx !is android.app.Activity) chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(chooser) }
        }, Modifier.testTag("kl-jmp-share-send")) {
            Text(PhoneLinkCopy.SHARE_LINE_SEND, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (copied) Text(PhoneLinkCopy.SHARE_LINE_COPIED, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-share-copied"))
        // Only the phone that owns the line gets this (a phone that joined from a code does not).
        if (onStopSharing != null) {
            TextButton({ confirmStop = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-jmp-stop-sharing"), enabled = !stopBusy) {
                Text(PhoneLinkCopy.STOP_SHARING, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold)
            }
            if (stopBusy) Text(PhoneLinkCopy.STOP_SHARING_BUSY, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-stop-busy"))
            stopMsg?.let { Text(it, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-stop-msg")) }
        }
    }
    if (confirmStop && onStopSharing != null) AlertDialog(
        onDismissRequest = { confirmStop = false },
        containerColor = KeylineColors.Surface, titleContentColor = KeylineColors.Text, textContentColor = KeylineColors.Text,
        modifier = Modifier.testTag("kl-jmp-stop-confirm"),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(PhoneLinkCopy.STOP_SHARING_Q)
                // Joined from a code, or added before 2.2.40 (origin not recorded): warn that this can lock out the person who shared it.
                if (originUnknown) Text(PhoneLinkCopy.STOP_SHARING_Q_UNKNOWN, modifier = Modifier.testTag("kl-jmp-stop-origin-warn"))
            }
        },
        confirmButton = {
            TextButton({
                confirmStop = false; stopBusy = true; stopMsg = null
                stopScope.launch {
                    val r = onStopSharing()
                    stopBusy = false
                    stopMsg = when (r) {
                        JmpClient.PasswordChangeResult.DONE -> PhoneLinkCopy.STOP_SHARING_DONE
                        JmpClient.PasswordChangeResult.OFFLINE -> PhoneLinkCopy.STOP_SHARING_OFFLINE
                        JmpClient.PasswordChangeResult.UNSUPPORTED -> PhoneLinkCopy.STOP_SHARING_REFUSED
                        JmpClient.PasswordChangeResult.UNCHANGED -> PhoneLinkCopy.STOP_SHARING_UNCHANGED
                        JmpClient.PasswordChangeResult.PENDING -> PhoneLinkCopy.STOP_SHARING_PENDING
                    }
                }
            }, Modifier.testTag("kl-jmp-stop-yes")) { Text(PhoneLinkCopy.STOP_SHARING, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton({ confirmStop = false }, Modifier.testTag("kl-jmp-stop-no")) { Text(PhoneLinkCopy.CANCEL, color = KeylineColors.Muted) } },
    )
}

@Composable
fun JmpMenuScreen(onRun: (String, String) -> Unit, loadList: suspend () -> List<Pair<String, String>>, onBack: () -> Unit, opener: LinkOpener = rememberJmpBrowser(),
    /** 2.2.28 B2-a: "Get a number" opens KeyLine's picker + automated setup, never the raw JMP register form. */
    onGetNumber: () -> Unit = {},
    /** 2.2.30: Number Lock toggle for the active JMP line. */
    numberLock: NumberLockUi? = null,
    /** 2.2.31: Share code for the active line (business / team line). Never logged. */
    shareLineCode: String? = null,
    /** Stop sharing (owner's phone only): changes the line's password so the old code and joined phones stop working. null = hidden. */
    onStopSharing: (suspend () -> JmpClient.PasswordChangeResult)? = null,
    stopSharingPending: Boolean = false,
    /** Stop sharing asks with an extra warning: this line was joined from a code, or its origin is unknown (added before 2.2.40). */
    stopSharingOriginUnknown: Boolean = false,
    /** 2.2.32: the line's Jabber ID, shown here in line settings instead of on the main line card. */
    lineJid: String? = null,
    /** 2.2.33 HOSS P0-5.2: remove this line from this phone (after confirmation). null = hidden. */
    onRemoveLine: (() -> Unit)? = null,
    /** 2.2.33 HOSS P1-6: Move my number, moved here from the active lines card. */
    onMoveNumber: (() -> Unit)? = null,
    /**
     * 2.2.58: reads the JMP balance (active line and the other lines on this phone). Called when the screen opens and
     * on pull-to-refresh only. null = no Balance card.
     */
    loadBalance: (suspend () -> pc.android.phonelink.jmp.JmpBalanceState)? = null,
    /** 2.2.58: called after each balance refresh (low-balance notification check). */
    onBalance: (pc.android.phonelink.jmp.JmpBalanceState) -> Unit = {}) {
    var confirmRemove by remember { mutableStateOf(false) }
    var balance by remember { mutableStateOf<pc.android.phonelink.jmp.JmpBalanceState?>(null) }
    var balanceLoading by remember { mutableStateOf(loadBalance != null) }
    var balanceTick by remember { mutableStateOf(0) }
    if (loadBalance != null) LaunchedEffect(balanceTick) {
        balanceLoading = true
        val st = runCatching { loadBalance() }.getOrDefault(pc.android.phonelink.jmp.JmpBalanceState.UNKNOWN)
        balance = st
        balanceLoading = false
        onBalance(st)
    }
    var confirmCancel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var details by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { loadList() }.onSuccess { all = it }.onFailure { failed = true } }
    val availableNodes = remember(all) { all?.map { it.first }?.toSet() ?: emptySet() }
    val hasRefer = JmpNodes.REFERRAL_CODES in availableNodes
    val hasSubaccount = JmpNodes.SUBACCOUNT in availableNodes
    val menuBody: @Composable () -> Unit = {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-jmp-menu-screen"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        JmpTop(PhoneLinkCopy.JMP_MENU, "kl-jmp-menu", onBack)
        if (loadBalance != null) JmpBalanceCard(balance, balanceLoading) { onRun(pc.android.phonelink.jmp.JmpBalance.TOP_UP, "Add Credit") }
        // 2.2.33 HOSS P1-11: legal line and account ID live under Details.
        TextButton({ details = !details }, Modifier.heightIn(min = 48.dp).testTag("kl-jmp-menu-details")) {
            Text(PhoneLinkCopy.DETAILS, color = KeylineColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        if (details) {
            Text(PhoneLinkCopy.JMP_PROVIDER, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-provider"))
            if (!lineJid.isNullOrBlank()) Text(PhoneLinkCopy.ACCOUNT_ID + ": " + lineJid, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.testTag("kl-jmp-line-jid"))
        }
        if (numberLock != null) NumberLockCard(numberLock)
        if (shareLineCode != null) ShareLineCard(shareLineCode, onStopSharing, stopSharingPending, stopSharingOriginUnknown)
        if (hasRefer) {
            PlCard("kl-jmp-refer-card", KeylineColors.Outline.copy(alpha = 0.6f)) {
                Text(PhoneLinkCopy.REFER_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-refer-title"))
                Small(PhoneLinkCopy.REFER_SUB, "kl-jmp-refer-sub")
                Secondary(PhoneLinkCopy.REFER_BUTTON, "kl-jmp-refer-btn") { onRun(JmpNodes.REFERRAL_CODES, PhoneLinkCopy.REFER_TITLE) }
            }
        }
        if (hasSubaccount) {
            PlCard("kl-jmp-subaccount-card", KeylineColors.Outline.copy(alpha = 0.6f)) {
                Text(PhoneLinkCopy.ADD_LINE_TITLE, color = KeylineColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("kl-jmp-subaccount-title"))
                Small(PhoneLinkCopy.ADD_LINE_SUB, "kl-jmp-subaccount-sub")
                Secondary(PhoneLinkCopy.ADD_LINE_BUTTON, "kl-jmp-subaccount-btn") { onRun(JmpNodes.SUBACCOUNT, PhoneLinkCopy.ADD_LINE_TITLE) }
            }
        }
        Primary(PhoneLinkCopy.GET_NUMBER, "kl-jmp-run-register") { onGetNumber() }
        Secondary(PhoneLinkCopy.PORT_IN, "kl-jmp-run-lnp") { if (onMoveNumber != null) onMoveNumber() else onRun(JmpNodes.PORT_IN, PhoneLinkCopy.PORT_IN) }
        Secondary(PhoneLinkCopy.CALL_SETTINGS, "kl-jmp-run-calls") { onRun(JmpNodes.CALL_SETTINGS, PhoneLinkCopy.CALL_SETTINGS) }
        // 2.2.22: plain-English menu (Billing, Voicemail, ...). JMP's own names and raw command names are never shown.
        when {
            failed -> Small(PhoneLinkCopy.FORM_ERROR, "kl-jmp-list-error")
            all == null -> SpinnerLine(PhoneLinkCopy.FORM_LOADING, "kl-jmp-menu-loading")
            // 2.2.30 / 2.2.31: hide commands already surfaced as dedicated cards so they aren't duplicated or desynced.
            else -> JmpMenuLabels.items(all!!).filter { (node, _) ->
                (numberLock == null || node != pc.android.phonelink.jmp.JmpNodes.PORT_OUT_PIN) &&
                    (!hasRefer || node != pc.android.phonelink.jmp.JmpNodes.REFERRAL_CODES) &&
                    (!hasSubaccount || node != pc.android.phonelink.jmp.JmpNodes.SUBACCOUNT)
            }.forEach { (node, label) ->
                val cancel = node == "terminate account"
                Text(if (cancel) label + "…" else label, color = if (cancel) KeylineColors.Red else KeylineColors.Accent, fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().clickable { if (cancel) confirmCancel = node to label else onRun(node, label) }.heightIn(min = 48.dp).padding(vertical = 12.dp).testTag("kl-jmp-cmd-${node}"))
            }
        }
        Small(PhoneLinkCopy.PAY_ON_JMP)
        if (onRemoveLine != null) {
            // 2.2.33 HOSS P0-5.2: remove the line from this phone. Does not cancel the JMP account.
            TextButton({ confirmRemove = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("kl-jmp-remove-line")) {
                Text(PhoneLinkCopy.REMOVE_LINE, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (confirmRemove && onRemoveLine != null) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = KeylineColors.Surface, titleContentColor = KeylineColors.Text, textContentColor = KeylineColors.Text,
        modifier = Modifier.testTag("kl-jmp-remove-line-confirm"),
        text = { Text(PhoneLinkCopy.REMOVE_LINE_Q) },
        confirmButton = { TextButton({ confirmRemove = false; onRemoveLine() }, Modifier.testTag("kl-jmp-remove-line-yes")) { Text(PhoneLinkCopy.REMOVE_LINE, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton({ confirmRemove = false }, Modifier.testTag("kl-jmp-remove-line-no")) { Text(PhoneLinkCopy.CANCEL, color = KeylineColors.Muted) } },
    )
    confirmCancel?.let { (node, label) ->
        AlertDialog(
            onDismissRequest = { confirmCancel = null },
            containerColor = KeylineColors.Surface, titleContentColor = KeylineColors.Text, textContentColor = KeylineColors.Text,
            modifier = Modifier.testTag("kl-jmp-cancel-account-confirm"),
            text = { Text(PhoneLinkCopy.CANCEL_ACCOUNT_Q) },
            confirmButton = { TextButton({ confirmCancel = null; onRun(node, label) }, Modifier.testTag("kl-jmp-cancel-account-yes")) { Text(PhoneLinkCopy.GN_CONTINUE, color = KeylineColors.Red, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton({ confirmCancel = null }, Modifier.testTag("kl-jmp-cancel-account-no")) { Text(PhoneLinkCopy.CANCEL, color = KeylineColors.Muted) } },
        )
    }
    }
    if (loadBalance != null) {
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = balanceLoading && balance != null,
            onRefresh = { balanceTick++ },
            modifier = Modifier.fillMaxSize().testTag("kl-jmp-menu-pull"),
        ) { menuBody() }
    } else menuBody()
}

/**
 * Generic XEP-0050 command screen with XEP-0004 forms, shown as JMP sends them. The user taps each step; nothing is
 * submitted automatically. Out-of-band links (card payment) open JMP's page in the browser.
 */
/** 2.2.25: true when cheogram.com returned feature-not-implemented (e.g. lnp before jabber:iq:register). */
internal fun isFeatureNotImplemented(condition: String?): Boolean =
    condition?.lowercase()?.replace('_', '-') == "feature-not-implemented"

/** 2.2.24 / 2.2.25: maps a JMP command failure to a clear customer-visible reason (zero PII). */
internal fun jmpCommandError(e: Throwable, node: String = ""): String = when (e) {
    is pc.android.phonelink.jmp.JmpIqException ->
        if (node == JmpNodes.PORT_IN && isFeatureNotImplemented(e.condition)) PhoneLinkCopy.PORT_NEEDS_LINE
        else PhoneLinkCopy.formJmpError(e.condition)
    is java.net.SocketTimeoutException, is java.util.concurrent.TimeoutException -> PhoneLinkCopy.FORM_TIMEOUT
    is IllegalStateException -> if (e.message == "locked") PhoneLinkCopy.ST_LOCKED else PhoneLinkCopy.FORM_OFFLINE
    is java.io.IOException -> PhoneLinkCopy.FORM_OFFLINE
    else -> {
        val m = e.message?.lowercase().orEmpty()
        when {
            "timeout" in m || "timed out" in m -> PhoneLinkCopy.FORM_TIMEOUT
            "not connected" in m || "offline" in m || "disconnected" in m -> PhoneLinkCopy.FORM_OFFLINE
            else -> PhoneLinkCopy.FORM_ERROR
        }
    }
}

/** 2.2.38: a failed send that JMP may still have received (lost connection, timeout). A JMP error reply means it was not accepted. */
internal fun jmpMayHaveReceived(e: Throwable): Boolean = e !is pc.android.phonelink.jmp.JmpIqException && !(e is IllegalStateException && e.message == "locked")

@Composable
fun JmpCommandScreen(
    title: String, node: String,
    run: suspend (prev: CommandStep?, action: CmdAction?, values: Map<String, List<String>>) -> CommandStep,
    onBack: () -> Unit, opener: LinkOpener = rememberJmpBrowser(),
    /** Called once when JMP's command finishes (2.2.16: "Bring my number" opens the port form after the number). */
    onFinished: ((CommandStep) -> Unit)? = null,
    /** 2.2.18: the number picked in KeyLine, put into JMP's register form if it has an empty number field. */
    prefillTel: String? = null,
    /** 2.2.22 vc458: fill JMP's port-in form from the one-screen move details (in memory only). */
    portPrefill: Boolean = false,
    /** 2.2.24: wait for XMPP ONLINE before sending; reconnect on open and on Try again. */
    ready: Boolean = true,
    onConnect: (() -> Unit)? = null,
    waitTimeoutMs: Long = 60_000L,
    /** 2.2.25: called when port-in (lnp) hits feature-not-implemented because no temporary JMP number is registered yet. */
    onNeedsRegister: (() -> Unit)? = null,
    /** 2.2.33: gentle reconnect repeated while waiting to come online (conflict rotates the resource). */
    onReconnect: (() -> Unit)? = null,
    /** 2.2.35: JMP payment / form links open in a Custom Tab (browser saved cards and password-manager autofill work); PayTab falls back to the in-app sheet. */
    linkOpener: LinkOpener = rememberPayTab(),
    /** 2.2.38: this line has not received a text from a person yet (JMP will not let a new line add a line or text out until it does). */
    lineNew: Boolean = false,
) {
    val phoneOnline = pc.android.phonelink.rememberPhoneOnline()
    val phoneOnlineNow by rememberUpdatedState(phoneOnline)
    var step by remember(node) { mutableStateOf<CommandStep?>(null) }
    val values = remember(node) { mutableStateMapOf<String, List<String>>() }
    // 2.2.39: every state belongs to the command node, so switching node in place starts clean (no stuck request, no old reply).
    var busy by remember(node) { mutableStateOf(true) }
    var waiting by remember(node) { mutableStateOf(!ready) }
    var started by remember(node) { mutableStateOf(false) }
    var error by remember(node) { mutableStateOf<String?>(null) }
    // 2.2.38: a request is out (never send a second one), the error is only a lost connection (nothing was sent), a send may already be at JMP.
    var inflight by remember(node) { mutableStateOf(false) }
    var connOnly by remember(node) { mutableStateOf(false) }
    var mayHaveSent by remember(node) { mutableStateOf(false) }
    var needsRegister by remember(node) { mutableStateOf(false) }
    var missing by remember(node) { mutableStateOf(false) }
    var connectTries by remember(node) { mutableStateOf(0) }
    val currentReady by rememberUpdatedState(ready)
    val scope = rememberCoroutineScope()
    val nodeNow by rememberUpdatedState(node)
    fun go(action: CmdAction?) {
        if (inflight) return
        val prev = step
        if (prev != null && action != CmdAction.PREV && action != CmdAction.CANCEL && prev.form != null && prev.form.missing(values).isNotEmpty()) { missing = true; return }
        // 2.2.38: with a form loaded and no connection, a tap only reconnects; it never sends.
        if (prev != null && !currentReady) { error = null; connOnly = false; onConnect?.invoke(); connectTries++; return }
        val sending = prev != null && action != CmdAction.PREV && action != CmdAction.CANCEL
        inflight = true; busy = true; error = null; connOnly = false; needsRegister = false; missing = false
        scope.launch {
            runCatching {
                    var s = run(prev, action, values.toMap())
                    // 2.2.27: if Cheogram's register opens with a provider choice, pick JMP and continue to JMP's search.
                    val provider = if (node == JmpNodes.REGISTER && prev == null && !s.done) pc.android.phonelink.jmp.JmpPrefill.providerChoice(s.form) else null
                    val pNext = s.primary
                    if (provider != null && (pNext == CmdAction.NEXT || pNext == CmdAction.COMPLETE)) {
                        runCatching { run(s, pNext, mapOf(provider.first to listOf(provider.second))) }.getOrNull()?.let { s = it }
                    }
                    s
                }
                .onSuccess { s -> if (nodeNow != node) return@onSuccess   // a reply for the command we switched away from
                    step = s; mayHaveSent = false; values.clear(); s.form?.initialValues()?.let { values.putAll(it) }
                    if (node == JmpNodes.REGISTER) pc.android.phonelink.jmp.JmpPrefill.apply(s.form, prefillTel, values)
                    if (portPrefill) pc.android.phonelink.GnPortPrefill.apply(s.form, values)
                    if (s.done && action != CmdAction.CANCEL) onFinished?.invoke(s) }
                .onFailure { e ->
                    if (nodeNow != node) return@onFailure
                    pc.android.phonelink.jmp.JmpConnect.log("jmp_cmd node=$node err=" + pc.android.phonelink.jmp.JmpConnect.tag(e))
                    needsRegister = node == JmpNodes.PORT_IN && e is pc.android.phonelink.jmp.JmpIqException && isFeatureNotImplemented(e.condition)
                    error = jmpCommandError(e, node)
                    if (sending && jmpMayHaveReceived(e)) mayHaveSent = true
                }
            busy = false; inflight = false
        }
    }
    LaunchedEffect(node, ready, connectTries) {
        if (ready) {
            waiting = false
            if (step == null) {
                // 2.2.38: a reconnect only repeats the first load.
                if (!started || error != null) { started = true; go(null) }
            } else {
                // A form is loaded: never send it from here. Clear a connection-only error, keep what was typed, wait for a tap.
                if (connOnly) { error = null; connOnly = false }
                busy = inflight
            }
        } else {
            waiting = true; busy = inflight || step == null; error = null; connOnly = false
            onConnect?.invoke()
            var waited = 0L
            while (waited < waitTimeoutMs && !currentReady) {
                delay(minOf(5_000L, waitTimeoutMs - waited))
                waited += 5_000L
                if (!currentReady && waited < waitTimeoutMs) (onReconnect ?: onConnect)?.invoke()
            }
            if (!currentReady) {
                waiting = false; busy = inflight
                pc.android.phonelink.jmp.JmpConnect.log("jmp_cmd node=$node err=not_online")
                error = if (!phoneOnlineNow) PhoneLinkCopy.OFFLINE_PHONE else PhoneLinkCopy.FORM_OFFLINE
                connOnly = true
            }
        }
    }
    val close = { val s = step; if (s != null && !s.done) scope.launch { runCatching { run(s, CmdAction.CANCEL, emptyMap()) } }; onBack() }
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kl-jmp-cmd-screen"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 2.2.33 HOSS P0-4: KeyLine's plain title, never JMP's raw form title.
        JmpTop(title, "kl-jmp-cmd", { close() })
        val s = step
        val native = s != null && JmpCodeExtract.isCodeCommand(node)
        if (waiting) SpinnerLine(PhoneLinkCopy.CONNECTING_JMP, "kl-jmp-connecting")
        else if (s == null && busy) SpinnerLine(PhoneLinkCopy.FORM_LOADING, "kl-jmp-loading")
        if (s != null && native) {
            // 2.2.33 HOSS P1-9 / P1-10: native cards, no raw JMP form text.
            if (node == JmpNodes.REFERRAL_CODES) JmpCodeExtract.referral(s).let { ReferFriendCard(it.reusable, it.oneTime, it.message, lineNew) }
            else AddLineCard(JmpCodeExtract.lineCode(s), JmpCodeExtract.lineMessage(s), lineNew)
            Primary(PhoneLinkCopy.FORM_CLOSE, "kl-jmp-native-close", onClick = close)
        } else if (s != null) {
            s.notes.forEach { n -> PlCard("kl-jmp-note", if (n.type == "info") KeylineColors.Outline.copy(alpha = 0.6f) else KeylineColors.Amber.copy(alpha = 0.7f)) {
                Text(n.text, color = if (n.type == "error") KeylineColors.Red else KeylineColors.Text, fontSize = 14.sp) } }
            s.form?.let { f ->
                // 2.2.38: JMP's long move text is replaced by two short facts (the choice was made on the screen before).
                if (node == JmpNodes.PORT_IN) { Small(PhoneLinkCopy.MOVE_FACT_BOTH_WORK, "kl-jmp-move-fact-both"); Small(PhoneLinkCopy.MOVE_FACT_SWITCH, "kl-jmp-move-fact-switch") }
                else f.instructions.forEach { Body(it, "kl-jmp-instructions") }
                f.fields.forEach { fld -> FormFieldView(fld, values, missing) }
                if (f.reported.isNotEmpty() || f.items.isNotEmpty()) FormItems(f)
            }
            s.links.forEach { l ->
                PlCard("kl-jmp-link", KeylineColors.Accent.copy(alpha = 0.6f)) {
                    l.desc?.let { Text(it, color = KeylineColors.Text, fontSize = 14.sp) }
                    if (JmpGuide.isCardPayUrl(l.url)) Small(PhoneLinkCopy.CARD_CHARGES_NOTE, "kl-jmp-card-note")   // 2.2.38: card pages only
                    Secondary(PhoneLinkCopy.FORM_OPEN_LINK, "kl-jmp-open-link") { linkOpener.open(l.url) }   // 2.2.35: Custom Tab (browser autofill); PayTab falls back to the in-app sheet
                    Small(PhoneLinkCopy.PAY_ON_JMP)
                }
            }
            if (missing) Text(PhoneLinkCopy.FORM_REQUIRED, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-missing"))
            if (!s.done) {
                if (node == JmpNodes.REGISTER || node == JmpNodes.PORT_IN) ConsentLine(opener)
                if (mayHaveSent) Small(PhoneLinkCopy.SEND_MAYBE_SENT, "kl-jmp-may-have-sent")
                s.primary?.let { a -> Primary(if (a == CmdAction.COMPLETE) PhoneLinkCopy.FORM_DONE else PhoneLinkCopy.FORM_NEXT, "kl-jmp-primary", enabled = !busy && !waiting) { go(a) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (CmdAction.PREV in s.actions) TextButton({ go(CmdAction.PREV) }, Modifier.testTag("kl-jmp-prev"), enabled = !busy && !waiting) { Text(PhoneLinkCopy.FORM_BACK, color = KeylineColors.Text) }
                    TextButton({ close() }, Modifier.testTag("kl-jmp-cancel")) { Text(PhoneLinkCopy.FORM_CANCEL, color = KeylineColors.Muted) }
                }
            } else Primary(PhoneLinkCopy.FORM_CLOSE, "kl-jmp-close", onClick = onBack)
        }
        error?.let { e ->
            Text(e, color = KeylineColors.Red, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-error"))
            if (needsRegister && onNeedsRegister != null) {
                Primary(PhoneLinkCopy.GET_NUMBER, "kl-jmp-port-get-temp", onClick = onNeedsRegister)
            } else {
                Secondary(PhoneLinkCopy.FORM_RETRY, "kl-jmp-retry") {
                    if (!currentReady) { error = null; connOnly = false; onConnect?.invoke(); connectTries++ }
                    else if (step == null) go(null)
                    else { error = null; connOnly = false }   // 2.2.38: a loaded form is never sent from here; sending takes a tap on the button
                }
            }
        }
    }
}

@Composable
internal fun FormFieldView(f: FormField, values: MutableMap<String, List<String>>, showMissing: Boolean) {
    val name = f.name
    // 2.2.33 HOSS P0-4: plain labels for known JMP fields.
    val label = plainFieldLabel(f) + if (f.required) " *" else ""
    val tag = "kl-jmp-f-${name ?: "fixed"}"
    val cur = name?.let { values[it] } ?: f.values
    val err = if (showMissing && f.required && cur.none { it.isNotBlank() } && f.type !in setOf(FieldType.FIXED, FieldType.HIDDEN, FieldType.BOOLEAN)) PhoneLinkCopy.FORM_REQUIRED else null
    when (f.type) {
        FieldType.HIDDEN -> {}
        FieldType.FIXED -> f.values.forEach { Body(it, tag) }
        FieldType.TEXT_SINGLE, FieldType.JID_SINGLE, FieldType.TEXT_PRIVATE -> Column {
            // 2.2.24: single line, Done key, no Return; phone / number fields get the phone keypad.
            val phone = f.type != FieldType.TEXT_PRIVATE && jmpPhoneField(f)
            field(cur.firstOrNull() ?: "", { v -> name?.let { values[it] = listOf(regOneLine(v)) } }, label, tag, secret = f.type == FieldType.TEXT_PRIVATE, error = err,
                keyboard = if (phone) KeyboardType.Phone else KeyboardType.Text, imeAction = ImeAction.Done, code = name == "code" && f.type == FieldType.TEXT_SINGLE)
            f.desc?.let { Small(it) }
        }
        FieldType.TEXT_MULTI, FieldType.JID_MULTI -> Column {
            if (jmpPhoneField(f)) {
                // 2.2.24: a phone / number field never takes a Return, even if JMP marks it multi-line.
                field(cur.joinToString(""), { v -> name?.let { values[it] = listOf(regOneLine(v)) } }, label, tag, error = err,
                    keyboard = KeyboardType.Phone, imeAction = ImeAction.Done)
            } else field(cur.joinToString("\n"), { v -> name?.let { values[it] = v.split('\n') } }, label, tag, error = err, singleLine = false)
            f.desc?.let { Small(it) }
        }
        FieldType.BOOLEAN -> Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(f.title, color = KeylineColors.Text, fontSize = 15.sp); f.desc?.let { Small(it) } }
            Switch(checked = DataForm.boolValue(cur.firstOrNull()) == "true", onCheckedChange = { c -> name?.let { values[it] = listOf(c.toString()) } },
                colors = SwitchDefaults.colors(checkedTrackColor = KeylineColors.Accent, checkedThumbColor = KeylineColors.AccentInk))
        }
        FieldType.LIST_SINGLE -> Column(Modifier.testTag(tag)) {
            Text(label, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            f.desc?.let { Small(it) }
            f.options.forEach { o ->
                Row(Modifier.fillMaxWidth().clickable { name?.let { values[it] = listOf(o.value) } }.testTag("${tag}-${o.value}"), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = cur.firstOrNull() == o.value, onClick = { name?.let { values[it] = listOf(o.value) } }, colors = RadioButtonDefaults.colors(selectedColor = KeylineColors.Accent))
                    Text(o.label, color = KeylineColors.Text, fontSize = 15.sp)
                }
            }
            err?.let { Text(it, color = KeylineColors.Red, fontSize = 12.sp) }
        }
        FieldType.LIST_MULTI -> Column(Modifier.testTag(tag)) {
            Text(label, color = KeylineColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            f.desc?.let { Small(it) }
            f.options.forEach { o ->
                val on = o.value in cur
                Row(Modifier.fillMaxWidth().testTag("${tag}-${o.value}"), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = { c -> name?.let { values[it] = if (c) cur + o.value else cur - o.value } }, colors = CheckboxDefaults.colors(checkedColor = KeylineColors.Accent))
                    Text(o.label, color = KeylineColors.Text, fontSize = 15.sp)
                }
            }
        }
    }
}

/** Read-only result table (reported + items). */
@Composable
private fun FormItems(f: DataForm) = PlCard("kl-jmp-items") {
    val cols = f.reported.ifEmpty { f.items.firstOrNull() ?: emptyList() }
    f.items.forEachIndexed { i, item ->
        if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(KeylineColors.Outline))
        cols.forEach { c ->
            val v = item.firstOrNull { it.name == c.name }?.values?.joinToString(", ") ?: ""
            Row { Text(c.title, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.weight(0.4f)); Text(v, color = KeylineColors.Text, fontSize = 13.sp, modifier = Modifier.weight(0.6f)) }
        }
    }
}

/**
 * 2.2.22: JMP account menu in plain English. Maps JMP's command nodes to short labels; commands already shown as
 * buttons (Get a number, Port in a number, Call settings) and anything not meant for users are left out, so no raw
 * XMPP command names or JMP's emoji names reach the screen.
 */
object JmpMenuLabels {
    val LABELS: List<Pair<String, String>> = listOf(
        "transactions" to "Billing",
        "top up" to "Add Credit",
        "alt top up" to "Add Credit Another Way",
        "credit cards" to "Payment Cards",
        "plan settings" to "Plan",
        "ogm" to "Voicemail",
        "info" to "Account Info",
        "cdrs" to "Call Log",
        "set-port-out-pin" to "Port-out PIN",
        "referral codes" to "Refer a friend",
        "subaccount" to "Add a 2nd line",
        "migrate billing" to "Switch Billing",
        "terminate account" to "Cancel Account",
    )

    /** (node, plain label) for the commands JMP listed, in menu order. */
    fun items(available: List<Pair<String, String>>): List<Pair<String, String>> {
        val nodes = available.map { it.first }.toSet()
        return LABELS.filter { it.first in nodes }
    }
}

/** 2.2.24: a JMP form field that holds a phone number (name or title says tel, phone or number). */
internal fun jmpPhoneField(f: FormField): Boolean {
    val key = ((f.name ?: "") + " " + f.title).lowercase()
    return f.type != FieldType.JID_SINGLE && f.type != FieldType.JID_MULTI && Regex("\\b(tel|telephone|phone|number)\\b").containsMatchIn(key)
}

/** 2.2.33 HOSS P0-4: plain-English labels for known JMP form fields; otherwise JMP's label. */
internal fun plainFieldLabel(f: pc.android.phonelink.jmp.FormField): String {
    val key = ((f.name ?: "") + " " + (f.label ?: "")).lowercase()
    return when {
        "jabber" in key || key.trim() == "jid" -> PhoneLinkCopy.ACCOUNT_ID
        "pin" in key.split(' ', '_', '-') -> "Transfer PIN"
        else -> f.title
    }
}

private fun threadAtNewest(state: androidx.compose.foundation.lazy.LazyListState): Boolean {
    val info = state.layoutInfo
    if (info.totalItemsCount == 0) return true
    val last = info.visibleItemsInfo.lastOrNull() ?: return false
    return last.index == info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + 1
}

private fun threadContentStamp(state: androidx.compose.foundation.lazy.LazyListState): Long {
    val info = state.layoutInfo
    var stamp = info.totalItemsCount.toLong()
    for (item in info.visibleItemsInfo) {
        stamp = stamp * 31 + item.index
        stamp = stamp * 31 + item.size
        stamp = stamp * 31 + item.offset
    }
    stamp = stamp * 31 + info.viewportEndOffset
    return stamp
}
