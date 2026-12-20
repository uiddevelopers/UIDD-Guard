package com.uidd.guard

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min

/** Static analysis of any file: true type, hidden data, metadata, malware indicators, AI on images/video. */
object FileLab {
    data class Result(
        val name: String, val size: Long, val kind: String, val sha256: String,
        val findings: List<ScanResult>, val thumb: Bitmap?, val isImage: Boolean, val localCopy: File?,
    ) {
        val level: Level get() = findings.maxOfOrNull { it.level } ?: Level.SAFE
    }

    private data class Rule(val name: String, val re: Regex, val level: Level, val textOnly: Boolean = false)
    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val RULES = listOf(
        Rule("PowerShell hidden/encoded command", r("""powershell(\.exe)?[^\n]{0,60}\s-(e|enc|encodedcommand|w hidden|windowstyle hidden)\b"""), Level.DANGER),
        Rule("Runs Windows command shell", r("""\bcmd(\.exe)?\s*/c\s"""), Level.REVIEW),
        Rule("Windows script host (wscript/cscript/mshta)", r("""\b(wscript|cscript|mshta)(\.exe)?\b"""), Level.REVIEW),
        Rule("Downloads and runs files (certutil/bitsadmin)", r("""certutil[^\n]{0,40}-(urlcache|decode)|bitsadmin\s+/transfer"""), Level.DANGER),
        Rule("Obfuscated JavaScript (eval of encoded code)", r("""eval\s*\(\s*(atob|unescape|String\.fromCharCode|function\s*\(p,a,c,k,e)"""), Level.DANGER),
        Rule("Windows program hidden as Base64 text", r("""TVqQAAMAAAAEAAAA"""), Level.DANGER),
        Rule("Keylogger functions", r("""GetAsyncKeyState|SetWindowsHookEx"""), Level.REVIEW),
        Rule("Process injection functions", r("""WriteProcessMemory|CreateRemoteThread|NtUnmapViewOfSection"""), Level.REVIEW),
        Rule("Loads hidden code at runtime (Android)", r("""DexClassLoader|InMemoryDexClassLoader|PathClassLoader\("""), Level.REVIEW),
        Rule("Runs root/shell commands (Android)", r("""Runtime\.getRuntime\(\)\.exec|/system/x?bin/su\b|\bsu -c\b"""), Level.REVIEW),
        Rule("Ransomware note text", r("""your (personal )?files (have been|are) encrypted|pay (the )?ransom|decrypt your files"""), Level.DANGER),
        Rule("Tor hidden-service (.onion) address", r("""\b[a-z2-7]{16,56}\.onion\b"""), Level.REVIEW),
        Rule("Office auto-run macro", r("""\b(Auto_?Open|Document_Open|Workbook_Open|AutoExec|Auto_Close)\b"""), Level.DANGER),
        Rule("Macro starts programs (WScript.Shell)", r("""CreateObject\(\s*"(WScript\.Shell|Shell\.Application|MSXML2\.XMLHTTP)"""), Level.DANGER),
        Rule("Invisible iframe (drive-by download)", r("""<iframe[^>]+(width|height)\s*=\s*["']?0\b"""), Level.REVIEW, true),
        Rule("Password input form (check for phishing)", r("""<input[^>]+type\s*=\s*["']?password"""), Level.INFO, true),
        Rule("Steals SMS / accessibility abuse strings", r("""android\.provider\.Telephony\.SMS_RECEIVED|performGlobalAction|AccessibilityService"""), Level.INFO),
        Rule("Crypto wallet address", r("""\b(bc1[a-z0-9]{25,60}|0x[a-fA-F0-9]{40})\b"""), Level.INFO, true),
    )
    private val URL_RE = Regex("""https?://[^\s"'<>\\)\]]{4,200}""")
    private val EXEC_EXT = setOf("exe", "dll", "scr", "bat", "cmd", "vbs", "vbe", "js", "jse", "wsf", "ps1", "hta", "lnk", "jar", "apk", "msi", "com", "pif", "sh", "elf")

