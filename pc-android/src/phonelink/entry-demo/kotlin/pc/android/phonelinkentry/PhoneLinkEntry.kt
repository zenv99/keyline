package pc.android.phonelinkentry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.PhoneLinkDemoFlow
import pc.android.phonelink.PhoneLinkStore
import pc.android.phonelink.promo.HouseAdSource
import pc.android.phonelink.promo.HttpPromoFetcher
import pc.android.phonelink.promo.PromoRemoteConfig
import pc.android.phonelink.promo.PromoScreen
import pc.android.phonelink.promo.PromoSession
import pc.android.phonelink.promo.RemotePromoCache
import pc.android.phonelink.promo.SharedPromoPrefs
import java.io.File

/**
 * DEMO Settings entry (TEST builds only, -Pkeyline.phonelinkDemo=true): opens the labelled JMP-direct walkthrough.
 * Same as entry-on otherwise. Compiled into the APK only with -Pkeyline.phonelink=true; otherwise the
 * entry-off stub (AVAILABLE = false) is used and Settings shows no row. Release builds show "Coming soon"
 * instead of a Pay button (PhoneLinkPayment gate), so this build cannot sell anything.
 */
object PhoneLinkEntry {
    /** Return-to-app unlock link: Phone Link is not in this build, so it is not handled here. */
    fun handleLink(raw: String, ctx: android.content.Context? = null): Boolean =
        // 2.2.39: Phone Link is not in this build, so an invite link is ignored (never treated as a chat link).
        raw.trim().let { it.length <= 4096 && (it.startsWith("https://keyline.tech/invite", ignoreCase = true) || it.startsWith("keyline://invite", ignoreCase = true)) }
    val pendingUnlock = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val openRequest = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Built-in JMP hooks, called by SimplexService / SimplexApp. No-ops in this build. */
    fun onServiceStart(ctx: android.content.Context, socks: Pair<String, Int>?, smpKeepIdleSec: Int, notify: (PhoneLineNote) -> Unit, ring: (String?, String) -> Unit = { _, _ -> }, read: (String, String) -> Unit = { _, _ -> }) {}
    /** 2.2.38: a text or missed-call notification was tapped: open that thread (or the Calls tab) on that line. No-op in this build. */
    fun openFromNotification(lineId: String, thread: String?, calls: Boolean) {}
    fun onRadioWake() {}
    const val CALL_ACTIVITY = "pc.android.phonelinkentry.PhoneLinkCallActivity"
    fun isAnyCallRinging(): Boolean = false
    fun endRingingCalls() {}

    fun onServiceStop(ctx: android.content.Context) {}
    fun onForeground(fg: Boolean) {}
    fun wireDiagnostics(log: (String) -> Unit, shareLog: () -> Unit) {}
    const val AVAILABLE = true
    /** Left side menu row (owner, Dec 16, 2026 11:44 AM: "Add a new left side menu with My Number"). Deliberate line break: "My" over "Number". */
    const val DRAWER_LABEL = "My\nNumber"
    /** My Number bottom-bar tab (2.2.18). The demo has no live texts, so no badge. */
    const val TAB_LABEL = "My Number"
    @Composable fun unreadTexts(): Int = 0
    /** 2.2.38: home badge = unread texts + unseen missed calls on every saved line. */
    @Composable fun phoneBadge(): Int = 0
    fun licenseStatus(ctx: android.content.Context): String = pc.android.home.AboutLicenseStatus.formatPhoneLink(null)
    const val ROW_TITLE = "Phone Link"
    const val ROW_SUB = "DEMO walkthrough: Get a number, Move my number, Phone Link"   // TEST build only

    /**
     * The app's network path for Source B (SOCKS/Tor proxy when on, null = direct). Must be set by the app module
     * before PromoRemoteConfig.ENABLED is turned on; while it is unset, Source B never fetches (fail-closed).
     */
    @JvmStatic var promoProxy: (() -> java.net.Proxy?)? = null

    @Composable
    fun Host(onBack: () -> Unit, onTabsPage: (Boolean) -> Unit = {}, openSeq: Int = 0) {
        val ctx = LocalContext.current.applicationContext
        val promoPrefs = remember { SharedPromoPrefs(ctx) }
        val promoSession = remember { PromoSession(promoPrefs) }
        val promoRemote = remember {
            val proxy = promoProxy
            if (PromoRemoteConfig.ENABLED && proxy != null) RemotePromoCache(File(ctx.cacheDir, "promo"), promoPrefs, HttpPromoFetcher(proxy)) else null
        }
        val promoSource = remember { HouseAdSource(promoRemote) }
        PhoneLinkDemoFlow(onExit = onBack, promoSource = promoSource, promoSession = promoSession)
    }

    // 2.2.41 Add contact: same calls as entry-on.
    fun hasNumber(ctx: android.content.Context): Boolean = false
    fun openThread(ctx: android.content.Context, thread: String) { openRequest.value = true }
}
