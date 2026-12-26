package pc.android.bridges.telegram

import android.content.Context
import pc.android.bridges.store.EncryptedBridgeStore

/** Stub used when built with -Pkeyline.telegramBridge=false (default until TDLib AAR & API keys are configured). */
object TelegramBridgeFactory {
    const val AVAILABLE = false

    fun create(ctx: Context, store: EncryptedBridgeStore): TelegramConnector? = null
}
