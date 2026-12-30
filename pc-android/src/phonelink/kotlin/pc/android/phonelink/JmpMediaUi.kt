package pc.android.phonelink

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import pc.android.phonelink.jmp.JmpImagePrep
import pc.android.phonelink.jmp.JmpLinks
import pc.android.phonelink.jmp.JmpMedia
import pc.android.phonelink.jmp.JmpMediaPolicy
import pc.android.phonelink.jmp.JmpText
import pc.android.phonelink.jmp.JmpVoiceRecorder
import pc.android.home.KeylineColors
import java.io.File

/** 2.2.41: id suffix of the separate text record that carries a picture's or voice message's caption. */
internal const val JMP_CAPTION_SUFFIX = ":cap"

/**
 * 2.2.41: ids of caption records ("<media id>:cap") that the thread must not draw as their own bubble, because the
 * picture or voice message they belong to already shows the same caption under it. The record itself stays saved
 * (sending, retry, restart). A caption record is still drawn when its media message is gone, or when that media
 * message does not show the caption (a copy from another device carries the link, not the caption).
 */
internal fun hiddenCaptionIds(texts: List<JmpText>): Set<String> {
    val mediaById = texts.filter { it.out && it.media != null }.associateBy { it.id }
    return texts.filter { t ->
        if (!t.out || t.media != null || !t.id.endsWith(JMP_CAPTION_SUFFIX)) return@filter false
        val m = mediaById[t.id.removeSuffix(JMP_CAPTION_SUFFIX)] ?: return@filter false
        m.thread == t.thread && m.body.isNotBlank() && m.body != m.media?.url && m.body == t.body
    }.map { it.id }.toSet()
}

/** The caption record of media message [mediaId], if it is saved. */
internal fun captionRecordOf(texts: List<JmpText>, mediaId: String): JmpText? =
    texts.firstOrNull { it.out && it.media == null && it.id == mediaId + JMP_CAPTION_SUFFIX }

/** Short preview label for a JmpText in thread lists when body is empty. */
fun JmpText.previewSnippet(): String = previewSnippet(emptyList())

/** As [previewSnippet]; with [all] given, a caption record whose picture shows the caption previews as that picture. */
fun JmpText.previewSnippet(all: List<JmpText>): String {
    if (all.isNotEmpty() && id in hiddenCaptionIds(all)) {
        val m = all.firstOrNull { it.out && it.id == id.removeSuffix(JMP_CAPTION_SUFFIX) }
        if (m != null && m.body.isBlank()) return m.previewSnippet()
    }
    if (body.isNotBlank()) return body
    val m = media ?: return ""
    return when (m.kind) {
        JmpMedia.Kind.IMAGE -> PhoneLinkCopy.MEDIA_PHOTO
        JmpMedia.Kind.AUDIO -> PhoneLinkCopy.MEDIA_VOICE
        JmpMedia.Kind.VOICEMAIL -> if (!m.transcript.isNullOrBlank()) PhoneLinkCopy.VOICEMAIL_LABEL + ": " + m.transcript else PhoneLinkCopy.VOICEMAIL_LABEL
        JmpMedia.Kind.FILE -> PhoneLinkCopy.MEDIA_FILE
    }
}

fun formatDurationMs(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    val m = sec / 60L
    val s = sec % 60L
    return m.toString() + ":" + s.toString().padStart(2, '0')
}

/** Material filled microphone vector matching normal chat ic_keyboard_voice_filled (36dp inside 60dp circle). */
internal val KeylineMicIcon: ImageVector by lazy {
    ImageVector.Builder(name = "MicFilled", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.NonZero) {
            moveTo(12f, 14f)
            curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f)
            verticalLineTo(5f)
            curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f)
            reflectiveCurveTo(9f, 3.34f, 9f, 5f)
            verticalLineTo(11f)
            curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f)
            close()
            moveTo(17f, 11f)
            curveTo(17f, 13.76f, 14.76f, 16f, 12f, 16f)
            reflectiveCurveTo(7f, 13.76f, 7f, 11f)
            horizontalLineTo(5f)
            curveTo(5f, 14.53f, 7.61f, 17.43f, 11f, 17.92f)
            verticalLineTo(21f)
            horizontalLineTo(13f)
            verticalLineTo(17.92f)
            curveTo(16.39f, 17.43f, 19f, 14.53f, 19f, 11f)
            horizontalLineTo(17f)
            close()
        }
    }.build()
}