    private val EXPECTED = mapOf(
        "PDF document" to setOf("pdf"), "PNG image" to setOf("png"), "JPEG image" to setOf("jpg", "jpeg", "jfif"),
        "GIF image" to setOf("gif"), "WEBP image" to setOf("webp"), "BMP image" to setOf("bmp"), "HEIC image" to setOf("heic", "heif"),
        "Windows program (EXE/DLL)" to setOf("exe", "dll", "scr", "sys", "com", "cpl", "ocx"), "Linux program (ELF)" to setOf("so", "elf", "bin", "o", ""),
        "Android code (DEX)" to setOf("dex"), "Android app (APK)" to setOf("apk", "apks", "xapk"), "Java archive (JAR)" to setOf("jar"),
        "Word document" to setOf("docx", "docm", "dotx", "dotm"), "Excel workbook" to setOf("xlsx", "xlsm", "xltx", "xltm"),
        "PowerPoint" to setOf("pptx", "pptm", "ppsx"), "ZIP archive" to setOf("zip", "xapk", "apks", "cbz", "epub", "odt", "ods", "kmz", "aar"),
        "Old Office / MSI (OLE)" to setOf("doc", "xls", "ppt", "msi", "msg", "pub", "vsd"),
        "MP4 / MOV video" to setOf("mp4", "m4v", "mov", "3gp", "m4a", "heic"), "MKV / WEBM video" to setOf("mkv", "webm"),
        "RAR archive" to setOf("rar"), "7-Zip archive" to setOf("7z"), "GZIP archive" to setOf("gz", "tgz"), "MP3 audio" to setOf("mp3"),
        "WAV / AVI (RIFF)" to setOf("wav", "avi", "webp"),
    )
    private val EXECUTABLE_KINDS = setOf("Windows program (EXE/DLL)", "Linux program (ELF)", "Android code (DEX)", "Android app (APK)", "Java archive (JAR)", "Script")
    private val COMPRESSED_KINDS = setOf("PNG image", "JPEG image", "GIF image", "WEBP image", "HEIC image", "ZIP archive", "Android app (APK)", "Word document",
        "Excel workbook", "PowerPoint", "Java archive (JAR)", "MP4 / MOV video", "MKV / WEBM video", "RAR archive", "7-Zip archive", "GZIP archive", "MP3 audio", "PDF document")

    private fun sniff(h: ByteArray): String {
        fun at(o: Int, vararg b: Int) = h.size >= o + b.size && b.indices.all { (h[o + it].toInt() and 0xFF) == b[it] }
        fun str(o: Int, s: String) = h.size >= o + s.length && String(h, o, s.length, Charsets.ISO_8859_1) == s
        return when {
            str(0, "%PDF") -> "PDF document"
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "PNG image"
            at(0, 0xFF, 0xD8, 0xFF) -> "JPEG image"
            str(0, "GIF8") -> "GIF image"
            str(0, "RIFF") && str(8, "WEBP") -> "WEBP image"
            str(0, "RIFF") -> "WAV / AVI (RIFF)"
            str(0, "BM") && h.size > 14 -> "BMP image"
            str(4, "ftypheic") || str(4, "ftypheix") || str(4, "ftypmif1") -> "HEIC image"
            str(4, "ftyp") -> "MP4 / MOV video"
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> "MKV / WEBM video"
            str(0, "PK\u0003\u0004") || str(0, "PK\u0005\u0006") -> "ZIP archive"
            at(0, 0xD0, 0xCF, 0x11, 0xE0) -> "Old Office / MSI (OLE)"
            str(0, "MZ") -> "Windows program (EXE/DLL)"
            at(0, 0x7F, 0x45, 0x4C, 0x46) -> "Linux program (ELF)"
            str(0, "dex\n") -> "Android code (DEX)"
            str(0, "Rar!") -> "RAR archive"
            at(0, 0x37, 0x7A, 0xBC, 0xAF) -> "7-Zip archive"
            at(0, 0x1F, 0x8B) -> "GZIP archive"
            str(0, "ID3") || at(0, 0xFF, 0xFB) -> "MP3 audio"
            str(0, "#!") -> "Script"
            else -> {
                val t = String(h, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
                when {
                    t.contains("<html") || t.contains("<!doctype") || t.contains("<script") -> "HTML / web page"
                    t.contains("<svg") -> "SVG image"
                    h.all { it.toInt() == 9 || it.toInt() == 10 || it.toInt() == 13 || (it.toInt() and 0xFF) >= 32 } -> "Text"
                    else -> "Unknown binary"
                }
            }
        }
    }

    private fun entropy(f: File, max: Int = 1 shl 20): Double {
        val counts = LongArray(256); var n = 0L
        f.inputStream().use { s -> val buf = ByteArray(65536); while (n < max) { val r = s.read(buf); if (r <= 0) break; for (i in 0 until r) counts[buf[i].toInt() and 0xFF]++; n += r } }
        if (n == 0L) return 0.0
        return -counts.filter { it > 0 }.sumOf { val p = it.toDouble() / n; p * ln(p) / ln(2.0) }
    }

    private fun readLatin1(f: File, max: Long = 16L shl 20): String {
        val len = min(f.length(), max).toInt()
        val b = ByteArray(len); RandomAccessFile(f, "r").use { it.readFully(b) }
        return String(b, Charsets.ISO_8859_1)
    }

    private fun scanText(text: String, where: String, isText: Boolean, out: MutableList<ScanResult>) {
        for (rule in RULES) {
            if (rule.textOnly && !isText) continue
            val m = rule.re.find(text) ?: continue
            out += ScanResult(rule.name, rule.level, "Found in $where: \"${m.value.take(80).replace('\n', ' ')}\"")
        }
    }

    private fun links(text: String, out: MutableList<ScanResult>, where: String) {
        val urls = URL_RE.findAll(text).map { it.value.trimEnd('.', ',', ';') }
            .filter { !it.contains("schemas.openxmlformats") && !it.contains("schemas.microsoft") && !it.contains("www.w3.org") && !it.contains("ns.adobe.com") && !it.contains("purl.org") }
            .distinct().take(30).toList()
        if (urls.isEmpty()) return
        val risky = urls.mapNotNull { u -> ScreenIntel.linkRisk(u)?.let { "$u  ⚠ $it" } }
        out += ScanResult("Links found in $where (${urls.size})", if (risky.isNotEmpty()) Level.REVIEW else Level.INFO,
            (risky + urls.filter { u -> risky.none { it.startsWith(u) } }).joinToString("\n"))
    }

    fun analyze(ctx: Context, uri: Uri, progress: (String) -> Unit): Result {
        val cr = ctx.contentResolver
        var name = "file"; var size = -1L
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) { name = it.getString(0) ?: name; if (!it.isNull(1)) size = it.getLong(1) }
        }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val out = ArrayList<ScanResult>()
        HashDb.load(ctx); Stalkerware.load(ctx)

