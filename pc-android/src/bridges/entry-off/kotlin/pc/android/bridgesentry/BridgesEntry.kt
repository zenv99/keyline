package pc.android.bridgesentry

import android.content.Context
import androidx.compose.runtime.Composable

/** Stub used when built with -Pkeyline.bridges=false. */
object BridgesEntry {
    const val AVAILABLE = false
    const val ROW_TITLE = ""
    const val ROW_SUB = ""
    @Volatile
    var socksProxyProvider: () -> Pair<String, Int>? = { null }

    fun onServiceStart(
        ctx: Context,
        notify: (BridgeMessageNote) -> Unit,
        cancel: (kindId: String, chatId: String) -> Unit = { _, _ -> },
    ) {}

    fun onServiceStop(ctx: Context) {}

    fun onForeground(ctx: Context, visible: Boolean) {}

    fun onRadioWake(ctx: Context) {}

    @Composable
    fun Host(onBack: () -> Unit) {}
}
