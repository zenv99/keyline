package pc.android.phonelink

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import pc.android.home.KeylineColors

/**
 * KeyLine 2.2.33 (HOSS P0-3): pages open inside KeyLine, never in the system browser.
 * [InAppPages] holds the URL a screen asked to show; [InAppWebHost] draws it as a sheet on top of KeyLine.
 */
object InAppPages {
    val url = mutableStateOf<String?>(null)
    val title = mutableStateOf("")
    fun show(u: String, t: String = "") {
        // 2.2.34: https only, and a real host (same check as page navigation).
        if (!u.startsWith("https://")) return
        if (runCatching { android.net.Uri.parse(u).host }.getOrNull().isNullOrBlank()) return
        title.value = t; url.value = u
    }
    fun close() { url.value = null }
}

/** Link opener that shows the page in KeyLine's in-app sheet. */
@Composable
fun rememberInAppOpener(title: String = ""): LinkOpener = remember(title) { LinkOpener { InAppPages.show(it, title) } }

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppWebHost() {
    val u = InAppPages.url.value ?: return
    // 2.2.33 HOSS N5: keep the WebView so it can be destroyed when the sheet closes.
    val holder = remember { arrayOfNulls<WebView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { w ->
                runCatching {
                    w.stopLoading()
                    w.loadUrl("about:blank")
                    (w.parent as? android.view.ViewGroup)?.removeView(w)
                    w.removeAllViews()
                    w.destroy()
                }
            }
            holder[0] = null
        }
    }
    Dialog(onDismissRequest = { InAppPages.close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().padding(8.dp).testTag("kl-inapp-web")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(InAppPages.title.value, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                TextButton({ InAppPages.close() }, Modifier.testTag("kl-inapp-web-close")) { Text(PhoneLinkCopy.CLOSE, color = KeylineColors.Accent) }
            }
            AndroidView(factory = { ctx ->
                WebView(ctx).apply {
                    holder[0] = this
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                            // stay inside the sheet; never hand off to another app
                            val url = request?.url
                            return url?.scheme != "https" || url.host.isNullOrBlank()

                        }
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    @Suppress("DEPRECATION")
                    settings.allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    settings.allowUniversalAccessFromFileURLs = false
                    loadUrl(u)
                }
            }, modifier = Modifier.fillMaxSize(), update = { if (it.url != u) it.loadUrl(u) })
        }
    }
}

/** 2.2.33: error codes and "Share log" are for debug builds only. */
internal fun debugBuild(): Boolean = pc.android.BuildConfig.DEBUG

/** 2.2.33 HOSS P0-2: true while the phone has a network that can reach the internet. */
@Composable
fun rememberPhoneOnline(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val cm = remember { ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager }
    fun check(): Boolean = runCatching {
        val c = cm ?: return true
        // "Offline" only when Android lists no networks at all. A network that is still validating counts as online,
        // and no network info at all (e.g. UI tests) also counts as online, so the plain "Can't connect" card shows.
        val n = c.activeNetwork
        if (n != null) {
            val caps = c.getNetworkCapabilities(n)
            return caps == null || caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        c.allNetworks.isEmpty()
    }.getOrDefault(true)
    val online = remember { mutableStateOf(check()) }
    DisposableEffect(cm) {
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { online.value = check() }
            override fun onLost(network: android.net.Network) { online.value = check() }
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(cb) } }
    }
    return online.value
}

/** 2.2.33 HOSS P2-3: one spinner style with a short label. */
@Composable
internal fun SpinnerLine(text: String, tag: String) {
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = KeylineColors.Accent, strokeWidth = 2.dp)
        Text(text, color = KeylineColors.Accent, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.testTag(tag))
    }
}
