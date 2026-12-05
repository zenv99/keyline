package pc.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Settings > Check for updates (directly under Version, below the profile card). Manual only: one request when the user taps the
 * row, never on start, never in the background, no download or install. The check fetches keyline.tech/latest.json
 * (via Tor/SOCKS when on). Download opens GitHub keyline-source releases/latest in the browser.
 */
object UpdateCopy {
    const val ROW_TITLE = "Check for updates"
    fun rowSub(version: String) = "Version ${KeylineUpdate.normalize(version)}"
    const val CHECKING = "Checking for updates…"
    const val UP_TO_DATE = "You're up to date"
    fun available(version: String) = "KeyLine ${KeylineUpdate.normalize(version)} is available"
    const val DOWNLOAD = "Download"
    const val NOT_NOW = "Not now"   // existing string (KeylineTabs, KeylinePhoneBook)
    const val OK = "OK"             // existing string (KeylineTabs)
    const val ERROR = "Couldn't check. Try again later."

    const val ROW_TAG = "kl-set-check-updates"
    const val DIALOG_TAG = "kl-update-dialog"
    const val DOWNLOAD_TAG = "kl-update-download"
    const val DISMISS_TAG = "kl-update-dismiss"
}

/** Fetches the text of keyline.tech/latest.json. Production: [HttpLatestJsonFetcher]; tests: a fake. */
fun interface LatestJsonFetcher { suspend fun fetch(): String }

object KeylineUpdate {
    const val LATEST_JSON_URL = "https://keyline.tech/latest.json"
    const val RELEASES_URL = "https://github.com/zenv99/keyline-source/releases/latest"
    private const val MAX_BYTES = 16 * 1024

    sealed class State {
        object Idle : State()
        object Checking : State()
        data class UpToDate(val current: String) : State()
        data class Available(val version: String) : State()
        object Error : State()
    }

    /** latest.json as served today: {"version":"v2.2.4","url":...,"sha256":...,"size_bytes":...,"versionCode":430}. */
    data class Latest(val version: String, val versionCode: Int?)

    fun parse(json: String): Latest {
        require(json.length <= MAX_BYTES) { "latest.json too large" }
        val o = Json.parseToJsonElement(json).jsonObject
        val v = o["version"]?.jsonPrimitive?.contentOrNull ?: error("no version")
        require(Regex("""v?\d+(\.\d+){0,3}""").matches(v.trim())) { "bad version" }
        return Latest(v.trim(), o["versionCode"]?.jsonPrimitive?.intOrNull)
    }

    /** "KeyLine 2.2.6", "v2.2.6" and "2.2.6" all become "2.2.6". */
    fun normalize(v: String): String = v.trim().removePrefix("KeyLine").trim().removePrefix("v").removePrefix("V").trim()

    /** Numeric dotted compare: 2.2.10 > 2.2.9; missing parts count as 0 (2.2 == 2.2.0). */
    fun compare(a: String, b: String): Int {
        val x = normalize(a).split('.').map { it.toIntOrNull() ?: 0 }
        val y = normalize(b).split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** One manual check. Any failure (offline, Tor not ready, bad JSON, HTTP error) is [State.Error]. */
    suspend fun check(current: String, fetcher: LatestJsonFetcher): State = try {
        val latest = parse(fetcher.fetch())
        if (compare(latest.version, current) > 0) State.Available(normalize(latest.version)) else State.UpToDate(normalize(current))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Throwable) {
        State.Error
    }
}

/**
 * The app's normal network path: [proxy] returns the SOCKS proxy the chat core uses when Tor (or the user's own
 * SOCKS proxy) is on, or null for direct. With a SOCKS proxy OkHttp sends the host name to the proxy (no local DNS),
 * and a proxy that isn't up fails the check: it never falls back to a direct connection. No cookies, no redirects.
 */
class HttpLatestJsonFetcher(private val proxy: () -> java.net.Proxy?) : LatestJsonFetcher {
    override suspend fun fetch(): String = withContext(Dispatchers.IO) {
        val client = okhttp3.OkHttpClient.Builder()
            .proxy(proxy() ?: java.net.Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false)
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val req = okhttp3.Request.Builder().url(KeylineUpdate.LATEST_JSON_URL)
            .header("Accept", "application/json").header("User-Agent", "KeyLine").build()
        client.newCall(req).execute().use { r ->
            if (r.code != 200) error("HTTP ${r.code}")
            val body = r.body ?: error("empty")
            val bytes = body.source().let { src -> src.request(16L * 1024 + 1); src.buffer.snapshot().toByteArray() }
            if (bytes.size > 16 * 1024) error("too large")
            String(bytes, Charsets.UTF_8)
        }
    }
}

/** Result dialog, same layout as the hide-my-IP prompt (Surface card, Accent primary button, muted text button). */
@Composable
fun UpdateCheckDialog(state: KeylineUpdate.State, onDownload: () -> Unit, onDismiss: () -> Unit) {
    if (state is KeylineUpdate.State.Idle) return
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        UpdateCheckDialogContent(state, onDownload, onDismiss)
    }
}

@Composable
fun UpdateCheckDialogContent(state: KeylineUpdate.State, onDownload: () -> Unit, onDismiss: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(20.dp)).background(KeylineColors.Surface)
            .padding(20.dp).testTag(UpdateCopy.DIALOG_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val title = when (state) {
            is KeylineUpdate.State.Checking -> UpdateCopy.CHECKING
            is KeylineUpdate.State.UpToDate -> UpdateCopy.UP_TO_DATE
            is KeylineUpdate.State.Available -> UpdateCopy.available(state.version)
            is KeylineUpdate.State.Error -> UpdateCopy.ERROR
            KeylineUpdate.State.Idle -> ""
        }
        Text(title, color = KeylineColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, modifier = Modifier.testTag("${UpdateCopy.DIALOG_TAG}-title"))
        if (state is KeylineUpdate.State.UpToDate) {
            Text(UpdateCopy.rowSub(state.current), color = KeylineColors.Muted, fontSize = 15.sp, lineHeight = 21.sp)
        }
        if (state is KeylineUpdate.State.Available) {
            Button(
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag(UpdateCopy.DOWNLOAD_TAG),
                colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
                shape = RoundedCornerShape(14.dp),
            ) { Text(UpdateCopy.DOWNLOAD, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
        }
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag(UpdateCopy.DISMISS_TAG),
        ) {
            Text(if (state is KeylineUpdate.State.Available || state is KeylineUpdate.State.Checking) UpdateCopy.NOT_NOW else UpdateCopy.OK,
                color = KeylineColors.Muted, fontSize = 15.sp)
        }
    }
}
