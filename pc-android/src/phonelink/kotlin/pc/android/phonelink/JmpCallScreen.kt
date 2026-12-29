package pc.android.phonelink

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpAddress
import pc.android.phonelink.jmp.call.JmpCall

/** Call-screen icons: Material Icons path data (Google, Apache-2.0), drawn here because only material-icons-core ships. */
internal object CallIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(d), fill = SolidColor(Color.White)).build()
    val Call = icon("call", "M20.01 15.38c-1.23 0-2.42-.2-3.53-.56-.35-.12-.74-.03-1.01.24l-1.57 1.97c-2.83-1.35-5.48-3.9-6.89-6.83l1.95-1.66c.27-.28.35-.67.24-1.02-.37-1.11-.56-2.3-.56-3.53 0-.54-.45-.99-.99-.99H4.19C3.65 3 3 3.24 3 3.99 3 13.28 10.73 21 20.01 21c.71 0 .99-.63.99-1.18v-3.45c0-.54-.45-.99-.99-.99z")
    val CallEnd = icon("call_end", "M12 9c-1.6 0-3.15.25-4.6.72v3.1c0 .39-.23.74-.56.9-.98.49-1.87 1.12-2.66 1.85-.18.18-.43.28-.7.28-.28 0-.53-.11-.71-.29L.29 13.08c-.18-.17-.29-.42-.29-.7 0-.28.11-.53.29-.71C3.34 8.78 7.46 7 12 7s8.66 1.78 11.71 4.67c.18.18.29.43.29.71 0 .28-.11.53-.29.71l-2.48 2.48c-.18.18-.43.29-.71.29-.27 0-.52-.11-.7-.28-.79-.74-1.69-1.36-2.67-1.85-.33-.16-.56-.5-.56-.9v-3.1C15.15 9.25 13.6 9 12 9z")
    val Mic = icon("mic", "M12 14c1.66 0 2.99-1.34 2.99-3L15 5c0-1.66-1.34-3-3-3S9 3.34 9 5v6c0 1.66 1.34 3 3 3zm5.3-3c0 3-2.54 5.1-5.3 5.1S6.7 14 6.7 11H5c0 3.41 2.72 6.23 6 6.72V21h2v-3.28c3.28-.48 6-3.3 6-6.72h-1.7z")
    val MicOff = icon("mic_off", "M19 11h-1.7c0 .74-.16 1.43-.43 2.05l1.23 1.23c.56-.98.9-2.09.9-3.28zm-4.02.17c0-.06.02-.11.02-.17V5c0-1.66-1.34-3-3-3S9 3.34 9 5v.18l5.98 5.99zM4.27 3L3 4.27l6.01 6.01V11c0 1.66 1.33 3 2.99 3 .22 0 .44-.03.65-.08l1.66 1.66c-.71.33-1.5.52-2.31.52-2.76 0-5.3-2.1-5.3-5.1H5c0 3.41 2.72 6.23 6 6.72V21h2v-3.28c.91-.13 1.77-.45 2.54-.9L19.73 21 21 19.73 4.27 3z")
    val Speaker = icon("volume_up", "M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z")
    val Person = icon("person", "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z")
    val Dialpad = icon("dialpad", "M12 19c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zM6 1c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm12-8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm-6 8c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0-6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm-6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0-6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z")
}

fun callStatusText(c: JmpCall, nowMs: Long): String = when (c.state) {
    JmpCall.State.CALLING -> PhoneLinkCopy.CALL_CALLING
    JmpCall.State.RINGING_OUT -> PhoneLinkCopy.CALL_RINGING
    JmpCall.State.INCOMING -> PhoneLinkCopy.CALL_INCOMING
    JmpCall.State.CONNECTING -> PhoneLinkCopy.CALL_CONNECTING
    JmpCall.State.ACTIVE -> c.connectedAtMs?.let { val s = ((nowMs - it) / 1000).coerceAtLeast(0); "%d:%02d".format(s / 60, s % 60) } ?: ""
    JmpCall.State.ENDED -> c.error ?: PhoneLinkCopy.CALL_ENDED
    JmpCall.State.FAILED -> PhoneLinkCopy.CALL_FAILED
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, tag: String, bg: Color, size: Dp = 64.dp, tint: Color = Color.White, onClick: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(size).clip(CircleShape).background(bg).clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(size * 0.45f))
        }
        Text(label, color = KeylineColors.Muted, fontSize = 12.sp)
    }

