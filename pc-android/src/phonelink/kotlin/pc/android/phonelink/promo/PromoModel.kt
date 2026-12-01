package pc.android.phonelink.promo

import org.json.JSONObject

/**
 * Featured cross-promo slot (Owner, 5:47 PM): A+ Social, Archon Aerospace, KeyLine and future products.
 * House ads only. No ad SDK, no ad IDs, no analytics, no tracking pixels, no per-user IDs in links.
 * The UI talks only to [AdSource]; a third-party network could be added later as another AdSource
 * without UI changes. Today [HouseAdSource] is the only implementation.
 */
data class PromoEntry(
    val id: String,
    val title: String,
    val line: String,
    /** Bundled: an asset path "promo/<name>.png". Remote: a cached file path. null = text-only creative. */
    val image: String?,
    val link: String,
    val weight: Int,
    val placeholder: Boolean = false,
)

/** The only place the UI gets creatives from. */
interface AdSource { fun entries(): List<PromoEntry> }

/** Where the slot may appear. Exactly one slot exists, on the Phone Link upgrade screen. Never on call, in-call or dialer screens. */
enum class PromoScreen { PHONE_LINK_UPGRADE, PHONE_LINK_SETUP, MOVE_NUMBER, CALL, IN_CALL, DIALER }

object PromoPolicy {
    val SLOT_SCREENS: Set<PromoScreen> = setOf(PromoScreen.PHONE_LINK_UPGRADE)
    val NEVER: Set<PromoScreen> = setOf(PromoScreen.CALL, PromoScreen.IN_CALL, PromoScreen.DIALER)
    fun allowed(screen: PromoScreen) = screen in SLOT_SCREENS && screen !in NEVER
    const val MAX_IMPRESSIONS_PER_SESSION = 3
}

/** Banner copy. Product names plus a neutral line only; no product claims. New for 14.1. */
object PromoCopy {
    const val LABEL = "Featured"
    const val LEARN_MORE = "Learn more"
    const val DISMISS = "Dismiss"
    const val PLACEHOLDER = "PLACEHOLDER"
}

/**
 * Manifest format (Source A bundled, Source B remote), version 1:
 * {"version":1,"entries":[{"id":"aplus","title":"A+ Social","line":"Learn more","image":null,"link":"https://aplussocial.tech","weight":5}]}
 * Entries are kept in file order: the first is shown first in a session, later views rotate by weight.
 */
object PromoManifest {
    private val ID = Regex("^[a-z0-9_-]{1,32}$")
    private val ASSET = Regex("^promo/[a-z0-9_-]{1,40}\\.(png|webp|jpg)$")
    const val MAX_ENTRIES = 10

    /** Plain https link: no query, no fragment, no user info, so no per-user IDs or tracking parameters. */
    fun plainHttps(url: String): Boolean = runCatching {
        val u = java.net.URI(url)
        u.scheme == "https" && !u.host.isNullOrBlank() && u.rawQuery == null && u.rawFragment == null && u.rawUserInfo == null && u.port == -1
    }.getOrDefault(false)

    /** Returns only valid entries; an unreadable manifest returns an empty list (callers fall back to bundled). */
    fun parse(json: String, remote: Boolean): List<PromoEntry> = runCatching {
        val root = JSONObject(json)
        if (root.optInt("version", 0) != 1) return emptyList()
        val arr = root.getJSONArray("entries")
        (0 until minOf(arr.length(), MAX_ENTRIES)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id"); val title = o.optString("title").trim(); val line = o.optString("line", PromoCopy.LEARN_MORE).trim()
            val link = o.optString("link"); val weight = o.optInt("weight", 0)
            val image = if (o.isNull("image")) null else o.optString("image").takeIf { it.isNotBlank() }
            val imageOk = image == null || (if (remote) plainHttps(image) else ASSET.matches(image))
            if (!ID.matches(id) || title.isEmpty() || title.length > 40 || line.length > 60 || !plainHttps(link) || weight !in 1..100 || !imageOk) null
            else PromoEntry(id, title, line, image, link, weight, placeholder = o.optBoolean("placeholder", false))
        }
    }.getOrDefault(emptyList())
}

/** Source A: bundled with the app, default and ON. PLACEHOLDER creatives until Owner supplies real art. */
object BundledPromo {
    // Links are the existing public pages already used in the app (KeylineTeamApps, KeylineUpdate). Plain, no parameters.
    const val MANIFEST = """
{"version":1,"entries":[
 {"id":"aplus","title":"A+ Social","line":"Learn more","image":null,"link":"https://aplussocial.tech","weight":5,"placeholder":true},
 {"id":"keyline","title":"KeyLine","line":"Learn more","image":null,"link":"https://keyline.tech","weight":3,"placeholder":true},
 {"id":"archon","title":"Archon Aerospace","line":"Learn more","image":null,"link":"https://www.archonaerospace.com/software","weight":2,"placeholder":true}
]}"""
    val entries: List<PromoEntry> by lazy { PromoManifest.parse(MANIFEST, remote = false) }
}

/** The house-ad source: remote entries (Source B) only when the flag is on and a valid cached manifest exists; otherwise bundled. */
class HouseAdSource(private val remote: RemotePromoCache? = null) : AdSource {
    override fun entries(): List<PromoEntry> {
        val cache = remote
        if (PromoRemoteConfig.ENABLED && cache != null) {
            val r = runCatching { cache.cachedEntries() }.getOrDefault(emptyList())
            if (r.isNotEmpty()) return r
        }
        return BundledPromo.entries
    }
}

object PromoRotator {
    /** Weighted pick. [roll] in [0,1). */
    fun pick(entries: List<PromoEntry>, roll: Double): PromoEntry? {
        val total = entries.sumOf { it.weight }
        if (total <= 0) return null
        var x = roll.coerceIn(0.0, 0.999999) * total
        for (e in entries) { x -= e.weight; if (x < 0) return e }
        return entries.last()
    }
    /** The first view in a session shows the first entry (A+ Social); later views rotate by weight. */
    fun forView(entries: List<PromoEntry>, impressionsSoFar: Int, roll: Double): PromoEntry? =
        if (impressionsSoFar == 0) entries.firstOrNull() else pick(entries, roll)
}
