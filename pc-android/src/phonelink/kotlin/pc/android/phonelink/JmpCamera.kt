package pc.android.phonelink

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pc.android.home.KeylineColors
import pc.android.phonelink.jmp.JmpImagePrep
import java.io.File

internal object JmpCameraFiles {
    fun create(context: Context): File {
        val dir = File(context.cacheDir, "jmp-camera")
        dir.mkdirs()
        // Remove captures left behind if Android stopped the app.
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        return File.createTempFile("photo_", ".jpg", dir)
    }

    fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".provider", file)

    fun discard(context: Context, file: File) {
        runCatching {
            context.revokeUriPermission(uri(context, file), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        runCatching { file.delete() }
    }

    fun preview(file: File): Bitmap? {
        val b = JmpImagePrep.decodeBounded(file, 1024) ?: return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees) }, true)
    }
}

private class JmpTakePicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri("", input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
}

private fun cameraActivity(context: Context): Activity? {
    var c: Context? = context
    while (c is android.content.ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return c as? Activity
}

/** Full-size camera capture, in the same private-file flow as KeyLine chats. */
@Composable
internal fun rememberJmpCamera(
    thread: String,
    onSend: (File, Uri) -> Unit,
): () -> Unit {
    val ctx = LocalContext.current
    val currentSend by rememberUpdatedState(onSend)
    var pending by rememberSaveable(thread) { mutableStateOf<String?>(null) }
    var preview by rememberSaveable(thread) { mutableStateOf<String?>(null) }

    fun discard(path: String?) {
        if (path != null) JmpCameraFiles.discard(ctx.applicationContext, File(path))
    }

    val camera = rememberLauncherForActivityResult(remember { JmpTakePicture() }) { success ->
        val path = pending
        pending = null
        if (path != null) {
            val f = File(path)
            if (success && f.exists() && f.length() > 0L) {
                preview = path
            } else {
                discard(path)
                if (success) JmpPhotoSend.toast(ctx, "Couldn't take photo. Try again.")
            }
        }
    }

    val launchCamera: () -> Unit = {
        discard(pending)
        pending = null
        try {
            val f = JmpCameraFiles.create(ctx)
            pending = f.absolutePath
            camera.launch(JmpCameraFiles.uri(ctx, f))
        } catch (_: Exception) {
            discard(pending)
            pending = null
            JmpPhotoSend.toast(ctx, "Couldn't open camera.")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else JmpPhotoSend.toast(ctx, "Allow camera to take a photo.")
    }

    val pendingNow by rememberUpdatedState(pending)
    val previewNow by rememberUpdatedState(preview)
    DisposableEffect(thread) {
        onDispose {
            if (cameraActivity(ctx)?.isChangingConfigurations != true) {
                discard(pendingNow)
                discard(previewNow)
            }
        }
    }

    preview?.let { path ->
        val f = File(path)
        val bitmap by produceState<Bitmap?>(initialValue = null, key1 = path) {
            value = withContext(Dispatchers.IO) { runCatching { JmpCameraFiles.preview(f) }.getOrNull() }
        }
        val cancel = { preview = null; discard(path) }
        AlertDialog(
            onDismissRequest = cancel,
            modifier = Modifier.testTag("kl-jmp-camera-preview"),
            title = { Text("Send photo?", color = KeylineColors.Text) },
            containerColor = KeylineColors.Surface,
            text = {
                bitmap?.let {
                    Image(it.asImageBitmap(), contentDescription = PhoneLinkCopy.MEDIA_PHOTO,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp), contentScale = ContentScale.Fit)
                } ?: Text(PhoneLinkCopy.MEDIA_PHOTO, color = KeylineColors.Muted)
            },
            confirmButton = {
                TextButton(onClick = {
                    preview = null
                    try {
                        currentSend(f, JmpCameraFiles.uri(ctx, f))
                    } catch (_: Exception) {
                        discard(path)
                        JmpPhotoSend.toast(ctx, JmpPhotoSend.PHOTO_FAILED)
                    }
                }, modifier = Modifier.testTag("kl-jmp-camera-send")) {
                    Text(PhoneLinkCopy.SEND, color = KeylineColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = cancel, modifier = Modifier.testTag("kl-jmp-camera-cancel")) {
                    Text(PhoneLinkCopy.CANCEL, color = KeylineColors.Accent)
                }
            },
        )
    }

    return {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCamera()
        } else {
            try {
                permission.launch(Manifest.permission.CAMERA)
            } catch (_: Exception) {
                JmpPhotoSend.toast(ctx, "Couldn't open camera.")
            }
        }
    }
}
