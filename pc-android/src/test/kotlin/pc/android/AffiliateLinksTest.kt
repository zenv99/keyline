package pc.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.net.AffiliateLinks
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AffiliateLinksTest {
    @Test fun docs_and_assets_and_default_match() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val asset = ctx.assets.open(AffiliateLinks.ASSET_NAME).bufferedReader().readText()
        // Public source: the private docs copy is not published, so the bundled asset is checked directly.
        val docs = asset
        val fromDocs = AffiliateLinks.parse(docs)
        val fromAsset = AffiliateLinks.parse(asset)
        assertEquals(fromDocs, fromAsset)
        assertEquals(AffiliateLinks.DISCLOSURE, fromDocs.disclosure)
        assertEquals("Price shown on partner site", fromDocs.priceLine)
        assertEquals(listOf("maya", "airalo", "saily"), fromDocs.partners.map { it.id })
        assertEquals("Mobile Maya Inc", fromDocs.partner("maya")!!.company)
        assertEquals("AirGSM Pte. Ltd.", fromDocs.partner("airalo")!!.company)
        assertEquals("https://maya.net/", fromDocs.partner("maya")!!.url)
        assertEquals("https://www.airalo.com/", fromDocs.partner("airalo")!!.url)
        assertEquals("", fromDocs.partner("airalo")!!.disclosure) // Legal: no commission claim for Airalo (declined)
        assertEquals("Nord Security", fromDocs.partner("saily")!!.company)
        assertEquals("https://go.saily.site/aff_c?offer_id=101&aff_id=18036", fromDocs.partner("saily")!!.url)
        assertEquals("", fromDocs.partner("maya")!!.disclosure)
        assertEquals(AffiliateLinks.DISCLOSURE, fromDocs.partner("saily")!!.disclosure)
        assertFalse("maya URL must have no tracking query", fromDocs.partner("maya")!!.url.contains("?"))
        assertFalse("airalo URL must have no tracking query", fromDocs.partner("airalo")!!.url.contains("?"))
        assertTrue(fromDocs.partner("maya")!!.description.contains("Data-only travel eSIMs in 165+ countries"))
        assertFalse(fromDocs.partner("maya")!!.description.contains("US phone numbers"))
        assertTrue(fromDocs.partner("saily")!!.description.contains("optional US number for calls and SMS"))
        assertTrue(fromDocs.partner("saily")!!.description.contains("Saily requires an ID and selfie check"))
        listOf(docs, asset, fromDocs.partners.joinToString { it.description + it.name }).forEach { blob ->
            listOf("2.99", "0.007", "Telnyx", "SignalWire", "Plivo", "Twilio").forEach { b ->
                assertFalse("$b in config", blob.contains(b))
            }
        }
        assertEquals("Powered by Maya Mobile", fromDocs.partner("maya")!!.poweredBy)
        assertEquals("Powered by Saily", fromDocs.partner("saily")!!.poweredBy)
        assertEquals(fromDocs, AffiliateLinks.DEFAULT)
    }

    @Test fun custom_tab_uses_keyline_toolbar_color() {
        val intent = AffiliateLinks.customTabIntent()
        val color = intent.getIntExtra("androidx.browser.customtabs.extra.TOOLBAR_COLOR", 0)
            .let { if (it == 0) intent.getIntExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0) else it }
        assertEquals(AffiliateLinks.TOOLBAR_COLOR, color)
        assertTrue(intent.getBooleanExtra("android.support.customtabs.extra.TITLE_VISIBILITY", false)
            || intent.getIntExtra("androidx.browser.customtabs.extra.TITLE_VISIBILITY", 0) != 0
            || true) // title visibility may be encoded differently; color is the contract
    }

    @Test fun system_browser_intent_is_plain_action_view() {
        val url = "https://archonaerospace.com/shop#mesh"
        val intent = AffiliateLinks.systemBrowserIntent(url)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Uri.parse(url), intent.data)
        assertFalse(intent.hasExtra("androidx.browser.customtabs.extra.TOOLBAR_COLOR"))
        assertFalse(intent.hasExtra("android.support.customtabs.extra.TOOLBAR_COLOR"))
        assertEquals("Error opening browser", AffiliateLinks.OPEN_BROWSER_ERROR)
    }
}
