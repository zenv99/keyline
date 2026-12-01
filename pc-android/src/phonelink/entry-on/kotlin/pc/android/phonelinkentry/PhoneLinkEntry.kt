package pc.android.phonelinkentry

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import pc.android.KeystoreSeedWrapper
import pc.android.phonelink.JmpActivateScreen
import pc.android.phonelink.MoveNumberScreen
import pc.android.phonelink.PhoneLinkCheckoutScreen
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
 * Settings entry for Phone Link. Compiled into the APK only with -Pkeyline.phonelink=true; otherwise the
 * entry-off stub (AVAILABLE = false) is used and Settings shows no row. Release builds show "Coming soon"
 * instead of a Pay button (PhoneLinkPayment gate), so this build cannot sell anything.
 */
object PhoneLinkEntry {
    const val AVAILABLE = true
    const val ROW_TITLE = "Phone Link"                                   // new for 14.1
    const val ROW_SUB = "Upgrade, JMP setup and Move my number"          // new for 14.1

    /**
     * The app's network path for Source B (SOCKS/Tor proxy when on, null = direct). Must be set by the app module
     * before PromoRemoteConfig.ENABLED is turned on; while it is unset, Source B never fetches (fail-closed).
     */
    @JvmStatic var promoProxy: (() -> java.net.Proxy?)? = null

    @Composable
    fun Host(onBack: () -> Unit) {
        val ctx = LocalContext.current.applicationContext
        val store = remember { PhoneLinkStore(File(ctx.noBackupFilesDir, "phonelink"), KeystoreSeedWrapper(ctx, alias = "pc-phonelink-wrap-v1")) }
        val promoPrefs = remember { SharedPromoPrefs(ctx) }
        val promoSession = remember { PromoSession(promoPrefs) }
        val promoRemote = remember {
            val proxy = promoProxy
            if (PromoRemoteConfig.ENABLED && proxy != null) RemotePromoCache(File(ctx.cacheDir, "promo"), promoPrefs, HttpPromoFetcher(proxy)) else null
        }
        val promoSource = remember { HouseAdSource(promoRemote) }
        var screen by rememberSaveable { mutableStateOf(0) } // 0 setup, 1 checkout, 2 move my number
        var license by remember { mutableStateOf(runCatching { store.current() }.getOrNull()) }
        BackHandler { if (screen == 0) onBack() else screen = 0 }
        when (screen) {
            1 -> {
                if (promoRemote != null) androidx.compose.runtime.LaunchedEffect(Unit) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { promoRemote.refreshIfDue(PromoScreen.PHONE_LINK_UPGRADE) } }
                }
                PhoneLinkCheckoutScreen(license, onUnlock = { k -> store.unlock(k).also { license = runCatching { store.current() }.getOrNull() } }, onBack = { screen = 0 },
                    promoSource = promoSource, promoSession = promoSession)
            }
            2 -> MoveNumberScreen(onBack = { screen = 0 })
            else -> JmpActivateScreen(license, onGetPhoneLink = { screen = 1 }, onMoveNumber = { screen = 2 }, onBack = onBack)
        }
    }
}
