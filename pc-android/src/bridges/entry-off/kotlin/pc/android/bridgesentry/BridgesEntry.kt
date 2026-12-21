package pc.android.bridgesentry

import androidx.compose.runtime.Composable

/** Stub used when built with -Pkeyline.bridges=false. */
object BridgesEntry {
    const val AVAILABLE = false
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    @Composable
    fun Host(onBack: () -> Unit) {}
}
