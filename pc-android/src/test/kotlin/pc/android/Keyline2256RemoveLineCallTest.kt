package pc.android

import androidx.activity.ComponentActivity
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

/** 2.2.56 HOSS blocker 1: removing or signing out a line during a background call must end that call and free its WebView. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Keyline2256RemoveLineCallTest {
    private val ctx: android.app.Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var client: JmpClient
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val line = "primary"

    private fun setRuntime(name: String, value: Any?) {
        JmpRuntime::class.java.getDeclaredField(name).apply { isAccessible = true }.set(JmpRuntime, value)
    }
    @Suppress("UNCHECKED_CAST")
    private fun clients() = JmpRuntime::class.java.getDeclaredField("clients").apply { isAccessible = true }
        .get(JmpRuntime) as MutableMap<String, JmpClient>
    private fun keptEngine(): Any? = PhoneLinkCallKeeper::class.java.getDeclaredField("engine").apply { isAccessible = true }.get(PhoneLinkCallKeeper)
    private fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle() }

    @Before fun setup() {
        FakeAndroidKeyStore.install()
        JmpRuntime.resetForTest()
        val w = SoftWrapper()
        JmpRuntime.jmpWrapperFactory = { w }
        val mv = JmpMultiVault(Files.createTempDirectory("kl2256rm").toFile(), w, asyncWrites = false)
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

    private fun backgroundActiveCall(): pc.android.phonelink.jmp.call.WebViewCallEngine {
        val e = PhoneLinkCallKeeper.engineFor(ctx, line)
        idle()
        client.calls.dial("3055550142")!!
        val f = client.calls.javaClass.getDeclaredField("_call").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(client.calls) as kotlinx.coroutines.flow.MutableStateFlow<JmpCall?>
        flow.value = flow.value!!.copy(state = JmpCall.State.ACTIVE, connectedAtMs = 1_800_000_000_000L)
        idle()
        val screen = Robolectric.buildActivity(ComponentActivity::class.java).create().get()
        PhoneLinkCallKeeper.screenCreated(screen)
        PhoneLinkCallKeeper.screenDestroyed(ctx, screen, e)
        idle()
        assertTrue(client.calls.call.value!!.live)
        assertSame(e, keptEngine())
        return e
    }

    @Test fun removing_a_line_during_a_background_call_ends_the_call_and_frees_the_webview() {
        val e = backgroundActiveCall()
        JmpRuntime.removeLine(ctx, line)
        idle()
        assertFalse("the removed line's call is ended", client.calls.call.value?.live == true)
        assertNull("its call WebView is released", keptEngine())
        assertNull("the WebView is detached from the call", e.events)
        assertNull(JmpRuntime.loadedLiveCall())
        assertFalse("no client recreated for the removed line", clients().containsKey(line))
    }

    @Test fun removing_another_line_leaves_the_background_call_alone() {
        val e = backgroundActiveCall()
        JmpRuntime.removeLine(ctx, "other-line")
        idle()
        assertTrue(client.calls.call.value!!.live)
        assertSame(e, keptEngine())
    }
}