@Composable
private fun Toggle(icon: ImageVector, label: String, tag: String, on: Boolean, onClick: () -> Unit) =
    RoundButton(icon, label, tag, if (on) KeylineColors.Text else KeylineColors.SurfaceHigh, 60.dp, if (on) KeylineColors.Obsidian else KeylineColors.Text, onClick)

/**
 * JMP call screen (outgoing, incoming, in call, ended/error). KeyLine-styled like its own call screen; JMP is named on it,
 * and 14.1's exact not-end-to-end / No 911 notice (PhoneLinkCopy.JMP_NOT_E2E) is always visible.
 */
@Composable
fun JmpCallScreen(
    call: JmpCall,
    onAccept: () -> Unit, onDecline: () -> Unit, onHangUp: () -> Unit,
    onMute: (Boolean) -> Unit, onSpeaker: (Boolean) -> Unit, onDigit: (Char) -> Unit, onClose: () -> Unit,
    startWithKeypad: Boolean = false, nowMs: () -> Long = { System.currentTimeMillis() },
    /** 2.2.33 HOSS P0-5.4: "Call again" after a connect failure. */
    onCallAgain: (() -> Unit)? = null,
) {
    var keypad by remember(call.sid) { mutableStateOf(startWithKeypad) }
    var typed by remember(call.sid) { mutableStateOf("") }
    var now by remember { mutableStateOf(nowMs()) }
    LaunchedEffect(call.state) { while (call.state == JmpCall.State.ACTIVE) { now = nowMs(); delay(1000) } }
    val live = call.live
    val incoming = call.state == JmpCall.State.INCOMING
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val shortIncoming = incoming && screenHeight < 700
    val compactIncoming = incoming
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().padding(horizontal = 20.dp, vertical = 24.dp).testTag("kl-jmp-call-screen"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(PhoneLinkCopy.CALL_TITLE, color = KeylineColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            ByJmp()
        }
        // 2.2.54: on a small phone with system bars, the in-call content was taller than the screen and pushed Hang up
        // out of reach. Everything above the notice now sits in an area that shrinks and scrolls, so the notice and
        // the Hang up controls stay pinned at the bottom. Incoming keeps its old layout.
        val pinBottom = !incoming
        // 2.2.54: short phones in a call use the smaller circle and gaps, so the name, number and timer stay visible
        // above the pinned Hang up controls without scrolling.
        val compactActive = pinBottom && screenHeight < 700
        val compactTop = compactIncoming || compactActive
        val topContent: @Composable ColumnScope.() -> Unit = {
        Spacer(Modifier.height(if (keypad && live) 8.dp else if (compactTop) 8.dp else 18.dp))
        if (keypad && live) {
            Text(typed.ifEmpty { JmpAddress.pretty(call.number) }, color = KeylineColors.Text, fontSize = if (typed.isEmpty()) 20.sp else 28.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.testTag("kl-jmp-call-typed"))
            Text(callStatusText(call, now), color = KeylineColors.Muted, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Column(if (pinBottom) Modifier else Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                listOf("123", "456", "789", "*0#").forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        row.forEach { d ->
                            Box(Modifier.size(50.dp).clip(CircleShape).background(KeylineColors.Surface).border(1.dp, KeylineColors.Outline, CircleShape)
                                .clickable(enabled = call.state == JmpCall.State.ACTIVE) { typed = (typed + d).takeLast(24); onDigit(d) }.testTag("kl-jmp-key-" + (if (d == '*') "star" else if (d == '#') "hash" else d.toString())),
                                contentAlignment = Alignment.Center) { Text(d.toString(), color = KeylineColors.Text, fontSize = 24.sp) }
                        }
                    }
                }
            }
        } else {
            if (shortIncoming) {
                // Short phones: keep all caller details above the centered call buttons.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                        val initials = callAvatarInitials(JmpContacts.nameFor(call.number, LocalContactNames.current))
                        if (initials != null) Text(initials, color = KeylineColors.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("kl-jmp-call-avatar-initials"))
                        else Icon(CallIcons.Person, null, tint = KeylineColors.Accent, modifier = Modifier.size(30.dp).testTag("kl-jmp-call-avatar-person"))
                    }
                    Column(Modifier.weight(1f)) {
                        JmpContacts.nameFor(call.number, LocalContactNames.current)?.let { n ->
                            Text(n, color = KeylineColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.testTag("kl-jmp-call-name"))
                        }
                        Text(JmpAddress.pretty(call.number), color = KeylineColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("kl-jmp-call-number"))
                        Text(callStatusText(call, now), color = KeylineColors.Muted, fontSize = 16.sp, modifier = Modifier.testTag("kl-jmp-call-status"))
                    }
                }
            } else {
            Spacer(Modifier.height(if (compactTop) 4.dp else 12.dp))
            Box(Modifier.size(if (compactTop) 64.dp else 112.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh), contentAlignment = Alignment.Center) {
                // Fix: the circle shows the contact's initials, or a person icon when there is no name. Never digits.
                val initials = callAvatarInitials(JmpContacts.nameFor(call.number, LocalContactNames.current))
                if (initials != null) Text(initials, color = KeylineColors.Accent, fontSize = if (compactTop) 26.sp else 40.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("kl-jmp-call-avatar-initials"))
                else Icon(CallIcons.Person, null, tint = KeylineColors.Accent, modifier = Modifier.size(if (compactTop) 36.dp else 60.dp).testTag("kl-jmp-call-avatar-person"))
            }
            Spacer(Modifier.height(if (compactTop) 6.dp else 18.dp))
            JmpContacts.nameFor(call.number, LocalContactNames.current)?.let { n ->
                Text(n, color = KeylineColors.Text, fontSize = if (compactIncoming) 22.sp else 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = if (incoming) 1 else Int.MAX_VALUE, modifier = Modifier.testTag("kl-jmp-call-name"))
            }
            Text(JmpAddress.pretty(call.number), color = KeylineColors.Text, fontSize = if (compactIncoming) 22.sp else 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                modifier = Modifier.testTag("kl-jmp-call-number"))
            Spacer(Modifier.height(6.dp))
            Text(callStatusText(call, now), color = if (call.state == JmpCall.State.FAILED) KeylineColors.Red else KeylineColors.Muted, fontSize = 16.sp,
                modifier = Modifier.testTag("kl-jmp-call-status"))
            }
            if (call.state == JmpCall.State.FAILED && call.error != null) {
                Spacer(Modifier.height(14.dp))
                Text(call.error, color = KeylineColors.Text, fontSize = 14.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x33FF6B78)).border(1.dp, KeylineColors.Red, RoundedCornerShape(14.dp))
                        .padding(12.dp).testTag("kl-jmp-call-error"))
            }
            // Call fix: hidden technical reason, tap to show, tap again to copy.
            if (call.state == JmpCall.State.FAILED && call.detail != null) {
                var shown by remember(call.sid) { mutableStateOf(false) }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                Spacer(Modifier.height(8.dp))
                Text(if (shown) "Details: " + call.detail else "Details", color = KeylineColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.clickable {
                        if (!shown) shown = true
                        else (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("KeyLine", call.error.orEmpty() + " | " + call.detail))
                    }.padding(6.dp).testTag("kl-jmp-call-details"))
            }
            if (onCallAgain != null && call.state == JmpCall.State.FAILED) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(KeylineColors.Accent).clickable(onClick = onCallAgain)
                    .padding(horizontal = 24.dp, vertical = 12.dp).testTag("kl-jmp-call-again"), contentAlignment = Alignment.Center) {
                    Text(PhoneLinkCopy.CALL_AGAIN, color = KeylineColors.AccentInk, fontWeight = FontWeight.Bold)
                }
            }
            if (!pinBottom) Spacer(Modifier.weight(1f))
        }
        }
        if (pinBottom) PinnedTopArea(center = keypad && live, content = topContent) else topContent()
        // 14.1 notice, exact text, on every call screen (includes No 911).
        Text(PhoneLinkCopy.JMP_NOT_E2E, color = KeylineColors.Amber, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 16.sp, modifier = Modifier.testTag("kl-jmp-call-notice"))
        Spacer(Modifier.height(if (keypad && live) 10.dp else 18.dp))
        when {
            incoming -> Unit
            live -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Toggle(if (call.muted) CallIcons.MicOff else CallIcons.Mic, PhoneLinkCopy.CALL_MUTE, "kl-jmp-call-mute", call.muted) { onMute(!call.muted) }
                    Toggle(CallIcons.Dialpad, PhoneLinkCopy.CALL_KEYPAD, "kl-jmp-call-keypad", keypad) { keypad = !keypad }
                    Toggle(CallIcons.Speaker, PhoneLinkCopy.CALL_SPEAKER, "kl-jmp-call-speaker", call.speaker) { onSpeaker(!call.speaker) }
                }
                RoundButton(CallIcons.CallEnd, PhoneLinkCopy.CALL_HANG_UP, "kl-jmp-call-hangup", KeylineColors.Red, 72.dp, onClick = onHangUp)
            }
            else -> Box(Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(KeylineColors.SurfaceHigh).clickable(onClick = onClose).testTag("kl-jmp-call-close"),
                contentAlignment = Alignment.Center) { Text(PhoneLinkCopy.CALL_CLOSE, color = KeylineColors.Text, fontWeight = FontWeight.Bold) }
        }
    }
    if (incoming) JmpIncomingCallButtons(onAccept, onDecline)
    }
}