        progress("Reading file…")
        val big = size > 400L * 1024 * 1024
        val local: File? = if (big) null else File(ctx.cacheDir, "lab_input.$ext").also { f -> cr.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }
        if (local != null) size = local.length()
        val sha = if (local != null) local.inputStream().use { sha256(it) } else cr.openInputStream(uri)!!.use { sha256(it) }
        val head = ByteArray(64).let { b -> val n = (if (local != null) local.inputStream() else cr.openInputStream(uri)!!).use { it.read(b) }; b.copyOf(maxOf(n, 0)) }
        var kind = sniff(head)
        var thumb: Bitmap? = null
        var isImage = false

        // Known-malware hash
        HashDb.lookup(sha)?.let { out += ScanResult("MATCHES KNOWN MALWARE", Level.DANGER, "SHA-256 is on the malware list: $it", sha256 = sha) }

        // Refine ZIP family
        var zip: ZipFile? = null
        if (kind == "ZIP archive" && local != null) {
            zip = try { ZipFile(local) } catch (_: Exception) { null }
            zip?.let { z ->
                val names = z.entries().toList().map { it.name }
                kind = when {
                    "AndroidManifest.xml" in names && names.any { it.endsWith(".dex") } -> "Android app (APK)"
                    names.any { it.startsWith("word/") } -> "Word document"
                    names.any { it.startsWith("xl/") } -> "Excel workbook"
                    names.any { it.startsWith("ppt/") } -> "PowerPoint"
                    "META-INF/MANIFEST.MF" in names && names.any { it.endsWith(".class") } -> "Java archive (JAR)"
                    else -> "ZIP archive"
                }
            }
        }

        // True type vs extension
        val expected = EXPECTED[kind]
        if (expected != null && ext.isNotEmpty() && ext !in expected) {
            out += ScanResult("Fake file extension", if (kind in EXECUTABLE_KINDS) Level.DANGER else Level.REVIEW,
                "Named .$ext but it is really a $kind. Malware often disguises itself this way.")
        }
        val parts = name.lowercase(Locale.ROOT).split('.')
        if (parts.size >= 3 && parts.last() in EXEC_EXT && parts[parts.size - 2] in setOf("jpg", "jpeg", "png", "pdf", "doc", "docx", "mp4", "mp3", "txt", "xls", "xlsx"))
            out += ScanResult("Double extension", Level.DANGER, "\"$name\" pretends to be .${parts[parts.size - 2]} but runs as .${parts.last()}")

        if (local != null && kind !in COMPRESSED_KINDS && kind != "Text" && kind != "HTML / web page") {
            val e = entropy(local)
            if (e > 7.4) out += ScanResult("Looks encrypted or packed", Level.REVIEW, "Entropy %.2f / 8. Packed or encrypted content can hide malware (or it is just compressed data).".format(e))
        }

