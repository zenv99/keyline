package pc.android.phonelink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * 2.2.40: a copied share code does not stay on the clipboard. After a minute it is cleared, but only if the clipboard still holds
 * that code (something the user copied since is left alone). Works while KeyLine is in the background; if the app is closed in
 * that minute the timer is lost and the code stays until something else is copied. The code is never logged.
 */
object ShareClipboard {
    const val CLEAR_AFTER_MS = 60_000L
    const val LABEL = "KeyLine Shared Line"

    /** True if the clipboard still holds [code]: by its text where Android lets the app read it, else by our label and the time we set it. */
    internal fun stillOurs(cm: ClipboardManager, code: String, setAtMs: Long?): Boolean {
        val clip = runCatching { cm.primaryClip }.getOrNull()
        if (clip != null && clip.itemCount > 0) return clip.getItemAt(0).text?.toString() == code
        val d = runCatching { cm.primaryClipDescription }.getOrNull() ?: return false   // nothing on the clipboard
        if (d.label?.toString() != LABEL) return false
        return Build.VERSION.SDK_INT < 26 || setAtMs == null || d.timestamp == setAtMs
    }

    internal fun clear(cm: ClipboardManager) {
        if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    /** Call right after the code was put on the clipboard. */
    fun scheduleClear(ctx: Context, code: String, afterMs: Long = CLEAR_AFTER_MS, handler: Handler = Handler(Looper.getMainLooper())) {
        val app = ctx.applicationContext
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val setAt = if (Build.VERSION.SDK_INT >= 26) runCatching { cm.primaryClipDescription?.timestamp }.getOrNull() else null
        handler.postDelayed({
            val c = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@postDelayed
            if (runCatching { stillOurs(c, code, setAt) }.getOrDefault(false)) runCatching { clear(c) }
        }, afterMs)
    }
}
