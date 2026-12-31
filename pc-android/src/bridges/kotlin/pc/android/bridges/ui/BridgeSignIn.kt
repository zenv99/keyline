package pc.android.bridges.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONTokener
import pc.android.home.KeylineColors
import pc.bridge.api.BridgeKind

/** Bridges that can be connected by signing in on the phone. */
internal fun bridgeSupportsPhoneSignIn(kind: BridgeKind): Boolean = kind in setOf(
    BridgeKind.X, BridgeKind.MESSENGER, BridgeKind.INSTAGRAM, BridgeKind.SLACK, BridgeKind.DISCORD, BridgeKind.LINKEDIN,
)

internal fun bridgeSignInUrl(kind: BridgeKind): String = when (kind) {
    BridgeKind.X -> "https://x.com/i/flow/login"
    BridgeKind.MESSENGER -> "https://www.messenger.com/login"
    BridgeKind.INSTAGRAM -> "https://www.instagram.com/accounts/login/"
    BridgeKind.SLACK -> "https://app.slack.com/client"
    BridgeKind.DISCORD -> "https://discord.com/login"
    BridgeKind.LINKEDIN -> "https://www.linkedin.com/login"
    else -> ""
}

/** What the in-app sign-in found. [secret] and [secondary] go into the setup fields. Never logged. */
internal data class BridgeSignInResult(val secret: String, val secondary: String = "")

