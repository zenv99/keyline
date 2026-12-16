package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.KeylineTheme
import pc.android.phonelink.*
import pc.android.phonelink.promo.*
import java.io.File

class MapPromoPrefs : PromoPrefs {
    val m = HashMap<String, String>()
    override fun getString(key: String) = m[key]
    override fun putString(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneLinkPromoLogicTest {
    private val bundled get() = BundledPromo.entries

    @Test fun bundled_manifest_parses_in_order_with_placeholders_and_plain_links() {
        assertEquals(listOf("aplus", "keyline", "archon"), bundled.map { it.id })
        assertEquals(listOf("A+ Social", "KeyLine", "Archon Aerospace"), bundled.map { it.title })
        bundled.forEach {
            assertTrue(it.placeholder); assertEquals(PromoCopy.LEARN_MORE, it.line); assertNull(it.image)
            assertTrue(it.link, PromoManifest.plainHttps(it.link)); assertFalse(it.link.contains("?")); assertFalse(it.link.contains("utm"))
        }
    }

    @Test fun manifest_parsing_rejects_bad_entries() {
        fun one(e: String, remote: Boolean = true) = PromoManifest.parse("""{"version":1,"entries":[$e]}""", remote)
        val ok = """{"id":"a","title":"A","line":"Learn more","image":null,"link":"https://example.org/x","weight":2}"""
        assertEquals(1, one(ok).size)
        assertTrue(one(ok.replace("https://example.org/x", "https://example.org/x?uid=1")).isEmpty())   // query = per-user ID risk
        assertTrue(one(ok.replace("https://example.org/x", "https://example.org/x#u1")).isEmpty())
        assertTrue(one(ok.replace("https://example.org/x", "http://example.org/x")).isEmpty())
        assertTrue(one(ok.replace("\"weight\":2", "\"weight\":0")).isEmpty())
        assertTrue(one(ok.replace("\"title\":\"A\"", "\"title\":\"\"")).isEmpty())
        assertTrue(one(ok.replace("\"image\":null", "\"image\":\"https://cdn.example.org/a.png?t=1\"")).isEmpty())
        assertEquals(1, one(ok.replace("\"image\":null", "\"image\":\"https://cdn.example.org/a.png\"")).size)
        assertTrue(one(ok.replace("\"image\":null", "\"image\":\"../secret.png\""), remote = false).isEmpty())
        assertEquals(1, one(ok.replace("\"image\":null", "\"image\":\"promo/aplus.png\""), remote = false).size)
        assertTrue(PromoManifest.parse("""{"version":2,"entries":[$ok]}""", true).isEmpty())
        assertTrue(PromoManifest.parse("not json", true).isEmpty())
    }

    @Test fun weighted_rotation_follows_weights_and_a_plus_social_is_first() {
        val e = bundled // weights 5, 3, 2
        assertEquals("aplus", PromoRotator.pick(e, 0.0)!!.id); assertEquals("aplus", PromoRotator.pick(e, 0.49)!!.id)
        assertEquals("keyline", PromoRotator.pick(e, 0.5)!!.id); assertEquals("keyline", PromoRotator.pick(e, 0.79)!!.id)
        assertEquals("archon", PromoRotator.pick(e, 0.8)!!.id); assertEquals("archon", PromoRotator.pick(e, 0.9999)!!.id)
        val rnd = java.util.Random(7); val n = 20000
        val counts = (1..n).groupingBy { PromoRotator.pick(e, rnd.nextDouble())!!.id }.eachCount()
        assertEquals(0.5, counts["aplus"]!! / n.toDouble(), 0.02); assertEquals(0.3, counts["keyline"]!! / n.toDouble(), 0.02); assertEquals(0.2, counts["archon"]!! / n.toDouble(), 0.02)
        assertEquals("aplus", PromoRotator.forView(e, 0, 0.99)!!.id)            // first view in a session
        assertEquals("archon", PromoRotator.forView(e, 1, 0.99)!!.id)
        assertNull(PromoRotator.pick(emptyList(), 0.3))
    }

    @Test fun frequency_cap_is_three_per_session_and_resets_next_session() {
        val prefs = MapPromoPrefs(); val s = PromoSession(prefs, "s1")
        repeat(3) { assertTrue(s.recordImpression()) }
        assertFalse(s.recordImpression()); assertFalse(s.canShow()); assertEquals(3, s.impressions)
        assertFalse(PromoSession(prefs, "s1").canShow())                         // stored locally, same session
        assertTrue(PromoSession(prefs, "s2").canShow())                          // new app session
    }

    @Test fun dismissal_hides_for_the_rest_of_the_session_only() {
        val prefs = MapPromoPrefs(); val s = PromoSession(prefs, "s1")
        assertTrue(s.recordImpression()); s.dismiss()
        assertTrue(s.dismissed); assertFalse(s.canShow()); assertFalse(s.recordImpression())
        assertFalse(PromoSession(prefs, "s1").canShow())
        assertTrue(PromoSession(prefs, "s2").canShow())
    }

    @Test fun call_in_call_and_dialer_screens_never_get_the_slot() {
        listOf(PromoScreen.CALL, PromoScreen.IN_CALL, PromoScreen.DIALER).forEach { assertFalse(PromoPolicy.allowed(it)) }
        assertEquals(setOf(PromoScreen.PHONE_LINK_UPGRADE), PromoScreen.values().filter { PromoPolicy.allowed(it) }.toSet())
        // Source check: exactly one PromoSlot call site (the upgrade screen); nothing in the app's main code (calls, dialer) uses it.
        val phonelink = File("src/phonelink"); assertTrue(phonelink.isDirectory)
        val calls = phonelink.walk().filter { it.extension == "kt" && it.name != "PromoSlot.kt" }
            .sumOf { Regex("\\bPromoSlot\\(").findAll(it.readText()).count() }
        assertEquals(1, calls)
        val screens = File("src/phonelink/kotlin/pc/android/phonelink/PhoneLinkScreens.kt").readText()
        assertTrue(screens.contains("PromoSlot(pc.android.phonelink.promo.PromoScreen.PHONE_LINK_UPGRADE"))
        listOf(File("src/main"), File("../src/simplex-chat/apps/multiplatform/common/src")).filter { it.isDirectory }.forEach { root ->
            root.walk().filter { it.extension == "kt" }.forEach { f ->
                val t = f.readText(); assertFalse("${f.path} uses the promo slot", t.contains("PromoSlot") || t.contains("phonelink.promo"))
            }
        }
    }

    @Test fun banner_code_has_no_network_tracking_or_ad_ids() {
        val dir = File("src/phonelink/kotlin/pc/android/phonelink/promo")
        val net = Regex("okhttp|HttpURLConnection|java\\.net\\.URL\\b|\\bURL\\(|openConnection|Socket|coil|AsyncImage|glide|picasso|WebView|ktor|Retrofit", RegexOption.IGNORE_CASE)
        val track = Regex("AdvertisingId|ANDROID_ID|firebase|analytics|gms\\.ads|admob|pixel|fingerprint", RegexOption.IGNORE_CASE)
        fun code(n: String) = File(dir, n).readText().replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("//[^\n]*"), "")
        listOf("PromoSlot.kt", "PromoModel.kt", "PromoSession.kt").forEach { n ->
            val t = code(n); assertFalse("$n does network I/O", net.containsMatchIn(t)); assertFalse("$n tracks", track.containsMatchIn(t))
        }
        // Source B (off by default) is the only file allowed to fetch, and it carries no tracking either.
        assertFalse(track.containsMatchIn(code("PromoRemote.kt")))
        assertTrue(File(dir, "PromoRemote.kt").readText().contains("CookieJar.NO_COOKIES"))
    }

    @Test fun remote_source_b_is_off_by_default_with_a_placeholder_url() {
        assertFalse(PromoRemoteConfig.ENABLED)
        assertTrue(PromoRemoteConfig.MANIFEST_URL.contains(".invalid/"))
        var fetches = 0
        val cache = RemotePromoCache(createTempDir(), MapPromoPrefs(), { _, _ -> fetches++; null })   // default enabled = ENABLED (false)
        assertFalse(cache.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE)); assertEquals(0, fetches)
        assertEquals(BundledPromo.entries, HouseAdSource(cache).entries())
        assertEquals(BundledPromo.entries, HouseAdSource(null).entries())
    }

