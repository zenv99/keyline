package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.home.*

/** KeyLine 2.2.12: "Keep KeyLine running" maker mapping, fallback order and show-once (pure). */
class KeepRunning2212Test {
    @Test fun maker_mapping() {
        assertEquals(PhoneMaker.OPPO, phoneMakerOf("OPPO", "OPPO"))
        assertEquals(PhoneMaker.OPPO, phoneMakerOf("realme", "realme"))
        assertEquals(PhoneMaker.OPPO, phoneMakerOf("OnePlus", "OnePlus"))
        assertEquals(PhoneMaker.XIAOMI, phoneMakerOf("Xiaomi", "Redmi"))
        assertEquals(PhoneMaker.XIAOMI, phoneMakerOf("Xiaomi", "POCO"))
        assertEquals(PhoneMaker.SAMSUNG, phoneMakerOf("samsung", "samsung"))
        assertEquals(PhoneMaker.OTHER, phoneMakerOf("Google", "google"))
        assertEquals(PhoneMaker.OTHER, phoneMakerOf(null, null))
    }

    @Test fun every_known_maker_has_screens_a_line_and_a_hint() {
        listOf(PhoneMaker.OPPO, PhoneMaker.XIAOMI, PhoneMaker.SAMSUNG).forEach {
            assertTrue(makerTargets(it).isNotEmpty()); assertNotNull(keepRunningMakerLine(it)); assertTrue(keepRunningMakerHint(it).startsWith("Settings"))
        }
        assertTrue(makerTargets(PhoneMaker.OTHER).isEmpty()); assertNull(keepRunningMakerLine(PhoneMaker.OTHER))
    }

    @Test fun fallback_order_maker_then_battery_request_then_app_page() {
        val t = makerStepTargets(PhoneMaker.OPPO, batteryUnrestricted = false)
        assertTrue(t.first() is KeepRunningTarget.Maker)
        assertEquals(listOf(KeepRunningTarget.BatteryRequest, KeepRunningTarget.AppDetails), t.takeLast(2))
        // battery already Unrestricted: no battery request
        assertEquals(KeepRunningTarget.AppDetails, makerStepTargets(PhoneMaker.OPPO, true).last())
        assertFalse(makerStepTargets(PhoneMaker.OPPO, true).contains(KeepRunningTarget.BatteryRequest))
        assertEquals(listOf(KeepRunningTarget.BatteryRequest, KeepRunningTarget.AppDetails), batteryStepTargets)
    }

    @Test fun maker_screen_missing_falls_back_and_each_is_tried_once() {
        val tried = mutableListOf<KeepRunningTarget>()
        val got = openFirstKeepRunning(makerStepTargets(PhoneMaker.SAMSUNG, false),
            canOpen = { it !is KeepRunningTarget.Maker }, open = { tried += it; true })
        assertEquals(KeepRunningTarget.BatteryRequest, got); assertEquals(listOf(KeepRunningTarget.BatteryRequest), tried)
    }

    @Test fun open_failure_moves_on_then_text_only() {
        val tried = mutableListOf<KeepRunningTarget>()
        val t = makerStepTargets(PhoneMaker.XIAOMI, false)
        assertEquals(KeepRunningTarget.TextOnly, openFirstKeepRunning(t, canOpen = { true }, open = { tried += it; false }))
        assertEquals(t, tried) // every target once, no loop
        assertEquals(KeepRunningTarget.AppDetails, openFirstKeepRunning(t, { true }) { it == KeepRunningTarget.AppDetails })
    }

    @Test fun shows_by_itself_once() {
        assertTrue(showKeepRunningOnHome(alreadyShown = false, notificationsOff = false, maker = PhoneMaker.OPPO, otherFixShowing = false))
        assertFalse(showKeepRunningOnHome(true, false, PhoneMaker.OPPO, false))
        assertFalse(showKeepRunningOnHome(false, true, PhoneMaker.OPPO, false))
        assertFalse(showKeepRunningOnHome(false, false, PhoneMaker.OTHER, false))
        assertFalse(showKeepRunningOnHome(false, false, PhoneMaker.SAMSUNG, otherFixShowing = true))
    }

    @Test fun copy_is_short() {
        assertEquals("Keep KeyLine running", KEEP_RUNNING_TITLE)
        (listOf(KEEP_RUNNING_TITLE, KEEP_RUNNING_BATTERY) + PhoneMaker.entries.mapNotNull { keepRunningMakerLine(it) })
            .forEach { assertTrue(it, it.split(" ").size <= 5) }
    }
}
