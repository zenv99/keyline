package pc.android

import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pc.android.phonelink.jmp.*
import pc.android.phonelink.jmp.call.JmpCall
import pc.android.phonelinkentry.*
import java.nio.file.Files

/** 2.2.56: quiet / dropped My Number call report. Call audio mode and focus are kept for a live call after its screen is gone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2256CallAudioTest {
    private val ctx: android.app.Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var client: JmpClient
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val line = "primary"
    private val audio get() = ctx.getSystemService(AudioManager::class.java)

    private fun setRuntime(name: String, value: Any?) {
        JmpRuntime::class.java.getDeclaredField(name).apply { isAccessible = true }.set(JmpRuntime, value)
    }
    @Suppress("UNCHECKED_CAST")
    private fun clients() = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }
        .get(JmpRuntime) as MutableMap<String, JmpClient>
    private fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun focusHeld() = PhoneLinkCallKeeper::class.java.getDeclaredField("focus").apply { isAccessible = true }.get(PhoneLinkCallKeeper) != null
    private fun src(path: String) = (java.io.File(path).takeIf { it.exists() } ?: java.io.File("../pc-android/$path")).readText()

    @Before fun setup() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        val w = SoftWrapper()
        JmpRuntime.jmpWrapperFactory = { w }
        val mv = JmpMultiVault(Files.createTempDirectory("kl2256audio").toFile(), w, asyncWrites = false)
        mv.saveLines(listOf(JmpLine(line, JmpAccount("me@example.com", "pw"), "+13055550100")))
        setRuntime("multiVault", mv)
        var n = 0
        client = JmpClient(FakeJmpStream(), mv.vaultFor(line), scope, Dispatchers.Unconfined, { true }, { 5_000_000L }, newId = { "id" + (n++) })
        client.externalKeepAlive = true
        mv.vaultFor(line).saveAccount(JmpAccount("me@example.com", "pw"))
        client.start(JmpNet())
        clients()[line] = client
        shadowOf(ctx).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
    }

    @After fun cleanup() {
        runCatching { PhoneLinkCallKeeper.release(ctx) }
        JmpRuntime.resetForTest()
        scope.cancel()
    }

    @Test fun live_call_keeps_call_audio_mode_and_focus_after_its_screen_is_gone_and_drops_them_at_end() {
        val e = PhoneLinkCallKeeper.engineFor(ctx, line)
        idle()
        client.calls.dial("3055550142")!!
        val f = client.calls.javaClass.getDeclaredField("_call").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(client.calls) as kotlinx.coroutines.flow.MutableStateFlow<JmpCall?>
        flow.value = flow.value!!.copy(state = JmpCall.State.ACTIVE, connectedAtMs = 1L)
        idle()
        val screen = Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).create().get()
        PhoneLinkCallKeeper.screenCreated(screen)
        PhoneLinkCallKeeper.screenDestroyed(ctx, screen, e)
        idle()
        // Something put the phone back to normal mode while the call screen was gone.
        audio.mode = AudioManager.MODE_NORMAL
        flow.value = flow.value!!.copy(muted = true)   // any call update while live
        idle()
        assertEquals("call audio mode restored while the call is live", AudioManager.MODE_IN_COMMUNICATION, audio.mode)
        assertTrue("audio focus held while the call is live", focusHeld())
        client.calls.hangUp()
        idle()
        assertFalse("audio focus released at call end", focusHeld())
    }

    @Test fun call_screen_volume_keys_control_the_call_volume_and_the_service_holds_a_wake_lock() {
        val a = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallActivity.kt")
        assertTrue(a.contains("volumeControlStream = AudioManager.STREAM_VOICE_CALL"))
        val k = src("src/phonelink/entry-on/kotlin/pc/android/phonelinkentry/PhoneLinkCallKeeper.kt")
        assertTrue(k.contains("PARTIAL_WAKE_LOCK"))
        assertTrue(k.contains("override fun onDestroy()"))
        assertTrue(k.contains("if (it.isHeld) it.release()"))
    }
}
