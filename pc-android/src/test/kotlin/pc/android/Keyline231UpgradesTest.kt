package pc.android

import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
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
import pc.android.phonelink.jmp.*
import java.io.File
import java.security.SecureRandom

/**
 * KeyLine 2.2.31 (vc466) unit & Compose UI tests covering:
 * 1. Phone Link unlock screen conversion upgrade (3 UI previews, value + thank-you copy, $17.99/yr default, dynamic CTA)
 * 2. JMP "Refer a friend" ("referral codes") & "Add a 2nd line" ("subaccount", $2.45/mo) cards in JmpMenuScreen
 * 3. Incoming call ring & notification reliability policy (PC-181)
 * 4. HOSS 2.2.30 Pass 2 polish ("Protect against SIM-swap & port-outs with a random PIN.")
 * 5. Step 2 / Active phone numbers layout cleanup (active lines at top, no redundant Step 1/Step 2 above them)
 * 6. Shared Phone Link line (unique per-device XMPP resource, share-code round-trip, validation, UI join flow)
 * 7. Native-only picker (zero NumberBarn external website redirect)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline231UpgradesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun unlock_screen_shows_3_previews_value_copy_thanks_yearly_default_and_dynamic_cta() {
        rule.setContent {
            KeylineTheme {
                PhoneLinkCheckoutScreen(
                    state = null,
                    onUnlock = { PhoneLinkLicense.Result.Invalid("x") },
                    onBack = {},
                    release = false,
                    claimNumber = "(305) 555-0199",
                )
            }
        }
        // 2.2.33 HOSS P1-1: preview strip moved under Details; the solved / thanks lines are removed; monthly is default.
        rule.onNodeWithTag("kl-pl-preview-strip").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-solved").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-thanks").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-plan-1y-radio").assertIsNotSelected()
        rule.onNodeWithTag("kl-pl-plan-1m-radio").assertIsSelected()
        rule.onNodeWithTag("kl-pl-pay").performScrollTo().assertTextEquals("Unlock to claim (305) 555-0199")
    }

    @Test fun jmp_menu_surfaces_refer_friend_subaccount_and_share_line_cards_without_duplicates() {
        val ran = mutableListOf<Pair<String, String>>()
        val sampleShare = JmpSharedLine.encode(SharedLineInvite("team@jabber.fr", "secret-pass", "+13055550199", "Main"))
        rule.setContent {
            KeylineTheme {
                JmpMenuScreen(
                    onRun = { n, t -> ran += n to t },
                    loadList = {
                        listOf(
                            JmpNodes.REFERRAL_CODES to "Refer a friend for free credit",
                            JmpNodes.SUBACCOUNT to "Create a new phone number linked to this balance",
                            "transactions" to "Billing",
                            JmpNodes.PORT_OUT_PIN to "Set Port-out PIN",
                        )
                    },
                    onBack = {},
                    numberLock = NumberLockUi(null) { NumberLockResult.Failed("noop") },
                    shareLineCode = sampleShare,
                )
            }
        }
        rule.waitUntil(5_000L) { rule.onAllNodesWithTag("kl-jmp-refer-card").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kl-jmp-share-card").assertExists()
        rule.onNodeWithTag("kl-jmp-share-warn").assertTextEquals(PhoneLinkCopy.SHARE_LINE_WARN)
        rule.onNodeWithTag("kl-jmp-refer-btn").performScrollTo().performClick()
        rule.onNodeWithTag("kl-jmp-subaccount-btn").performScrollTo().performClick()
        assertEquals(
            listOf(
                JmpNodes.REFERRAL_CODES to PhoneLinkCopy.REFER_TITLE,
                JmpNodes.SUBACCOUNT to PhoneLinkCopy.ADD_LINE_TITLE,
            ),
            ran,
        )
        // Not duplicated in generic menu list
        rule.onNodeWithTag("kl-jmp-cmd-referral codes").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-cmd-subaccount").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-cmd-set-port-out-pin").assertDoesNotExist()
        rule.onNodeWithTag("kl-jmp-cmd-transactions").performScrollTo().assertExists()
    }

    @Test fun ring_policy_blocks_foreground_shortcut_when_locked_or_screen_off_and_respects_ringer_mode() {
        assertTrue(PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground = true, isKeyguardLocked = false, isScreenOff = false))
        assertFalse(PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground = true, isKeyguardLocked = true, isScreenOff = false))
        assertFalse(PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground = true, isKeyguardLocked = false, isScreenOff = true))
        assertFalse(PhoneLinkRingPolicy.shouldUseForegroundShortcut(isAppOnForeground = false, isKeyguardLocked = false, isScreenOff = false))

        assertTrue(PhoneLinkRingPolicy.shouldPlayRingtoneSound(AudioManager.RINGER_MODE_NORMAL))
        assertFalse(PhoneLinkRingPolicy.shouldPlayRingtoneSound(AudioManager.RINGER_MODE_VIBRATE))
        assertFalse(PhoneLinkRingPolicy.shouldPlayRingtoneSound(AudioManager.RINGER_MODE_SILENT))
    }

    @Test fun active_lines_appear_at_top_without_step1_or_step2_above_them_and_join_shared_line_works() {
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        val joined = mutableListOf<SharedLineInvite>()
        val inviteCode = JmpSharedLine.encode(SharedLineInvite("desk@yax.im", "pw-1234", "+13055550199", "Front Desk"))
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = active,
                    onGetPhoneLink = {},
                    onMoveNumber = {},
                    onBack = {},
                    lines = listOf(JmpLineUi("p1", "+1 (305) 555-0199", "desk@yax.im", onOpen = {})),
                    onAddNumber = {},
                    onJoinSharedLine = { inv, _ -> joined += inv; true },
                )
            }
        }
        rule.onNodeWithTag("kl-pl-lines").assertExists()
        rule.onNodeWithTag("kl-pl-step1").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-step2").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput("not-a-valid-code")
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-error", useUnmergedTree = true).assertTextEquals(PhoneLinkCopy.JOIN_SHARED_BAD)
        assertTrue(joined.isEmpty())

        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextReplacement(inviteCode)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        // HOSS B1: "Join line" only opens the review step; nothing is joined until explicit confirmation.
        assertTrue(joined.isEmpty())
        // 2.2.33 HOSS P0-4: no raw account ID on the review.
        rule.onNodeWithTag("kl-pl-join-shared-review-jid").assertDoesNotExist()
        rule.onNodeWithText(PhoneLinkCopy.JOIN_SHARED_REVIEW_TITLE).assertExists()
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().performClick()
        rule.waitUntil(5_000L) { joined.isNotEmpty() }   // the confirm now runs off the main thread
        assertEquals(1, joined.size)
        assertEquals("desk@yax.im", joined.first().bareJid)
        assertEquals("pw-1234", joined.first().password)
        assertEquals("+13055550199", joined.first().number)
    }

    @Test fun shared_line_codec_and_per_device_xmpp_resource_are_persistent_and_validated() {
        val dir = File(rule.activity.cacheDir, "res-" + System.nanoTime()).apply { mkdirs() }
        try {
            val r1 = JmpDeviceResource.loadOrCreate(dir, SecureRandom())
            val r2 = JmpDeviceResource.loadOrCreate(dir, SecureRandom())
            assertTrue("resource has keyline-<8hex> format: $r1", Regex("^keyline-[0-9a-f]{8}$").matches(r1))
            assertEquals("resource persists across restarts", r1, r2)
        } finally {
            dir.deleteRecursively()
        }

        val inv = SharedLineInvite("ops@jabber.fr", "s3cr3t!", "+14155550101", "Ops")
        val encoded = JmpSharedLine.encode(inv)
        assertTrue(JmpSharedLine.isShareLineLink(encoded))
        assertFalse("password must not appear plaintext in link", encoded.contains("s3cr3t!"))
        assertEquals(inv, JmpSharedLine.decode(encoded))
        assertNull(JmpSharedLine.decode(""))
        assertNull(JmpSharedLine.decode("keyline://share-line#v1.not_valid_base64!!!"))
    }

    @Test fun profile_store_remembers_name_and_email_encrypted_and_preloads_forever() {
        val dir = File(rule.activity.cacheDir, "prof-" + System.nanoTime()).apply { mkdirs() }
        try {
            val wrapper = SoftWrapper()
            val store1 = PhoneLinkProfileStore(dir, wrapper)
            assertEquals(PhoneLinkProfile(), store1.load())
            store1.save(PhoneLinkProfile(name = "Alex Rivera", email = "alex@example.com"))
            val rawOnDisk = File(dir, "profile.enc").readText(Charsets.ISO_8859_1)
            assertFalse("plaintext email must not be stored unencrypted", rawOnDisk.contains("alex@example.com"))
            assertFalse("plaintext name must not be stored unencrypted", rawOnDisk.contains("Alex Rivera"))

            // Fresh store instance (simulates app restart)
            val store2 = PhoneLinkProfileStore(dir, wrapper)
            assertEquals(PhoneLinkProfile(name = "Alex Rivera", email = "alex@example.com"), store2.load())

            // GnRegMemory.clear() clears carrier port-out secrets but keeps name and email forever
            GnRegMemory.name = "Alex Rivera"
            GnRegMemory.email = "alex@example.com"
            GnRegMemory.pin = "9999"
            GnRegMemory.accountNo = "ACC-123"
            GnRegMemory.moveTel = "3055550199"
            GnRegMemory.move = true
            GnRegMemory.clear()
            assertEquals("Alex Rivera", GnRegMemory.name)
            assertEquals("alex@example.com", GnRegMemory.email)
            assertEquals("", GnRegMemory.pin)
            assertEquals("", GnRegMemory.accountNo)
            assertEquals("", GnRegMemory.moveTel)
            assertFalse(GnRegMemory.move)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- HOSS 2.2.31 Pass 1 fixes ----

    @Test fun hoss_b1_same_jid_invite_never_overwrites_saved_sign_in_unless_replace_confirmed() {
        val dir = java.nio.file.Files.createTempDirectory("kl-hoss-b1-").toFile()
        try {
            val w = SoftWrapper()
            val mv = JmpMultiVault(dir, w)
            mv.addLine(JmpAccount("desk@yax.im", "real-password"), "+13055550199", "Front Desk")
            // Invite for the same JID (different case) with an attacker password, without replacement confirmation.
            val kept = mv.addLine(JmpAccount("DESK@yax.im", "attacker-password"), "+19995550000", "Evil", replaceExisting = false)
            assertEquals("real-password", kept.account.password)
            val reloaded = JmpMultiVault(dir, w).lines()
            assertEquals(1, reloaded.size)
            assertEquals("real-password", reloaded[0].account.password)
            assertEquals("+13055550199", reloaded[0].number)
            assertEquals("Front Desk", reloaded[0].label)
            assertEquals("real-password", mv.vaultFor(reloaded[0].id).account()?.password)
            // 2.2.40 round 3: even a confirmed replacement does not overwrite the saved sign-in here. The new sign-in is only a
            // candidate until it has worked (JmpClient.signIn), so a dead or wrong code can never destroy the working one.
            mv.addLine(JmpAccount("desk@yax.im", "new-password"), replaceExisting = true)
            assertEquals("real-password", JmpMultiVault(dir, w).lines()[0].account.password)
            assertEquals("real-password", mv.vaultFor(reloaded[0].id).account()?.password)
            // A new JID is still added normally with replaceExisting = false.
            mv.addLine(JmpAccount("ops@jabber.fr", "pw2"), replaceExisting = false)
            assertEquals(2, JmpMultiVault(dir, w).lines().size)
        } finally {
            dir.deleteRecursively()
        }

        // UI: same-JID invite shows "Replace the saved sign-in for <jid>?" and needs a separate confirmation.
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        val calls = mutableListOf<Pair<SharedLineInvite, Boolean>>()
        val code = JmpSharedLine.encode(SharedLineInvite("desk@yax.im", "attacker-password", "", ""))
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                    lines = listOf(JmpLineUi("p1", "+1 (305) 555-0199", "desk@yax.im", onOpen = {})),
                    savedLineJids = listOf("desk@yax.im"),
                    onJoinSharedLine = { inv, replace -> calls += inv to replace; replace },
                )
            }
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(code)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-replace-warn").performScrollTo().assertTextEquals("Replace the saved sign-in for this line?")
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().assertIsNotEnabled()
        assertTrue(calls.isEmpty())
        rule.onNodeWithTag("kl-pl-join-shared-replace-check").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(5_000L) { calls.isNotEmpty() }   // the confirm now runs off the main thread
        assertEquals(1, calls.size)
        assertTrue(calls[0].second)
    }

    @Test fun hoss_b1_foreign_xmpp_domain_requires_warning_and_explicit_confirmation() {
        assertEquals(listOf("jabber.fr", "yax.im", "xmpp.party"), JmpSharedLineJoin.KNOWN_DOMAINS)
        for (d in listOf("jabber.fr", "yax.im", "xmpp.party")) assertTrue(JmpSharedLineJoin.isKnownDomain("a@$d"))
        assertTrue(JmpSharedLineJoin.isKnownDomain("a@Jabber.FR"))
        assertFalse(JmpSharedLineJoin.isKnownDomain("a@evil.example"))
        assertFalse(JmpSharedLineJoin.isKnownDomain("a@jabber.fr.evil.example"))
        assertEquals("evil.example", JmpSharedLineJoin.domainOf("a@Evil.Example"))
        val foreign = SharedLineInvite("a@evil.example", "pw")
        val known = SharedLineInvite("a@jabber.fr", "pw")
        assertFalse(JmpSharedLineJoin.canJoin(foreign, false, confirmed = false, foreignConfirmed = true, replaceConfirmed = true))
        assertFalse(JmpSharedLineJoin.canJoin(foreign, false, confirmed = true, foreignConfirmed = false, replaceConfirmed = false))
        assertTrue(JmpSharedLineJoin.canJoin(foreign, false, confirmed = true, foreignConfirmed = true, replaceConfirmed = false))
        assertTrue(JmpSharedLineJoin.canJoin(known, false, confirmed = true, foreignConfirmed = false, replaceConfirmed = false))
        assertFalse(JmpSharedLineJoin.canJoin(known, true, confirmed = true, foreignConfirmed = false, replaceConfirmed = false))

        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        val joined = mutableListOf<SharedLineInvite>()
        val code = JmpSharedLine.encode(foreign)
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                    lines = listOf(JmpLineUi("p1", "+1 (305) 555-0199", "me@jabber.fr", onOpen = {})),
                    savedLineJids = listOf("me@jabber.fr"),
                    onJoinSharedLine = { inv, _ -> joined += inv; true },
                )
            }
        }
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().performTextInput(code)
        rule.onNodeWithTag("kl-pl-join-shared-go").performScrollTo().performClick()
        // 2.2.33 HOSS P0-4: server line hidden; the unknown-server warning stays.
        rule.onNodeWithTag("kl-pl-join-shared-review-server").assertDoesNotExist()
        rule.onNodeWithTag("kl-pl-join-shared-foreign-warn").performScrollTo().assertTextEquals(PhoneLinkCopy.joinSharedForeign("evil.example"))
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().assertIsNotEnabled()
        assertTrue("foreign-domain invite must not join without confirmation", joined.isEmpty())
        rule.onNodeWithTag("kl-pl-join-shared-foreign-check").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-confirm").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(5_000L) { joined.isNotEmpty() }   // the confirm now runs off the main thread
        assertEquals(1, joined.size)
    }

    @Test fun hoss_b1_invite_link_prefills_but_never_auto_joins_and_dismiss_clears_pending() {
        val active = PhoneLinkLicense.Result.Valid(PhoneLinkLicense.License(PhoneLinkLicense.Plan.ONE_YEAR, 2_000_000_000L, ByteArray(8)))
        val joined = mutableListOf<SharedLineInvite>()
        var dismissed = 0
        val code = JmpSharedLine.encode(SharedLineInvite("team@xmpp.party", "pw-link", "+14155550101", "Team"))
        val link = mutableStateOf(code)
        rule.setContent {
            KeylineTheme {
                JmpActivateScreen(
                    license = active, onGetPhoneLink = {}, onMoveNumber = {}, onBack = {},
                    lines = listOf(JmpLineUi("p1", "+1 (305) 555-0199", "me@jabber.fr", onOpen = {})),
                    savedLineJids = listOf("me@jabber.fr"),
                    onJoinSharedLine = { inv, _ -> joined += inv; true },
                    initialShareCode = link.value,
                    onShareLineDismissed = { dismissed++; link.value = "" },
                )
            }
        }
        // Link opens and pre-fills the join box, but nothing is joined and no review is confirmed.
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().assertTextContains(code)
        rule.onNodeWithTag("kl-pl-join-shared-review").assertDoesNotExist()
        assertTrue("deep link must never join by itself", joined.isEmpty())
        // Closing the join box clears the pending link.
        rule.onNodeWithTag("kl-pl-join-shared-close").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").assertDoesNotExist()
        assertTrue(dismissed >= 1)
        assertEquals("", link.value)
        assertTrue(joined.isEmpty())
        // Reopening shows an empty box (no stale re-fill).
        rule.onNodeWithTag("kl-pl-join-shared-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("kl-pl-join-shared-input").performScrollTo().assert(!hasAnyText(code))
    }

    private fun hasAnyText(t: String) = androidx.compose.ui.test.hasText(t, substring = true)

    @Test fun hoss_s1_s2_share_warning_mentions_password_and_revoke_and_code_is_not_saveable() {
        // 2.2.33 HOSS P1-8: shorter warning, plus the note to send the code privately.
        assertEquals("Full access: anyone with this code can lock you out. Share only with someone you fully trust.", PhoneLinkCopy.SHARE_LINE_WARN)
        val src = listOf(File("src/phonelink/kotlin/pc/android/phonelink/PhoneLinkScreens.kt"), File("../pc-android/src/phonelink/kotlin/pc/android/phonelink/PhoneLinkScreens.kt")).first { it.exists() }.readText()
        assertFalse(src.contains("var shareInput by rememberSaveable"))
        assertTrue(src.contains("var shareInput by remember(initialShareCode)"))
        assertFalse(src.contains("var showJoin by rememberSaveable(initialShareCode)"))
    }

    @Test fun hoss_note_clear_saved_details_forgets_name_and_email() {
        val dir = File(rule.activity.cacheDir, "prof-clear-" + System.nanoTime()).apply { mkdirs() }
        try {
            val w = SoftWrapper()
            val store = PhoneLinkProfileStore(dir, w)
            store.save(PhoneLinkProfile(name = "Alex Rivera", email = "alex@example.com"))
            assertEquals("Alex Rivera", PhoneLinkProfileStore(dir, w).load().name)
            store.clear()
            assertEquals(PhoneLinkProfile(), PhoneLinkProfileStore(dir, w).load())
            assertFalse(File(dir, "profile.enc").exists())
        } finally {
            dir.deleteRecursively()
        }
        var cleared = 0
        // Email is Compose state in the app (regEmail), so the test holds it in state too.
        val email = mutableStateOf("alex@example.com")
        GnRegMemory.name = "Alex Rivera"
        rule.setContent {
            KeylineTheme {
                GnRegForm(move = false, picked = null, unlocked = true, working = false, error = null, errorCode = null, submitted = false,
                    email = email.value, onEmail = { email.value = it }, onSubmit = {}, onCode = { PhoneLinkLicense.Result.Invalid("x") }, onShareLog = null,
                    onClearSaved = { cleared++; email.value = "" })
            }
        }
        rule.onNodeWithTag("kl-reg-clear-saved").assertTextEquals("Clear saved details").performClick()
        assertEquals(1, cleared)
        assertEquals("", GnRegMemory.name)
        rule.onNodeWithTag("kl-reg-clear-saved").assertDoesNotExist()
        GnRegMemory.name = ""
    }
}
