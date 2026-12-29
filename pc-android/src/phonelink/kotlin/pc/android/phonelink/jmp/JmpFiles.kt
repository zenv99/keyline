package pc.android.phonelink.jmp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** Generic files sent through Phone Link. */
object JmpFiles {
    /** Same cap as incoming media, so a file sent to another KeyLine user can always be downloaded. */
    const val MAX_BYTES = JmpMediaPolicy.MAX_DOWNLOAD_BYTES
    /** sgx-bwmsgsv2 MAX_MEDIA_SIZE: above this the gateway sends a link instead of an MMS attachment. */
    const val MAX_ATTACHED_BYTES = 1_000_000L
    const val OCTET = "application/octet-stream"
    const val SEND_FAILED = "File didn't send. Tap to retry."
    const val EMPTY = "This file is empty."
    const val READ_FAILED = "Couldn't open this file. Try another."
    const val LINK_NOTE = "They get a link to the file."

    private val TYPES: Map<String, String> = mapOf(
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "doc" to "application/msword",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xls" to "application/vnd.ms-excel",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "ppt" to "application/vnd.ms-powerpoint",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "epub" to "application/epub+zip",
        "txt" to "text/plain",
        "csv" to "text/csv",
        "json" to "application/json",
        "xml" to "application/xml",
        "rtf" to "application/rtf",
        "html" to "text/html",
        "htm" to "text/html",
        "vcf" to "text/vcard",
        "ics" to "text/calendar",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "bz2" to "application/x-bzip2",
        "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "svg" to "image/svg+xml",
        "heic" to "image/heic",
        "mp4" to "video/mp4",
        "mov" to "video/quicktime",
        "webm" to "video/webm",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "amr" to "audio/amr",
        "flac" to "audio/flac",
        "apk" to "application/vnd.android.package-archive",
    )

    /** MMS::MIME_TYPES in sgx-bwmsgsv2/lib/mms.rb. Everything else is delivered as a link. */
    private val MMS_TYPES = setOf(
        "application/json", "application/ogg", "application/pdf", "application/rtf", "application/zip",
        "application/x-tar", "application/xml", "application/gzip", "application/x-bzip2", "application/x-gzip",
        "application/smil", "application/javascript",
        "audio/mp4", "audio/mpeg", "audio/ogg", "audio/flac", "audio/webm", "audio/wav", "audio/amr", "audio/3gpp",
        "image/bmp", "image/gif", "image/jpeg", "image/pjpeg", "image/png", "image/svg+xml", "image/tiff",
        "image/webp", "image/x-icon",
        "text/css", "text/csv", "text/calendar", "text/plain", "text/javascript", "text/vcard", "text/vnd.wap.wml", "text/xml",
        "video/avi", "video/mp4", "video/mpeg", "video/ogg", "video/quicktime", "video/webm", "video/x-ms-wmv", "video/x-flv",
    )

    class FileProblem(message: String) : IOException(message)
    data class Info(val name: String, val mime: String)
    data class Prepared(val file: File, val name: String, val mime: String, val size: Long)

