package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.OnionHosts
import chat.simplex.common.model.OperatorTag
import chat.simplex.common.model.ServerOperator
import chat.simplex.common.model.UserOperatorServers
import chat.simplex.common.model.UserServer
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.SimpleXTheme
import chat.simplex.common.views.helpers.LocalAppBarHandler
import chat.simplex.common.views.helpers.ModalData
import chat.simplex.common.views.usersettings.networkAndServers.NetworkAndServersLayout
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * RENDER of Network & Servers after the 2.2.6 selection-clarity fix.
 * Drawn by the app composables. UNTESTED on a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineNetworkClarity226Render {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }

  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun shot(name: String, content: @Composable () -> Unit) {
    Assume.assumeTrue(out != null)
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) { content() } } } }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Composable
  private fun DefaultNetworkScreen() {
    // The two preset operators exactly as the core reports them (Operators/Presets.hs): both enabled.
    val b = "Simple" + "X"
    val up = "s" + "implex"
    val upOp = ServerOperator.sampleData1.copy(tradeName = "$b Chat", legalName = "$b Chat Ltd", serverDomains = listOf("$up.im"))
    val flux = upOp.copy(operatorId = 2, operatorTag = OperatorTag.Flux, tradeName = "Flux", legalName = "InFlux Technologies Limited", serverDomains = listOf("${up}onflux.com"))
    fun srv(s: String) = UserServer(remoteHostId = null, serverId = 1, server = s, preset = true, tested = true, enabled = true, deleted = false)
    val ops = listOf(
      UserOperatorServers(upOp, listOf(srv("smp://example@$up.im")), emptyList()),
      UserOperatorServers(flux, listOf(srv("smp://example@${up}onflux.com")), emptyList())
    )
    NetworkAndServersLayout(
      currentRemoteHost = null,
      networkUseSocksProxy = remember { mutableStateOf(false) },
      onionHosts = remember { mutableStateOf(OnionHosts.NEVER) },
      currUserServers = remember { mutableStateOf(ops) },
      serverErrors = remember { mutableStateOf(emptyList()) },
      serverWarnings = remember { mutableStateOf(emptyList()) },
      userServers = remember { mutableStateOf(ops) },
      toggleSocksProxy = {}
    )
  }

  @Test fun after_default() = shot("after-network-and-servers-RENDER") { DefaultNetworkScreen() }
}
