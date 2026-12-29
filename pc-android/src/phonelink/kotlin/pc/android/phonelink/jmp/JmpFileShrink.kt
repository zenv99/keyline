package pc.android.phonelink.jmp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Makes large photos and PDFs small enough to send as an attachment, or leaves the original untouched. */
internal object JmpFileShrink {
    data class Step(val maxSide: Int, val quality: Int)
    private val STEPS = listOf(Step(2200, 86), Step(1800, 78), Step(1600, 70), Step(1200, 65))

    fun eligible(mime: String): Boolean = mime in setOf(
        "image/jpeg", "image/png", "image/webp", "image/heic", "image/heif", "image/bmp", "application/pdf"
    )

    fun shrink(p: JmpFiles.Prepared, thread: String): JmpFiles.Prepared {
        if (p.size <= JmpFiles.MAX_ATTACHED_BYTES || !eligible(p.mime)) return p
        // International texts always receive a link; keep the original quality there.
        if (!thread.startsWith("+1")) return p
        var output: File? = null
        try {
            if (p.mime == "application/pdf") {
                val doc = JmpPdfImages.open(p.file.readBytes()) ?: return p
                for (step in STEPS) {
                    val bytes = doc.rewrite(step) ?: return p
                    if (bytes.isNotEmpty() && bytes.size <= JmpFiles.MAX_ATTACHED_BYTES) {
                        val out = File(p.file.parentFile, "shrunk.tmp")
                        output = out
                        out.writeBytes(bytes)
                        if (!validPdf(out, p.file)) return p
                        if (!out.renameTo(p.file)) return p
                        output = null
                        return p.copy(size = p.file.length())
                    }
                }
                return p
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(p.file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return p
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STEPS.first().maxSide) sample *= 2
            // Avoid decoding huge unusual images (for example very long screenshots) into memory.
            while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 16_000_000L) sample *= 2
            val decoded = BitmapFactory.decodeFile(p.file.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return p
            var oriented = decoded
            try {
                oriented = orient(p.file, decoded)
                for (step in STEPS) {
                    val encoded = encode(oriented, step) ?: continue
                    if (encoded.bytes.size <= JmpFiles.MAX_ATTACHED_BYTES && readable(oriented, encoded.bytes)) {
                        val stem = p.name.substringBeforeLast('.', p.name)
                        val newName = "$stem.jpg"
                        val target = File(p.file.parentFile, newName)
                        val out = File(p.file.parentFile, "shrunk.tmp")
                        output = out
                        out.writeBytes(encoded.bytes)
                        if (!out.renameTo(target)) return p
                        output = null
                        if (target.absolutePath != p.file.absolutePath) p.file.delete()
                        return JmpFiles.Prepared(target, newName, "image/jpeg", target.length())
                    }
                }
            } finally {
                if (oriented !== decoded) oriented.recycle()
                decoded.recycle()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return p
        } catch (_: OutOfMemoryError) {
            return p
        } finally {
            output?.delete()
        }
        return p
    }

    private fun orient(file: File, bitmap: Bitmap): Bitmap {
        val o = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    data class Encoded(val bytes: ByteArray, val width: Int, val height: Int)

    fun targetSize(w: Int, h: Int, step: Step): Pair<Int, Int> {
        if (max(w, h) <= step.maxSide) return w to h
        var scale = step.maxSide.toDouble() / max(w, h)
        // Long screenshots need enough width to keep their text readable.
        val shortSide = min(w, h)
        val minShort = min(shortSide, 800)
        if (shortSide * scale < minShort) scale = minShort.toDouble() / shortSide
        return max(1, (w * scale).roundToInt()) to max(1, (h * scale).roundToInt())
    }

    fun encode(source: Bitmap, step: Step): Encoded? {
        val (w, h) = targetSize(source.width, source.height, step)
        if (w.toLong() * h.toLong() > 16_000_000L) return null
        val scaled = if (w == source.width && h == source.height) source else Bitmap.createScaledBitmap(source, w, h, true)
        var flat: Bitmap? = null
        try {
            if (scaled.hasAlpha()) {
                flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(scaled, 0f, 0f, null) }
            }
            val out = ByteArrayOutputStream()
            if (!(flat ?: scaled).compress(Bitmap.CompressFormat.JPEG, step.quality, out)) return null
            return Encoded(out.toByteArray(), w, h)
        } finally {
            flat?.recycle()
            if (scaled !== source) scaled.recycle()
        }
    }

    /** Rejects a result that cannot be decoded or differs too much from the original. */
    fun readable(source: Bitmap, jpeg: ByteArray): Boolean {
        val result = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return false
        try {
            if (abs(result.width.toDouble() / result.height - source.width.toDouble() / source.height) > 0.03) return false
            val w = min(160, result.width)
            val h = max(1, min(320, (w.toDouble() * result.height / result.width).roundToInt()))
            fun pixels(b: Bitmap): IntArray {
                val out = IntArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    val c = b.getPixel(min(b.width - 1, x * b.width / w), min(b.height - 1, y * b.height / h))
                    val a = Color.alpha(c)
                    val r = (Color.red(c) * a + 255 * (255 - a)) / 255
                    val g = (Color.green(c) * a + 255 * (255 - a)) / 255
                    val bl = (Color.blue(c) * a + 255 * (255 - a)) / 255
                    out[y * w + x] = Color.rgb(r, g, bl)
                }
                return out
            }
            val a = pixels(source)
            val b = pixels(result)
            var sum = 0L
            for (i in a.indices) {
                sum += abs(Color.red(a[i]) - Color.red(b[i])) +
                    abs(Color.green(a[i]) - Color.green(b[i])) +
                    abs(Color.blue(a[i]) - Color.blue(b[i]))
            }
            return sum.toDouble() / (a.size * 3.0) <= 32.0
        } finally {
            result.recycle()
        }
    }

    private fun validPdf(result: File, original: File): Boolean {
        val parsed = JmpPdfImages.open(result.readBytes()) ?: return false
        val before = JmpPdfImages.open(original.readBytes()) ?: return false
        return parsed.pageCount == before.pageCount && parsed.pageCount > 0
    }

    fun inflate(data: ByteArray, limit: Int = 48 * 1024 * 1024): ByteArray {
        val inf = Inflater()
        try {
            inf.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                    if (out.size() > limit) error("stream too large")
                } else if (inf.needsInput() || inf.needsDictionary()) {
                    error("incomplete stream")
                }
            }
            return out.toByteArray()
        } finally {
            inf.end()
        }
    }
}