        try {
            when {
                kind.endsWith("image") && kind != "SVG image" && local != null -> { isImage = true; thumb = image(ctx, local, kind, out, progress) }
                kind == "PDF document" && local != null -> thumb = pdf(ctx, local, out, progress)
                kind == "Android app (APK)" && local != null -> apk(ctx, local, zip!!, out, progress)
                kind in setOf("Word document", "Excel workbook", "PowerPoint") -> office(zip!!, out, progress)
                kind == "ZIP archive" || kind == "Java archive (JAR)" -> archive(zip, out)
                kind == "Old Office / MSI (OLE)" && local != null -> ole(local, out)
                kind == "MP4 / MOV video" || kind == "MKV / WEBM video" || kind == "WAV / AVI (RIFF)" || kind == "MP3 audio" -> thumb = media(ctx, uri, out, progress)
                kind in EXECUTABLE_KINDS -> out += ScanResult("Executable program", if (kind == "Script") Level.REVIEW else Level.REVIEW,
                    "This is a $kind. Only run it if you trust where it came from.${if (kind.startsWith("Windows")) " It cannot run on Android but can infect a PC." else ""}")
            }
        } catch (e: Throwable) {
            out += ScanResult("Part of the analysis failed", Level.INFO, e.message ?: e.toString())
        }
        try { zip?.close() } catch (_: Exception) {}

        // Raw indicator scan for everything else
        if (local != null && kind !in setOf("Word document", "Excel workbook", "PowerPoint", "Android app (APK)", "PDF document")) {
            progress("Scanning for malware patterns…")
            val txt = readLatin1(local)
            val isText = kind == "Text" || kind == "HTML / web page" || kind == "Script" || kind == "SVG image"
            scanText(txt, "file content", isText, out)
            if (isText || kind == "Unknown binary" || kind in EXECUTABLE_KINDS) links(txt, out, "file")
            if (isText) {
                val words = Regex("""\S+""").findAll(txt).count()
                out += ScanResult("Text content", Level.INFO, "$words words. Preview: ${txt.take(300).replace(Regex("\\s+"), " ")}")
            }
        }

