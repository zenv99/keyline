package pc.android.phonelink.jmp.call

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * [JmpCallEngine] on the system WebView's WebRTC: the same engine KeyLine's own calls run on (call.html / call.js), so no
 * second WebRTC library is shipped. The page (assets/kl-jmp/jmp-call.html) is audio-only and loads nothing from the
 * network; only the microphone is granted, and only to that page.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewCallEngine(ctx: Context) : JmpCallEngine {
    val view: WebView = WebView(ctx)
    override var events: JmpCallEngine.Events? = null
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayList<String>()
    private var ready = false
    private var closed = false
    private var corr = 0

    init {
        view.settings.javaScriptEnabled = true
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.settings.allowFileAccess = true          // file:///android_asset only (as KeyLine's call page)
        view.settings.allowContentAccess = false
        view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        view.setBackgroundColor(android.graphics.Color.BLACK)
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val audioOnly = request.resources.all { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                if (request.origin.toString().startsWith("file:/") && audioOnly) request.grant(request.resources) else request.deny()
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (r.url.scheme == "file") null else WebResourceResponse("text/plain", "utf-8", null)   // nothing from the network
            override fun onPageFinished(v: WebView, url: String) {
                if (closed) return
                ready = true
                val q = ArrayList(queue); queue.clear(); q.forEach { v.evaluateJavascript(it, null) }
            }
        }
        view.addJavascriptInterface(Bridge(), "KlJmp")
        view.loadUrl(PAGE)
    }

    private inner class Bridge {
        @JavascriptInterface fun post(msg: String) {
            val o = runCatching { JSONObject(msg) }.getOrNull() ?: return
            main.post { if (!closed) handle(o) }
        }
    }

    private fun handle(o: JSONObject) {
        val ev = events ?: return
        val resp = o.optJSONObject("resp")
        if (resp != null) {
            when (resp.optString("type")) {
                "offer" -> ev.onLocalOffer(resp.optString("sdp"))
                "answer" -> ev.onLocalAnswer(resp.optString("sdp"))
                "error" -> { val m = resp.optString("message"); if (!m.startsWith("dtmf")) ev.onFailed(m) }
            }
            return
        }
        when (o.optString("event")) {
            "candidate" -> ev.onLocalCandidate(o.optString("candidate"), o.optString("mid").takeIf { it.isNotEmpty() && !o.isNull("mid") })
            "connected" -> ev.onConnected()
            "failed" -> ev.onFailed(o.optString("reason"))
        }
    }

    private fun cmd(c: JSONObject) {
        val js = "KlJmpCall.process(" + JSONObject().put("corrId", ++corr).put("command", c).toString() + ")"
        main.post { if (closed) return@post; if (ready) view.evaluateJavascript(js, null) else queue += js }
    }

    private fun servers(list: List<IceServer>) = JSONArray().also { a ->
        list.forEach { s -> a.put(JSONObject().put("urls", JSONArray(s.urls)).apply { s.username?.let { put("username", it) }; s.credential?.let { put("credential", it) } }) }
    }

    override fun startOutgoing(iceServers: List<IceServer>, relayOnly: Boolean) = cmd(JSONObject().put("type", "start").put("iceServers", servers(iceServers)).put("relay", relayOnly))
    override fun acceptOffer(sdp: String, iceServers: List<IceServer>, relayOnly: Boolean) = cmd(JSONObject().put("type", "offer").put("sdp", sdp).put("iceServers", servers(iceServers)).put("relay", relayOnly))
    override fun applyAnswer(sdp: String) = cmd(JSONObject().put("type", "answer").put("sdp", sdp))
    override fun addRemoteCandidate(candidate: String, mid: String) = cmd(JSONObject().put("type", "ice").put("candidate", candidate).put("mid", mid))
    override fun setMuted(muted: Boolean) = cmd(JSONObject().put("type", "mute").put("muted", muted))
    override fun dtmf(tones: String) = cmd(JSONObject().put("type", "dtmf").put("tones", tones))

    /** Ends the media (mic off, connection closed). The page stays until [destroy]. */
    override fun close() = cmd(JSONObject().put("type", "end"))

    /** Call screen gone: free the WebView. Main thread. */
    fun destroy() {
        if (closed) return
        runCatching { view.evaluateJavascript("KlJmpCall.process({corrId:0,command:{type:'end'}})", null) }
        closed = true
        runCatching { view.removeJavascriptInterface("KlJmp"); view.loadUrl("about:blank"); view.destroy() }
    }

    companion object { const val PAGE = "file:///android_asset/kl-jmp/jmp-call.html" }
}