/**
 * Mirrors VoiceMicDims + VoiceMicGesture from KeyLine normal chat (SendMsgView.kt / VoiceMicGesture.kt).
 * pc-android cannot depend on common (common depends on pc-android), so the exact constants and state machine live here.
 */
object JmpVoiceMicDims {
    const val TOUCH_DP = 60
    const val CIRCLE_DP = 60
    const val ICON_DP = 36
    const val LOCK_THRESHOLD_DP = 64f
    const val CANCEL_THRESHOLD_DP = 100f
    const val SHORT_HOLD_MS = 1000L
    const val MIN_CLIP_MS = 700L
    const val HINT_MS = 1800L
}

enum class JmpMicPhase { Idle, Holding, Decided }
enum class JmpMicAction { None, StartRecording, LockRecording, CancelRecording, FinishAndSend, DiscardShort, FinishAsDraft }
data class JmpMicState(val phase: JmpMicPhase = JmpMicPhase.Idle, val upDp: Float = 0f, val cancelDp: Float = 0f)
data class JmpMicStep(val state: JmpMicState, val action: JmpMicAction)

object JmpVoiceMicGesture {
    fun press(s: JmpMicState): JmpMicStep =
        if (s.phase == JmpMicPhase.Idle) JmpMicStep(JmpMicState(JmpMicPhase.Holding, 0f, 0f), JmpMicAction.StartRecording)
        else JmpMicStep(s, JmpMicAction.None)

    fun drag(s: JmpMicState, upDp: Float, cancelDp: Float): JmpMicStep {
        if (s.phase != JmpMicPhase.Holding) return JmpMicStep(s, JmpMicAction.None)
        val up = upDp.coerceAtLeast(0f)
        val side = cancelDp.coerceAtLeast(0f)
        val lock = up / JmpVoiceMicDims.LOCK_THRESHOLD_DP
        val cancel = side / JmpVoiceMicDims.CANCEL_THRESHOLD_DP
        return when {
            lock >= 1f && lock >= cancel -> JmpMicStep(JmpMicState(JmpMicPhase.Decided, up, side), JmpMicAction.LockRecording)
            cancel >= 1f -> JmpMicStep(JmpMicState(JmpMicPhase.Decided, up, side), JmpMicAction.CancelRecording)
            else -> JmpMicStep(JmpMicState(JmpMicPhase.Holding, up, side), JmpMicAction.None)
        }
    }

    fun release(s: JmpMicState, heldMs: Long): JmpMicStep = when (s.phase) {
        JmpMicPhase.Holding -> if (heldMs < JmpVoiceMicDims.SHORT_HOLD_MS) JmpMicStep(JmpMicState(), JmpMicAction.DiscardShort)
            else JmpMicStep(JmpMicState(), JmpMicAction.FinishAndSend)
        JmpMicPhase.Decided -> JmpMicStep(JmpMicState(), JmpMicAction.None)
        JmpMicPhase.Idle -> JmpMicStep(s, JmpMicAction.None)
    }

    fun touchLost(s: JmpMicState): JmpMicStep = when (s.phase) {
        JmpMicPhase.Holding -> JmpMicStep(JmpMicState(), JmpMicAction.FinishAsDraft)
        JmpMicPhase.Decided -> JmpMicStep(JmpMicState(), JmpMicAction.None)
        JmpMicPhase.Idle -> JmpMicStep(s, JmpMicAction.None)
    }
}

/**
 * Multi-line message input matching KeyLine normal chat (PlatformTextField.android.kt):
 * Sets EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION so Secure Keyboard's Send
 * and dictation-send action posts once, Enter still adds a newline, and blank text does nothing.
 */
