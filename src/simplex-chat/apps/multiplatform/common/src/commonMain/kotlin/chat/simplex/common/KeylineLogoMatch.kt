package chat.simplex.common

import chat.simplex.common.platform.base64ToBitmap
import androidx.compose.ui.graphics.toPixelMap

/**
 * Keyline 1.0.5: recognises the upstream logo in a profile image by how it LOOKS, not by its bytes, so the upstream team
 * support bot's avatar is found even when it was re-encoded (the bot uses a different JPEG than the core's preset image).
 * 64-bit difference hash of the non-white area on white, plus the logo's two colours (cyan and navy). Same algorithm as
 * the inventory script (keyline nosimplex-audit ref/logo_hash.py), which produced the two reference hashes below from
 * core Internal.hs simplexChatImage and apps/simplex-support-bot supportImage (they differ by 5 bits; other avatars by 20+).
 */
object KeylineLogoMatch {
  private val REFS = longArrayOf(0x6871238ccc237168L, 0xe8f123cccc2371c8uL.toLong())
  private const val MAX_BITS = 10
  private val cache = HashMap<Int, Boolean>()

  fun isUpstreamLogo(image: String?): Boolean {
    if (image.isNullOrEmpty() || !image.startsWith("data:image")) return false
    val key = image.hashCode()
    synchronized(cache) { cache[key]?.let { return it } }
    val r = runCatching { check(image) }.getOrDefault(false)
    synchronized(cache) { if (cache.size > 512) cache.clear(); cache[key] = r }
    return r
  }

  private fun check(image: String): Boolean {
    val pm = base64ToBitmap(image).toPixelMap()
    val w = pm.width; val h = pm.height
    if (w < 16 || h < 16) return false
    val lum = FloatArray(w * h)
    var cyan = 0; var navy = 0
    var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
    for (y in 0 until h) for (x in 0 until w) {
      val c = pm[x, y]; val a = c.alpha
      val r = (c.red * a + (1 - a)) * 255f; val g = (c.green * a + (1 - a)) * 255f; val b = (c.blue * a + (1 - a)) * 255f
      val l = 0.299f * r + 0.587f * g + 0.114f * b
      lum[y * w + x] = l
      if (b > 200 && g > 120 && r < 90) cyan++
      if (b > 60 && b < 170 && r < 60 && g < 70) navy++
      if (kotlin.math.abs(l - 255f) > 12f) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
    }
    val n = (w * h).toFloat()
    if (cyan / n < 0.05f || navy / n < 0.02f || x1 < 0) return false
    val bw = x1 + 1 - x0; val bh = y1 + 1 - y0
    if (bw < 8 || bh < 8) return false
    val cell = Array(8) { FloatArray(9) }
    for (cy in 0 until 8) for (cx in 0 until 9) {
      val xa = x0 + cx * bw / 9; val xb = maxOf(xa + 1, x0 + (cx + 1) * bw / 9)
      val ya = y0 + cy * bh / 8; val yb = maxOf(ya + 1, y0 + (cy + 1) * bh / 8)
      var s = 0f; var k = 0
      for (yy in ya until yb) for (xx in xa until xb) { s += lum[yy * w + xx]; k++ }
      cell[cy][cx] = s / k
    }
    var v = 0L
    for (y in 0 until 8) for (x in 0 until 8) v = (v shl 1) or (if (cell[y][x] > cell[y][x + 1]) 1L else 0L)
    return REFS.any { java.lang.Long.bitCount(it xor v) <= MAX_BITS }
  }
}
