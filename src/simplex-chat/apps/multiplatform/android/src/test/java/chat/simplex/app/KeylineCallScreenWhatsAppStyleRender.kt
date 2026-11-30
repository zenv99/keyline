package chat.simplex.app

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.darkColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.2.4 proposed WhatsApp-style KeyLine call screen (layout only).
 * KeyLine colours unchanged. No WhatsApp logo, wordmark, or doodle wallpaper.
 * Demo name Ava. RENDER / UNTESTED. Production CallView is not modified.
 *
 * Layout taken from current WhatsApp Android voice-call UI:
 * - name + status at the top, minimize at top-left
 * - small lock + "End-to-end encrypted" line
 * - large contact avatar in the upper-middle
 * - bottom rounded pill with More, Video, Speaker, Mute, and a larger red End
 *
 * Sources (accessed 29 Nov 2026):
 * - Sight for Surrey TalkBack guide, 16 Sep 2025, WhatsApp 2.25.22.80:
 *   https://sightforsurrey.org.uk/wp-content/uploads/2026/03/WhatsApp-with-TalkBack-An-Introduction-to-Voice-and-Video-Calling-Android.pdf
 * - Neowin, 1 Jun 2024, beta 2.24.12.14 bottom calling bar:
 *   https://www.neowin.net/news/whatsapp-introduces-a-revamped-bottom-calling-bar-in-the-latest-beta-update/
 * - Android Police, 28 Mar 2024, call-screen redesign (minimize, island bar):
 *   https://www.androidpolice.com/whatsapp-fresh-redesign-call-screen-ui/
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-night-xxhdpi")
class KeylineCallScreenWhatsAppStyleRender {
  private val out = File(System.getenv("KEYLINE_SCREENSHOT_DIR") ?: "${System.getProperty("java.io.tmpdir")}/keyline-224-renders").apply { mkdirs() }

  private val cream = Color(0xFFFFFFD8)
  private val callBg = Color(0xFF0B0F17)
  private val surface = Color(0xFF141923)
  private val text = Color(0xFFECF2FF)
  private val muted = Color(0xFF9AA0A6)
  private val amber = Color(0xFFF5B942)
  private val green = Color(0xFF6DD58C)
  private val accent = Color(0xFF2EFF9A)
  private val avatarFill = Color(0xFF2F855A)
  private val hideIpLine = "Turn on a VPN or relay to hide your IP."

  private enum class Glyph { More, Video, Speaker, Mute, End, Lock, Info, ChevronDown }

  /**
   * Builds a 24x24 Material vector path, including reflective cubics
   * (`s` / `reflectiveCurveToRelative`) the way Icons.Filled.* do.
   * Paths below are taken from material-icons-extended 1.7.6
   * (Icons.Filled.CallEnd, MoreHoriz, Videocam, Mic, AutoMirrored.Filled.VolumeUp).
   */
  private class MatPath {
    val path = Path()
    private var x = 0f
    private var y = 0f
    private var startX = 0f
    private var startY = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var lastWasCubic = false