@Composable
internal fun JmpChatInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSendAction: () -> Unit,
    modifier: Modifier = Modifier,
    sendEnabled: Boolean = true,
    focusTick: Int = 0,
) {
    val onChangeNow = rememberUpdatedState(onValueChange)
    val onSendNow = rememberUpdatedState(onSendAction)
    val sendEnabledNow = rememberUpdatedState(sendEnabled)
    val textColor = KeylineColors.Text.toArgb()
    val hintColor = KeylineColors.Muted.toArgb()
    val borderColor = KeylineColors.Dim
    val bgColor = KeylineColors.SurfaceHigh

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("kl-jmp-msg-input"),
        contentAlignment = Alignment.CenterStart,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { ctx ->
                EditText(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    maxLines = 16
                    isSingleLine = false
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                    setTextColor(textColor)
                    setHintTextColor(hintColor)
                    hint = placeholder
                    textSize = 15f
                    background = ColorDrawable(Color.Transparent.toArgb())
                    setPadding(0, 0, 0, 0)
                    setText(value)
                    setSelection(value.length)
                    setOnEditorActionListener { v, actionId, _ ->
                        if (actionId == EditorInfo.IME_ACTION_SEND) {
                            if (sendEnabledNow.value && v.text.isNotBlank()) {
                                onSendNow.value()
                            }
                            true
                        } else false
                    }
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            val cur = s?.toString() ?: ""
                            onChangeNow.value(cur)
                        }
                    })
                }
            },
            update = { edit ->
                if (edit.text.toString() != value) {
                    edit.setText(value)
                    edit.setSelection(value.length)
                }
                if (focusTick > 0) {
                    edit.requestFocus()
                    val imm = edit.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.showSoftInput(edit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            },
        )
    }
}

/** Renders text with tappable https:// links while letting HoldTextMenu handle long-press copy. */
@Composable
internal fun JmpLinkText(text: String, onOpenLink: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val spans = remember(text) { JmpLinks.findLinks(text) }
    if (spans.isEmpty()) {
        Text(text, color = KeylineColors.Text, fontSize = 15.sp, modifier = modifier)
        return
    }
    val annotated = remember(text, spans) {
        buildAnnotatedString {
            append(text)
            val linkStyle = TextLinkStyles(
                style = SpanStyle(color = KeylineColors.Accent, textDecoration = TextDecoration.Underline),
            )
            for (sp in spans) {
                val shown = text.substring(sp.range.first, sp.range.last + 1)
                addLink(
                    LinkAnnotation.Clickable(tag = if (sp.phone) "tel" else "link", styles = linkStyle) {
                        if (sp.phone) JmpMediaActions.dialNumber(ctx, shown) else onOpenLink(sp.target)
                    },
                    start = sp.range.first,
                    end = sp.range.last + 1,
                )
            }
        }
    }
    Text(annotated, color = KeylineColors.Text, fontSize = 15.sp, modifier = modifier)
}

/** Bounded in-memory LRU cache for decoded thread images so scrolling never re-decodes on Main. */
private object JmpImageBitmapCache {
    private const val MAX_ENTRIES = 32
    private val map = object : LinkedHashMap<String, ImageBitmap>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > MAX_ENTRIES
    }
    fun get(key: String): ImageBitmap? = synchronized(map) { map[key] }
    fun put(key: String, bmp: ImageBitmap) = synchronized(map) { map[key] = bmp }
}

