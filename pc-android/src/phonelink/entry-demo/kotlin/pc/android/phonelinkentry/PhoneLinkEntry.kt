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
    const val AVAILABLE = true
    const val ROW_TITLE = "Phone Link"
    const val ROW_SUB = "DEMO walkthrough: Get a number, Move my number, Phone Link"   // TEST build only

    /**
     * The app's network path for Source B (SOCKS/Tor proxy when on, null = direct). Must be set by the app module
     * before PromoRemoteConfig.ENABLED is turned on; while it is unset, Source B never fetches (fail-closed).
     */
    @JvmStatic var promoProxy: (() -> java.net.Proxy?)? = null

    @Composable
    fun Host(onBack: () -> Unit) {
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
}
