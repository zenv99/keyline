package pc.android

import org.junit.Assert.*
import org.junit.Test
import pc.android.home.ExtraTorToggle
import pc.security.ExtraSecurityMigration
import java.io.File

/** KeyLine 2.2.11: "Extra security: Tor" is always enabled and works on, off, on, from fresh and upgraded states. */
class KeylineExtraTorToggle2211Test {
    private fun root(): File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "pc-android").isDirectory && File(it, "src/simplex-chat").isDirectory }

    /** Simulated phone: the real Tor state changes only when the background apply runs. */
    private fun onOffOn(start: Boolean) {
        var actual = start
        var t = ExtraTorToggle(actual); var now = 0L
        assertTrue("never disabled", t.enabled)
        for (want in listOf(true, false, true)) {
            t = t.tap(want, now)
            assertEquals("shows the tap at once", want, t.shown)
            // the 1 s re-read arrives before the apply has run: must not flip it back
            repeat(5) { now += 1_000; t = t.poll(actual, now); assertEquals("held while applying", want, t.shown); assertTrue(t.enabled) }
            actual = want // apply ran (KeylineTor.setExtraSecurity)
            t = t.applied(actual)
            now += 1_000; t = t.poll(actual, now)
            assertEquals(want, t.shown); assertNull(t.pending)
        }
    }

    @Test fun fresh_onOffOn() = onOffOn(start = false)

    @Test fun upgraded_onOffOn_fromEveryMigrationOutcome() {
        // every upgrade state the 1.1.0 migration can produce
        val outcomes = listOf(
            ExtraSecurityMigration.decide(false, false, 9050, false, null, null),   // never chose Tor
            ExtraSecurityMigration.decide(true, true, 9050, false, null, null),     // own local proxy (Orbot)
            ExtraSecurityMigration.decide(true, true, 39050, true, 39050, null),    // 1.0.5 default undone
            ExtraSecurityMigration.decide(false, false, 9050, false, null, true),   // chose Tor calls
            ExtraSecurityMigration.decide(true, false, 1080, false, null, null),    // remote SOCKS, not Tor
        )
        for (r in outcomes) onOffOn(start = r.extraSecurity)
    }

    @Test fun pollFollowsRealStateWhenIdle() {
        var t = ExtraTorToggle(false)
        t = t.poll(true, 1_000); assertTrue(t.shown)
        t = t.poll(false, 2_000); assertFalse(t.shown)
    }
    @Test fun pollMatchingTapClearsIt() {
        val t = ExtraTorToggle(false).tap(true, 0).poll(true, 500)
        assertNull(t.pending); assertTrue(t.shown)
    }
    @Test fun stuckApplyFallsBackToRealState() {
        val t = ExtraTorToggle(false).tap(true, 0).poll(false, ExtraTorToggle.HOLD_MS + 1)
        assertNull(t.pending); assertFalse("honest: shows what messaging really uses", t.shown)
    }

    @Test fun wiring() {
        val tabs = File(root(), "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").readText()
        val row = tabs.substringAfter("SettingRow(KeylineIcons.Shield, EXTRA_TOR_TITLE").substringBefore("HideIpRelayRow(")
        assertTrue("row toggles", row.contains("onClick = { a.onExtraSecurityTor(!ui.extraSecurityTor) }"))
        assertTrue("switch toggles", row.contains("Switch(ui.extraSecurityTor, { a.onExtraSecurityTor(it) }"))
        assertFalse("no disabled state", row.contains("enabled ="))
        val ui = File(root(), "src/simplex-chat/apps/multiplatform/common/src/androidMain/kotlin/chat/simplex/common/views/keyline/KeylineAppUi.android.kt").readText()
        assertTrue(ui.contains("extraTorState = extraTorState.poll(on, System.currentTimeMillis())"))
        assertTrue(ui.contains("extraTorState = extraTorState.tap(on, System.currentTimeMillis())"))
        assertTrue("own coroutine, ordered", ui.contains("withLongRunningApi {\n            KeylineTor.setExtraSecurityOrdered(ctx, on)"))
        assertFalse("not the shared one-at-a-time queue", ui.contains("withBGApi { KeylineTor.setExtraSecurity(ctx, on) }"))
    }
}
