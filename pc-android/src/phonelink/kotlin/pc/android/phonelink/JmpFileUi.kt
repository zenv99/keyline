package pc.android.phonelink

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.*
import java.io.File
import java.util.Locale
import java.util.UUID

internal object JmpFileSend {
    fun send(context: Context, uri: Uri, client: JmpClient, thread: String, caption: String): String? {
        var prepared: JmpFiles.Prepared? = null
        var queued = false
        try {
            prepared = JmpFiles.prepare(context, uri, client.mediaDir, client.knownFileLimit())
            prepared = pc.android.phonelink.jmp.JmpFileShrink.shrink(prepared, JmpAddress.normalize(thread) ?: thread)
            queued = client.sendFile(thread, prepared.file, prepared.name, prepared.mime, caption) != null
            return if (queued) null else "Couldn't send file. Try again."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: JmpFiles.FileProblem) {
            return e.message ?: JmpFiles.READ_FAILED
        } catch (_: Exception) {
            return JmpFiles.READ_FAILED
        } finally {
            if (!queued) runCatching { prepared?.file?.let { JmpFiles.discard(it) } }
        }
    }

    fun viewIntent(context: Context, media: JmpMedia): Intent {
        val source = media.localPath?.let { File(it) }?.takeIf { it.isFile }
            ?: throw JmpFiles.FileProblem("File is missing.")
        val info = JmpFiles.display(media)
        val root = File(context.cacheDir, "jmp-files").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        val name = JmpFiles.cleanName(info.name).ifBlank { "File.bin" }
        // Separate copies keep the readable filename and expose only the file the user chose to open.
        val dir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val copy = File(dir, name)
            source.copyTo(copy)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", copy)
            return Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, info.mime)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun open(context: Context, intent: Intent): Boolean {
        try {
            context.startActivity(Intent(intent).apply {
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            return true
        } catch (_: android.content.ActivityNotFoundException) {
            // Some viewers only register for generic binary files.
            if (intent.type != JmpFiles.OCTET) {
                try {
                    context.startActivity(Intent(intent).apply {
                        setDataAndType(intent.data, JmpFiles.OCTET)
                        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    return true
                } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
        Toast.makeText(context, "No app found to open this file.", Toast.LENGTH_LONG).show()
        return false
    }
}

@Composable
internal fun JmpFileChip(
    text: JmpText,
    media: JmpMedia,
    isDownloading: Boolean,
    isTrusted: Boolean,
    onLoadMedia: () -> Unit,
    onRetry: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = remember(media) { JmpFiles.display(media) }
    val local = remember(media.localPath) { media.localPath?.let { File(it) }?.takeIf { it.isFile } }
    var opening by remember(text.id) { mutableStateOf(false) }
    var openWhenLoaded by remember(text.id) { mutableStateOf(false) }

    suspend fun openLocal() {
        if (opening) return
        opening = true
        try {
            val intent = withContext(Dispatchers.IO) { JmpFileSend.viewIntent(ctx, media) }
            JmpFileSend.open(ctx, intent)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            Toast.makeText(ctx, "Couldn't open this file.", Toast.LENGTH_LONG).show()
        } finally {
            opening = false
        }
    }

    LaunchedEffect(local?.absolutePath) {
        if (local != null && openWhenLoaded) {
            openWhenLoaded = false
            openLocal()
        }
    }

    val size = if (media.sizeBytes > 0L) media.sizeBytes else local?.length() ?: 0L
    val sizeLabel = if (size > 0L) JmpFiles.sizeText(size) else ""
    val extra = when {
        isDownloading -> "Loading..."
        local != null -> ""
        media.url != null && !isTrusted -> PhoneLinkCopy.LOAD_MEDIA_PROMPT
        media.url != null -> "Tap to load"
        else -> "File is missing."
    }
    val detail = listOf(sizeLabel, extra).filter { it.isNotEmpty() }.joinToString(" · ")
    val badge = JmpFiles.extension(info.name).uppercase(Locale.ROOT).take(4).ifBlank { "FILE" }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(KeylineColors.Obsidian.copy(alpha = 0.5f))
                .border(1.dp, KeylineColors.Dim, RoundedCornerShape(12.dp))
                .clickable {
                    if (onRetry != null) onRetry()
                    else if (!isDownloading && !opening) {
                        if (local != null) scope.launch { openLocal() }
                        else if (media.url != null) {
                            openWhenLoaded = true
                            onLoadMedia()
                        }
                    }
                }
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("kl-jmp-file-" + text.id),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(badge, color = KeylineColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Column(Modifier.weight(1f)) {
                Text(info.name, color = KeylineColors.Text, fontSize = 14.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("kl-jmp-file-name-" + text.id))
                Text(detail, color = KeylineColors.Muted, fontSize = 12.sp,
                    modifier = Modifier.testTag("kl-jmp-file-size-" + text.id))
            }
        }
        if (text.out && local != null && text.state != JmpText.State.FAILED && onRetry == null) {
            Text(JmpFiles.deliveryNote(media, text.thread), color = KeylineColors.Muted, fontSize = 11.sp,
                modifier = Modifier.testTag("kl-jmp-file-note-" + text.id))
        }
    }
}
