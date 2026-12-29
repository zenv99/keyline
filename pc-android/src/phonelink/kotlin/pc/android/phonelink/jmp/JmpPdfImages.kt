package pc.android.phonelink.jmp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Rewrites a PDF, changing only embedded images. Text, fonts, links and page structure are kept.
 * Unsupported, encrypted or signed PDFs return null and are sent unchanged.
 */
internal class JmpPdfImages private constructor(
    private val s: String,
    private val objects: Map<Int, Obj>,
    private val trailer: Dict,
) {
    sealed class V(var start: Int = 0, var end: Int = 0)
    class P(val text: String) : V()
    class Dict(val entries: LinkedHashMap<String, Entry> = LinkedHashMap()) : V() {
        operator fun get(k: String): V? = entries[k]?.value
    }
    data class Entry(val keyStart: Int, val value: V)
    class Arr(val items: List<V>) : V()
    class Ref(val n: Int, val g: Int) : V()
    class Obj(val n: Int, val g: Int, val bodyStart: Int, val bodyEnd: Int,
              val value: V?, val dataStart: Int = -1, val dataEnd: Int = -1,
              val source: String? = null)

    val pageCount: Int get() = objects.values.count { (it.value as? Dict)?.name("Type") == "/Page" }

    private fun Dict.name(k: String): String? = (this[k] as? P)?.text
    private fun Dict.num(k: String): Int? = (this[k] as? P)?.text?.toIntOrNull()

    private class Parser(val s: String) {
        fun ws(c: Char) = c == '\u0000' || c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000c'
        fun delim(c: Char) = c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%'
        fun skip(at: Int): Int {
            var i = at
            while (i < s.length) {
                if (ws(s[i])) i++
                else if (s[i] == '%') {
                    while (i < s.length && s[i] != '\n' && s[i] != '\r') i++
                } else break
            }
            return i
        }
        fun word(at: Int): Pair<String, Int> {
            val i = skip(at)
            if (i >= s.length) throw IllegalArgumentException("end of PDF")
            var j = i
            while (j < s.length && !ws(s[j]) && !delim(s[j])) j++
            if (j == i) throw IllegalArgumentException("unexpected PDF character")
            return s.substring(i, j) to j
        }
        fun parse(at: Int, depth: Int = 0): V {
            if (depth > 80) throw IllegalArgumentException("PDF too deep")
            val i = skip(at)
            if (i >= s.length) throw IllegalArgumentException("end of PDF")
            val v: V
            var j: Int
            when {
                s.startsWith("<<", i) -> {
                    val d = Dict()
                    j = i + 2
                    while (true) {
                        j = skip(j)
                        if (s.startsWith(">>", j)) { j += 2; break }
                        if (j >= s.length || s[j] != '/') throw IllegalArgumentException("bad dictionary")
                        val key = parse(j, depth + 1) as P
                        val value = parse(key.end, depth + 1)
                        d.entries[key.text.substring(1)] = Entry(key.start, value)
                        j = value.end
                    }
                    v = d
                }
                s[i] == '[' -> {
                    val a = ArrayList<V>()
                    j = i + 1
                    while (true) {
                        j = skip(j)
                        if (j >= s.length) throw IllegalArgumentException("bad array")
                        if (s[j] == ']') { j++; break }
                        val x = parse(j, depth + 1)
                        a += x
                        j = x.end
                    }
                    v = Arr(a)
                }
                s[i] == '(' -> {
                    j = i + 1
                    var level = 1
                    while (j < s.length && level > 0) {
                        when (s[j]) {
                            '\\' -> j += 2
                            '(' -> { level++; j++ }
                            ')' -> { level--; j++ }
                            else -> j++
                        }
                    }
                    if (level != 0) throw IllegalArgumentException("bad string")
                    v = P(s.substring(i, j))
                }
                s[i] == '<' -> {
                    val e = s.indexOf('>', i + 1)
                    if (e < 0) throw IllegalArgumentException("bad hex")
                    j = e + 1
                    v = P(s.substring(i, j))
                }
                s[i] == '/' -> {
                    j = i + 1
                    while (j < s.length && !ws(s[j]) && !delim(s[j])) j++
                    v = P(s.substring(i, j))
                }
                else -> {
                    val (w, e) = word(i)
                    j = e
                    var result: V = P(w)
                    if (w.isNotEmpty() && w.all { it.isDigit() }) {
                        val ref = REF.matchAt(s, e)
                        if (ref != null) {
                            val n = w.toIntOrNull()
                            val g = ref.groupValues[1].toIntOrNull()
                            if (n != null && g != null) {
                                result = Ref(n, g)
                                j = ref.range.last + 1
                            }
                        }
                    }
                    v = result
                }
            }
            v.start = i
            v.end = j
            return v
        }
        companion object {
            val REF = Regex("""\s+(\d+)\s+R(?=$|[\s/<>\[\]()%])""")
        }
    }

    private data class EntryX(val type: Int, val a: Int, val b: Int)

    private fun text(o: Obj): String = o.source ?: s
    private fun data(o: Obj): ByteArray = text(o).substring(o.dataStart, o.dataEnd).toByteArray(Charsets.ISO_8859_1)

    private fun resolve(v: V?): V? {
        var x = v
        var n = 0
        while (x is Ref && n++ < 10) x = objects[x.n]?.value
        return x
    }

    private fun ByteArrayOutputStream.str(t: String) = write(t.toByteArray(Charsets.ISO_8859_1))

    fun rewrite(step: JmpFileShrink.Step): ByteArray? {
        val masks = HashSet<Int>()
        for (o in objects.values) {
            val d = o.value as? Dict ?: continue
            (d["SMask"] as? Ref)?.let { masks += it.n }
            (d["Mask"] as? Ref)?.let { masks += it.n }
        }
        var changed = false
        val out = ByteArrayOutputStream()
        val newline = s.indexOf('\n')
        val version = if (newline in 1..16) s.substring(0, newline).trim() else s.take(8)
        out.str((if (version.startsWith("%PDF-")) version else "%PDF-1.5") + "\n%\u00e2\u00e3\u00cf\u00d3\n")
        val offsets = java.util.TreeMap<Int, Pair<Int, Int>>()

        for (n in objects.keys.sorted()) {
            val o = objects.getValue(n)
            val d = o.value as? Dict
            val type = d?.name("Type")
            if (type == "/XRef" || type == "/ObjStm" || d?.entries?.containsKey("Linearized") == true) continue
            offsets[n] = out.size() to o.g
            out.str(n.toString() + " " + o.g + " obj\n")
            val image = if (d != null && o.dataStart >= 0 && n !in masks && d.name("Subtype") == "/Image")
                runCatching { shrinkImage(o, d, step) }.getOrNull() else null
            if (image != null && d != null) {
                changed = true
                out.str(replaceImageDict(text(o), d, image))
                out.str("\nstream\n")
                out.write(image.bytes)
                out.str("\nendstream\n")
            } else {
                out.str(text(o).substring(o.bodyStart, o.bodyEnd))
                out.str("\n")
            }
            out.str("endobj\n")
            if (out.size() > s.length + 1024 * 1024) return null
        }
        if (!changed) return null
        val size = offsets.lastKey() + 1
        val xref = out.size()
        out.str("xref\n0 " + size + "\n")
        for (i in 0 until size) {
            val e = offsets[i]
            if (e == null) out.str("0000000000 65535 f \n")
            else out.str(String.format(java.util.Locale.US, "%010d %05d n \n", e.first, e.second))
        }
        out.str("trailer\n<< /Size " + size)
        for (key in listOf("Root", "Info", "ID")) {
            val v = trailer[key] ?: continue
            out.str(" /" + key + " " + s.substring(v.start, v.end))
        }
        out.str(" >>\nstartxref\n" + xref + "\n%%EOF\n")
        return out.toByteArray()
    }

    private fun replaceImageDict(t: String, d: Dict, image: JmpFileShrink.Encoded): String {
        val remove = setOf("Width", "Height", "BitsPerComponent", "ColorSpace", "Filter", "DecodeParms", "DP", "Length")
        val b = StringBuilder("<<")
        for ((k, e) in d.entries) {
            if (k in remove) continue
            b.append(' ').append(t, e.keyStart, e.value.end)
        }
        b.append(" /Width ").append(image.width)
            .append(" /Height ").append(image.height)
            .append(" /BitsPerComponent 8 /ColorSpace /DeviceRGB /Filter /DCTDecode /Length ")
            .append(image.bytes.size).append(" >>")
        return b.toString()
    }

    private fun filterName(d: Dict): String? {
        val f = resolve(d["Filter"]) ?: return if (d["Filter"] == null) "" else null
        if (f is P) return f.text
        if (f is Arr) {
            if (f.items.isEmpty()) return ""
            if (f.items.size == 1) return (resolve(f.items[0]) as? P)?.text
        }
        return null
    }

    private fun components(color: V?): Int? {
        val c = resolve(color) ?: return null
        return when (c) {
            is P -> when (c.text) { "/DeviceRGB" -> 3; "/DeviceGray" -> 1; else -> null }
            is Arr -> when ((c.items.firstOrNull() as? P)?.text) {
                "/ICCBased" -> (resolve(c.items.getOrNull(1)) as? Dict)?.num("N")?.takeIf { it == 1 || it == 3 }
                else -> null
            }
            else -> null
        }
    }

    private fun shrinkImage(o: Obj, d: Dict, step: JmpFileShrink.Step): JmpFileShrink.Encoded? {
        if (d.num("BitsPerComponent") != 8 || d["Decode"] != null) return null
        if (d.name("ImageMask") == "true" || resolve(d["Mask"]) is Arr) return null
        val w = d.num("Width") ?: return null
        val h = d.num("Height") ?: return null
        if (w < 200 || h < 200 || w.toLong() * h > 40_000_000L) return null
        val raw = data(o)
        if (raw.size < 20_000) return null
        val comps = components(d["ColorSpace"]) ?: return null
        val params0 = resolve(d["DecodeParms"])
        val params = if (params0 is Arr) params0.items.singleOrNull()?.let { resolve(it) } else params0
        val bitmap: Bitmap = when (filterName(d)) {
            "/DCTDecode" -> {
                if (params0 != null && (params as? Dict)?.entries?.isNotEmpty() != false) return null
                var sample = 1
                while (maxOf(w, h) / (sample * 2) >= step.maxSide) sample *= 2
                while ((w.toLong() / sample) * (h.toLong() / sample) > 16_000_000L) sample *= 2
                BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            }
            "/FlateDecode", "" -> {
                if (w.toLong() * h > 16_000_000L) return null
                val decoded0 = if (filterName(d) == "") raw else JmpFileShrink.inflate(raw)
                val pd = params as? Dict
                if (params0 != null && pd == null) return null
                if (pd != null) {
                    require(pd.num("Colors") == null || pd.num("Colors") == comps)
                    require(pd.num("Columns") == null || pd.num("Columns") == w)
                }
                val decoded = if (pd == null) decoded0 else Predictor.decode(decoded0, pd)
                if (decoded.size < w * h * comps) return null
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val row = IntArray(w)
                for (y in 0 until h) {
                    var i = y * w * comps
                    for (x in 0 until w) {
                        row[x] = if (comps == 1) {
                            val g = decoded[i++].toInt() and 255
                            Color.rgb(g, g, g)
                        } else {
                            val r = decoded[i++].toInt() and 255
                            val g = decoded[i++].toInt() and 255
                            val b = decoded[i++].toInt() and 255
                            Color.rgb(r, g, b)
                        }
                    }
                    bmp.setPixels(row, 0, w, 0, y, w, 1)
                }
                bmp
            }
            else -> return null
        }
        try {
            val encoded = JmpFileShrink.encode(bitmap, step) ?: return null
            if (encoded.bytes.size >= raw.size) return null
            if (!JmpFileShrink.readable(bitmap, encoded.bytes)) return null
            return encoded
        } finally {
            bitmap.recycle()
        }
    }

    private object Predictor {
        fun num(d: Dict, k: String, default: Int): Int = (d[k] as? P)?.text?.toIntOrNull() ?: default
        fun decode(input: ByteArray, p: Dict): ByteArray {
            val predictor = num(p, "Predictor", 1)
            if (predictor == 1) return input
            val colors = num(p, "Colors", 1)
            val bpc = num(p, "BitsPerComponent", 8)
            val columns = num(p, "Columns", 1)
            require(colors in 1..4 && bpc in listOf(1, 2, 4, 8, 16) && columns in 1..100_000)
            val bpp = maxOf(1, (colors * bpc + 7) / 8)
            val rowLen = (colors * bpc * columns + 7) / 8
            if (predictor == 2) {
                require(bpc == 8 && input.size % rowLen == 0)
                val out = input.copyOf()
                var r = 0
                while (r < out.size) {
                    for (i in bpp until rowLen) out[r + i] = (out[r + i] + out[r + i - bpp]).toByte()
                    r += rowLen
                }
                return out
            }
            require(predictor in 10..15 && input.size % (rowLen + 1) == 0)
            val rows = input.size / (rowLen + 1)
            val out = ByteArray(rows * rowLen)
            for (r in 0 until rows) {
                val type = input[r * (rowLen + 1)].toInt() and 255
                for (i in 0 until rowLen) {
                    val x = input[r * (rowLen + 1) + 1 + i].toInt() and 255
                    val left = if (i >= bpp) out[r * rowLen + i - bpp].toInt() and 255 else 0
                    val up = if (r > 0) out[(r - 1) * rowLen + i].toInt() and 255 else 0
                    val ul = if (r > 0 && i >= bpp) out[(r - 1) * rowLen + i - bpp].toInt() and 255 else 0
                    val value = when (type) {
                        0 -> x
                        1 -> x + left
                        2 -> x + up
                        3 -> x + (left + up) / 2
                        4 -> {
                            val q = left + up - ul
                            val a = kotlin.math.abs(q - left)
                            val b = kotlin.math.abs(q - up)
                            val c = kotlin.math.abs(q - ul)
                            x + if (a <= b && a <= c) left else if (b <= c) up else ul
                        }
                        else -> throw IllegalArgumentException("bad predictor")
                    }
                    out[r * rowLen + i] = value.toByte()
                }
            }
            return out
        }
    }

    companion object {
        fun open(bytes: ByteArray): JmpPdfImages? = try {
            Reader(String(bytes, Charsets.ISO_8859_1)).read()
        } catch (_: Exception) {
            null
        }
    }

    private class IndirectPending : RuntimeException()

    private class Reader(val s: String) {
        val p = Parser(s)
        val entries = HashMap<Int, EntryX>()
        val seen = HashSet<Int>()
        var trailer: Dict? = null
        val allTrailers = ArrayList<Dict>()

        fun intAt(i: Int): Pair<Int, Int> {
            val (w, e) = p.word(i)
            return (w.toIntOrNull() ?: throw IllegalArgumentException("bad number")) to e
        }
        fun number(d: Dict, key: String): Int = (d[key] as P).text.toInt()

        fun section(offset: Int) {
            require(offset in s.indices && seen.add(offset) && seen.size <= 50)
            val start = p.skip(offset)
            val t: Dict
            if (s.startsWith("xref", start)) {
                var i = start + 4
                while (true) {
                    i = p.skip(i)
                    if (s.startsWith("trailer", i)) { i += 7; break }
                    val (first, a) = intAt(i)
                    val (count, b) = intAt(a)
                    require(first >= 0 && count >= 0 && first.toLong() + count <= 200_000)
                    i = b
                    for (k in 0 until count) {
                        val (off, c) = intAt(i)
                        val (gen, d) = intAt(c)
                        val (kind, e) = p.word(d)
                        i = e
                        if (!entries.containsKey(first + k)) {
                            entries[first + k] = when (kind) {
                                "n" -> EntryX(1, off, gen)
                                "f" -> EntryX(0, 0, 0)
                                else -> throw IllegalArgumentException("bad xref")
                            }
                        }
                    }
                }
                t = p.parse(i) as Dict
            } else {
                val o = direct(start, emptyMap())
                t = o.value as Dict
                require((t["Type"] as? P)?.text == "/XRef")
                val w = (t["W"] as Arr).items.map { (it as P).text.toInt() }
                require(w.size == 3 && w.all { it in 0..4 })
                val raw = s.substring(o.dataStart, o.dataEnd).toByteArray(Charsets.ISO_8859_1)
                var decoded = when (val filter = t["Filter"]) {
                    null -> raw
                    is P -> {
                        require(filter.text == "/FlateDecode")
                        JmpFileShrink.inflate(raw)
                    }
                    else -> throw IllegalArgumentException("unsupported xref")
                }
                t["DecodeParms"]?.let { decoded = Predictor.decode(decoded, it as Dict) }
                val index = (t["Index"] as? Arr)?.items?.map { (it as P).text.toInt() } ?: listOf(0, number(t, "Size"))
                require(index.size % 2 == 0)
                var pos = 0
                fun read(width: Int, default: Int): Int {
                    if (width == 0) return default
                    var value = 0
                    repeat(width) { value = (value shl 8) or (decoded[pos++].toInt() and 255) }
                    return value
                }
                for (k in index.indices step 2) {
                    val first = index[k]
                    val count = index[k + 1]
                    require(first >= 0 && count >= 0 && first.toLong() + count <= 200_000)
                    for (j in 0 until count) {
                        val type = read(w[0], 1)
                        val a = read(w[1], 0)
                        val b = read(w[2], 0)
                        if (!entries.containsKey(first + j)) entries[first + j] = EntryX(type, a, b)
                    }
                }
            }
            allTrailers += t
            if (trailer == null) trailer = t
            else {
                // Incremental trailers normally repeat these; inherit them if an older section holds them.
                for (key in listOf("Root", "Info", "ID")) {
                    if (trailer!![key] == null) t.entries[key]?.let { trailer!!.entries[key] = it }
                }
            }
            (t["XRefStm"] as? P)?.text?.toInt()?.let { if (it !in seen) section(it) }
            (t["Prev"] as? P)?.text?.toInt()?.let { section(it) }
        }

        fun direct(offset: Int, lengths: Map<Int, Int>): Obj {
            val (n, a) = intAt(offset)
            val (g, b) = intAt(a)
            val (kw, c) = p.word(b)
            require(kw == "obj")
            val valueStart = p.skip(c)
            val v = p.parse(valueStart)
            val after = p.skip(v.end)
            if (s.startsWith("stream", after)) {
                val d = v as Dict
                var ds = after + 6
                if (s.startsWith("\r\n", ds)) ds += 2
                else if (ds < s.length && (s[ds] == '\n' || s[ds] == '\r')) ds++
                else throw IllegalArgumentException("bad stream")
                val len = when (val l = d["Length"]) {
                    is P -> l.text.toInt()
                    is Ref -> lengths[l.n] ?: streamLength(l.n)
                    else -> throw IllegalArgumentException("missing length")
                }
                require(len >= 0 && ds.toLong() + len <= s.length)
                val de = ds + len
                val es = p.skip(de)
                require(s.startsWith("endstream", es))
                val end = p.skip(es + 9)
                require(s.startsWith("endobj", end))
                return Obj(n, g, valueStart, es + 9, v, ds, de)
            }
            require(s.startsWith("endobj", after))
            return Obj(n, g, valueStart, v.end, v)
        }

        fun streamLength(n: Int): Int {
            val e = entries[n] ?: throw IllegalArgumentException("missing length object")
            if (e.type != 1) throw IndirectPending()
            val (_, a) = intAt(e.a)
            val (_, b) = intAt(a)
            val (kw, c) = p.word(b)
            require(kw == "obj")
            return intAt(c).first
        }

        fun read(): JmpPdfImages? {
            require(s.startsWith("%PDF-"))
            val sx = s.lastIndexOf("startxref")
            require(sx >= 0)
            section(intAt(sx + 9).first)
            val t = trailer ?: return null
            if (allTrailers.any { it["Encrypt"] != null }) return null
            if (t["Root"] !is Ref) return null

            val objects = HashMap<Int, Obj>()
            val pending = HashMap<Int, EntryX>()
            for ((n, e) in entries) {
                if (n == 0) continue
                when (e.type) {
                    1 -> try {
                        val o = direct(e.a, emptyMap())
                        require(o.n == n)
                        objects[n] = o
                    } catch (_: IndirectPending) {
                        pending[n] = e
                    }
                    0, 2 -> Unit
                    else -> throw IllegalArgumentException("bad xref type")
                }
            }

            var totalDecoded = 0L
            val compressed = entries.filter { it.value.type == 2 }
            for ((container, group) in compressed.entries.groupBy { it.value.a }) {
                val o = objects[container] ?: throw IllegalArgumentException("missing object stream")
                val d = o.value as Dict
                require((d["Type"] as? P)?.text == "/ObjStm")
                val raw = s.substring(o.dataStart, o.dataEnd).toByteArray(Charsets.ISO_8859_1)
                var bytes = when (val filter = d["Filter"]) {
                    null -> raw
                    is P -> {
                        require(filter.text == "/FlateDecode")
                        JmpFileShrink.inflate(raw)
                    }
                    else -> throw IllegalArgumentException("unsupported object stream")
                }
                d["DecodeParms"]?.let { bytes = Predictor.decode(bytes, it as Dict) }
                totalDecoded += bytes.size
                require(totalDecoded <= 64L * 1024 * 1024)
                val decoded = String(bytes, Charsets.ISO_8859_1)
                val dp = Parser(decoded)
                val count = number(d, "N")
                val first = number(d, "First")
                require(count in 0..200_000 && first in 0..decoded.length)
                val index = ArrayList<Pair<Int, Int>>()
                var i = 0
                repeat(count) {
                    val (num, a) = dp.word(i)
                    val (off, b) = dp.word(a)
                    index += num.toInt() to off.toInt()
                    i = b
                }
                for ((n, e) in group) {
                    require(e.b in index.indices && index[e.b].first == n)
                    val v = dp.parse(first + index[e.b].second)
                    objects[n] = Obj(n, 0, v.start, v.end, v, source = decoded)
                }
            }
            if (pending.isNotEmpty()) {
                val lengths = HashMap<Int, Int>()
                for ((id, o) in objects) (o.value as? P)?.text?.toIntOrNull()?.let { lengths[id] = it }
                for ((n, e) in pending) {
                    val o = direct(e.a, lengths)
                    require(o.n == n)
                    objects[n] = o
                }
            }
            // Changing a digitally signed document would invalidate its signature.
            for (o in objects.values) {
                val d = o.value as? Dict ?: continue
                if (d["ByteRange"] != null || (d["Type"] as? P)?.text == "/Sig") return null
                if ((d["FT"] as? P)?.text == "/Sig" && d["V"] != null) return null
            }
            return JmpPdfImages(s, objects, t)
        }
    }
}
