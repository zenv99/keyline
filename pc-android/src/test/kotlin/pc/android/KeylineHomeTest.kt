package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.links.KeylineLink

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class KeylineHomeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    // Keyline 2.0: Get a number is hidden in the app (KeylineFeatures.GET_A_NUMBER off); these tests still cover the hidden code.
    @org.junit.Before fun showHiddenGetANumber() { pc.android.KeylineFeatures.getANumberForTests = true }
    @org.junit.After fun hideGetANumberAgain() { pc.android.KeylineFeatures.getANumberForTests = false }

    @Test fun home_tabs_search_and_new_actions() {
        val actions = mutableListOf<NewAction>(); var profile = 0
        rule.setContent { KeylineSamples.Home(onNewAction = { actions += it }, onProfile = { profile++ }) }
        rule.onNodeWithText(SEARCH_PLACEHOLDER).assertIsDisplayed()
        rule.onAllNodesWithTag("kl-chat-row", useUnmergedTree = true).assertCountEquals(KeylineSamples.chats.size)
        rule.onNodeWithText("Public", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("Private", useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.size >= 2) }
        rule.onNodeWithTag("kl-search-input").performTextInput("night")
        rule.onAllNodesWithTag("kl-chat-row", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithTag("kl-search-input").performTextClearance()
        rule.onNodeWithTag("kl-search-input").performTextInput("@maya")
        // 1.1.0: no username search (usernames removed 27 Nov 2026): typing @name only filters, no directory action.
        rule.onNodeWithText("in the directory", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-search-action").assertDoesNotExist()
        rule.onNodeWithTag("kl-search-input").performTextClearance()
        // FAB → New chat / private group / public group
        rule.onNodeWithTag("kl-fab").performClick()
        rule.onNodeWithTag("kl-new-public-group").performClick()
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-private-group").performClick()
        rule.onNodeWithTag("kl-fab").performClick(); rule.onNodeWithTag("kl-new-chat").performClick()
        assertEquals(listOf(NewAction.PUBLIC_GROUP, NewAction.PRIVATE_GROUP, NewAction.NEW_CHAT), actions)
        listOf("kl-tab-calls", "kl-tab-numbers", "kl-tab-chats", "kl-tab-contacts").forEach { rule.onNodeWithTag(it).assertExists() }
        rule.onNodeWithTag("kl-tab-settings").assertDoesNotExist()
        rule.onNodeWithTag("kl-bottom-nav").assertExists()
        rule.onNodeWithTag("kl-profile-button").performClick(); assertEquals(1, profile)
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        // tabs
        rule.onNodeWithTag("kl-tab-calls").performClick()
        rule.onAllNodesWithText(CALL_ROUTE_TOR, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText(CALL_ROUTE_DIRECT, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithTag("kl-video-call").fetchSemanticsNodes().let { assertEquals(KeylineSamples.contacts.size, it.size) }
        rule.onNodeWithTag("kl-tab-numbers").performClick()
        rule.onNodeWithTag("kl-numbers-get").assertIsDisplayed()
        rule.onNodeWithTag("kl-numbers-port").assertDoesNotExist()
        rule.onNodeWithTag("kl-coverage-label").assertTextEquals(PARTNER_NUMBERS_LINE)
        rule.onAllNodesWithText("+68", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("$2.99", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-numbers-get").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("kl-get-number").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-partner-maya").assertExists()
        rule.onAllNodesWithText("Customer", substring = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-tab-contacts").performClick()
        rule.onAllNodesWithTag("kl-contact-row", useUnmergedTree = true).assertCountEquals(KeylineSamples.contacts.size)
    }

    @Test fun profile_sheet_has_no_username_or_visibility_and_tabs() {
        val copied = mutableListOf<String>()
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me, onCopy = { l, _ -> copied += l }, onShare = {},
            onCreateLink = {}, onClose = {}) { Text("camera-slot") } } }
        rule.onNodeWithContentDescription("My KeyLine QR code").assertExists()
        // 1.1.0: no @username chip, no Public/Anonymous card.
        rule.onNodeWithTag("kl-copy-handle").assertDoesNotExist()
        rule.onNodeWithTag("kl-visibility").assertDoesNotExist()
        rule.onAllNodesWithText("username", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-copy-id").performScrollTo().performClick(); assertEquals(listOf("KeyLine ID"), copied)
        rule.onNodeWithTag("kl-sheet-tab-scan").performClick()
        rule.onNodeWithText("camera-slot").assertExists()
    }

    @Test fun welcome_setup_and_deeplink() {
        var started = false; var restore = false
        rule.setContent { KeylineTheme { KeylineWelcomeScreen({ started = true }, onRestore = { restore = true }, versionLabel = "KeyLine 1.2") } }
        rule.onNodeWithContentDescription("KeyLine logo").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText("Create my account").assertExists()
        rule.onNodeWithText("Already have KeyLine? Restore").assertExists()
        rule.onNodeWithText("Move from another device").assertDoesNotExist()
        rule.onNodeWithText("Migrate from another device").assertDoesNotExist()
        rule.onNodeWithTag("kl-restore-link").performClick(); assertTrue(restore)
        rule.onNodeWithTag("kl-get-started").performClick(); assertTrue(started)
    }

    @Test fun setup_defaults_recommended() {
        var notif by mutableStateOf(NotifChoice.INSTANT); var cont = false
        rule.setContent { KeylineTheme { KeylineSetupScreen(listOf(RelayPresetUi(1, "Preset relays", "Default network relays, fast and well-tested", true, true),
            RelayPresetUi(2, "Flux", "Independent decentralized cloud, adds operator diversity", true, true)), notif, { notif = it }, {}, { cont = true }) } }
        // 1.0.5: two recommended relays + Instant (recommended, preselected) in the notification picker
        rule.onAllNodesWithTag("kl-recommended", useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(3, it.size) }
        rule.onNodeWithText("Recommended: Instant.", substring = true).assertExists()
        rule.onNodeWithText("Set battery to Unrestricted so Android doesn't stop it.", substring = true).assertExists()
        rule.onNodeWithText("Tap Allow on both", substring = true).assertExists()
        rule.onNodeWithTag("kl-notif-off").performScrollTo().performClick(); assertEquals(NotifChoice.OFF, notif)
        rule.onNodeWithText("With notifications off", substring = true).assertExists()
        rule.onNodeWithTag("kl-notif-instant").performScrollTo().performClick(); assertEquals(NotifChoice.INSTANT, notif)
        rule.onNodeWithTag("kl-setup-continue").performScrollTo().performClick(); assertTrue(cont)
    }

    @Test fun notifications_screen_shows_blocked_and_battery_fixes() {
        var status by mutableStateOf(NotifDeliveryStatus(notificationsAllowed = false, batteryUnrestricted = false))
        var allow = 0; var battery = 0
        rule.setContent { KeylineTheme { NotificationModeScreen(NotifChoice.INSTANT, {}, {}, status, { allow++ }, { battery++ }) } }
        rule.onNodeWithTag("kl-notif-blocked-button").performClick(); assertEquals(1, allow)
        rule.onNodeWithTag("kl-notif-battery-button").performClick(); assertEquals(1, battery)
        rule.onNodeWithTag("kl-notif-ok").assertDoesNotExist()
        status = NotifDeliveryStatus(notificationsAllowed = true, batteryUnrestricted = true); rule.waitForIdle()
        rule.onNodeWithTag("kl-notif-blocked").assertDoesNotExist()
        rule.onNodeWithTag("kl-notif-battery").assertDoesNotExist()
        rule.onNodeWithTag("kl-notif-ok").assertExists()
    }

    @Test fun notifications_screen_shows_fullscreen_call_fix_110() {
        var status by mutableStateOf(NotifDeliveryStatus(notificationsAllowed = true, batteryUnrestricted = true, fullScreenCallsAllowed = false))
        var fsi = 0
        rule.setContent { KeylineTheme { NotificationModeScreen(NotifChoice.INSTANT, {}, {}, status, {}, {}, { fsi++ }) } }
        rule.onNodeWithText(NOTIF_FULLSCREEN_LINE).assertExists()
        rule.onNodeWithTag("kl-notif-fullscreen-button").performClick(); assertEquals(1, fsi)
        rule.onNodeWithTag("kl-notif-ok").assertDoesNotExist()
        status = NotifDeliveryStatus(notificationsAllowed = true, batteryUnrestricted = true, fullScreenCallsAllowed = true); rule.waitForIdle()
        rule.onNodeWithTag("kl-notif-fullscreen").assertDoesNotExist()
        rule.onNodeWithTag("kl-notif-ok").assertExists()
        assertFalse(NOTIF_FULLSCREEN_LINE.contains("SimpleX") || NOTIF_FULLSCREEN_BUTTON.contains("SimpleX"))
    }

    @Test fun settings_extra_security_tor_off_by_default_110() {
        var ui by mutableStateOf(KeylineSamples.settings)
        val taps = mutableListOf<Boolean>()
        rule.setContent { KeylineTheme { KeylineSettingsTab(ui, SettingsActions(onExtraSecurityTor = { taps += it })) } }
        rule.onNodeWithTag("kl-extra-tor-switch").performScrollTo().assertIsOff()
        rule.onNodeWithText(EXTRA_TOR_TITLE).assertExists(); rule.onNodeWithText(EXTRA_TOR_SUB).assertExists()
        rule.onNodeWithTag("kl-extra-tor-switch").performClick(); assertEquals(listOf(true), taps)
        ui = ui.copy(extraSecurityTor = true); rule.waitForIdle()
        rule.onNodeWithTag("kl-extra-tor-switch").assertIsOn()
        for (t in listOf(EXTRA_TOR_TITLE, EXTRA_TOR_SUB)) { assertFalse(t.contains("SimpleX")); assertFalse(t.contains("VPN")) }
    }

    @Test fun settings_your_privacy_sheet_from_info_110() {
        rule.setContent { KeylineTheme { KeylineSettingsTab(KeylineSamples.settings, SettingsActions()) } }
        rule.onNodeWithTag("kl-privacy-info-sheet").assertDoesNotExist()
        rule.onNodeWithTag("kl-extra-tor-info").performScrollTo().performClick()
        rule.onNodeWithTag("kl-privacy-info-sheet").assertExists()
        rule.onNodeWithText(YOUR_PRIVACY_TITLE).assertExists()
        assertEquals(5, YOUR_PRIVACY_LINES.size)
        YOUR_PRIVACY_LINES.indices.forEach { rule.onNodeWithTag("kl-privacy-info-$it").assertExists() }
        rule.onNodeWithTag("kl-extra-tor-switch").assertIsOff() // opening the sheet doesn't change the setting
        rule.onNodeWithTag("kl-privacy-info-close").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle()
        rule.onNodeWithTag("kl-privacy-info-sheet").assertDoesNotExist()
        val all = (YOUR_PRIVACY_LINES + YOUR_PRIVACY_TITLE + EXTRA_TOR_SUB + pc.security.MixedTorCall.NOTE + pc.security.PrivacyStatus.Copy.VPN_TOR_HINT).joinToString("\n")
        for (p in listOf("SimpleX", "Proton", "Mullvad", "Nord", "Express", "Surfshark", "IVPN", "Windscribe", "Private Internet Access")) assertFalse(p, all.contains(p, ignoreCase = true))
    }

    @Test fun call_tor_note_only_when_one_sided_110() {
        var show by mutableStateOf(false)
        rule.setContent { KeylineTheme { pc.android.ui.PrivacyCallTorNote(show) } }
        rule.onNodeWithTag("kl-call-tor-note").assertDoesNotExist()
        show = true; rule.waitForIdle()
        rule.onNodeWithText(pc.security.MixedTorCall.NOTE).assertExists()
        assertFalse(pc.security.MixedTorCall.NOTE.contains("VPN"))
    }

    @Test fun call_row_pill_names_route_exactly_110() {
        fun row(b: pc.security.BadgeState, r: CallRoute?) = CallRowUi("x", 1, "A", "t", CallDir.OUT, false, b, r)
        assertEquals(CALL_ROUTE_TOR, callRoutePill(row(pc.security.BadgeState.SECURE, CallRoute.TOR))?.first)
        assertEquals(CALL_ROUTE_RELAY, callRoutePill(row(pc.security.BadgeState.PARTIAL, CallRoute.RELAY))?.first)
        assertEquals(CALL_ROUTE_DIRECT, callRoutePill(row(pc.security.BadgeState.PARTIAL, CallRoute.DIRECT))?.first)
        assertEquals(CALL_ROUTE_TOR, callRoutePill(row(pc.security.BadgeState.SECURE, null))?.first) // pre-1.1.0 record
        assertNull(callRoutePill(row(pc.security.BadgeState.PARTIAL, null)))  // relay or direct unknown: no pill
        assertNull(callRoutePill(row(pc.security.BadgeState.CHECKING, null))) // missed / never connected
        assertEquals("Not secure", callRoutePill(row(pc.security.BadgeState.NOT_SECURE, null))?.first)
    }

    @Test fun legal_14_1_strings_exact() {
        assertEquals("Extra security: Tor", EXTRA_TOR_TITLE)
        assertEquals("Sends KeyLine messages and calls through Tor to hide your IP address. If the person you call has it off, calls use an encrypted relay instead. Uses more battery, and calls may sound slightly worse.", EXTRA_TOR_SUB)
        assertEquals("This call isn't going through Tor, so the relay can see your IP address. To call through Tor, you and your friend both need Extra security: Tor on.", pc.security.MixedTorCall.NOTE)
        assertEquals("No VPN? Turn on Extra security: Tor to hide your IP address in KeyLine for free.", pc.security.PrivacyStatus.Copy.VPN_TOR_HINT)
        assertEquals(listOf(
            "Chats and private groups are end-to-end encrypted. Public groups are not: their relay servers can read posts. Calls are encrypted too, and KeyLine tells you whenever the extra layer is off.",
            "Without Tor or a VPN, the servers and relays KeyLine uses can see your IP address. If you use Faster call, the person you call can see it too.",
            "A trusted VPN hides your IP address for every app on your phone, with full call quality (recommended). The VPN company can see your IP address.",
            "No VPN? Turn on Extra security: Tor to hide your IP address in KeyLine for free. It uses more battery, and calls may sound slightly worse.",
            "If only one of you has Tor on, calls still connect, encrypted, through a relay that can see your IP address."), YOUR_PRIVACY_LINES)
        assertTrue(pc.security.PrivacyStatus.Copy.TOR_CALLS_ON.endsWith("the call still connects, encrypted, through a relay instead. The relay can see your IP address, and KeyLine tells you."))
    }

    @Test fun deeplink_sheet_requires_tap() {
        var confirmed = 0; var dismissed = 0
        val l = KeylineLink.parse("keyline://connect?handle=@maya&link=simplex%3A%2Fcontact%23x&source=aplussocial")!!
        rule.setContent { KeylineTheme { DeepLinkConfirmSheet(l, { confirmed++ }, { dismissed++ }) } }
        rule.onNodeWithText("Connect on KeyLine").assertExists(); rule.onNodeWithText("@maya").assertExists()
        rule.onNodeWithTag("kl-deeplink-source", useUnmergedTree = true).assertTextEquals("From A+ Social")
        assertEquals(0, confirmed)
        rule.onNodeWithTag("kl-deeplink-confirm").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, confirmed)
        rule.onNodeWithTag("kl-deeplink-cancel").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, dismissed)
    }

    @Test fun deeplink_without_address_is_disabled() {
        val l = KeylineLink.parse("keyline://group?id=g1&name=Night%20Owls&source=aplussocial")!!
        rule.setContent { KeylineTheme { DeepLinkConfirmSheet(l, {}, {}) } }
        rule.onNodeWithTag("kl-deeplink-confirm").assertIsNotEnabled()
        rule.onNodeWithTag("kl-deeplink-noaddr", useUnmergedTree = true).assertExists()
    }

    @Test fun deeplink_with_only_a_handle_cannot_connect_and_offers_no_directory() {
        val l = KeylineLink.parse("keyline://connect?handle=@maya&source=aplussocial")!!
        rule.setContent { KeylineTheme { DeepLinkConfirmSheet(l, {}, {}) } }
        rule.onNodeWithTag("kl-deeplink-noaddr", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-deeplink-confirm").assertIsNotEnabled()
        rule.onNodeWithText("directory", substring = true).assertDoesNotExist()
    }

    @Test fun profile_sheet_has_settings_transfer_and_hidden_previews() {
        var transfer = 0; var backup = 0
        rule.setContent { KeylineTheme {
            ProfileQrSheet(KeylineSamples.me, initialTab = ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onCreateLink = {}, onClose = {},
                settings = { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onTransfer = { transfer++ }, onBackup = { backup++ })) }) {}
        } }
        rule.onNodeWithTag("kl-sheet-tab-settings").assertExists()
        rule.onNodeWithTag("kl-sheet-settings").assertExists()
        rule.onNodeWithTag("kl-set-transfer").assertExists()
        rule.onNodeWithText("Transfer from old phone").assertExists()
        rule.onNodeWithText("Move your KeyLine account from another device").assertExists()
        rule.onNodeWithText("Back up my account").assertExists()
        rule.onNodeWithText("Show notification previews").assertExists()
        rule.onNodeWithTag("kl-set-transfer").performScrollTo().performClick(); assertEquals(1, transfer)
        rule.onNodeWithTag("kl-set-backup").performScrollTo().performClick(); assertEquals(1, backup)
        rule.onNodeWithText("KeyLine 1.0.2").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun donate_btc_and_xmr_copy() {
        val copied = mutableListOf<String>()
        pc.support.Donations.configure(DonationAddresses.BTC, DonationAddresses.XMR) // what the foss flavor does at app start
        rule.setContent { KeylineTheme { SupportDonateScreen(onCopy = { _, v -> copied += v }, onBack = {}) } }
        rule.onNodeWithContentDescription("Bitcoin support QR code").assertExists()
        rule.onNodeWithText("Support").assertExists()
        rule.onNodeWithText("Voluntary support to the developer. Not a purchase, not a donation, not tax-deductible, and never required.").assertExists()
        rule.onNodeWithText("Donate", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("kl-donate-copy-btc").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("kl-donate-copy-xmr").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(listOf(DonationAddresses.BTC, DonationAddresses.XMR), copied)
        rule.onNodeWithText("not tax-deductible", substring = true).assertExists()
    }

    @Test fun legal_credits_hold_the_attribution() {
        rule.setContent { KeylineTheme { LegalCreditsScreen({}) } }
        rule.onNodeWithText("SimpleX Chat").assertExists()
        rule.onNodeWithText("AGPL-3.0", substring = true).assertExists()
    }

    @Test fun legal_14_1_cards_links_and_full_licenses() {
        val simplex = OPEN_SOURCE_CREDITS.first { it.first == "SimpleX Chat" }.third
        assertTrue(simplex.endsWith("Complete source for this version: github.com/zenv99/keyline (tag v2.0)."))
        assertFalse(OPEN_SOURCE_CREDITS.any { it.third.contains("on request") })
        // every linked phrase is really in its card, and every link is https to the operator's own site
        LEGAL_CARD_LINKS.forEach { (card, links) ->
            val text = OPEN_SOURCE_CREDITS.first { it.first == card }.third
            links.forEach { (phrase, url) -> assertTrue("$card: $phrase", text.contains(phrase)); assertTrue(url, url.startsWith("https://")) }
            val spans = legalCardText(card, text, androidx.compose.ui.graphics.Color.Blue).getLinkAnnotations(0, text.length)
            assertEquals(card, links.size, spans.size)
        }
        assertEquals(listOf("https://simplex.chat/privacy/", "https://github.com/simplex-chat/simplex-chat/blob/stable/PRIVACY.md"),
            LEGAL_CARD_LINKS.getValue("SimpleX relays (preset operator)").map { it.second })
        assertEquals(listOf("https://runonflux.com/privacy-policy/", "https://runonflux.com/terms-of-service/"),
            LEGAL_CARD_LINKS.getValue("Flux relays").map { it.second })
        rule.setContent { KeylineTheme { LegalCreditsScreen({}) } }
        rule.onNodeWithTag("kl-legal-full-licenses").performScrollTo().performClick()
        rule.onNodeWithTag("kl-licenses").assertExists()
        rule.onNodeWithText(FULL_LICENSES_TITLE).assertExists()
    }

    @Test fun settings_has_aplus_social_row_above_legal() {
        var opened = 0
        rule.setContent { KeylineTheme {
            KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onAplusSocial = { opened++ }))
        } }
        rule.onNodeWithTag("kl-set-team-apps").performScrollTo().assertExists()
        rule.onNodeWithText("More from our team").assertExists()
        rule.onNodeWithTag("kl-set-aplus-social").performScrollTo().assertExists()
        rule.onNodeWithText("A+ Social").assertExists()
        rule.onNodeWithText(KeylineTeamApps.aplusSubtitle()).assertExists()
        rule.onNodeWithTag("kl-set-aplus-social-chevron", useUnmergedTree = true).assertExists()
        // Legal is after the cross-promo section; no banners/popups/badges.
        rule.onNodeWithTag("kl-set-legal").performScrollTo().assertExists()
        rule.onNodeWithText("Legal & open-source credits").assertExists()
        rule.onNodeWithText("New", substring = false, ignoreCase = false).assertDoesNotExist()
        rule.onAllNodesWithText("badge", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-set-aplus-social").performClick()
        assertEquals(1, opened)
    }

    @Test fun profile_qr_shows_onetime_hint() {
        val link = "https://keyline.tech/c#i/s12/YiHEcnG23-aFlP138GenfnhglCluvCMH/jMJwJ8Gv0WNh-PlfGK11jnKJ4nAWKWEe"
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(link = link), onCopy = { _, _ -> }, onShare = {},
            onCreateLink = {}, onClose = {}) { } } }
        rule.onNodeWithContentDescription("My KeyLine QR code").assertExists()
        rule.onNodeWithTag("kl-onetime-hint", useUnmergedTree = true).assertTextContains("works once", substring = true)
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText("Share address", substring = true, ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText("Your KeyLine address", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test fun used_invite_dialog_tells_them_to_ask_for_a_new_one() {
        var dismissed = 0
        rule.setContent { KeylineTheme { UsedInviteDialog(onDismiss = { dismissed++ }) } }
        rule.onNodeWithTag("kl-used-invite-title", useUnmergedTree = true).assertTextEquals("This invite was already used")
        rule.onNodeWithTag("kl-used-invite-body", useUnmergedTree = true).assertTextEquals("Ask them for a new one.")
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-used-invite-search").assertDoesNotExist()
        rule.onNodeWithTag("kl-used-invite-ok").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, dismissed)
    }

    @Test fun settings_has_disappearing_row_and_hides_unproven_panic_wipe() {
        var disappear = 0
        rule.setContent { KeylineTheme {
            KeylineSettingsTab(KeylineSamples.settings, SettingsActions(
                onPanicWipe = { },
                onDisappearingMessages = { disappear++ },
            ))
        } }
        rule.onNodeWithTag("kl-set-privacy").performScrollTo().assertExists()
        rule.onNodeWithText("App lock, screen protection, delivery receipts").assertExists()
        // Panic wipe PIN row is build-flagged off for 1.0.5 (unproven on a real runtime).
        rule.onNodeWithTag("kl-set-panic-wipe").assertDoesNotExist()
        rule.onAllNodesWithText("Panic wipe PIN").assertCountEquals(0)
        rule.onNodeWithTag("kl-set-disappearing").performScrollTo().assertExists()
        rule.onNodeWithText("Disappearing messages").assertExists()
        rule.onNodeWithText("Allow disappearing messages only if your contact allows them.").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-set-disappearing").performClick(); assertEquals(1, disappear)
    }

    @Test fun swipe_directions_swap_in_rtl_documentation() {
        // LTR: EndToStart (swipe left) is Delete; StartToEnd (swipe right) is Reply.
        assertTrue(chatListSwipeIsDelete(SwipeToDismissBoxValue.EndToStart))
        assertTrue(chatListSwipeIsReply(SwipeToDismissBoxValue.StartToEnd))
        assertFalse(chatListSwipeIsDelete(SwipeToDismissBoxValue.StartToEnd))
        assertFalse(chatListSwipeIsReply(SwipeToDismissBoxValue.EndToStart))
        assertFalse(chatListSwipeIsDelete(SwipeToDismissBoxValue.Settled))
        // RTL uses the same start/end values; physical left/right swap so Delete stays on the trailing edge.
    }

    @Test fun swipe_left_on_chat_shows_confirm_and_cancel_restores() {
        val rows = listOf(ChatRowUi("1", "Ava", "Hey Sam", "09:12"))
        rule.setContent {
            KeylineTheme {
                var confirm by remember { mutableStateOf(false) }
                var pending by remember { mutableStateOf<ChatRowUi?>(null) }
                Box(Modifier.fillMaxSize()) {
                    ChatRowsList(rows, "", onOpen = {}, onDelete = { pending = it; confirm = true }, onReply = {})
                    if (confirm) {
                        AlertDialog(
                            onDismissRequest = { confirm = false },
                            title = { Text("Delete chat?") },
                            text = { Text("Delete ${pending?.title}?") },
                            confirmButton = { TextButton(onClick = { confirm = false }) { Text("Delete") } },
                            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("Ava", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("kl-chat-swipe").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNodeWithText("Delete chat?").assertIsDisplayed()
        rule.onNodeWithText("Delete Ava?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete chat?").assertDoesNotExist()
        rule.onNodeWithText("Ava", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun swipe_right_on_chat_opens_composer_focused() {
        val rows = listOf(ChatRowUi("1", "Ava", "Hey Sam", "09:12"))
        rule.setContent {
            KeylineTheme {
                var opened by remember { mutableStateOf<ChatRowUi?>(null) }
                var focusComposer by remember { mutableStateOf(false) }
                if (opened == null) {
                    ChatRowsList(rows, "", onOpen = { opened = it }, onDelete = {}, onReply = { opened = it; focusComposer = true })
                } else {
                    val focus = remember { FocusRequester() }
                    var text by remember { mutableStateOf("") }
                    LaunchedEffect(focusComposer) { if (focusComposer) focus.requestFocus() }
                    Column {
                        Text(opened!!.title, modifier = Modifier.testTag("kl-open-chat-title"))
                        BasicTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("kl-composer").focusRequester(focus))
                    }
                }
            }
        }
        rule.onNodeWithTag("kl-chat-swipe").performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.onNodeWithTag("kl-open-chat-title").assertTextEquals("Ava")
        rule.onNodeWithTag("kl-composer").assertExists().assertIsFocused()
    }

    @Test fun swipe_accessibility_actions_reply_and_delete() {
        var deleted = 0
        var replied = 0
        rule.setContent {
            KeylineTheme {
                ChatRowsList(listOf(ChatRowUi("1", "Ava", "Hey Sam", "09:12")), "", onOpen = {},
                    onDelete = { deleted++ }, onReply = { replied++ })
            }
        }
        val actions = rule.onNodeWithTag("kl-chat-swipe").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Reply", "Delete"), actions.map { it.label })
        assertTrue(actions.first { it.label == "Reply" }.action!!.invoke())
        assertTrue(actions.first { it.label == "Delete" }.action!!.invoke())
        assertEquals(1, replied)
        assertEquals(1, deleted)
    }

    @Test fun long_press_on_chat_shows_options_menu_with_delete() {
        val rows = listOf(ChatRowUi("1", "Ava", "Hey Sam", "09:12"))
        var deleted = 0
        rule.setContent {
            KeylineTheme {
                ChatRowsList(rows, "", onOpen = {}, onDelete = { deleted++ }, onReply = {},
                    optionsMenu = { _, show ->
                        androidx.compose.material3.DropdownMenu(show.value, { show.value = false }, Modifier.testTag("kl-chat-options")) {
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Mute") }, onClick = { show.value = false })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Favorite") }, onClick = { show.value = false })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Mark read") }, onClick = { show.value = false })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Clear") }, onClick = { show.value = false })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Delete") }, onClick = { show.value = false; deleted++ })
                        }
                    })
            }
        }
        rule.onNodeWithTag("kl-chat-row", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Delete").assertIsDisplayed()
        rule.onNodeWithText("Mute").assertIsDisplayed()
        rule.onNodeWithText("Favorite").assertIsDisplayed()
        rule.onNodeWithText("Mark read").assertIsDisplayed()
        rule.onNodeWithText("Clear").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(1, deleted)
        rule.onNodeWithText("Ava", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun long_press_on_contact_shows_options_menu() {
        var deleted = 0
        rule.setContent {
            KeylineTheme {
                ContactsTab(listOf(ContactUi(1, "Ava"), ContactUi(2, "Sam")), "",
                    optionsMenu = { _, show ->
                        androidx.compose.material3.DropdownMenu(show.value, { show.value = false }, Modifier.testTag("kl-contact-options")) {
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Mute") }, onClick = { show.value = false })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Delete") }, onClick = { show.value = false; deleted++ })
                        }
                    })
            }
        }
        rule.onAllNodesWithTag("kl-contact-row", useUnmergedTree = true)[0].performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Delete").assertIsDisplayed()
        rule.onNodeWithText("Mute").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(1, deleted)
        rule.onNodeWithText("Ava", useUnmergedTree = true).assertIsDisplayed()
    }
}