    @Test fun remote_when_enabled_fetches_once_a_day_never_on_call_screens_and_falls_back_on_failure() {
        var now = 1_000_000L; var fetches = 0; var body: ByteArray? = "garbage".toByteArray()
        val dir = createTempDir()
        val cache = RemotePromoCache(dir, MapPromoPrefs(), { _, _ -> fetches++; body }, clock = { now }, enabled = true, url = "https://example.org/m.json")
        listOf(PromoScreen.CALL, PromoScreen.IN_CALL, PromoScreen.DIALER).forEach { assertFalse(cache.refreshIfDue(it)) }
        assertEquals(0, fetches)
        assertTrue(cache.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE)); assertEquals(1, fetches)
        assertTrue(cache.cachedEntries().isEmpty())                               // bad manifest -> bundled
        body = """{"version":1,"entries":[{"id":"x","title":"X","line":"Learn more","image":null,"link":"https://example.org/","weight":1}]}""".toByteArray()
        now += 60 * 60 * 1000; assertFalse(cache.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE)); assertEquals(1, fetches)   // < 1 day
        now += PromoRemoteConfig.MIN_INTERVAL_MS; assertTrue(cache.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE)); assertEquals(2, fetches)
        assertEquals(listOf("x"), cache.cachedEntries().map { it.id })
        val failing = RemotePromoCache(createTempDir(), MapPromoPrefs(), { _, _ -> error("offline") }, clock = { now }, enabled = true, url = "https://example.org/m.json")
        assertTrue(failing.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE)); assertTrue(failing.cachedEntries().isEmpty())
        assertFalse(RemotePromoCache(dir, MapPromoPrefs(), { _, _ -> null }, enabled = true, url = "https://example.org/m.json?id=1").refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class PhoneLinkPromoUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private fun checkout(session: PromoSession) = rule.setContent { KeylineTheme {
        PhoneLinkCheckoutScreen(null, { _: String -> PhoneLinkLicense.Result.Invalid("x") }, {}, release = true, opener = LinkOpener { opened += it },
            promoSource = HouseAdSource(null), promoSession = session)
    } }

    @Test fun upgrade_screen_shows_a_plus_social_first_and_opens_a_plain_link() {
        val s = PromoSession(MapPromoPrefs(), "ui1"); checkout(s)
        rule.onAllNodesWithTag("kl-promo-slot").assertCountEquals(1)
        rule.onNodeWithTag("kl-promo-slot").performScrollTo()
        rule.onNodeWithTag("kl-promo-title", useUnmergedTree = true).assertTextEquals("A+ Social")
        rule.onNodeWithTag("kl-promo-placeholder", useUnmergedTree = true).assertExists()
        assertEquals(1, s.impressions)
        rule.onNodeWithTag("kl-promo-slot").performClick()
        assertEquals(listOf("https://aplussocial.tech"), opened)
        rule.waitForIdle(); assertEquals(1, s.impressions)                        // one rotation per view, no recount on recomposition
    }

    @Test fun x_dismisses_for_the_session() {
        val s = PromoSession(MapPromoPrefs(), "ui2"); checkout(s)
        rule.onNodeWithTag("kl-promo-dismiss", useUnmergedTree = true).performScrollTo().performClick()
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist()
        assertTrue(s.dismissed); assertTrue(opened.isEmpty())
    }

    @Test fun capped_session_shows_no_slot() {
        val s = PromoSession(MapPromoPrefs(), "ui3"); repeat(3) { s.recordImpression() }; checkout(s)
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist(); assertEquals(3, s.impressions)
    }

    @Test fun slot_on_a_call_screen_renders_nothing_and_counts_nothing() {
        val s = PromoSession(MapPromoPrefs(), "ui4")
        rule.setContent { KeylineTheme { PromoSlot(PromoScreen.CALL, HouseAdSource(null), s, onOpen = { opened += it }) } }
        rule.onNodeWithTag("kl-promo-slot").assertDoesNotExist(); assertEquals(0, s.impressions)
    }
}
