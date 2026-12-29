package pc.android.phonelink

import android.content.Context
import android.net.Uri
import android.widget.Toast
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
            runCatching { temporary?.delete() }
        }
    }

    fun toast(context: Context, message: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }
}