    fun moveTo(nx: Float, ny: Float) {
      path.moveTo(nx, ny)
      x = nx; y = ny; startX = nx; startY = ny; lastWasCubic = false
    }
    fun lineTo(nx: Float, ny: Float) {
      path.lineTo(nx, ny)
      x = nx; y = ny; lastWasCubic = false
    }
    fun relativeLineTo(dx: Float, dy: Float) = lineTo(x + dx, y + dy)
    fun verticalRel(dy: Float) = relativeLineTo(0f, dy)
    fun vertAbs(ny: Float) = lineTo(x, ny)
    fun horizAbs(nx: Float) = lineTo(nx, y)
    fun horizRel(dx: Float) = relativeLineTo(dx, 0f)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
      path.cubicTo(x1, y1, x2, y2, x3, y3)
      lastCx = x2; lastCy = y2; x = x3; y = y3; lastWasCubic = true
    }
    fun relativeCubicTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float, dx3: Float, dy3: Float) =
      cubicTo(x + dx1, y + dy1, x + dx2, y + dy2, x + dx3, y + dy3)
    fun reflAbs(x2: Float, y2: Float, x3: Float, y3: Float) {
      val x1 = if (lastWasCubic) 2f * x - lastCx else x
      val y1 = if (lastWasCubic) 2f * y - lastCy else y
      cubicTo(x1, y1, x2, y2, x3, y3)
    }
    fun reflRel(dx2: Float, dy2: Float, dx3: Float, dy3: Float) = reflAbs(x + dx2, y + dy2, x + dx3, y + dy3)
    fun close() {
      path.close()
      x = startX; y = startY; lastWasCubic = false
    }
  }

  @Composable
  private fun GlyphIcon(kind: Glyph, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
      val s = size.toPx()
      val u = s / 24f
      fun p(x: Float, y: Float) = Offset(x * u, y * u)
      fun material(build: MatPath.() -> Unit) {
        val built = MatPath().apply(build).path
        scale(u, u, pivot = Offset.Zero) { drawPath(built, tint) }
      }
      when (kind) {
        Glyph.More -> material {
          // Icons.Filled.MoreHoriz
          moveTo(6f, 10f); relativeCubicTo(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
          reflRel(0.9f, 2f, 2f, 2f); reflRel(2f, -0.9f, 2f, -2f); reflRel(-0.9f, -2f, -2f, -2f); close()
          moveTo(18f, 10f); relativeCubicTo(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
          reflRel(0.9f, 2f, 2f, 2f); reflRel(2f, -0.9f, 2f, -2f); reflRel(-0.9f, -2f, -2f, -2f); close()
          moveTo(12f, 10f); relativeCubicTo(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
          reflRel(0.9f, 2f, 2f, 2f); reflRel(2f, -0.9f, 2f, -2f); reflRel(-0.9f, -2f, -2f, -2f); close()
        }
        Glyph.Video -> material {
          // Icons.Filled.Videocam
          moveTo(17f, 10.5f); vertAbs(7f)
          relativeCubicTo(0f, -0.55f, -0.45f, -1f, -1f, -1f); horizAbs(4f)
          relativeCubicTo(-0.55f, 0f, -1f, 0.45f, -1f, 1f); verticalRel(10f)
          relativeCubicTo(0f, 0.55f, 0.45f, 1f, 1f, 1f); horizRel(12f)
          relativeCubicTo(0.55f, 0f, 1f, -0.45f, 1f, -1f); verticalRel(-3.5f)
          relativeLineTo(4f, 4f); verticalRel(-11f); relativeLineTo(-4f, 4f); close()
        }
        Glyph.Speaker -> material {
          // Icons.AutoMirrored.Filled.VolumeUp
          moveTo(3f, 9f); verticalRel(6f); horizRel(4f); relativeLineTo(5f, 5f)
          lineTo(12f, 4f); lineTo(7f, 9f); lineTo(3f, 9f); close()
          moveTo(16.5f, 12f)
          relativeCubicTo(0f, -1.77f, -1.02f, -3.29f, -2.5f, -4.03f)
          verticalRel(8.05f)
          relativeCubicTo(1.48f, -0.73f, 2.5f, -2.25f, 2.5f, -4.02f)
          close()
          moveTo(14f, 3.23f); verticalRel(2.06f)
          relativeCubicTo(2.89f, 0.86f, 5f, 3.54f, 5f, 6.71f)
          reflRel(-2.11f, 5.85f, -5f, 6.71f); verticalRel(2.06f)
          relativeCubicTo(4.01f, -0.91f, 7f, -4.49f, 7f, -8.77f)
          reflRel(-2.99f, -7.86f, -7f, -8.77f); close()
        }
        Glyph.Mute -> material {
          // Icons.Filled.Mic
          moveTo(12f, 14f)
          relativeCubicTo(1.66f, 0f, 2.99f, -1.34f, 2.99f, -3f)
          lineTo(15f, 5f)
          relativeCubicTo(0f, -1.66f, -1.34f, -3f, -3f, -3f)
          reflAbs(9f, 3.34f, 9f, 5f)
          verticalRel(6f)
          relativeCubicTo(0f, 1.66f, 1.34f, 3f, 3f, 3f)
          close()
          moveTo(17.3f, 11f)
          relativeCubicTo(0f, 3f, -2.54f, 5.1f, -5.3f, 5.1f)
          reflAbs(6.7f, 14f, 6.7f, 11f)
          lineTo(5f, 11f)
          relativeCubicTo(0f, 3.41f, 2.72f, 6.23f, 6f, 6.72f)
          lineTo(11f, 21f); horizRel(2f); verticalRel(-3.28f)
          relativeCubicTo(3.28f, -0.48f, 6f, -3.3f, 6f, -6.72f)
          horizRel(-1.7f); close()
        }
        Glyph.End -> material {
          // Icons.Filled.CallEnd — exact path from material-icons-extended 1.7.6
          moveTo(12f, 9f)
          relativeCubicTo(-1.6f, 0f, -3.15f, 0.25f, -4.6f, 0.72f)
          verticalRel(3.1f)
          relativeCubicTo(0f, 0.39f, -0.23f, 0.74f, -0.56f, 0.9f)
          relativeCubicTo(-0.98f, 0.49f, -1.87f, 1.12f, -2.66f, 1.85f)
          relativeCubicTo(-0.18f, 0.18f, -0.43f, 0.28f, -0.7f, 0.28f)
          relativeCubicTo(-0.28f, 0f, -0.53f, -0.11f, -0.71f, -0.29f)
          lineTo(0.29f, 13.08f)
          relativeCubicTo(-0.18f, -0.17f, -0.29f, -0.42f, -0.29f, -0.7f)
          relativeCubicTo(0f, -0.28f, 0.11f, -0.53f, 0.29f, -0.71f)
          cubicTo(3.34f, 8.78f, 7.46f, 7f, 12f, 7f)
          reflRel(8.66f, 1.78f, 11.71f, 4.67f)
          relativeCubicTo(0.18f, 0.18f, 0.29f, 0.43f, 0.29f, 0.71f)
          relativeCubicTo(0f, 0.28f, -0.11f, 0.53f, -0.29f, 0.71f)
          relativeLineTo(-2.48f, 2.48f)
          relativeCubicTo(-0.18f, 0.18f, -0.43f, 0.29f, -0.71f, 0.29f)
          relativeCubicTo(-0.27f, 0f, -0.52f, -0.11f, -0.7f, -0.28f)
          relativeCubicTo(-0.79f, -0.74f, -1.69f, -1.36f, -2.67f, -1.85f)
          relativeCubicTo(-0.33f, -0.16f, -0.56f, -0.5f, -0.56f, -0.9f)
          verticalRel(-3.1f)
          cubicTo(15.15f, 9.25f, 13.6f, 9f, 12f, 9f)
          close()
        }
        Glyph.Lock -> {
          drawRoundRect(
            color = tint,
            topLeft = p(6.4f, 11f),
            size = Size(11.2f * u, 8.8f * u),
            cornerRadius = CornerRadius(1.6f * u, 1.6f * u),
          )
          drawArc(
            color = tint,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(8.2f * u, 5.2f * u),
            size = Size(7.6f * u, 7.2f * u),
            style = Stroke(width = 1.7f * u, cap = StrokeCap.Round),
          )
        }
        Glyph.Info -> {
          drawCircle(tint, 9.2f * u, p(12f, 12f), style = Stroke(width = 1.7f * u))
          drawCircle(tint, 1.15f * u, p(12f, 7.8f))
          drawLine(tint, p(12f, 10.6f), p(12f, 16.6f), strokeWidth = 1.7f * u, cap = StrokeCap.Round)
        }
        Glyph.ChevronDown -> {
          val chev = Path().apply {
            moveTo(6.2f * u, 9.2f * u)
            lineTo(12f * u, 15.2f * u)
            lineTo(17.8f * u, 9.2f * u)
          }
          drawPath(chev, tint, style = Stroke(width = 2.1f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
      }
    }
  }

  @Composable
  private fun ControlBtn(kind: Glyph, label: String, size: Dp, background: Color, tint: Color = cream) {
    Box(
      Modifier
        .size(size)
        .clip(CircleShape)
        .background(background)
        .testTag("kl-wa-btn-$label"),
      contentAlignment = Alignment.Center,
    ) {
      GlyphIcon(kind, tint, if (kind == Glyph.End) size * 0.58f else size * 0.50f)
    }
  }

  @Composable
  private fun IpBadge(kind: String) {
    val (bg, fg, label, showInfo) = when (kind) {
      "vpn" -> listOf(green.copy(alpha = 0.18f), green, "VPN on", false)
      else -> listOf(amber.copy(alpha = 0.16f), amber, "IP visible", true)
    }
    Row(
      Modifier
        .clip(RoundedCornerShape(20.dp))
        .background(bg as Color)
        .padding(start = 10.dp, end = if (showInfo as Boolean) 8.dp else 10.dp, top = 4.dp, bottom = 4.dp)
        .testTag("kl-wa-ip-badge"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(label as String, color = fg as Color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
      if (showInfo) {
        Text("(i)", color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
      }
    }
  }

  @Composable
  private fun Screen(status: String, badge: String, flash: String? = null, showSheet: Boolean = false) {
    Box(
      Modifier
        .fillMaxSize()
        .background(callBg)
        .testTag("kl-wa-call"),
    ) {
      Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(40.dp)) {
          Box(
            Modifier
              .align(Alignment.CenterStart)
              .size(40.dp)
              .testTag("kl-wa-minimize"),
            contentAlignment = Alignment.Center,
          ) {
            GlyphIcon(Glyph.ChevronDown, cream, 26.dp)
          }
        }
        Text(
          "Ava",
          color = text,
          fontSize = 28.sp,
          fontWeight = FontWeight.SemiBold,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().testTag("kl-wa-name"),
        )
        Spacer(Modifier.height(4.dp))
        Text(
          status,
          color = muted,
          fontSize = 16.sp,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().testTag("kl-wa-status"),
        )
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IpBadge(badge) }
        Spacer(Modifier.height(10.dp))
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          GlyphIcon(Glyph.Lock, muted, 12.dp)
          Spacer(Modifier.width(5.dp))
          Text("End-to-end encrypted", color = muted, fontSize = 12.sp)
        }

        // Avatar and halo rings share one centre in every panel (no offset).
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          Box(
            Modifier
              .size(320.dp)
              .clip(CircleShape)
              .background(avatarFill.copy(alpha = 0.16f)),
          )
          Box(
            Modifier
              .size(250.dp)
              .clip(CircleShape)
              .background(avatarFill.copy(alpha = 0.22f)),
          )
          Box(
            Modifier
              .size(200.dp)
              .clip(CircleShape)
              .background(avatarFill)
              .testTag("kl-wa-avatar"),
            contentAlignment = Alignment.Center,
          ) {
            Text("A", color = text, fontSize = 88.sp, fontWeight = FontWeight.SemiBold)
          }
        }

        if (flash != null) {
          Text(
            flash,
            color = cream,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 28.dp, vertical = 8.dp)
              .testTag("kl-wa-flash"),
          )
        }

        if (showSheet) {
          Column(
            Modifier
              .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(surface)
              .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp)
              .testTag("kl-wa-relay-sheet"),
          ) {
            Text(hideIpLine, color = cream, fontSize = 15.sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Text("Use relay on this call", color = text, fontSize = 15.sp, modifier = Modifier.weight(1f))
              Switch(checked = false, onCheckedChange = {}, modifier = Modifier.testTag("kl-this-call-relay"))
            }
          }
        }

        // Bottom island / pill. Order matches current WhatsApp Android: More, Video, Speaker, Mute, End.
        Row(
          Modifier
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 22.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(40.dp))
            .background(surface)
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp)
            .testTag("kl-wa-control-pill"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val bg = Color.White.copy(alpha = 0.12f)
          ControlBtn(Glyph.More, "more", 52.dp, bg)
          ControlBtn(Glyph.Video, "video", 52.dp, bg)
          ControlBtn(Glyph.Speaker, "speaker", 52.dp, bg)
          ControlBtn(Glyph.Mute, "mute", 52.dp, bg)
          ControlBtn(Glyph.End, "end", 60.dp, Color(0xFFE53935), Color.White)
        }
      }
    }
  }

  private fun shot(name: String, content: @Composable () -> Unit) {
    val act = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    act.setContent {
      MaterialTheme(
        colors = darkColors(
          background = callBg,
          surface = surface,
          onSurface = text,
          primary = accent,
        ),
      ) { content() }
    }
    repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
    val v = act.window.decorView
    val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    v.draw(android.graphics.Canvas(bmp))
    File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    act.finish()
  }

  @Test fun wa_ringing_flash() = shot("2.2.4-call-wa-ringing-RENDER") {
    Screen(status = "Ringing", badge = "none", flash = hideIpLine)
  }

  @Test fun wa_active_novpn() = shot("2.2.4-call-wa-active-novpn-RENDER") {
    Screen(status = "00:42", badge = "none")
  }

  @Test fun wa_active_vpn() = shot("2.2.4-call-wa-active-vpn-RENDER") {
    Screen(status = "00:42", badge = "vpn")
  }

  @Test fun wa_info_sheet() = shot("2.2.4-call-wa-info-sheet-RENDER") {
    Screen(status = "00:42", badge = "none", showSheet = true)
  }
}
