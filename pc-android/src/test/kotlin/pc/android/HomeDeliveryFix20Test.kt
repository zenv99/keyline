package pc.android

import androidx.activity.ComponentActivity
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

/** Keyline 2.0 : home one-tap fix for notifications / battery, clears once fixed. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HomeDeliveryFix20Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val ok = NotifDeliveryStatus(notificationsAllowed = true, batteryUnrestricted = true)

    @Test fun logic() {
        for (c in listOf(NotifChoice.INSTANT, NotifChoice.BATTERY_SAVER)) {
            assertNull(homeDeliveryFix(c, ok))
            assertEquals(HomeDeliveryFix.NOTIFICATIONS, homeDeliveryFix(c, ok.copy(notificationsAllowed = false)))
            assertEquals(HomeDeliveryFix.BATTERY, homeDeliveryFix(c, ok.copy(batteryUnrestricted = false)))
            assertEquals(HomeDeliveryFix.NOTIFICATIONS, homeDeliveryFix(c, NotifDeliveryStatus(false, false)))
        }
        assertNull(homeDeliveryFix(NotifChoice.OFF, NotifDeliveryStatus(false, false)))
        // Android 14+ full-screen call alerts off: third priority
        assertEquals(HomeDeliveryFix.FULL_SCREEN, homeDeliveryFix(NotifChoice.INSTANT, ok.copy(fullScreenCallsAllowed = false)))
        assertEquals(HomeDeliveryFix.BATTERY, homeDeliveryFix(NotifChoice.INSTANT, ok.copy(batteryUnrestricted = false, fullScreenCallsAllowed = false)))
    }

    @Test fun banner_shows_then_clears_when_fixed() {
        var status by mutableStateOf(NotifDeliveryStatus(notificationsAllowed = false, batteryUnrestricted = false))
        var taps = 0
        rule.setContent {
            KeylineTheme {
                ChatRowsList(KeylineSamples.chats, "", {}, deliveryFix = homeDeliveryFix(NotifChoice.INSTANT, status), onDeliveryFix = { taps++ })
            }
        }
        rule.onNodeWithTag("kl-home-fix-notifications").assertExists()
        rule.onNodeWithText(NOTIF_BLOCKED_LINE).assertExists()
        rule.onNodeWithTag("kl-home-fix-notifications-button").performClick(); assertEquals(1, taps)
        status = status.copy(notificationsAllowed = true) // user allowed notifications
        rule.waitForIdle()
        rule.onNodeWithTag("kl-home-fix-notifications").assertDoesNotExist()
        rule.onNodeWithTag("kl-home-fix-battery").assertExists()
        rule.onNodeWithText(NOTIF_BATTERY_BUTTON).performClick(); assertEquals(2, taps)
        status = status.copy(batteryUnrestricted = true) // battery set to Unrestricted
        rule.waitForIdle()
        rule.onNodeWithTag("kl-home-delivery-fix").assertDoesNotExist()
    }

    @Test fun banner_hidden_while_searching() {
        rule.setContent { KeylineTheme { ChatRowsList(KeylineSamples.chats, "maya", {}, deliveryFix = HomeDeliveryFix.BATTERY) } }
        rule.onNodeWithTag("kl-home-delivery-fix").assertDoesNotExist()
    }
}
