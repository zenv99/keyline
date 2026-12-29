package pc.android.phonelink

import android.content.Context
import android.net.Uri
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import pc.android.phonelink.jmp.JmpClient
import pc.android.phonelink.jmp.JmpImagePrep
import pc.android.phonelink.jmp.JmpMedia

/** Shared preparation and queueing for gallery and camera photos. */
internal object JmpPhotoSend {
    const val PHOTO_FAILED = "Couldn't send photo. Try again."
    const val VOICE_FAILED = "Couldn't send voice message. Try again."

    fun send(context: Context, uri: Uri, client: JmpClient, thread: String, caption: String, temporary: java.io.File? = null): Boolean {
        var prepared: JmpImagePrep.Prepared? = null
        var queued = false
        try {
            prepared = JmpImagePrep.prepareFromUri(context, uri, client.mediaDir)
            val p = prepared ?: return false
            queued = client.sendMedia(thread, p.file, p.mime, JmpMedia.Kind.IMAGE, caption) != null
            return queued
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } catch (_: OutOfMemoryError) {
            return false
        } finally {
            if (!queued) runCatching { prepared?.file?.delete() }
            temporary?.let { runCatching { JmpCameraFiles.discard(context.applicationContext, it) } }
        }
    }


    /**
     * Photo preparation runs here, not on the screen's coroutine scope.
     * Leaving the thread or returning from the gallery/camera must not cancel a photo before it is queued.
     */
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun sendInBackground(context: Context, uri: Uri, client: JmpClient, thread: String, caption: String, temporary: java.io.File? = null) {
        val app = context.applicationContext
        sendScope.launch {
            if (!send(app, uri, client, thread, caption, temporary)) toast(app, PHOTO_FAILED)
        }
    }

    fun toast(context: Context, message: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }
}
