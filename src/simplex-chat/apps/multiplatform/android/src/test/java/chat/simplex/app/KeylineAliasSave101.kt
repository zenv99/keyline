package chat.simplex.app

import android.graphics.*
import android.os.Looper
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import chat.simplex.common.model.*
import chat.simplex.common.platform.androidAppContext
import chat.simplex.common.ui.theme.*
import chat.simplex.common.views.helpers.*
import chat.simplex.common.views.newchat.ContactConnectionInfoView
import kotlinx.datetime.Clock
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * Keyline 1.0.1-test: the pending-invite screen's "Set contact name…" field shows a Save check mark while the name is unsaved;
 * Done (same handler as the check mark) saves, clears focus and shows "Name saved". No invite link/QR is passed, so none is drawn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineAliasSave101 {
  private val out = System.getenv("KEYLINE_SCREENSHOT_DIR")?.let { File(it).apply { mkdirs() } }
  @Before fun setUp() { androidAppContext = ApplicationProvider.getApplicationContext() }

  private fun idle() = repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150)) }
  private fun shot(act: ComponentActivity, name: String, toast: String? = null) {
    if (out == null) return
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp); v.draw(c)
    if (toast != null) { // Robolectric does not draw system toasts: draw the real toast text where Android shows it
      val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 42f; color = Color.WHITE }
      val w = p.measureText(toast); val x = (bmp.width - w) / 2; val y = bmp.height - 260f
      c.drawRoundRect(RectF(x - 48, y - 70, x + w + 48, y + 34), 60f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6303030.toInt() })
      c.drawText(toast, x, y, p)
    }
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  private fun findComposeView(v: android.view.View): android.view.View? =
    if (v.javaClass.name.endsWith("AndroidComposeView")) v
    else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { findComposeView(g.getChildAt(it)) } }

  @Test fun pendingInvite_saveButton_andConfirmation() {
    val conn = PendingContactConnection(pccConnId = 8, pccAgentConnId = "demo2", pccConnStatus = ConnStatus.New, viaContactUri = false,
      localAlias = "", createdAt = Clock.System.now(), updatedAt = Clock.System.now())
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val modal = ModalData()
    act.setContent { SimpleXTheme(darkTheme = true) { CompositionLocalProvider(LocalAppBarHandler provides modal.appBarHandler) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
        ContactConnectionInfoView(ChatModel, null, connLinkInvitation = null, contactConnection = conn, focusAlias = true, close = {})
      } } } }
    // Deterministic focus: Robolectric does not give the test window focus by itself, and Compose only moves focus
    // into a text field (and only then offers an InputConnection) when its host view is focused in a focused window.
    // So: give the window focus, focus the Compose host view, then wait for the field's own 300 ms autofocus
    // (DefaultBasicTextField focus = true) until the host offers a text InputConnection.
    act.window.decorView.dispatchWindowFocusChanged(true)
    idle()
    val composeHost = findComposeView(act.window.decorView) ?: error("no compose view")
    composeHost.isFocusableInTouchMode = true
    composeHost.requestFocus()
    var ic: android.view.inputmethod.InputConnection? = null
    for (i in 0 until 40) {
      idle()
      ic = act.window.decorView.findFocus()?.onCreateInputConnection(EditorInfo())
      if (ic != null) break
    }
    ic ?: error("alias field not focused (no InputConnection after 40 idle rounds)")
    ic.commitText("Jordan Demo", 1); idle()
    shot(act, "1.0.1-alias-01-pending-invite-save-button")
    // Done runs the same handler as the check mark: save, clear focus, hide keyboard, "Name saved"
    ic.performEditorAction(EditorInfo.IME_ACTION_DONE); idle()
    assertEquals("Name saved", ShadowToast.getTextOfLatestToast())
    shot(act, "1.0.1-alias-02-pending-invite-name-saved", ShadowToast.getTextOfLatestToast())
  }
}
