package pc.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pc.android.ui.*
import pc.identity.*
import java.io.File

/**
 * Real renders of the app's Compose screens with Robolectric NATIVE graphics (the real Android Skia/HWUI pipeline on the JVM).
 * Run only when PC_SCREENSHOT_DIR is set; writes PNGs there.
 */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotRenders {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("PC_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String, content: @Composable () -> Unit, cropBottom: Boolean = false, prep: () -> Unit = {}) {
        org.junit.Assume.assumeTrue(out != null)
        rule.setContent { PcTheme(dark = true, dynamic = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
        prep(); rule.mainClock.advanceTimeBy(3000); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        val outBmp = if (cropBottom) cropTrailingBackground(bmp) else bmp
        File(out, "$name.png").outputStream().use { outBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Trim empty background below the last drawn pixel so a tall viewport doesn't leave a long blank tail. */
    private fun cropTrailingBackground(bmp: Bitmap, bg: Int = android.graphics.Color.parseColor("#0B0E14"), padPx: Int = 48): Bitmap {
        var last = 0
        for (y in bmp.height - 1 downTo 0) {
            var found = false
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val dr = kotlin.math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(bg))
                val dg = kotlin.math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(bg))
                val db = kotlin.math.abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(bg))
                if (dr > 8 || dg > 8 || db > 8) { found = true; break }
                x += 3
            }
            if (found) { last = y; break }
        }
        check(last > 0) { "full-length shot had no content to crop to" }
        // If content reaches the last rows, the viewport was too short and we would be cutting off the bottom.
        check(last < bmp.height - 16) { "full-length shot filled the tall viewport; increase height (content ends at y=$last of ${bmp.height})" }
        val bottom = (last + padPx).coerceAtMost(bmp.height - 1)
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bottom + 1)
    }

    // ---- editable usernames (24 Nov 2026) ----
    @Test fun u1_settings_username_row() = shot("u1-settings-username-row", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineSettingsTab(KeylineSamples.settings, pc.android.home.SettingsActions(onUsername = {})) } })
    @Test fun u2_username_edit() = shot("u2-username-edit", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineUsernameScreen("ada.42", publishing = true, busy = false, error = null, done = null, onSave = {}, onBack = {}) } }) {
        rule.onNodeWithTag("kl-username-input").performTextClearance(); rule.onNodeWithTag("kl-username-input").performTextInput("ada.keyline")
    }
    @Test fun u3_username_taken() = shot("u3-username-taken-anonymous", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineUsernameScreen("ada.42", publishing = false, busy = false, error = "@maya.k is already taken. Try another name. You're still @ada.42.", done = null, onSave = {}, onBack = {}) } })

    // ---- v1.1: the screens the app now runs (pc.android.home), sample data ----
    @Test fun v11_01_opening() = shot("v1.1-01-opening", { pc.android.home.KeylineTheme { pc.android.home.KeylineWelcomeScreen({}, onRestore = {}) } })
    @Test fun v12_01_opening() = shot("v1.2-01-opening", { pc.android.home.KeylineTheme { pc.android.home.KeylineWelcomeScreen({}, onRestore = {}, versionLabel = "Keyline 1.2") } })
    @Test fun v131_01_opening() = shot("v1.3.1-01-opening", { pc.android.home.KeylineTheme { pc.android.home.KeylineWelcomeScreen({}, onRestore = {}, versionLabel = "Keyline 1.3.1") } })
    @Ignore("Withdrawn first-party Maya card on the numbers home; customer 1.3.4 uses partner Get a number")
    @Test fun v131_07_numbers_esim() = shot("v1.3.1-07-numbers-esim", { KeylineSamples.Home(pc.android.home.HomeTab.NUMBERS) }) {
        rule.onNodeWithTag("kl-numbers-maya").performScrollTo()
    }
    @Test fun v12_02_restore() = shot("v1.2-02-restore", { pc.android.home.KeylineTheme { pc.android.home.KeylineRestoreScreen({}, {}, {}) } })
    @Test fun v12_03_backup() = shot("v1.2-03-backup", { pc.android.home.KeylineTheme { pc.android.home.KeylineBackupScreen("", "", {}, {}, {}, {}) } })
    @Test fun v12_04_settings_backup() = shot("v1.2-04-profile-settings-backup", { pc.android.home.KeylineTheme {
        pc.android.home.ProfileQrSheet(KeylineSamples.me, initialTab = pc.android.home.ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {},
            settings = { pc.android.home.KeylineSettingsTab(KeylineSamples.settings, pc.android.home.SettingsActions()) }) {} } })
    @Test fun v11_02_home_chats() = shot("v1.1-02-home-chats", { KeylineSamples.Home() })
    @Test fun v11_03_qr_sheet() = shot("v1.1-03-qr-sheet", { pc.android.home.KeylineTheme {
        pc.android.home.ProfileQrSheet(KeylineSamples.me, onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {}) {} } })
    @Test fun v11_04_numbers_tab() = shot("v1.1-04-numbers-tab", { KeylineSamples.Home(pc.android.home.HomeTab.NUMBERS) })
    @Test fun v11_05_new_menu() = shot("v1.1-05-new-chat-group-menu", { KeylineSamples.Home(fabOpen = true) })
    @Test fun v11_06_calls() = shot("v1.1-06-calls-tab", { KeylineSamples.Home(pc.android.home.HomeTab.CALLS) })
    @Test fun v11_07_settings() = shot("v1.1-07-profile-settings", { pc.android.home.KeylineTheme {
        pc.android.home.ProfileQrSheet(KeylineSamples.me, initialTab = pc.android.home.ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {},
            settings = { pc.android.home.KeylineSettingsTab(KeylineSamples.settings, pc.android.home.SettingsActions()) }) {} } })
    @Test fun v11_16_contacts() = shot("v1.1-16-contacts-tab", { KeylineSamples.Home(pc.android.home.HomeTab.CONTACTS) })
    @Test fun v11_17_notifications() = shot("v1.1-17-notifications-advanced", { pc.android.home.KeylineTheme {
        pc.android.home.NotificationModeScreen(pc.android.home.NotifChoice.INSTANT, {}, {}) } })
    @Test fun v11_08_setup() = shot("v1.1-08-setup", { pc.android.home.KeylineTheme { pc.android.home.KeylineSetupScreen(listOf(
        pc.android.home.RelayPresetUi(1, "Preset relays", "Default network relays, fast and well-tested", true, true),
        pc.android.home.RelayPresetUi(2, "Flux", "Independent decentralized cloud, adds operator diversity", true, true)),
        pc.android.home.NotifChoice.INSTANT, {}, {}, {}) } })
    @Test fun v11_09_deeplink() = shot("v1.1-09-deeplink-connect", { pc.android.home.KeylineTheme { KeylineSamples.Home()
        pc.android.home.DeepLinkConfirmSheet(pc.links.KeylineLink.parse("keyline://connect?handle=@maya.chen&link=simplex%3A%2Fcontact%23x&source=aplussocial")!!, {}, {}) } })

    @Test fun v11_10_donate() = shot("v1.1-10-support-donate", { pc.android.home.KeylineTheme { pc.android.home.SupportDonateScreen(onCopy = { _, _ -> }, onBack = {}) } })
    @Test fun v11_11_legal() = shot("v1.1-11-legal-credits", { pc.android.home.KeylineTheme { pc.android.home.LegalCreditsScreen({}) } })

    @Test fun v11_12_numbers_global() = shot("v1.1-12-numbers-global", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "picker") } })
    @Test fun v11_13_numbers_india() = shot("v1.1-13-numbers-india", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "picker", initialCountry = "IN") } })
    @Test fun v11_14_numbers_search() = shot("v1.1-14-numbers-search-91", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "picker", initialQuery = "+91") } })

    private fun shotStore() = pc.android.home.NumberOrderStore(File(System.getProperty("java.io.tmpdir"), "shot-orders-" + System.nanoTime()))
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_01_numbers_az() = shot("v1.3.2-01-numbers-az", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "picker", orderStore = shotStore()) } })
    @Ignore("Withdrawn Keyline-sold number picker; see docs/internal/legacy-plans.md")
    @Test fun v132_02_numbers_az_jump() = shot("v1.3.2-02-numbers-az-jump-S", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "picker", orderStore = shotStore()) } }) {
        rule.onNodeWithTag("kl-az-S").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_03_us_numbers_priced() = shot("v1.3.2-03-us-212-priced", { NumberPickerScreen(pc.pstn.MockNumberDirectoryProvider(), {}, initialAreaCode = "212", country = "US", onPick = {}) }) {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("of 100 available", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_04_order_review() = shot("v1.3.2-04-order-review", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("US")!!,
        pc.pstn.CityCode("212", "New York"), "(212) 555-0100", { _, _ -> }, {}) } })
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_05_order_placed() = shot("v1.3.2-05-order-placed", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderPlacedScreen(
        pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0), {}) } })
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_06_numbers_home_with_order() {
        val st = shotStore()
        st.save(pc.pstn.NumberOrderBook(listOf(pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0))))
        shot("v1.3.2-06-numbers-home-order", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), orderStore = st) } })
    }
    private fun searchPerson(name: String, listing: pc.discovery.KeylineSearch.Listing = pc.discovery.KeylineSearch.Listing.OK) = pc.discovery.KeylineSearch.Person(
        pc.identity.IdentityKeyPair.generate().publicKey, "+0 4821 0937 5512 6604", name, if (listing == pc.discovery.KeylineSearch.Listing.OK) "simplex:/contact#x" else null,
        listing, 1_795_400_000L, 1_798_000_000L)
    private fun searchShot(file: String, q: String, r: pc.discovery.KeylineSearch.Result, tag: String) = shot(file, { pc.android.home.KeylineTheme {
        pc.android.home.KeylineSearchScreen(q, { r }, {}, {}, {}, now = 1_795_440_000L) } }) {
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }
    @Test fun v132_08_search_found() = searchShot("v1.3.2-08-search-found", "@ada.42",
        pc.discovery.KeylineSearch.Result.Found("@ada.42", listOf(searchPerson("ada.42")), false), "kl-dir-person")
    @Test fun v132_09_search_contested() = searchShot("v1.3.2-09-search-contested-withdrawn", "@same.name",
        pc.discovery.KeylineSearch.Result.Found("@same.name", listOf(searchPerson("same.name"), searchPerson("same.name", pc.discovery.KeylineSearch.Listing.WITHDRAWN)), true), "kl-dir-contested")
    @Test fun v132_10_search_superseded() = searchShot("v1.3.2-10-search-superseded", "@ada.42",
        pc.discovery.KeylineSearch.Result.Superseded("ada.42", "ada.keyline"), "kl-dir-superseded")
    @Test fun v132_11_search_offline() = searchShot("v1.3.2-11-search-offline", "@ada.42", pc.discovery.KeylineSearch.Result.Offline, "kl-dir-offline")
    @Test fun v132_12_search_not_found() = searchShot("v1.3.2-12-search-not-found", "+0 4821 0937 5512 6604",
        pc.discovery.KeylineSearch.Result.NotFound("+0 4821 0937 5512 6604"), "kl-dir-notfound")
    @Test fun v132_13_search_stale() = searchShot("v1.3.2-13-search-stale", "@old.name", pc.discovery.KeylineSearch.Result.Stale("@old.name"), "kl-dir-stale")
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_14_order_tiers() = shot("v1.3.2-14-order-tiers-plus-selected", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("US")!!,
        pc.pstn.CityCode("212", "New York"), "(212) 555-0100", { _, _ -> }, {}) } }) {
        rule.onNodeWithTag("kl-tier-plus").performScrollTo().performClick() }
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_15_order_tiers_mexico() = shot("v1.3.2-15-order-mexico", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("MX")!!,
        pc.pstn.CityCode("55", "Mexico City"), null, { _, _ -> }, {}) } })
    @Test fun v132_16_contacts_directory_action() = shot("v1.3.2-16-contacts-find-username", { pc.android.home.KeylineTheme {
        pc.android.home.ContactsTab(listOf(pc.android.home.ContactUi(1, "Maya")), "@ada.42", onSearchAction = {}) } })
    @Test fun v132_17_search_empty() = shot("v1.3.2-17-search-empty", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineSearchScreen("", { pc.discovery.KeylineSearch.Result.Offline }, {}, {}, {}) } })
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v132_07_plus_get() = shot("v1.3.2-07-plus-get", { PlusUnlockScreen(null, null, false, {}, {}, {}, allowScan = false) })

    @Test fun v11_15_call_poor_connection() = shot("v1.1-15-call-poor-connection", {
        CallPreviewScreen("Maya", verified = false, keyChanged = false, alert = null, onAcceptNewKey = {}, onBack = {}, initialScenario = 1, showPreviewControls = false,
            poorConnection = pc.voice.CallQualityMonitor.Reason.PACKET_LOSS) })

    @Ignore("Withdrawn Keyline-sold number picker; see docs/internal/legacy-plans.md")
    @Test fun s11_number_picker_wholesale() = shot("number-picker-wholesale", { NumberPickerScreen(pc.pstn.MockNumberDirectoryProvider(), {}, initialAreaCode = "212") }) {
        rule.waitUntil(15_000) { rule.onAllNodesWithText("of 100 available", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun s9_plus_unlocked() {
        val seed = ByteArray(32) { 3 }
        val plus = PlusLicenseStore(File(rule.activity.noBackupFilesDir, "plus" + System.nanoTime()), SoftWrapper(), masterPublicKey = pc.license.PremiumLicense.publicKeyOf(seed))
        plus.unlock(pc.license.PremiumLicense.mint(seed, pc.license.PremiumLicense.Tier.FOUNDER, 0, keyId = "founder-01"))
        shot("09-plus-unlocked", { PlusUnlockScreen(plus.status(), "Unlocked: " + plus.status(), true, {}, {}, {}, keyId = plus.keyId()) })
    }

    @Test fun s10_settings_no_plus_row() {
        shot("10-settings-no-plus", { SettingsScreen("ada.42", IdentityRepository.Settings().powBits, {}, {}, {}, {}, {}, {}, plusStatus = null, onPlus = {}) })
        listOf("Unlock Plus", "Keyline Plus", "Plus key", "Get a Plus key").forEach { banned ->
            rule.onNodeWithText(banned, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun s1_onboarding() = shot("01-onboarding-username", { OnboardingScreen(false, null, {}, {}) }) { rule.onNodeWithTag("pc-username-input").performTextInput("ada.42") }

    @Test fun s2_number_card() {
        val repo = IdentityRepository(File(rule.activity.noBackupFilesDir, "shot" + System.nanoTime()), SoftWrapper())
        val s = repo.create(); repo.claimUsername(s, "ada.42")
        shot("02-me-invite-qr", { NumberCardScreen(s, "ada.42", repo.currentInvite(s).toText("ada.42"), 2, true, {}, {}, {}, {}, {}, {}) })
    }

    @Test fun s3_call_secure() = shot("03-call-secure-badge", {
        CallPreviewScreen("Mike", verified = false, keyChanged = false, alert = null, onAcceptNewKey = {}, onBack = {}, initialScenario = 2, showPreviewControls = false) })

    @Test fun s4_call_key_changed() = shot("04-call-key-changed-red-banner", {
        CallPreviewScreen("Mike", verified = false, keyChanged = false, alert = null, onAcceptNewKey = {}, onBack = {}, initialScenario = 4, showPreviewControls = false) })

    @Test fun s5_username_contested() {
        val now = System.currentTimeMillis() / 1000; val a = IdentityKeyPair.generate(); val b = IdentityKeyPair.generate(); val c = IdentityKeyPair.generate()
        val r = UsernameResolver.resolve("ada.42", listOf(UsernameClaim.create(a, "ada.42", SeqCounter(), now - 86400 * 40), UsernameClaim.create(b, "ada.42", SeqCounter(), now)), now,
            pinned = a.publicKey, lookalikeClaims = listOf(UsernameClaim.create(c, "ada_42", SeqCounter(), now)))
        shot("05-add-contact-username-contested", { AddContactScreen({}, {}, r, null, {}, {}) })
    }

    @Test fun s6_request_inbox() {
        val me = IdentityKeyPair.generate(); val now = System.currentTimeMillis() / 1000
        val ib = pc.inbox.RequestInbox(pc.inbox.PowParams.DEFAULT.copy(bits = 2), me = me.publicKey, clock = { now })
        listOf("Ana Lima" to "Met you at the workshop, this is Ana", "Rafi" to "", "Crypto Prizes" to "You won! Claim now").forEach { (n, note) ->
            ib.receive(pc.inbox.ContactRequest.create(IdentityKeyPair.generate(), me.publicKey, ib.params, n, note, "addr", now - 600)!!.first.encode()) }
        ib.all().first { it.request.displayName == "Rafi" }.let { ib.setLiveness(it.request.sender, Liveness.INACTIVE) }
        shot("06-request-inbox", { RequestInboxScreen(ib.pending(), pc.inbox.PowParams.DEFAULT, {}, {}, {}, {}) })
    }

    @Test fun s7_badge_sentence_onion_fallback() = shot("07-call-badge-one-sentence", {
        Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
            val r = pc.security.BadgeEngine.evaluate(WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, false, 6000).copy(onionFellBack = true))
            PcCallSecurityOverlay(WebRtcCallMapping.inputs(true, WebRtcCallMapping.Candidate.RELAY, WebRtcCallMapping.Candidate.RELAY, true, false, 6000).copy(onionFellBack = true), "Mike", null, {}, {})
            Spacer(Modifier.height(32.dp)); BadgeExplanation(r, "Mike", null, null)
        } })

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_01_order_perks() = shot("v1.3.3-01-order-tiers-perks", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("US")!!,
        pc.pstn.CityCode("212", "New York"), "(212) 555-0100", { _, _ -> }, {}) } })

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_02_checkout_standard_crypto_and_card() = shot("v1.3.3-02-checkout-standard-pay", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("US")!!,
        pc.pstn.CityCode("212", "New York"), "(212) 555-0100", { _, _ -> }, {}) } }) {
        rule.onNodeWithTag("kl-pay-card").performScrollTo()
    }

    /** Full-length Standard checkout: top app bar through plan cards, summary, pay methods, and the place-order button. Tall viewport, no scroll, cropped to content. */
    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v133_02b_checkout_standard_full() {
        shot("v1.3.3-02b-checkout-standard-full", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderScreen(pc.pstn.GlobalCoverage.byIso("US")!!,
            pc.pstn.CityCode("212", "New York"), "(212) 555-0100", { _, _ -> }, {}) } }, cropBottom = true)
        rule.onNodeWithText("Your number order").assertExists()
        rule.onNodeWithTag("kl-order-price").assertTextContains("\$2.99", substring = true)
        rule.onNodeWithTag("kl-checkout-summary").assertExists()
        rule.onNodeWithTag("kl-pay-crypto").assertExists()
        rule.onNodeWithTag("kl-pay-card").assertExists()
        rule.onNodeWithTag("kl-order-place").assertExists()
    }

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_03_numbers_list_two() {
        val st = shotStore()
        st.save(pc.pstn.NumberOrderBook(listOf(
            pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0, tierId = "standard"),
            pc.pstn.NumberOrder("KN-8RJ3N0YB", "GB", "United Kingdom", "+44", "20", "London", null, 599, 0, tierId = "plus"),
        )))
        shot("v1.3.3-03-numbers-list-two", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), orderStore = st) } })
    }

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_04_add_number_entry() {
        val st = shotStore()
        st.save(pc.pstn.NumberOrderBook(listOf(
            pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0),
            pc.pstn.NumberOrder("KN-8RJ3N0YB", "CA", "Canada", "+1", "416", "Toronto", null, 299, 0),
        )))
        shot("v1.3.3-04-add-number-entry", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), orderStore = st) } }) {
            rule.onNodeWithTag("kl-numbers-add").assertExists()
        }
    }

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_05_burn_confirm() = shot("v1.3.3-05-burn-confirm", { pc.android.home.KeylineTheme {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            pc.android.home.BurnNumberDialog(
                pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0, tierId = "standard"),
                onDismiss = {}, onConfirm = {})
        }
    } })

    @Ignore("Withdrawn Keyline-sold number plans or dropped Plus UI; see docs/internal/legacy-plans.md and KeylineFeatures.PLUS_ENABLED")
    @Test fun v133_06_order_placed_standard_crypto() = shot("v1.3.3-06-order-placed-standard", { pc.android.home.KeylineTheme { pc.android.home.NumberOrderPlacedScreen(
        pc.pstn.NumberOrder("KN-7QH2M9XA", "US", "United States", "+1", "212", "New York", "(212) 555-0100", 299, 0, tierId = "standard", payMethod = "crypto"), {}, {}) } })

    /** Full-length Get a number: partner cards, Powered by, price line, FTC disclosure. Tall viewport, no mid-scroll crop. */
    @Test @Config(qualifiers = "w411dp-h2400dp-night-xxhdpi")
    fun v134_01_get_a_number() {
        shot("v1.3.4-01-get-a-number", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "partners", orderStore = shotStore()) } }, cropBottom = true)
        rule.onNodeWithTag("kl-get-number").assertExists()
        rule.onNodeWithTag("kl-partner-maya").assertExists()
        rule.onNodeWithTag("kl-partner-airalo").assertExists()
        rule.onNodeWithTag("kl-partner-saily").assertExists()
        rule.onNodeWithTag("kl-partner-disclosure-maya").assertDoesNotExist()
        rule.onNodeWithTag("kl-partner-disclosure-airalo").assertDoesNotExist()
        rule.onNodeWithTag("kl-partner-disclosure-saily", useUnmergedTree = true).assertTextEquals(pc.android.net.AffiliateLinks.DISCLOSURE)
        rule.onNodeWithText("Data-only travel eSIMs in 165+ countries", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-partner-kyc-saily", useUnmergedTree = true).assertTextEquals("Needs ID + selfie (done by Saily)")
        rule.onNodeWithText("Saily requires an ID and selfie check", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("US phone numbers and travel eSIMs", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Add your new number is only for number sellers (Saily), not data-only Maya or Airalo. */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_03_add_your_new_number() {
        shot("v1.3.4-03-add-your-new-number", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "add_saved", initialAddPartnerId = "saily", orderStore = shotStore()) } }, cropBottom = true)
        rule.onNodeWithTag("kl-add-number").assertExists()
        rule.onNodeWithTag("kl-add-powered", useUnmergedTree = true).assertTextEquals("Powered by Saily")
        rule.onNodeWithTag("kl-add-number-disclosure", useUnmergedTree = true).assertTextEquals(pc.android.net.AffiliateLinks.DISCLOSURE)
    }

    /** Numbers list with a labeled partner number and Powered by Maya Mobile. */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_05_numbers_list_partner() {
        val st = shotStore()
        val book = pc.pstn.NumberOrderBook()
        book.recordPartner("+1 212 555 0100", "saily", "Saily", 0, "Work")
        st.save(book)
        shot("v1.3.4-05-numbers-list-partner", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), orderStore = st) } }, cropBottom = true)
        rule.onNodeWithText("Powered by Saily", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Work · +1 212 555 0100", substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("Need help installing?", substring = true, useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText("US phone numbers and travel eSIMs", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Install your eSIM guide: Maya defaults to QR, GrapheneOS path, If it doesn't work. */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_06_esim_guide_maya_qr() {
        shot("v1.3.4-06-esim-guide-maya-qr", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "maya", orderStore = shotStore()) } }, cropBottom = true)
        rule.onNodeWithTag("kl-esim-guide").assertExists()
        rule.onNodeWithTag("kl-esim-step1", useUnmergedTree = true).assertTextContains("On GrapheneOS, turn on eSIM support first", substring = true)
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("another device", substring = true)
        rule.onNodeWithText("US phone numbers and travel eSIMs", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    /** Airalo / Saily default: Install button. */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_07_esim_guide_saily_install() {
        shot("v1.3.4-07-esim-guide-saily-install", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "saily", orderStore = shotStore()) } }, cropBottom = true)
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("install or set up eSIM button", substring = true)
        rule.onNodeWithText("Contact Saily support", substring = true, useUnmergedTree = true).assertExists()
    }

    /** Activation-code path: paste your code + Open eSIM settings. */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_08_esim_guide_activation_code() {
        shot("v1.3.4-08-esim-guide-activation-code", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "install_esim", initialAddPartnerId = "airalo", orderStore = shotStore()) } }, cropBottom = true) {
            rule.onNodeWithTag("kl-esim-method-code").performScrollTo().performClick()
        }
        rule.onNodeWithTag("kl-esim-step2", useUnmergedTree = true).assertTextContains("Use a code instead and paste your code", substring = true)
        rule.onNodeWithTag("kl-esim-open-settings").assertExists()
    }

    /** After returning from a partner Custom Tab: Did you buy? */
    @Test @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun v134_09_did_you_buy() {
        shot("v1.3.4-09-did-you-buy", { pc.android.home.KeylineTheme { pc.android.home.NumbersTab(pc.pstn.MockNumberDirectoryProvider(), initialPage = "did_you_buy", initialAddPartnerId = "maya", orderStore = shotStore()) } }, cropBottom = true)
        rule.onNodeWithTag("kl-did-you-buy").assertExists()
        rule.onNodeWithTag("kl-did-you-buy-question", useUnmergedTree = true).assertTextContains("Did you buy from Maya Mobile?", substring = true)
        rule.onNodeWithTag("kl-did-you-buy-yes").assertExists()
        rule.onNodeWithTag("kl-did-you-buy-no").assertExists()
    }

    /** Default chats FAB menu: New chat, Scan QR, groups, Get a number — no SimpleX. */
    @Test
    fun v134_10_chats_fab_menu() {
        shot("v1.3.4-10-chats-fab-menu", { KeylineSamples.Home(fabOpen = true) })
        rule.onNodeWithTag("kl-new-menu").assertExists()
        rule.onNodeWithText("New chat").assertExists()
        rule.onNodeWithText("Get a number").assertExists()
        listOf("SimpleX", "Ask SimpleX", "Chat with the developers").forEach { banned ->
            rule.onNodeWithText(banned, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
    }


    @Test fun v135_01_settings_aplus_row() = shot("v1.3.5-01-settings-aplus-row", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineSettingsTab(KeylineSamples.settings, pc.android.home.SettingsActions(onUsername = {}, onAplusSocial = {})) } }) {
        // Scroll Legal into view so the new section sits just above it in the frame.
        rule.onNodeWithTag("kl-set-legal").performScrollTo()
        rule.waitForIdle()
    }


    // ---- 1.3.6: username directory status, Anonymous line, Keyline invite link (no upstream brand) ----
    /** A real core address link (local relay harness) as the app shows it after KeylineLinks.toShare. */
    private val keylineLink = "https://keyline.tech/c#a/s6/lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw"
    @Test fun k136_01_username_discoverable() = shot("1.3.6-01-username-status-discoverable", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineUsernameScreen("ada.42", publishing = true, busy = false, error = null, done = null, onSave = {}, onBack = {},
            directoryStatus = UsernameSync.Status.Discoverable("ada.42", 2), onRetry = {}) } })
    @Test fun k136_02_username_tor_remote() = shot("1.3.6-02-username-status-tor-remote-proxy", { pc.android.home.KeylineTheme {
        pc.android.home.KeylineUsernameScreen("ada.42", publishing = true, busy = false, error = null, done = null, onSave = {}, onBack = {},
            directoryStatus = UsernameSync.Status.Failed("ada.42", "Your username isn't listed: Tor is set to a proxy on another device, and Keyline only publishes through Tor running on this phone. In Network & servers, use Tor on this phone (or turn the remote proxy off), then tap Retry."),
            onRetry = {}) } })
    @Test fun k136_03_profile_anonymous_line() = shot("1.3.6-03-profile-anonymous-line-keyline-link", { pc.android.home.KeylineTheme {
        pc.android.home.ProfileQrSheet(KeylineSamples.me.copy(link = keylineLink, visibility = pc.android.home.ProfileVisibility.ANONYMOUS),
            onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {}) {} } }) {
        runCatching { rule.onNodeWithTag("kl-visibility-line", useUnmergedTree = true).performScrollTo() }
    }
    @Test fun k136_04_new_chat_sheet() = shot("1.3.6-04-new-chat-sheet", { KeylineSamples.Home(fabOpen = true) })

    // ---- one-time invite links (25 Nov 2026): QR/share is a 1-time invite, not the reusable address
    @Test fun k137_01_onetime_qr_sheet() = shot("1.3.7-onetime-qr-sheet", { pc.android.home.KeylineTheme {
        pc.android.home.ProfileQrSheet(Demo137.me.copy(visibility = pc.android.home.ProfileVisibility.ANONYMOUS),
            onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {}) {} } }) {
        runCatching { rule.onNodeWithTag("kl-onetime-hint", useUnmergedTree = true).performScrollTo() }
    }
    @Test fun k137_02_used_invite_message() = shot("1.3.7-used-invite-message", { pc.android.home.KeylineTheme {
        pc.android.home.UsedInviteDialog(onDismiss = {}, onSearchUsername = {}) } })
}
