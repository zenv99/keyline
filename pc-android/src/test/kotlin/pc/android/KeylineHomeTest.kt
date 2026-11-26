package pc.android

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
        rule.onNodeWithText("Find @maya in the directory").assertExists()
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
        rule.onNodeWithText("Private · Tor", useUnmergedTree = true).assertExists()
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

    @Test fun profile_sheet_visibility_and_tabs() {
        var vis by mutableStateOf(ProfileVisibility.ANONYMOUS); val copied = mutableListOf<String>()
        rule.setContent { KeylineTheme { ProfileQrSheet(KeylineSamples.me.copy(visibility = vis), onCopy = { l, _ -> copied += l }, onShare = {}, onVisibility = { vis = it },
            onCreateLink = {}, onClose = {}) { Text("camera-slot") } } }
        rule.onNodeWithText("@ada.42").assertExists()
        rule.onNodeWithContentDescription("My Keyline QR code").assertExists()
        rule.onNodeWithTag("kl-visibility-line", useUnmergedTree = true).assertTextContains("can't search for you", substring = true)
        rule.onNodeWithTag("kl-visibility-public").performScrollTo().performClick()
        assertEquals(ProfileVisibility.PUBLIC, vis)
        rule.onNodeWithTag("kl-visibility-line", useUnmergedTree = true).assertTextContains("find your @username", substring = true)
        rule.onNodeWithTag("kl-copy-handle").performScrollTo().performClick(); assertEquals(listOf("Username"), copied)
        rule.onNodeWithTag("kl-sheet-tab-scan").performClick()
        rule.onNodeWithText("camera-slot").assertExists()
    }

    @Test fun welcome_setup_and_deeplink() {
        var started = false; var restore = false
        rule.setContent { KeylineTheme { KeylineWelcomeScreen({ started = true }, onRestore = { restore = true }, versionLabel = "Keyline 1.2") } }
        rule.onNodeWithContentDescription("Keyline logo").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText("Create my account").assertExists()
        rule.onNodeWithText("Already have Keyline? Restore").assertExists()
        rule.onNodeWithText("Move from another device").assertDoesNotExist()
        rule.onNodeWithText("Migrate from another device").assertDoesNotExist()
        rule.onNodeWithTag("kl-restore-link").performClick(); assertTrue(restore)
        rule.onNodeWithTag("kl-get-started").performClick(); assertTrue(started)
    }

    @Test fun setup_defaults_recommended() {
        var notif by mutableStateOf(NotifChoice.INSTANT); var cont = false
        rule.setContent { KeylineTheme { KeylineSetupScreen(listOf(RelayPresetUi(1, "Preset relays", "Default network relays, fast and well-tested", true, true),
            RelayPresetUi(2, "Flux", "Independent decentralized cloud, adds operator diversity", true, true)), notif, { notif = it }, {}, { cont = true }) } }
        rule.onAllNodesWithTag("kl-recommended", useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(2, it.size) } // two recommended relays, no notif picker
        rule.onNodeWithText("Always-on background is on", substring = true).assertExists()
        rule.onNodeWithTag("kl-notif-off").assertDoesNotExist()
        rule.onNodeWithTag("kl-setup-continue").performScrollTo().performClick(); assertTrue(cont)
    }

    @Test fun deeplink_sheet_requires_tap() {
        var confirmed = 0; var dismissed = 0
        val l = KeylineLink.parse("keyline://connect?handle=@maya&link=simplex%3A%2Fcontact%23x&source=aplussocial")!!
        rule.setContent { KeylineTheme { DeepLinkConfirmSheet(l, { confirmed++ }, { dismissed++ }) } }
        rule.onNodeWithText("Connect on Keyline").assertExists(); rule.onNodeWithText("@maya").assertExists()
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

    @Test fun deeplink_with_only_username_offers_directory_lookup() {
        var confirmed = 0
        val l = KeylineLink.parse("keyline://connect?handle=@maya&source=aplussocial")!!
        rule.setContent { KeylineTheme { DeepLinkConfirmSheet(l, { confirmed++ }, {}) } }
        rule.onNodeWithTag("kl-deeplink-lookup", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("kl-deeplink-confirm").assertIsEnabled()
        rule.onNodeWithText("Find in directory").assertExists()
        rule.onNodeWithTag("kl-deeplink-confirm").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, confirmed)
    }


    @Test fun profile_sheet_has_settings_transfer_and_hidden_previews() {
        var transfer = 0; var backup = 0
        rule.setContent { KeylineTheme {
            ProfileQrSheet(KeylineSamples.me, initialTab = ProfileSheetTab.SETTINGS, onCopy = { _, _ -> }, onShare = {}, onVisibility = {}, onCreateLink = {}, onClose = {},
                settings = { KeylineSettingsTab(KeylineSamples.settings, SettingsActions(onTransfer = { transfer++ }, onBackup = { backup++ })) }) {}
        } }
        rule.onNodeWithTag("kl-sheet-tab-settings").assertExists()
        rule.onNodeWithTag("kl-sheet-settings").assertExists()
        rule.onNodeWithTag("kl-set-transfer").assertExists()
        rule.onNodeWithText("Transfer from old phone").assertExists()
        rule.onNodeWithText("Move your Keyline account from another device").assertExists()
        rule.onNodeWithText("Back up my account").assertExists()
        rule.onNodeWithText("Show notification previews").assertExists()
        rule.onNodeWithTag("kl-set-transfer").performScrollTo().performClick(); assertEquals(1, transfer)
        rule.onNodeWithTag("kl-set-backup").performScrollTo().performClick(); assertEquals(1, backup)
        rule.onNodeWithText("Keyline 1.3.7").assertExists()
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun donate_btc_and_xmr_copy() {
        val copied = mutableListOf<String>()
        rule.setContent { KeylineTheme { SupportDonateScreen(onCopy = { _, v -> copied += v }, onBack = {}) } }
        rule.onNodeWithContentDescription("Bitcoin donation QR code").assertExists()
        rule.onNodeWithTag("kl-donate-copy-btc").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("kl-donate-copy-xmr").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(listOf(pc.support.Donations.BTC_ADDRESS, pc.support.Donations.XMR_ADDRESS), copied)
        rule.onNodeWithText("not tax-deductible", substring = true).assertExists()
    }

    @Test fun legal_credits_hold_the_attribution() {
        rule.setContent { KeylineTheme { LegalCreditsScreen({}) } }
        rule.onNodeWithText("SimpleX Chat").assertExists()
        rule.onNodeWithText("AGPL-3.0", substring = true).assertExists()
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
        rule.onNodeWithText("Our social app. Free at aplussocial.tech.").assertExists()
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
            onVisibility = {}, onCreateLink = {}, onClose = {}) { } } }
        rule.onNodeWithContentDescription("My Keyline QR code").assertExists()
        rule.onNodeWithTag("kl-onetime-hint", useUnmergedTree = true).assertTextContains("works once", substring = true)
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText("Share address", substring = true, ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText("Your Keyline address", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test fun used_invite_dialog_tells_them_to_ask_or_search() {
        var dismissed = 0; var search = 0
        rule.setContent { KeylineTheme { UsedInviteDialog(onDismiss = { dismissed++ }, onSearchUsername = { search++ }) } }
        rule.onNodeWithTag("kl-used-invite-title", useUnmergedTree = true).assertTextEquals("This invite was already used")
        rule.onNodeWithTag("kl-used-invite-body", useUnmergedTree = true).assertTextEquals("Ask for a new one or search their @username.")
        rule.onAllNodesWithText("simplex", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithTag("kl-used-invite-search").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, search)
        rule.onNodeWithTag("kl-used-invite-ok").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(1, dismissed)
    }
}