        val danger = out.count { it.level == Level.DANGER }; val review = out.count { it.level == Level.REVIEW }
        val verdict = when { danger > 0 -> Level.DANGER; review > 0 -> Level.REVIEW; else -> Level.SAFE }
        val vText = when (verdict) { Level.DANGER -> "DANGEROUS"; Level.REVIEW -> "SUSPICIOUS: review the warnings"; else -> "No threats found" }
        val info = ScanResult("Verdict: $vText", verdict,
            "Name: $name\nType: $kind\nSize: ${"%,d".format(size)} bytes\nSHA-256: $sha\n$danger dangerous, $review to review. Tap for VirusTotal check.", sha256 = sha)
        val sorted = listOf(info) + out.sortedByDescending { it.level.ordinal }
        return Result(name, size, kind, sha, sorted, thumb, isImage, local)
    }

    // ---------- images: metadata, hidden appended data, embedded files, LSB steganography ----------
    private fun image(ctx: Context, f: File, kind: String, out: MutableList<ScanResult>, progress: (String) -> Unit): Bitmap? {
        progress("Reading photo metadata…")
        try {
            val ex = ExifInterface(f)
            val meta = ArrayList<String>()
            fun tag(t: String, label: String) { ex.getAttribute(t)?.takeIf { it.isNotBlank() }?.let { meta += "$label: $it" } }
            tag(ExifInterface.TAG_MAKE, "Camera make"); tag(ExifInterface.TAG_MODEL, "Camera model")
            tag(ExifInterface.TAG_DATETIME_ORIGINAL, "Taken"); tag(ExifInterface.TAG_SOFTWARE, "Software")
            tag(ExifInterface.TAG_ARTIST, "Artist"); tag(ExifInterface.TAG_USER_COMMENT, "Comment"); tag(ExifInterface.TAG_IMAGE_DESCRIPTION, "Description")
            tag(ExifInterface.TAG_COPYRIGHT, "Copyright"); tag(ExifInterface.TAG_LENS_MODEL, "Lens")
            if (meta.isNotEmpty()) out += ScanResult("Photo metadata (EXIF)", Level.INFO, meta.joinToString("\n"))
            ex.latLong?.let { ll ->
                out += ScanResult("GPS location is stored in this photo", Level.REVIEW,
                    "Lat %.5f, Lon %.5f. Anyone you send this file to can see where it was taken.\nhttps://maps.google.com/?q=%.5f,%.5f\nUse 'Remove hidden data' before sharing.".format(ll[0], ll[1], ll[0], ll[1]))
            }
            ex.getAttribute(ExifInterface.TAG_SOFTWARE)?.let { sw ->
                if (listOf("photoshop", "gimp", "snapseed", "lightroom", "picsart", "canva").any { sw.lowercase(Locale.ROOT).contains(it) })
                    out += ScanResult("Edited image", Level.INFO, "Saved by editing software: $sw")
            }
        } catch (_: Exception) {}

        progress("Looking for hidden data…")
        val bytes = f.readBytes()
        val endIdx = when (kind) {
            "JPEG image" -> { var i = bytes.size - 2; var found = -1; while (i > 2) { if (bytes[i] == 0xFF.toByte() && bytes[i + 1] == 0xD9.toByte()) { found = i + 2; break }; i-- }; found }
            "PNG image" -> { val s = String(bytes, Charsets.ISO_8859_1); val i = s.lastIndexOf("IEND"); if (i > 0) i + 8 else -1 }
            "GIF image" -> { var i = bytes.size - 1; while (i > 0 && bytes[i] != 0x3B.toByte()) i--; if (i > 0) i + 1 else -1 }
            else -> -1
        }
        if (endIdx > 0 && bytes.size - endIdx > 512) {
            val tail = bytes.copyOfRange(endIdx, bytes.size)
            val tk = sniff(tail.copyOf(min(64, tail.size)))
            val dangerous = tk in EXECUTABLE_KINDS || tk == "ZIP archive" || tk == "RAR archive" || tk == "7-Zip archive"
            out += ScanResult("Hidden data after the end of the image", if (dangerous) Level.DANGER else Level.REVIEW,
                "${"%,d".format(bytes.size - endIdx)} extra bytes are attached after the picture ends (looks like: $tk). This is a common way to hide files or messages inside images.")
        }
        val s = String(bytes, Charsets.ISO_8859_1)
        val pk = s.indexOf("PK\u0003\u0004", 16)
        if (pk > 0 && (endIdx < 0 || pk < endIdx)) out += ScanResult("A ZIP file is embedded inside the image", Level.DANGER, "Found at byte $pk.")
        if (s.indexOf("This program cannot be run in DOS mode") > 0) out += ScanResult("A Windows program is embedded inside the image", Level.DANGER, "Image contains an EXE header.")
        if (Regex("""<script|<\?php|eval\(""", RegexOption.IGNORE_CASE).containsMatchIn(s)) out += ScanResult("Script code inside the image", Level.DANGER, "Image bytes contain web/PHP script code (image-based web shell?).")

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, opts)
        val sample = maxOf(1, maxOf(opts.outWidth, opts.outHeight) / 2048)
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null

        // LSB steganography check, only meaningful for lossless formats at full resolution
        if ((kind == "PNG image" || kind == "BMP image") && sample == 1) {
            val n = bmp.width * bmp.height
            val px = IntArray(n); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val hist = Array(3) { IntArray(256) }
            val step = maxOf(1, n / 1_000_000)
            for (i in 0 until n step step) { val p = px[i]; hist[0][(p shr 16) and 255]++; hist[1][(p shr 8) and 255]++; hist[2][p and 255]++ }
            var sum = 0.0; var cnt = 0
            for (c in 0..2) for (k in 0 until 128) { val a = hist[c][2 * k]; val b = hist[c][2 * k + 1]; if (a + b > 50) { sum += abs(a - b).toDouble() / (a + b); cnt++ } }
            val ratio = if (cnt > 0) sum / cnt else 1.0
            if (cnt > 60 && ratio < 0.035) out += ScanResult("Possible hidden message in pixels (LSB steganography)", Level.REVIEW,
                "Pixel colour pairs are unusually balanced (score %.3f; natural photos are usually above 0.08). Tools like steghide/zsteg hide data this way. This is a statistical hint, not proof.".format(ratio))
            else out += ScanResult("Steganography check", Level.SAFE, "No sign of data hidden in pixel bits (score %.3f).".format(ratio))
        }
        return bmp
    }

    // ---------- PDF ----------
    private fun pdf(ctx: Context, f: File, out: MutableList<ScanResult>, progress: (String) -> Unit): Bitmap? {
        progress("Inspecting PDF structure…")
        val s = readLatin1(f, 30L shl 20)
        fun count(k: String) = Regex(Regex.escape(k) + "(?![A-Za-z])").findAll(s).count()
        val js = count("/JavaScript") + count("/JS"); val open = count("/OpenAction") + count("/AA"); val launch = count("/Launch")
        val emb = count("/EmbeddedFile"); val forms = count("/AcroForm") + count("/XFA"); val enc = count("/Encrypt"); val rich = count("/RichMedia")
        if (js > 0) out += ScanResult("PDF contains JavaScript", if (open > 0) Level.DANGER else Level.REVIEW, "$js JavaScript object(s)${if (open > 0) ", set to run automatically when opened" else ""}. Normal PDFs rarely need this.")
        else if (open > 0) out += ScanResult("PDF runs an action when opened", Level.INFO, "$open auto-action(s), often harmless (e.g. open at page 1).")
        if (launch > 0) out += ScanResult("PDF can launch programs", Level.DANGER, "/Launch action found $launch time(s).")
        if (emb > 0) out += ScanResult("Files are embedded inside the PDF", Level.REVIEW, "$emb embedded file(s). Check what they are before opening.")
        if (rich > 0) out += ScanResult("PDF contains Flash/rich media", Level.REVIEW, "Old exploit vector.")
        if (forms > 0) out += ScanResult("PDF has fillable forms", Level.INFO, "Forms can collect data; check where they submit.")
        if (enc > 0) out += ScanResult("PDF is encrypted / password-protected", Level.INFO, "Encrypted PDFs can hide content from scanners.")
        val meta = listOf("Author", "Creator", "Producer", "Title", "CreationDate", "ModDate").mapNotNull { k ->
            Regex("/$k\\s*\\(([^)]{1,120})\\)").find(s)?.let { "$k: ${it.groupValues[1]}" } }
        if (meta.isNotEmpty()) out += ScanResult("Document metadata", Level.INFO, meta.joinToString("\n"))
        Regex("""/URI\s*\(([^)]{4,300})\)""").findAll(s).map { it.groupValues[1] }.toList().let { if (it.isNotEmpty()) links(it.joinToString(" "), out, "PDF links") }
        scanText(s, "PDF", false, out)

        progress("Reading PDF pages…")
        var thumb: Bitmap? = null
        try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { pr ->
                    val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    val text = StringBuilder()
                    for (i in 0 until min(pr.pageCount, 4)) {
                        pr.openPage(i).use { pg ->
                            val w = 1400; val h = (w.toFloat() * pg.height / pg.width).toInt()
                            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE)
                            pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            if (i == 0) thumb = b
                            try { text.append(Tasks.await(ocr.process(InputImage.fromBitmap(b, 0))).text).append('\n') } catch (_: Exception) {}
                        }
                    }
                    ocr.close()
                    val t = text.toString()
                    out += ScanResult("Document content (${pr.pageCount} pages)", Level.INFO,
                        "${Regex("""\S+""").findAll(t).count()} words read from the first ${min(pr.pageCount, 4)} page(s).\nPreview: ${t.take(400).replace(Regex("\\s+"), " ")}")
                    val intel = ScreenIntel.analyse(t.lines()).filter { it.first.contains("Emails") || it.first.contains("URLs") || it.first.contains("Prices") }
                    intel.forEach { (h, l) -> out += ScanResult(h.drop(2).trim(), if (l.any { it.contains("⚠") }) Level.REVIEW else Level.INFO, l.joinToString("\n")) }
                }
            }
        } catch (e: Exception) { out += ScanResult("Could not render pages", Level.INFO, e.message ?: "Encrypted or damaged PDF") }
        return thumb
    }

    // ---------- Office (docx/xlsx/pptx) ----------
    private fun office(z: ZipFile, out: MutableList<ScanResult>, progress: (String) -> Unit) {
        progress("Inspecting Office document…")
        val names = z.entries().toList().map { it.name }
        if (names.any { it.endsWith("vbaProject.bin") }) {
            out += ScanResult("Contains VBA macros", Level.REVIEW, "Macros are small programs inside the document. Never click 'Enable content' unless you trust the sender.")
            z.getEntry(names.first { it.endsWith("vbaProject.bin") })?.let { e -> scanText(String(z.getInputStream(e).use { it.readBytes() }, Charsets.ISO_8859_1), "macro code", false, out) }
        }
        names.filter { it.contains("embeddings/") || it.contains("oleObject") }.let { if (it.isNotEmpty()) out += ScanResult("Embedded objects", Level.REVIEW, it.take(10).joinToString("\n")) }
        for (n in names.filter { it.endsWith(".rels") }) {
            val x = z.getInputStream(z.getEntry(n)).use { String(it.readBytes()) }
            Regex("""<Relationship[^>]*Type="[^"]*/(\w+)"[^>]*Target="(https?://[^"]+)"[^>]*TargetMode="External"""").findAll(x).forEach { m ->
                val t = m.groupValues[1]; val url = m.groupValues[2]
                if (t.equals("hyperlink", true)) return@forEach
                out += ScanResult(if (t.contains("Template", true)) "Remote template injection" else "Loads remote content ($t)",
                    if (t.contains("Template", true) || t.contains("oleObject", true)) Level.DANGER else Level.REVIEW, "Downloads from: $url when opened.")
            }
        }
        z.getEntry("docProps/core.xml")?.let { e ->
            val x = z.getInputStream(e).use { String(it.readBytes()) }
            val meta = listOf("creator" to "Author", "lastModifiedBy" to "Last edited by", "created" to "Created", "modified" to "Modified", "title" to "Title", "company" to "Company")
                .mapNotNull { (tag, label) -> Regex("<[^>]*:?$tag[^>]*>([^<]{1,120})<").find(x)?.let { "$label: ${it.groupValues[1]}" } }
            if (meta.isNotEmpty()) out += ScanResult("Document metadata (hidden author info)", Level.INFO, meta.joinToString("\n"))
        }
        val textParts = names.filter { it == "word/document.xml" || it == "xl/sharedStrings.xml" || (it.startsWith("ppt/slides/slide") && it.endsWith(".xml")) }
        val sb = StringBuilder()
        for (n in textParts.take(60)) sb.append(z.getInputStream(z.getEntry(n)).use { String(it.readBytes()) }.replace(Regex("<[^>]+>"), " ")).append(' ')
        val t = sb.toString().replace(Regex("\\s+"), " ").trim()
        if (t.isNotEmpty()) {
            out += ScanResult("Document content", Level.INFO, "${t.split(' ').size} words.\nPreview: ${t.take(400)}")
            scanText(t, "document text", true, out); links(t, out, "document")
        }
    }

    // ---------- generic archives ----------
    private fun archive(z: ZipFile?, out: MutableList<ScanResult>) {
        if (z == null) { out += ScanResult("Archive could not be opened", Level.INFO, "Damaged or encrypted archive."); return }
        val entries = z.entries().toList()
        val total = entries.sumOf { maxOf(it.size, 0L) }; val comp = entries.sumOf { maxOf(it.compressedSize, 0L) }
        out += ScanResult("Archive contents (${entries.size} files)", Level.INFO, entries.take(25).joinToString("\n") { "${it.name}  (${it.size / 1024} KB)" })
        val exec = entries.filter { it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in EXEC_EXT }
        if (exec.isNotEmpty()) out += ScanResult("Archive contains programs/scripts", Level.DANGER, exec.take(15).joinToString("\n") { it.name })
        if (comp > 0 && total / comp > 100 && total > (1L shl 30)) out += ScanResult("Possible zip bomb", Level.DANGER, "Expands to ${total shr 20} MB from ${comp shr 10} KB.")
        entries.filter { it.name.contains("../") }.let { if (it.isNotEmpty()) out += ScanResult("Path traversal entries (Zip Slip)", Level.DANGER, it.take(5).joinToString("\n") { e -> e.name }) }
    }

    private fun ole(f: File, out: MutableList<ScanResult>) {
        val s = readLatin1(f)
        if (s.contains("_VBA_PROJECT") || s.contains("VBA") && s.contains("Attribute VB_")) out += ScanResult("Old Office file with macros", Level.REVIEW, "Contains a VBA macro project.")
    }

    // ---------- APK ----------
    private fun apk(ctx: Context, f: File, z: ZipFile, out: MutableList<ScanResult>, progress: (String) -> Unit) {
        progress("Inspecting Android app…")
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_PERMISSIONS or (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
        val pi = pm.getPackageArchiveInfo(f.path, flags)
        if (pi == null) { out += ScanResult("Could not read the APK", Level.REVIEW, "Damaged, split or protected APK."); return }
        pi.applicationInfo?.let { it.sourceDir = f.path; it.publicSourceDir = f.path }
        val label = try { pi.applicationInfo?.let { pm.getApplicationLabel(it).toString() } } catch (_: Exception) { null } ?: pi.packageName
        val certs = AppScanner.certSha1s(pi)
        out += ScanResult("App: $label", Level.INFO, "Package: ${pi.packageName}\nVersion: ${pi.versionName}\nTarget Android API: ${pi.applicationInfo?.targetSdkVersion}\nSigner SHA-1: ${certs.firstOrNull() ?: "unknown"}")
        Stalkerware.byPackage(pi.packageName)?.let { out += ScanResult("KNOWN SPYWARE / STALKERWARE: $it", Level.DANGER, "Package ${pi.packageName} is on the public stalkerware list. Do not install.") }
        certs.firstNotNullOfOrNull { Stalkerware.byCert(it) }?.let { out += ScanResult("Signed by a known spyware developer: $it", Level.DANGER, "Signing certificate matches the stalkerware list.") }
        val perms = pi.requestedPermissions?.toSet() ?: emptySet()
        val (score, reasons) = AppScanner.permissionRisk(perms)
        out += ScanResult("Permissions risk score: $score", when { score >= 6 -> Level.DANGER; score >= 3 -> Level.REVIEW; else -> Level.INFO },
            (reasons.ifEmpty { listOf("No high-risk permission combinations") } + listOf("", "${perms.size} permissions requested.")).joinToString("\n• ", prefix = "• "))
        progress("Scanning app code…")
        var scanned = 0L
        for (e in z.entries().toList().filter { it.name.endsWith(".dex") }) {
            if (scanned > (60L shl 20)) break
            val s = String(z.getInputStream(e).use { it.readBytes() }, Charsets.ISO_8859_1); scanned += s.length
            scanText(s, e.name, false, out)
            if (scanned < (20L shl 20)) links(s, out, e.name)
        }
        val natives = z.entries().toList().filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }.map { it.name.substringAfterLast('/') }.distinct()
        if (natives.isNotEmpty()) out += ScanResult("Native code libraries", Level.INFO, natives.take(15).joinToString(", "))
        z.entries().toList().filter { it.name.startsWith("assets/") && (it.name.endsWith(".dex") || it.name.endsWith(".apk") || it.name.endsWith(".jar")) }.let {
            if (it.isNotEmpty()) out += ScanResult("Hidden code inside app assets", Level.REVIEW, "Extra code files that load later (common in droppers):\n" + it.take(8).joinToString("\n") { e -> e.name })
        }
    }

    // ---------- video / audio ----------
    private fun media(ctx: Context, uri: Uri, out: MutableList<ScanResult>, progress: (String) -> Unit): Bitmap? {
        progress("Reading video info…")
        val mr = MediaMetadataRetriever()
        try {
            mr.setDataSource(ctx, uri)
            fun g(k: Int) = mr.extractMetadata(k)
            val dur = g(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val info = listOfNotNull(
                "Duration: %d:%02d".format(dur / 60000, (dur / 1000) % 60),
                g(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.let { "Resolution: ${it}×${g(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}" },
                g(MediaMetadataRetriever.METADATA_KEY_DATE)?.let { "Recorded: $it" },
                g(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { "Format: $it" },
                g(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.let { "Bitrate: ${(it.toLongOrNull() ?: 0) / 1000} kbps" },
                g(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { "Artist: $it" }, g(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { "Title: $it" },
            )
            out += ScanResult("Media information", Level.INFO, info.joinToString("\n"))
            g(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { out += ScanResult("GPS location stored in video", Level.REVIEW, "Location: $it (anyone with the file can see where it was recorded).") }
            if (g(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes" || dur <= 0) return null

            val det = Detector.get(ctx)
            val frames = 8
            val timeline = ArrayList<String>(); val totals = HashMap<String, Int>(); val alerts = LinkedHashSet<String>()
            var thumb: Bitmap? = null
            for (i in 0 until frames) {
                progress("AI scanning video frame ${i + 1}/$frames…")
                val t = dur * (2 * i + 1) / (2 * frames)
                val fr = mr.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.maxSide(960) ?: continue
                if (thumb == null) thumb = fr
                val custom = !CustomObjects.isEmpty(ctx)
                val d = det.detect(fr, 0.3f, maxDet = 20).filter { Classes.ok(it.label, it.score, 0.32f) }.mapIndexed { j, x ->
                    if (custom && j < 6) CustomObjects.matchCrop(ctx, fr, x.rect)?.let { m -> Det("★ ${m.name}", m.score, x.rect) } ?: x else x
                }
                d.map { it.label }.distinct().forEach { totals[it] = (totals[it] ?: 0) + 1 }
                d.filter { it.label in Classes.WEAPONS }.forEach { alerts += "${it.label} at %d:%02d".format(t / 60000, (t / 1000) % 60) }
                timeline += "%d:%02d — %s".format(t / 60000, (t / 1000) % 60, d.map { it.label }.distinct().joinToString(", ").ifEmpty { "nothing detected" })
            }
            if (alerts.isNotEmpty()) out += ScanResult("Suspicious objects in video", Level.DANGER, alerts.joinToString("\n"))
            out += ScanResult("Objects across the video", Level.INFO, totals.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} (${it.value}/$frames frames)" }.ifEmpty { "None" })
            out += ScanResult("Video timeline (AI)", Level.INFO, timeline.joinToString("\n"))
            thumb?.let { b ->
                try {
                    val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    val t = Tasks.await(ocr.process(InputImage.fromBitmap(b, 0))).text; ocr.close()
                    if (t.isNotBlank()) out += ScanResult("Text seen in video", Level.INFO, t.take(300).replace('\n', ' '))
                } catch (_: Exception) {}
            }
            return thumb
        } catch (e: Exception) {
            out += ScanResult("Could not read media", Level.INFO, e.message ?: ""); return null
        } finally { try { mr.release() } catch (_: Exception) {} }
    }

    /** Re-encodes an image without any metadata or appended data. */
    fun cleanImage(ctx: Context, f: File, originalName: String): String? {
        val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var b = BitmapFactory.decodeFile(f.path, o) ?: return null
        val deg = try { ExifInterface(f).rotationDegrees } catch (_: Exception) { 0 }
        b = b.rotated(deg)
        val png = originalName.lowercase(Locale.ROOT).endsWith(".png")
        val name = "clean_" + originalName.substringBeforeLast('.') + if (png) ".png" else ".jpg"
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, if (png) "image/png" else "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/UIDD Guard")
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it) }
        return "Pictures/UIDD Guard/$name"
    }
}