/** Reads "a=1; b=2" cookie text into a map. */
internal fun parseCookieHeader(header: String?): Map<String, String> {
    if (header.isNullOrBlank()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    header.split(';').forEach { part ->
        val i = part.indexOf('=')
        if (i > 0) {
            val k = part.substring(0, i).trim()
            val v = part.substring(i + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
        }
    }
    return out
}

private fun jsonCookies(values: Map<String, String>): String {
    val o = JSONObject()
    values.forEach { (k, v) -> o.put(k, v) }
    return o.toString()
}

/**
 * Turns the sign-in page's cookies (and, for Slack and Discord, a stored value) into exactly what the bridge accepts.
 * Returns null while sign-in is not finished.
 * - X: "auth_token=...; ct0=..."
 * - Messenger / Instagram: a JSON object of cookie names and values
 * - Slack: token, plus the d cookie
 * - LinkedIn: "li_at=..." (plus JSESSIONID when present)
 * - Discord: the user token
 */
internal fun bridgeSignInResult(
    kind: BridgeKind,
    cookies: Map<String, String>,
    stored: String? = null,
): BridgeSignInResult? = when (kind) {
    BridgeKind.X -> {
        val a = cookies["auth_token"]; val c = cookies["ct0"]
        if (a.isNullOrBlank() || c.isNullOrBlank()) null else BridgeSignInResult("auth_token=$a; ct0=$c")
    }
    BridgeKind.MESSENGER -> {
        val u = cookies["c_user"]; val xs = cookies["xs"]
        if (u.isNullOrBlank() || xs.isNullOrBlank()) null
        else BridgeSignInResult(jsonCookies(linkedMapOf("c_user" to u, "xs" to xs).also { m -> cookies["datr"]?.let { m["datr"] = it } }))
    }
    BridgeKind.INSTAGRAM -> {
        val s = cookies["sessionid"]; val csrf = cookies["csrftoken"]; val id = cookies["ds_user_id"]
        if (s.isNullOrBlank() || csrf.isNullOrBlank() || id.isNullOrBlank()) null
        else BridgeSignInResult(jsonCookies(linkedMapOf("sessionid" to s, "csrftoken" to csrf, "ds_user_id" to id)))
    }
    BridgeKind.SLACK -> {
        val d = cookies["d"]
        val tok = stored?.trim().orEmpty()
        if (d.isNullOrBlank() || !d.startsWith("xoxd-") || !tok.startsWith("xoxc-")) null
        else BridgeSignInResult(tok, d)
    }
    BridgeKind.LINKEDIN -> {
        val li = cookies["li_at"]
        if (li.isNullOrBlank()) null
        else BridgeSignInResult("li_at=$li" + (cookies["JSESSIONID"]?.let { "; JSESSIONID=$it" } ?: ""))
    }
    BridgeKind.DISCORD -> {
        val t = stored?.trim()?.removeSurrounding("\"").orEmpty()
        if (t.isBlank() || t == "null" || t == "undefined") null else BridgeSignInResult(t)
    }
    else -> null
}

/** Script that reads the stored sign-in value. Only Slack and Discord need one. */
internal fun bridgeStoredValueScript(kind: BridgeKind): String? = when (kind) {
    BridgeKind.SLACK -> "(function(){try{var c=JSON.parse(localStorage.getItem('localConfig_v2')||'{}');var t=c.teams||{};for(var k in t){var v=t[k]&&t[k].token;if(v&&v.indexOf('xoxc-')===0)return v;}return '';}catch(e){return '';}})()"
    BridgeKind.DISCORD -> "(function(){try{var t=window.localStorage&&window.localStorage.getItem('token');if(t)return t;}catch(e){}try{var f=document.createElement('iframe');f.style.display='none';document.body.appendChild(f);var t2=f.contentWindow&&f.contentWindow.localStorage&&f.contentWindow.localStorage.getItem('token');f.remove();return t2||'';}catch(e){return '';}})()"
    else -> null
}

private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/** Clean User-Agent for in-app sign-in: strips the WebView '; wv' marker; Slack uses desktop UA so app.slack.com loads the web client. */
internal fun bridgeSignInUserAgent(kind: BridgeKind, defaultUa: String): String =
    if (kind == BridgeKind.SLACK) DESKTOP_CHROME_UA
    else defaultUa.replace("; wv)", ")").replace("; wv;", ";")

/** Merges cookies across all sign-in pages for [kind] (e.g. facebook.com + messenger.com, twitter.com + x.com). */
internal fun collectSignInCookies(
    kind: BridgeKind,
    visited: Collection<String>,
    get: (String) -> String?,
): Map<String, String> {
    val merged = LinkedHashMap<String, String>()
    for (url in signInPages(kind, visited)) {
        merged.putAll(parseCookieHeader(get(url)))
    }
    return merged
}

/** evaluateJavascript hands back a JSON-encoded string. */
internal fun decodeJsString(raw: String?): String? {
    if (raw == null || raw == "null") return null
    return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
}

private fun cookieUrl(kind: BridgeKind): String = when (kind) {
    BridgeKind.X -> "https://x.com"
    BridgeKind.MESSENGER -> "https://www.messenger.com"
    BridgeKind.INSTAGRAM -> "https://www.instagram.com"
    BridgeKind.SLACK -> "https://app.slack.com"
    BridgeKind.LINKEDIN -> "https://www.linkedin.com"
    else -> "https://discord.com"
}

/** The sites each bridge's own sign-in uses. Nothing outside these sites is cleared. */
internal fun signInDomains(kind: BridgeKind): List<String> = when (kind) {
    BridgeKind.X -> listOf("x.com", "twitter.com")
    BridgeKind.MESSENGER -> listOf("messenger.com", "facebook.com")
    BridgeKind.INSTAGRAM -> listOf("instagram.com")
    BridgeKind.SLACK -> listOf("slack.com")
    BridgeKind.DISCORD -> listOf("discord.com")
    BridgeKind.LINKEDIN -> listOf("linkedin.com")
    else -> emptyList()
}

internal fun signInDomainOf(kind: BridgeKind, url: String?): String? {
    val host = runCatching { java.net.URI(url ?: "").host?.lowercase() }.getOrNull() ?: return null
    return signInDomains(kind).firstOrNull { host == it || host.endsWith(".$it") }
}

internal fun signInPages(kind: BridgeKind, visited: Collection<String> = emptyList()): List<String> {
    val pages = LinkedHashSet<String>()
    signInDomains(kind).forEach { d -> pages += "https://$d/"; pages += "https://www.$d/" }
    listOf(bridgeSignInUrl(kind), cookieUrl(kind)).forEach { if (signInDomainOf(kind, it) != null) pages += it }
    visited.forEach { if (signInDomainOf(kind, it) != null) pages += it }
    return pages.toList()
}

/** Expires only the cookies of this bridge's sign-in sites: host-only and domain cookies, at each path of the page. */
internal fun clearSignInCookies(kind: BridgeKind, visited: Collection<String>, get: (String) -> String?, set: (String, String) -> Unit) {
    for (url in signInPages(kind, visited)) {
        val domain = signInDomainOf(kind, url) ?: continue
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: continue
        val host = uri.host?.lowercase() ?: continue
        val header = get(url) ?: continue
        val names = header.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct()
        val paths = LinkedHashSet<String>()
        paths += "/"
        var path = ""
        (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }.forEach { seg ->
            path += "/$seg"
            paths += path
            paths += "$path/"
        }
        for (name in names) {
            val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
            if (name.startsWith("__Host-")) {
                set(url, "$expired; Path=/; Secure")
                continue
            }
            val domains = LinkedHashSet<String>()
            var d = host
            while (d == domain || d.endsWith(".$domain")) {
                domains += d
                if (d == domain) break
                d = d.substringAfter('.')
            }
            for (pt in paths) {
                set(url, "$expired; Path=$pt; Secure")
                domains.forEach { dm -> set(url, "$expired; Path=$pt; Domain=$dm; Secure") }
            }
        }
    }
}

/** Removes cookies and stored page values left by this bridge's sign-in site only. */
internal fun clearSignInData(kind: BridgeKind, webView: WebView?, visited: Collection<String> = emptyList()) {
    runCatching {
        val pages = visited + listOfNotNull(webView?.url)
        val cm = CookieManager.getInstance()
        clearSignInCookies(kind, pages, { cm.getCookie(it) }, { url, cookie -> cm.setCookie(url, cookie) })
        cm.flush()
        signInPages(kind, pages).mapNotNull { u -> runCatching { "https://" + java.net.URI(u).host }.getOrNull() }.distinct()
            .forEach { origin -> WebStorage.getInstance().deleteOrigin(origin) }
    }
    runCatching {
        webView?.clearCache(true)
        webView?.clearHistory()
        webView?.clearFormData()
    }
}

/** Full-screen sign-in page inside KeyLine. Closes itself once the needed sign-in details are found.
 *  This WebView is excluded from Tor routing: it always connects directly, whether or not "Route through Tor" is on.
 *  Only the bridge connection itself uses that setting. */

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BridgeSignInDialog(kind: BridgeKind, onDone: (BridgeSignInResult) -> Unit, onCancel: () -> Unit) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var finished by remember { mutableStateOf(false) }
    val visited = remember(kind) { LinkedHashSet<String>() }
    fun close(result: BridgeSignInResult?) {
        if (finished) return
        finished = true
        clearSignInData(kind, webView, visited)
        webView?.destroy()
        if (result != null) onDone(result) else onCancel()
    }
    Dialog(
        onDismissRequest = { close(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler { close(null) }
        Column(Modifier.fillMaxSize().background(KeylineColors.Obsidian).systemBarsPadding().testTag("kl-bridge-signin-page-" + kind.id)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { close(null) }, modifier = Modifier.testTag("kl-bridge-signin-close")) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = KeylineColors.Text)
                }
                Text("Sign in to " + kind.displayName, color = KeylineColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "Sign in here. KeyLine connects when you are done.",
                color = KeylineColors.Muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
            AndroidView(
                modifier = Modifier.fillMaxSize().testTag("kl-bridge-signin-web"),
                factory = { ctx ->
                    clearSignInData(kind, null)
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.userAgentString = bridgeSignInUserAgent(kind, settings.userAgentString.orEmpty())
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            private fun note(url: String?) { if (url != null && signInDomainOf(kind, url) != null) visited += url }
                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { note(url) }
                            override fun onPageFinished(view: WebView, url: String?) { note(url) }
                        }
                        // Direct connection; the sign-in WebView does not use the bridge's Tor route.
                        loadUrl(bridgeSignInUrl(kind))
                        webView = this
                    }
                },
            )
        }
    }
    LaunchedEffect(kind) {
        while (!finished) {
            delay(1000)
            val wv = webView ?: continue
            val cookies = collectSignInCookies(kind, visited) { u -> runCatching { CookieManager.getInstance().getCookie(u) }.getOrNull() }
            val script = bridgeStoredValueScript(kind)
            if (script == null) {
                bridgeSignInResult(kind, cookies)?.let { close(it) }
            } else {
                wv.evaluateJavascript(script) { raw ->
                    if (!finished) bridgeSignInResult(kind, cookies, decodeJsString(raw))?.let { close(it) }
                }
            }
        }
    }
    DisposableEffect(kind) {
        onDispose {
            if (!finished) {
                clearSignInData(kind, webView, visited)
                webView?.destroy()
            }
        }
    }
}