    fun normalizeMime(mime: String?): String? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (!Regex("[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*").matches(m)) return null
        if (m == "*/*" || m == OCTET || m == "binary/octet-stream") return null
        return when (m) {
            "application/x-pdf" -> "application/pdf"
            "application/x-zip-compressed", "application/x-zip" -> "application/zip"
            "text/x-vcard", "directory/vcard" -> "text/vcard"
            "image/jpg" -> "image/jpeg"
            "audio/x-wav" -> "audio/wav"
            "audio/x-m4a" -> "audio/mp4"
            "text/x-vcalendar" -> "text/calendar"
            else -> m
        }
    }

    fun extension(name: String?): String {
        val n = name?.substringAfterLast('/')?.substringAfterLast('\\') ?: return ""
        val dot = n.lastIndexOf('.')
        if (dot <= 0 || dot == n.length - 1) return ""
        val e = n.substring(dot + 1)
        return if (Regex("[A-Za-z0-9]{1,12}").matches(e)) e.lowercase(Locale.ROOT) else ""
    }

    private fun mimeForExtension(ext: String): String? {
        if (ext.isEmpty()) return null
        return TYPES[ext] ?: normalizeMime(runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull())
    }

    private fun extensionForMime(mime: String?): String? {
        val m = normalizeMime(mime) ?: return null
        TYPES.entries.firstOrNull { it.value == m }?.let { return it.key }
        return runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(m) }.getOrNull()
            ?.lowercase(Locale.ROOT)?.takeIf { Regex("[a-z0-9]{1,12}").matches(it) }
    }

    private fun starts(b: ByteArray, vararg v: Int): Boolean =
        b.size >= v.size && v.indices.all { (b[it].toInt() and 255) == v[it] }

    private fun sniff(b: ByteArray): String? = when {
        starts(b, 0x25, 0x50, 0x44, 0x46, 0x2d) -> "application/pdf"
        starts(b, 0x50, 0x4b, 3, 4) || starts(b, 0x50, 0x4b, 5, 6) -> "application/zip"
        starts(b, 0x1f, 0x8b) -> "application/gzip"
        starts(b, 0x42, 0x5a, 0x68) -> "application/x-bzip2"
        starts(b, 0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c) -> "application/x-7z-compressed"
        starts(b, 0x52, 0x61, 0x72, 0x21, 0x1a, 7) -> "application/vnd.rar"
        starts(b, 0x7b, 0x5c, 0x72, 0x74, 0x66) -> "application/rtf"
        else -> JmpMediaPolicy.sniffMime(b)
    }

    fun head(f: File): ByteArray = f.inputStream().use { input ->
        val b = ByteArray(64)
        var n = 0
        while (n < b.size) {
            val r = input.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        b.copyOf(n)
    }

    /** Removes path parts and control characters. Limits UTF-8 length while keeping the extension. */
    fun cleanName(name: String?): String {
        val base = (name ?: "").substringAfterLast('/').substringAfterLast('\\')
        val clean = base.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }
            .trim().trim('.').trim()
        return shorten(clean, 120, asciiOnly = false)
    }

    private fun shorten(name: String, max: Int, asciiOnly: Boolean): String {
        fun len(s: String) = if (asciiOnly) s.length else s.toByteArray(Charsets.UTF_8).size
        if (len(name) <= max) return name
        val ext = extension(name)
        val suffix = if (ext.isNotEmpty()) name.substring(name.lastIndexOf('.')) else ""
        var stem = name.dropLast(suffix.length)
        while (stem.isNotEmpty() && len(stem + suffix) > max) {
            val cut = if (stem.length >= 2 && Character.isLowSurrogate(stem.last()) && Character.isHighSurrogate(stem[stem.length - 2])) 2 else 1
            stem = stem.dropLast(cut)
        }
        return stem + suffix
    }

    private fun officeType(file: File?): String? {
        if (file == null) return null
        return runCatching {
            java.util.zip.ZipFile(file).use { z ->
                val mimetype = z.getEntry("mimetype")
                if (mimetype != null && mimetype.size in 1..200) {
                    normalizeMime(z.getInputStream(mimetype).use { String(it.readBytes(), Charsets.US_ASCII) })?.let { return@use it }
                }
                when {
                    z.getEntry("word/document.xml") != null -> TYPES["docx"]
                    z.getEntry("xl/workbook.xml") != null -> TYPES["xlsx"]
                    z.getEntry("ppt/presentation.xml") != null -> TYPES["pptx"]
                    z.getEntry("AndroidManifest.xml") != null -> TYPES["apk"]
                    else -> "application/zip"
                }
            }
        }.getOrNull()
    }

    private fun mp4Type(b: ByteArray): String? {
        if (b.size < 12 || String(b, 4, 4, Charsets.US_ASCII) != "ftyp") return null
        return when (String(b, 8, 4, Charsets.US_ASCII)) {
            "M4A ", "M4B ", "M4P " -> "audio/mp4"
            "qt  " -> "video/quicktime"
            "heic", "heix", "mif1" -> "image/heic"
            "3gp4", "3gp5", "3g2a" -> "video/3gpp"
            else -> "video/mp4"
        }
    }

    private fun detect(file: File): String? {
        val b = head(file)
        val s = mp4Type(b) ?: sniff(b)
        if (s == "application/zip") return officeType(file) ?: s
        if (s != null) return s
        // A short plain-text file with no name or type can still be opened as text.
        if (b.isNotEmpty() && file.length() <= b.size && b.all { (it in 32..126) || it == 9.toByte() || it == 10.toByte() || it == 13.toByte() }) return "text/plain"
        return null
    }

    fun identify(name: String?, providedMime: String?, file: File? = null): Info {
        val clean = cleanName(name).ifBlank { "File" }
        val ext = extension(clean)
        val provided = normalizeMime(providedMime)
        val byExt = mimeForExtension(ext)
        val bytes = file?.let { head(it) } ?: ByteArray(0)
        val detected = file?.let { detect(it) }
        val genericContainer = provided == "application/zip"
        var mime = byExt ?: provided ?: detected ?: OCTET

        // Content wins over a wrong or missing label for signatures that cannot be confused.
        if (detected == "application/pdf") mime = detected
        else if (detected != null && (detected.startsWith("image/") && detected in setOf("image/jpeg", "image/png", "image/gif", "image/webp")) &&
            (mime.startsWith("image/") && mime != "image/svg+xml" || mime == OCTET)) mime = detected
        else if (byExt == null && genericContainer && detected != null) mime = detected
        else if (byExt == null && provided == null && detected != null) mime = detected
        else if (byExt in setOf("application/pdf", "image/jpeg", "image/png", "image/gif") && file != null && detected != byExt) {
            mime = detected ?: OCTET
        }
        // A video sent as a file stays a video even if an older recorded type was broad.
        if (byExt == "video/mp4" && mp4Type(bytes) != null) mime = "video/mp4"

        var finalName = clean
        if (ext.isEmpty()) {
            finalName = clean + "." + (extensionForMime(mime) ?: "bin")
        } else if (mime != byExt && byExt != null && detected == mime && (
                mime == "application/pdf" || mime in setOf("image/jpeg", "image/png", "image/gif", "image/webp")
            )) {
            finalName = clean.substring(0, clean.lastIndexOf('.')) + "." + (extensionForMime(mime) ?: "bin")
        } else if (detected != byExt && byExt in setOf("application/pdf", "image/jpeg", "image/png", "image/gif") && file != null && mime == OCTET) {
            finalName = clean + ".bin"
        }
        return Info(shorten(finalName, 120, asciiOnly = false), mime)
    }

    /** Name sent in the XEP-0363 upload request. The 64-character limit never removes the extension. */
    fun uploadName(media: JmpMedia, file: File): String {
        val info = identify(media.name ?: file.name, media.mime, file)
        val ascii = info.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val ext = extension(ascii)
        if (ext.isEmpty()) return shorten(ascii, 60, true).ifBlank { "file" } + ".bin"
        val stem = ascii.substring(0, ascii.lastIndexOf('.')).trim('_', '.').ifBlank { "file" }
        return shorten(stem + "." + ext, 64, true)
    }

    fun sizeText(bytes: Long): String = when {
        bytes < 1000L -> "$bytes B"
        bytes < 1_000_000L -> String.format(Locale.US, "%.0f KB", (bytes / 1000.0).coerceAtLeast(1.0))
        else -> String.format(Locale.US, if (bytes % 1_000_000L == 0L) "%.0f MB" else "%.1f MB", bytes / 1_000_000.0)
    }

    fun tooLarge(limit: Long = MAX_BYTES): String {
        val label = if (limit == MAX_BYTES) "10 MB" else sizeText(limit)
        return "File is too large. Choose one under $label."
    }

    fun deliveryNote(media: JmpMedia, thread: String): String {
        val mime = normalizeMime(media.mime) ?: OCTET
        val attached = (thread.startsWith("+1") || thread.startsWith("1")) &&
            media.sizeBytes <= MAX_ATTACHED_BYTES && mime in MMS_TYPES
        return if (attached) "They get the file attached." else LINK_NOTE
    }

    fun prepare(context: Context, uri: Uri, destDir: File, maxBytes: Long = MAX_BYTES): Prepared {
        // Only documents granted by the system picker; never read app-private paths through file:// URIs.
        if (uri.scheme != "content") throw FileProblem(READ_FAILED)
        val resolver = context.contentResolver
        var name: String? = null
        var declaredSize = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) declaredSize = c.getLong(si)
                }
            }
        }
        if (declaredSize > maxBytes) throw FileProblem(tooLarge(maxBytes))
        if (name.isNullOrBlank()) name = uri.lastPathSegment
        val provided = runCatching { resolver.getType(uri) }.getOrNull()
        destDir.mkdirs()
        val dir = File(destDir, "file_" + UUID.randomUUID().toString())
        if (!dir.mkdirs()) throw FileProblem(READ_FAILED)
        try {
            val tmp = File(dir, "copy.tmp")
            var total = 0L
            val input = resolver.openInputStream(uri) ?: throw FileProblem(READ_FAILED)
            input.use { inp ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        total += n
                        if (total > maxBytes) throw FileProblem(tooLarge(maxBytes))
                        out.write(buf, 0, n)
                    }
                }
            }
            if (total == 0L) throw FileProblem(EMPTY)
            val info = identify(name, provided, tmp)
            val dest = File(dir, info.name)
            if (!tmp.renameTo(dest)) throw FileProblem(READ_FAILED)
            return Prepared(dest, info.name, info.mime, total)
        } catch (e: Throwable) {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
            throw e
        }
    }

    fun discard(f: File) {
        f.delete()
        f.parentFile?.takeIf { it.name.startsWith("file_") && it.listFiles()?.isEmpty() == true }?.delete()
    }

    fun urlName(url: String?): String {
        if (url.isNullOrBlank()) return "File"
        val path = runCatching { java.net.URI(url).path }.getOrNull()
            ?: url.substringBefore('?').substringBefore('#')
        return cleanName(path.substringAfterLast('/')).ifBlank { "File" }
    }

    fun display(media: JmpMedia): Info {
        val given = cleanName(media.name)
        val fromUrl = urlName(media.url)
        var name = given.ifBlank { fromUrl }
        // Cheogram names incoming files after the original URL; add the detected extension if it is missing.
        if (extension(name).isEmpty()) {
            val ext = extensionForMime(media.mime) ?: extension(fromUrl).ifEmpty { null }
            if (ext != null) name += ".$ext"
        }
        val mime = normalizeMime(media.mime) ?: mimeForExtension(extension(name)) ?: OCTET
        return Info(shorten(name, 120, false), mime)
    }

    /** Resolves a downloaded document or other generic file. */
    fun downloaded(media: JmpMedia, dl: JmpMediaHttp.Downloaded, destDir: File, id: String): JmpMedia {
        val before = display(media)
        val response = normalizeMime(dl.mime)
        val detected = detect(dl.file)
        val sourceMime = when {
            detected == "application/pdf" -> detected
            mimeForExtension(extension(before.name)) != null -> mimeForExtension(extension(before.name))
            response != null -> response
            else -> detected
        }
        // MIME-bearing responses identify carrier attachments whose URL has no extension.
        val info = identify(before.name, sourceMime, dl.file)
        val dir = File(destDir, "file_" + UUID.randomUUID().toString())
        if (!dir.mkdirs()) throw IOException("cannot store file")
        val dest = File(dir, info.name)
        if (!dl.file.renameTo(dest)) {
            dir.delete()
            throw IOException("cannot store file")
        }
        return media.copy(kind = JmpMedia.Kind.FILE, localPath = dest.absolutePath, mime = info.mime, sizeBytes = dl.sizeBytes, name = info.name)
    }
}