/** Renders a picture, voice message, voicemail (+ written transcript), or file inside a thread bubble. */
@Composable
internal fun JmpMediaBubble(
    text: JmpText,
    media: JmpMedia,
    isDownloading: Boolean,
    isTrusted: Boolean,
    onLoadMedia: () -> Unit,
    onSaveMedia: (() -> Unit)?,
    onShareMedia: (() -> Unit)?,
    onRetryFile: (() -> Unit)? = null,
    /** 2.2.55: tap a loaded picture to see it full screen. */
    onOpenImage: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("kl-jmp-media-" + text.id)) {
        if (media.kind == JmpMedia.Kind.VOICEMAIL) {
            Text(
                PhoneLinkCopy.VOICEMAIL_LABEL,
                color = KeylineColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("kl-jmp-vm-label-" + text.id),
            )
        }
        val localFile = remember(media.localPath) { media.localPath?.let { File(it) }?.takeIf { it.exists() } }
        when {
            media.kind == JmpMedia.Kind.FILE -> {
                JmpFileChip(text, media, isDownloading, isTrusted, onLoadMedia, onRetryFile)
            }
            localFile != null && media.kind == JmpMedia.Kind.IMAGE -> {
                val cacheKey = remember(localFile.absolutePath) { localFile.absolutePath + "|1024" }
                val bmp by produceState<ImageBitmap?>(initialValue = JmpImageBitmapCache.get(cacheKey), key1 = cacheKey) {
                    if (value == null) {
                        val decoded = withContext(Dispatchers.IO) {
                            runCatching { JmpImagePrep.decodeBounded(localFile, 1024)?.asImageBitmap() }.getOrNull()
                        }
                        if (decoded != null) {
                            JmpImageBitmapCache.put(cacheKey, decoded)
                            value = decoded
                        }
                    }
                }
                val image = bmp
                if (image != null) {
                    Image(
                        bitmap = image,
                        contentDescription = PhoneLinkCopy.MEDIA_PHOTO,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 240.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .then(if (onOpenImage != null) Modifier.tapPicture(text.id, onOpenImage) else Modifier)
                            .testTag("kl-jmp-img-" + text.id),
                    )
                } else {
                    Text(PhoneLinkCopy.MEDIA_PHOTO, color = KeylineColors.Muted, fontSize = 13.sp)
                }
                MediaActionRow(text.id, onSaveMedia, onShareMedia)
            }
            localFile != null && (media.kind == JmpMedia.Kind.AUDIO || media.kind == JmpMedia.Kind.VOICEMAIL) -> {
                InlineAudioPlayer(text.id, localFile, media.durationMs)
                MediaActionRow(text.id, onSaveMedia, onShareMedia)
            }
            isDownloading -> {
                Text(PhoneLinkCopy.LOADING_MEDIA, color = KeylineColors.Muted, fontSize = 13.sp, modifier = Modifier.testTag("kl-jmp-media-loading-" + text.id))
            }
            media.url != null -> {
                val label = if (isTrusted) PhoneLinkCopy.TAP_TO_LOAD_TRUSTED else PhoneLinkCopy.LOAD_MEDIA_PROMPT
                OutlinedButton(
                    onClick = onLoadMedia,
                    modifier = Modifier.testTag("kl-jmp-media-load-" + text.id),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(label, color = KeylineColors.Accent, fontSize = 12.sp)
                }
            }
        }
        if (!media.transcript.isNullOrBlank()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(KeylineColors.Obsidian.copy(alpha = 0.45f))
                    .padding(8.dp)
                    .testTag("kl-jmp-vm-transcript-" + text.id),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(PhoneLinkCopy.VOICEMAIL_TRANSCRIPT, color = KeylineColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(media.transcript, color = KeylineColors.Text, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun MediaActionRow(id: String, onSave: (() -> Unit)?, onShare: (() -> Unit)?) {
    if (onSave == null && onShare == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onSave != null) {
            Text(
                PhoneLinkCopy.SAVE_MEDIA,
                color = KeylineColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onSave).padding(vertical = 2.dp).testTag("kl-jmp-media-save-" + id),
            )
        }
        if (onShare != null) {
            Text(
                PhoneLinkCopy.SHARE_MEDIA,
                color = KeylineColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onShare).padding(vertical = 2.dp).testTag("kl-jmp-media-share-" + id),
            )
        }
    }
}

@Composable
internal fun InlineAudioPlayer(id: String, file: File, fallbackDurationMs: Long) {
    var playing by remember(file.absolutePath) { mutableStateOf(false) }
    var posMs by remember(file.absolutePath) { mutableStateOf(0L) }
    var totalMs by remember(file.absolutePath) { mutableStateOf(fallbackDurationMs.coerceAtLeast(0L)) }
    val playerHolder = remember(file.absolutePath) { arrayOfNulls<MediaPlayer>(1) }

    DisposableEffect(file.absolutePath) {
        onDispose {
            playerHolder[0]?.let { p -> runCatching { p.stop() }; runCatching { p.release() } }
            playerHolder[0] = null
        }
    }

    LaunchedEffect(playing) {
        while (playing) {
            val p = playerHolder[0]
            if (p == null || !runCatching { p.isPlaying }.getOrDefault(false)) {
                playing = false
                break
            }
            posMs = runCatching { p.currentPosition.toLong() }.getOrDefault(posMs)
            delay(200L)
        }
    }

    fun toggle() {
        if (playing) {
            runCatching { playerHolder[0]?.pause() }
            playing = false
        } else {
            val existing = playerHolder[0]
            if (existing != null) {
                runCatching { existing.start(); playing = true }
            } else {
                val p = MediaPlayer()
                val ok = runCatching {
                    p.setDataSource(file.absolutePath)
                    p.prepare()
                    totalMs = p.duration.toLong().coerceAtLeast(fallbackDurationMs)
                    p.setOnCompletionListener {
                        playing = false
                        posMs = 0L
                        runCatching { it.seekTo(0) }
                    }
                    p.start()
                    true
                }.getOrDefault(false)
                if (ok) { playerHolder[0] = p; playing = true } else { runCatching { p.release() } }
            }
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KeylineColors.Obsidian.copy(alpha = 0.5f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("kl-jmp-audio-" + id),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(KeylineColors.Accent)
                .clickable { toggle() }
                .testTag("kl-jmp-audio-play-" + id),
            contentAlignment = Alignment.Center,
        ) {
            if (playing) {
                Text("❚❚", color = KeylineColors.AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            } else {
                Icon(Icons.Default.PlayArrow, PhoneLinkCopy.MEDIA_PLAY, tint = KeylineColors.AccentInk, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val frac = if (totalMs > 0L) (posMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f
            // Plain bar: starts empty at the left, no dot at the end.
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(KeylineColors.Dim.copy(alpha = 0.4f))) {
                if (frac > 0f) Box(Modifier.fillMaxWidth(frac).height(4.dp).background(KeylineColors.Accent))
            }
            Text(
                formatDurationMs(if (playing || posMs > 0L) posMs else totalMs),
                color = KeylineColors.Muted,
                fontSize = 11.sp,
            )
        }
    }
}

/** 60dp round mic circle matching KeylineMicCircle in normal chat (SendMsgView.kt). */
@Composable
internal fun JmpMicCircle(scale: Float = 1f) {
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(JmpVoiceMicDims.CIRCLE_DP.dp)
            .clip(CircleShape)
            .background(KeylineColors.Accent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(KeylineMicIcon, PhoneLinkCopy.VOICE_RECORD, tint = KeylineColors.AccentInk, modifier = Modifier.size(JmpVoiceMicDims.ICON_DP.dp))
    }
}

/** 60dp round send circle matching the mic slot once text is typed. */
@Composable
internal fun JmpSendCircle(onClick: () -> Unit) {
    Box(
        Modifier
            .size(JmpVoiceMicDims.CIRCLE_DP.dp)
            .clip(CircleShape)
            .background(KeylineColors.Accent)
            .clickable(onClick = onClick)
            .testTag("kl-jmp-send"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Send, PhoneLinkCopy.SEND, tint = KeylineColors.AccentInk, modifier = Modifier.size(26.dp))
    }
}

/**
 * Compose bar matching normal chat: photo button, JmpChatInput (IME_ACTION_SEND | IME_FLAG_NO_ENTER_ACTION),
 * and the 60dp voice mic button (hold to record, slide up for hands-free lock, slide left to cancel) which
 * swaps for the 60dp Send button as soon as text is typed.
 */
@Composable
internal fun JmpComposeBar(
    msg: String,
    onMsgChange: (String) -> Unit,
    onSendText: () -> Unit,
    onPickPhoto: (() -> Unit)?,
    onSendVoice: ((File, Long) -> Unit)?,
    mediaDir: File,
    focusTick: Int = 0,
    onTakePhoto: (() -> Unit)? = null,
    onPickFile: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val dens = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val recorder = remember(mediaDir) { JmpVoiceRecorder(ctx, mediaDir) }
    var micState by remember { mutableStateOf(JmpMicState()) }
    var lockedRecording by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<JmpVoiceRecorder.Recorded?>(null) }
    var elapsedMs by remember { mutableStateOf(0L) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hasMicPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPerm = granted
        if (!granted) hint = PhoneLinkCopy.CALL_MIC_OFF
    }

    DisposableEffect(Unit) {
        onDispose { recorder.stopAndDiscard() }
    }

    val activeRecording = micState.phase == JmpMicPhase.Holding || lockedRecording
    LaunchedEffect(activeRecording) {
        if (!activeRecording) return@LaunchedEffect
        while (activeRecording) {
            delay(250L)
            elapsedMs += 250L
            if (elapsedMs >= JmpMediaPolicy.MAX_AUDIO_DURATION_MS) {
                draft = recorder.stop()
                lockedRecording = false
                micState = JmpMicState()
                break
            }
        }
    }

    LaunchedEffect(hint) {
        if (hint != null) {
            delay(JmpVoiceMicDims.HINT_MS)
            hint = null
        }
    }

    fun dispatch(step: JmpMicStep) {
        micState = step.state
        when (step.action) {
            JmpMicAction.StartRecording -> {
                hint = null; elapsedMs = 0L; draft = null
                if (recorder.start() == null) {
                    micState = JmpMicState()
                    hint = PhoneLinkCopy.VOICE_FAILED
                }
            }
            JmpMicAction.LockRecording -> { lockedRecording = true }
            JmpMicAction.CancelRecording -> { recorder.stopAndDiscard(); lockedRecording = false; elapsedMs = 0L }
            JmpMicAction.DiscardShort -> { recorder.stopAndDiscard(); lockedRecording = false; elapsedMs = 0L; hint = PhoneLinkCopy.VOICE_HOLD_HINT }
            JmpMicAction.FinishAndSend -> {
                val rec = recorder.stop()
                lockedRecording = false; elapsedMs = 0L
                if (rec != null && rec.durationMs >= JmpVoiceMicDims.MIN_CLIP_MS) onSendVoice?.invoke(rec.file, rec.durationMs)
                else { rec?.file?.delete(); hint = PhoneLinkCopy.VOICE_HOLD_HINT }
            }
            JmpMicAction.FinishAsDraft -> {
                draft = recorder.stop()
                lockedRecording = false; elapsedMs = 0L
            }
            JmpMicAction.None -> {}
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hint != null) {
            Text(hint!!, color = KeylineColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp).testTag("kl-jmp-voice-hint"))
        }
        when {
            draft != null -> {
                val rec = draft!!
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh).padding(10.dp).testTag("kl-jmp-voice-draft"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    InlineAudioPlayer("draft", rec.file, rec.durationMs)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { runCatching { rec.file.delete() }; draft = null }, modifier = Modifier.testTag("kl-jmp-voice-discard")) {
                            Icon(Icons.Default.Close, PhoneLinkCopy.VOICE_CANCEL, tint = KeylineColors.Muted)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onSendVoice?.invoke(rec.file, rec.durationMs); draft = null }, modifier = Modifier.testTag("kl-jmp-voice-send"), colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) {
                            Icon(Icons.Default.Send, PhoneLinkCopy.VOICE_SEND, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(PhoneLinkCopy.VOICE_SEND, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            lockedRecording -> {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh).padding(horizontal = 12.dp, vertical = 8.dp).testTag("kl-jmp-voice-locked"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("● " + formatDurationMs(elapsedMs), color = KeylineColors.Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { recorder.stopAndDiscard(); lockedRecording = false; elapsedMs = 0L }, modifier = Modifier.testTag("kl-jmp-voice-cancel")) {
                        Text(PhoneLinkCopy.VOICE_CANCEL, color = KeylineColors.Muted)
                    }
                    Button(onClick = { draft = recorder.stop(); lockedRecording = false }, modifier = Modifier.testTag("kl-jmp-voice-stop"), colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.SurfaceHigh, contentColor = KeylineColors.Text)) {
                        Text(PhoneLinkCopy.VOICE_STOP)
                    }
                    Button(onClick = { val r = recorder.stop(); lockedRecording = false; if (r != null) onSendVoice?.invoke(r.file, r.durationMs) }, modifier = Modifier.testTag("kl-jmp-voice-send"), colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk)) {
                        Text(PhoneLinkCopy.VOICE_SEND, fontWeight = FontWeight.Bold)
                    }
                }
            }
            else -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (micState.phase == JmpMicPhase.Holding) {
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(KeylineColors.SurfaceHigh).padding(horizontal = 12.dp, vertical = 12.dp).testTag("kl-jmp-voice-holding"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("● " + formatDurationMs(elapsedMs), color = KeylineColors.Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("← " + PhoneLinkCopy.VOICE_SLIDE_CANCEL, color = KeylineColors.Muted, fontSize = 13.sp)
                        }
                    } else {
                        if (onPickPhoto != null) {
                            if (onTakePhoto == null && onPickFile == null) {
                                IconButton(onClick = onPickPhoto, modifier = Modifier.size(44.dp).testTag("kl-jmp-attach-photo")) {
                                    Text("+", color = KeylineColors.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                var attachOpen by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { attachOpen = true }, modifier = Modifier.size(44.dp).testTag("kl-jmp-attach-photo")) {
                                        Text("+", color = KeylineColors.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                    }
                                    DropdownMenu(expanded = attachOpen, onDismissRequest = { attachOpen = false }) {
                                        if (onTakePhoto != null) DropdownMenuItem(
                                            text = { Text("Take photo") },
                                            onClick = { attachOpen = false; onTakePhoto() },
                                            modifier = Modifier.testTag("kl-jmp-take-photo"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Gallery") },
                                            onClick = { attachOpen = false; onPickPhoto() },
                                            modifier = Modifier.testTag("kl-jmp-gallery-photo"),
                                        )
                                        if (onPickFile != null) DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text("File")
                                                    Text("Up to 10 MB", color = KeylineColors.Muted, fontSize = 12.sp)
                                                }
                                            },
                                            onClick = { attachOpen = false; onPickFile() },
                                            modifier = Modifier.testTag("kl-jmp-attach-file"),
                                        )
                                    }
                                }
                            }
                        }
                        JmpChatInput(
                            value = msg,
                            onValueChange = onMsgChange,
                            placeholder = PhoneLinkCopy.MSG_HINT,
                            onSendAction = onSendText,
                            modifier = Modifier.weight(1f),
                            focusTick = focusTick,
                        )
                    }
                    if (msg.isNotBlank() || onSendVoice == null) {
                        if (msg.isNotBlank()) {
                            JmpSendCircle(onClick = onSendText)
                        } else {
                            IconButton(onClick = {}, enabled = false, modifier = Modifier.size(JmpVoiceMicDims.TOUCH_DP.dp).testTag("kl-jmp-send")) {
                                Icon(Icons.Default.Send, PhoneLinkCopy.SEND, tint = KeylineColors.Dim)
                            }
                        }
                    } else if (!hasMicPerm) {
                        Box(
                            Modifier.size(JmpVoiceMicDims.TOUCH_DP.dp).clickable { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }.testTag("kl-jmp-record-voice"),
                            contentAlignment = Alignment.Center,
                        ) { JmpMicCircle() }
                    } else {
                        Box(
                            Modifier
                                .size(JmpVoiceMicDims.TOUCH_DP.dp)
                                .testTag("kl-jmp-record-voice")
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        dispatch(JmpVoiceMicGesture.press(micState))
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            if (change == null) {
                                                dispatch(JmpVoiceMicGesture.touchLost(micState))
                                                break
                                            }
                                            if (!change.pressed) {
                                                change.consume()
                                                dispatch(JmpVoiceMicGesture.release(micState, change.uptimeMillis - down.uptimeMillis))
                                                break
                                            }
                                            val up = (down.position.y - change.position.y) / dens.density
                                            val towardStart = (if (rtl) change.position.x - down.position.x else down.position.x - change.position.x) / dens.density
                                            dispatch(JmpVoiceMicGesture.drag(micState, up, towardStart))
                                            change.consume()
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            JmpMicCircle(scale = if (micState.phase == JmpMicPhase.Holding) 1.15f else 1f)
                        }
                    }
                }
            }
        }
    }
}

