package pc.android.bridges

import org.junit.Assert.assertFalse
import org.junit.Test
import pc.android.bridges.telegram.TelegramBridgeFactory

class TelegramDisabledSafeguardTest {
    @Test
    fun telegramStaysUnavailableUnlessLocalTestConfigurationIsSet() {
        assertFalse(
            "Telegram must stay disabled until its startup leak is closed",
            TelegramBridgeFactory.AVAILABLE,
        )
    }
}
