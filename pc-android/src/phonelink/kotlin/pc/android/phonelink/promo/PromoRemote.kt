package pc.android.phonelink.promo

import java.io.File

/**
 * Source B: an optional static JSON manifest plus images over plain HTTPS. OFF by default.
 * Privacy tradeoff: the fetch shows the phone's IP address to the host unless Tor (the app's SOCKS proxy) is on.
 * Rules: no cookies, no IDs, no query parameters, cached locally, at most one manifest fetch per day,
 * never on call or dialer screens, and any failure falls back to the bundled manifest.
 */
object PromoRemoteConfig {
    const val ENABLED = false
    /** Placeholder only. No server exists; set a real static URL before turning ENABLED on. */
    const val MANIFEST_URL = "https://promo.invalid/keyline/manifest-v1.json"
    const val MIN_INTERVAL_MS = 24L * 60 * 60 * 1000
    const val MAX_MANIFEST_BYTES = 16 * 1024
    const val MAX_IMAGE_BYTES = 256 * 1024
}

/** Network hook. Production: [HttpPromoFetcher] on the app's normal network path (Tor when on). Tests: a fake. */
fun interface PromoFetcher { fun get(url: String, maxBytes: Int): ByteArray? }

class RemotePromoCache(
    private val dir: File,
    private val prefs: PromoPrefs,
    private val fetcher: PromoFetcher?,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val enabled: Boolean = PromoRemoteConfig.ENABLED,
    private val url: String = PromoRemoteConfig.MANIFEST_URL,
) {
    private val manifestFile get() = File(dir, "promo-remote.json")

    /** Entries from the cached remote manifest whose images (if any) are cached too. Empty = use bundled. */
    fun cachedEntries(): List<PromoEntry> {
        if (!enabled || !manifestFile.exists()) return emptyList()
        return PromoManifest.parse(manifestFile.readText(), remote = true).map { e ->
            val f = e.image?.let { imageFile(it) }
            e.copy(image = f?.takeIf { it.exists() }?.absolutePath)
        }
    }

    /** Refreshes at most once a day, never on call/in-call/dialer screens, only when enabled. Returns true if it fetched. */
    fun refreshIfDue(screen: PromoScreen): Boolean {
        val fetcher = this.fetcher
        if (!enabled || fetcher == null || screen in PromoPolicy.NEVER || !PromoManifest.plainHttps(url)) return false
        val last = prefs.getString(K_LAST_FETCH)?.toLongOrNull() ?: 0L
        val now = clock()
        if (last != 0L && now - last < PromoRemoteConfig.MIN_INTERVAL_MS && now >= last) return false
        prefs.putString(K_LAST_FETCH, now.toString()) // counts failed attempts too: never more than one try per day
        val bytes = runCatching { fetcher.get(url, PromoRemoteConfig.MAX_MANIFEST_BYTES) }.getOrNull() ?: return true
        val text = String(bytes, Charsets.UTF_8)
        val entries = PromoManifest.parse(text, remote = true)
        if (entries.isEmpty()) return true // bad manifest: keep the old cache or bundled
        dir.mkdirs()
        entries.mapNotNull { it.image }.forEach { img ->
            val f = imageFile(img)
            if (!f.exists()) runCatching { fetcher.get(img, PromoRemoteConfig.MAX_IMAGE_BYTES) }.getOrNull()?.let { f.writeBytes(it) }
        }
        val tmp = File(dir, "promo-remote.json.tmp"); tmp.writeText(text); tmp.renameTo(manifestFile)
        return true
    }

    private fun imageFile(url: String) = File(dir, "img-" + Integer.toHexString(url.hashCode()) + ".bin")

    companion object { const val K_LAST_FETCH = "remote_last_fetch_ms" }
}

/**
 * Plain HTTPS GET on the app's normal network path: [proxy] is the SOCKS proxy the chat core uses when Tor is on,
 * or null for direct (same pattern as HttpLatestJsonFetcher). No cookie jar, no redirects, no extra headers or IDs.
 */
class HttpPromoFetcher(private val proxy: () -> java.net.Proxy?) : PromoFetcher {
    override fun get(url: String, maxBytes: Int): ByteArray? {
        if (!PromoManifest.plainHttps(url)) return null
        val client = okhttp3.OkHttpClient.Builder()
            .proxy(proxy() ?: java.net.Proxy.NO_PROXY)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .followRedirects(false).followSslRedirects(false)
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "KeyLine").build()
        return client.newCall(req).execute().use { r ->
            if (r.code != 200) return null
            val src = r.body?.source() ?: return null
            src.request(maxBytes.toLong() + 1)
            if (src.buffer.size > maxBytes) null else src.buffer.readByteArray()
        }
    }
}