/** Top of a cookie bridge setup: one sign-in button, with manual paste folded away below. */
@Composable
internal fun BridgePhoneSignIn(
    kind: BridgeKind,
    busy: Boolean,
    onSignedIn: (BridgeSignInResult) -> Unit,
    manual: @Composable () -> Unit,
) {
    var showSignIn by remember(kind) { mutableStateOf(false) }
    var showManual by remember(kind) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = { showSignIn = true },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = KeylineColors.Accent, contentColor = KeylineColors.AccentInk),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("kl-bridge-signin-" + kind.id),
        ) {
            Text("Sign in to " + kind.displayName, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        Text("Sign in on this phone. KeyLine connects when you are done.", color = KeylineColors.Muted, fontSize = 13.sp)
        Text(
            if (showManual) "Hide manual paste" else "Paste manually instead",
            color = KeylineColors.Blue,
            fontSize = 14.sp,
            modifier = Modifier
                .clickable { showManual = !showManual }
                .padding(vertical = 6.dp)
                .testTag("kl-bridge-manual-toggle-" + kind.id),
        )
        if (showManual) {
            Column(Modifier.fillMaxWidth().testTag("kl-bridge-manual-" + kind.id), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                manual()
            }
        }
    }
    if (showSignIn) {
        BridgeSignInDialog(
            kind = kind,
            onDone = { showSignIn = false; onSignedIn(it) },
            onCancel = { showSignIn = false },
        )
    }
}
