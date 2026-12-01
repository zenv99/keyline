package pc.android.phonelink.promo

import android.content.Context

/** Tiny local key-value store (SharedPreferences in the app, a map in tests). Nothing here leaves the phone. */
interface PromoPrefs {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class SharedPromoPrefs(context: Context) : PromoPrefs {
    private val sp = context.getSharedPreferences("kl-promo", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String?) { sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
}

/**
 * Per-app-session frequency cap and dismissal, stored in a local pref. A session is this app process
 * ([sessionId] = process start time); a new process starts a new session. No network.
 */
class PromoSession(private val prefs: PromoPrefs, private val sessionId: String = currentProcessSession()) {
    private fun sync() {
        if (prefs.getString(K_SESSION) != sessionId) {
            prefs.putString(K_SESSION, sessionId); prefs.putString(K_IMPRESSIONS, "0"); prefs.putString(K_DISMISSED, null)
        }
    }
    val impressions: Int get() { sync(); return prefs.getString(K_IMPRESSIONS)?.toIntOrNull() ?: 0 }
    val dismissed: Boolean get() { sync(); return prefs.getString(K_DISMISSED) == "1" }
    fun canShow(): Boolean = !dismissed && impressions < PromoPolicy.MAX_IMPRESSIONS_PER_SESSION
    /** Records one impression if under the cap; returns false when the cap is reached. */
    fun recordImpression(): Boolean {
        if (!canShow()) return false
        prefs.putString(K_IMPRESSIONS, (impressions + 1).toString()); return true
    }
    fun dismiss() { sync(); prefs.putString(K_DISMISSED, "1") }

    companion object {
        const val K_SESSION = "session"; const val K_IMPRESSIONS = "impressions"; const val K_DISMISSED = "dismissed"
        fun currentProcessSession(): String = android.os.Process.getStartElapsedRealtime().toString() + "-" + android.os.Process.myPid()
    }
}
