package pc.android.net

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject

/**
 * Partner affiliate links and card copy, loaded from the single config file
 * `docs/affiliate-links.json` (packaged as the `affiliate-links.json` asset).
 * Swap a homepage URL for an approved tracking link in that file only.
 */
data class AffiliatePartner(
    val id: String,
    val name: String,
    val company: String,
    val description: String,
    val url: String,
    /** Empty means no affiliate/commission line is shown (Airalo declined; Maya pending Impact approval). */
    val disclosure: String,
) {
    val poweredBy: String get() = "Powered by $name"
}

data class AffiliateCatalog(
    val priceLine: String,
    val disclosure: String,
    val partners: List<AffiliatePartner>,
) {
    fun partner(id: String): AffiliatePartner? = partners.firstOrNull { it.id.equals(id, ignoreCase = true) }
}

object AffiliateLinks {
    const val ASSET_NAME = "affiliate-links.json"
    const val PRICE_LINE = "Price shown on partner site"
    /** Legal-approved FTC line (launch-plan-v2). Place beside every affiliate link. */
    const val DISCLOSURE = "Affiliate link: KeyLine earns a commission if you buy through this link."
    /** Keyline mint — Custom Tab toolbar so the partner flow stays in Keyline's colors. */
    const val TOOLBAR_COLOR = 0xFF2EFF9A.toInt()
    const val NAV_COLOR = 0xFF0B0E14.toInt()

    /** Fallback used if the asset cannot be read. Must match docs/affiliate-links.json. */
    val DEFAULT: AffiliateCatalog = AffiliateCatalog(
        priceLine = PRICE_LINE,
        disclosure = DISCLOSURE,
        partners = listOf(
            // Maya: keep https://maya.net/ and no commission line until Impact approves.
            // Restore the disclosure and the tracking URL together once that link is issued.
            AffiliatePartner("maya", "Maya Mobile", "Mobile Maya Inc",
                "Data-only travel eSIMs in 165+ countries, sold by Maya Mobile.", "https://maya.net/", ""),
            AffiliatePartner("airalo", "Airalo", "AirGSM Pte. Ltd.",
                "Travel eSIMs in 200+ countries, sold by Airalo.", "https://www.airalo.com/", ""),
            AffiliatePartner("saily", "Saily", "Nord Security",
                "Travel eSIMs in 200+ destinations and an optional US number for calls and SMS, sold by Saily. Saily requires an ID and selfie check.", "https://go.saily.site/aff_c?offer_id=101&aff_id=18036", DISCLOSURE),
        ),
    )

    @Volatile private var cached: AffiliateCatalog? = null

    fun catalog(context: Context? = null): AffiliateCatalog {
        cached?.let { return it }
        val text = readJson(context)
        val parsed = runCatching { parse(text) }.getOrElse { DEFAULT }
        cached = parsed
        return parsed
    }

    fun partner(id: String, context: Context? = null): AffiliatePartner? = catalog(context).partner(id)

    /** Test hook: drop the in-memory cache after swapping the config. */
    fun resetCache() { cached = null }

    fun parse(text: String): AffiliateCatalog {
        val o = JSONObject(text)
        val price = o.optString("priceLine").ifBlank { PRICE_LINE }
        val disclosure = o.optString("disclosure").ifBlank { DISCLOSURE }
        val arr = o.getJSONArray("partners")
        val partners = buildList {
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val url = p.getString("url").trim()
                require(url.startsWith("https://")) { "affiliate URL must be https: $url" }
                val partnerDisclosure = if (p.has("disclosure")) p.getString("disclosure").trim() else disclosure
                add(AffiliatePartner(
                    id = p.getString("id").trim(),
                    name = p.getString("name").trim(),
                    company = p.getString("company").trim(),
                    description = p.getString("description").trim(),
                    url = url,
                    disclosure = partnerDisclosure,
                ))
            }
        }
        require(partners.isNotEmpty()) { "affiliate-links.json has no partners" }
        return AffiliateCatalog(price, disclosure, partners)
    }

    /**
     * Existing in-app title (moko `unable_to_open_browser_title`). Reused so we do not ship new copy.
     * The matching description is about calls and must not be used here.
     */
    const val OPEN_BROWSER_ERROR = "Error opening browser"

    /** Plain system-browser VIEW, with no Custom Tab extras. */
    fun systemBrowserIntent(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    /**
     * Opens [url] in the system browser. Returns true if an activity was started.
     * If it fails, shows [OPEN_BROWSER_ERROR] as a short toast.
     */
    fun openInSystemBrowser(context: Context, url: String): Boolean {
        val intent = systemBrowserIntent(url)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!ok) Toast.makeText(context, OPEN_BROWSER_ERROR, Toast.LENGTH_SHORT).show()
        return ok
    }

    /**
     * Opens [url] in an Android Custom Tab with Keyline's toolbar color (mint).
     * Uses the public Custom Tabs extras so we do not ship a browser-library dependency.
     * If the Custom Tab cannot start, falls back to [openInSystemBrowser].
     * Returns true if an activity was started.
     */
    fun openInCustomTab(context: Context, url: String): Boolean {
        val intent = customTabIntent(url)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (ok) return true
        return openInSystemBrowser(context, url)
    }

    fun customTabIntent(url: String? = null): Intent {
        val intent = Intent(Intent.ACTION_VIEW).apply { if (url != null) data = Uri.parse(url) }
        val extras = Bundle()
        extras.putBinder("android.support.customtabs.extra.SESSION", null)
        extras.putBinder("androidx.browser.customtabs.extra.SESSION", null)
        intent.putExtras(extras)
        intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", TOOLBAR_COLOR)
        intent.putExtra("androidx.browser.customtabs.extra.TOOLBAR_COLOR", TOOLBAR_COLOR)
        intent.putExtra("android.support.customtabs.extra.SECONDARY_TOOLBAR_COLOR", NAV_COLOR)
        intent.putExtra("androidx.browser.customtabs.extra.NAVIGATION_BAR_COLOR", NAV_COLOR)
        intent.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
        intent.putExtra("androidx.browser.customtabs.extra.TITLE_VISIBILITY", 1)
        return intent
    }

    private fun readJson(context: Context?): String {
        context?.assets?.open(ASSET_NAME)?.bufferedReader()?.use { return it.readText() }
        AffiliateLinks::class.java.classLoader?.getResourceAsStream(ASSET_NAME)?.bufferedReader()?.use { return it.readText() }
        return defaultJson()
    }

    internal fun defaultJson(): String = """
        {
          "priceLine": "$PRICE_LINE",
          "disclosure": "$DISCLOSURE",
          "partners": [
            {"id":"maya","name":"Maya Mobile","company":"Mobile Maya Inc","description":"Data-only travel eSIMs in 165+ countries, sold by Maya Mobile.","url":"https://maya.net/","disclosure":""},
            {"id":"airalo","name":"Airalo","company":"AirGSM Pte. Ltd.","description":"Travel eSIMs in 200+ countries, sold by Airalo.","url":"https://www.airalo.com/","disclosure":""},
            {"id":"saily","name":"Saily","company":"Nord Security","description":"Travel eSIMs in 200+ destinations and an optional US number for calls and SMS, sold by Saily. Saily requires an ID and selfie check.","url":"https://go.saily.site/aff_c?offer_id=101&aff_id=18036"}
          ]
        }
    """.trimIndent()
}