/**
 * 2.2.54: takes the space left above the notice and call controls. When its content is taller than that space, the
 * content scrolls instead of pushing the controls off the screen. [center] centers the content vertically when it fits
 * (keypad). Must be called from a Column.
 */
@Composable
private fun ColumnScope.PinnedTopArea(center: Boolean, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).testTag("kl-jmp-call-top"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (center) Arrangement.Center else Arrangement.Top,
            content = content,
        )
    }
}

@Composable
private fun JmpIncomingCallButtons(onAccept: () -> Unit, onDecline: () -> Unit) {
    val leftHanded = pc.android.home.KeylineCallHandedness.leftHanded()
    androidx.compose.ui.layout.Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Box(Modifier.size(64.dp).clip(CircleShape).background(KeylineColors.Red)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onDecline).testTag("kl-jmp-call-decline"),
                contentAlignment = Alignment.Center) {
                Icon(CallIcons.CallEnd, PhoneLinkCopy.CALL_DECLINE, tint = Color(0xFF04140C), modifier = Modifier.size(64.dp * 0.45f))
            }
            Text(PhoneLinkCopy.CALL_DECLINE, color = KeylineColors.Muted, fontSize = 12.sp,
                modifier = Modifier.clearAndSetSemantics { })
            Box(Modifier.size(92.dp).clip(CircleShape).background(KeylineColors.AccentDeep)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onAccept).testTag("kl-jmp-call-answer"),
                contentAlignment = Alignment.Center) {
                Icon(CallIcons.Call, "Accept", tint = Color(0xFF04140C), modifier = Modifier.size(92.dp * 0.45f))
            }
            Text("Accept", color = KeylineColors.Muted, fontSize = 12.sp,
                modifier = Modifier.clearAndSetSemantics { })
        }
    ) { items, constraints ->
        val p = items.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)) }
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        layout(w, h) {
            val margin = 20.dp.roundToPx()
            val gap = 6.dp.roundToPx()
            val right = if (leftHanded) margin else w - margin - p[2].width
            val left = if (leftHanded) w - margin - p[0].width else margin
            p[0].place(left, (h - p[0].height) / 2)
            p[1].place(left + (p[0].width - p[1].width) / 2, (h + p[0].height) / 2 + gap)
            p[2].place(right, (h - p[2].height) / 2)
            p[3].place(right + (p[2].width - p[3].width) / 2, (h + p[2].height) / 2 + gap)
        }
    }
}

/**
 * Fix: initials for the call-screen circle: first letter of the first and last word of the contact name, capitals.
 * Null when there is no name or no letters in it, so the screen shows a person icon instead. Never digits.
 */
internal fun callAvatarInitials(name: String?): String? {
    val words = name?.trim()?.split(Regex("\\s+"))?.mapNotNull { w -> w.firstOrNull { it.isLetter() } } ?: return null
    if (words.isEmpty()) return null
    val picked = if (words.size == 1) words else listOf(words.first(), words.last())
    return picked.joinToString("") { it.uppercaseChar().toString() }
}