/** Save/share helpers for downloaded media. Uses MediaStore (no external storage perm on API 29+) and limited FileProvider grants. */
object JmpMediaActions {
    fun openHttpsLink(context: Context, url: String) {
        if (!JmpMediaPolicy.isHttpsUrl(url)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** 2.2.55: opens a tapped web link. https as before; http and www. links open too (www. opens as https). */
    fun openWebLink(context: Context, url: String) {
        val target = JmpLinks.webTarget(url) ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** 2.2.55: a tapped phone number opens the phone app with the number filled in. It never places the call. */
    fun dialNumber(context: Context, shown: String) {
        val digits = shown.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } < 7) return
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(digits))).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun saveToDeviceBlocking(context: Context, text: JmpText): Boolean {
        val media = text.media ?: return false
        val file = media.localPath?.let { File(it) }?.takeIf { it.exists() } ?: return false
        val mime = media.mime ?: if (media.kind == JmpMedia.Kind.IMAGE) "image/jpeg" else "audio/mp4"
        val isImg = mime.startsWith("image/")
        val ext = when (mime) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/gif" -> "gif"; "image/webp" -> "webp"
            "audio/mp4" -> "m4a"; "audio/mpeg" -> "mp3"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; else -> "bin"
        }
        val name = "KeyLine_" + text.atMs + "." + ext
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, if (isImg) Environment.DIRECTORY_PICTURES + "/KeyLine" else Environment.DIRECTORY_MUSIC + "/KeyLine")
                }
                val collection = if (isImg) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                val uri = context.contentResolver.insert(collection, values) ?: return false
                context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
                true
            } else false
        }.getOrDefault(false)
    }

    /** Copies downloaded media into MediaStore on Dispatchers.IO and shows feedback on Main when done. */
    suspend fun saveToDeviceOffMain(context: Context, text: JmpText): Boolean {
        val saved = withContext(Dispatchers.IO) { saveToDeviceBlocking(context, text) }
        if (saved) {
            withContext(Dispatchers.Main.immediate) {
                Toast.makeText(context, PhoneLinkCopy.MEDIA_SAVED, Toast.LENGTH_SHORT).show()
            }
        }
        return saved
    }

    fun saveToDevice(context: Context, text: JmpText): Boolean {
        val saved = saveToDeviceBlocking(context, text)
        if (saved) Toast.makeText(context, PhoneLinkCopy.MEDIA_SAVED, Toast.LENGTH_SHORT).show()
        return saved
    }

    fun shareFile(context: Context, text: JmpText): Boolean {
        val media = text.media ?: return false
        val file = media.localPath?.let { File(it) }?.takeIf { it.exists() } ?: return false
        val mime = media.mime ?: if (media.kind == JmpMedia.Kind.IMAGE) "image/jpeg" else "audio/mp4"
        return runCatching {
            val authority = context.packageName + ".fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, PhoneLinkCopy.SHARE_MEDIA)
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

/**
 * 2.2.52: the newest outgoing text in a thread ([list] sorted oldest first), counting a hidden caption record as part of
 * its picture. Null when nothing was sent in the thread.
 */
internal fun newestOutgoing(list: List<pc.android.phonelink.jmp.JmpText>, hiddenCaptions: Set<String>): pc.android.phonelink.jmp.JmpText? =
    list.lastOrNull { it.out && it.id !in hiddenCaptions }

/** 2.2.52: true only when the newest outgoing text (or its hidden caption) failed. A newer sent text clears the top banner. */
internal fun newestOutFailed(list: List<pc.android.phonelink.jmp.JmpText>, hiddenCaptions: Set<String>): Boolean {
    val last = newestOutgoing(list, hiddenCaptions) ?: return false
    if (last.state == pc.android.phonelink.jmp.JmpText.State.FAILED) return true
    val cap = captionRecordOf(list, last.id) ?: return false
    return cap.id in hiddenCaptions && cap.state == pc.android.phonelink.jmp.JmpText.State.FAILED
}
