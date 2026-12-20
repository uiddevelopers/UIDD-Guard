package com.uidd.guard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions as MlObjOptions

data class Found(val label: String, val score: Float, val rect: RectF, val source: String, val suspicious: Boolean)
data class ScreenItem(val text: String, val category: String)
data class CodeItem(val type: String, val value: String, val warning: String?)

data class Report(
    val time: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val objects: List<Found>,
    val scene: List<Pair<String, Float>>,
    val textLines: List<String>,
    val screenDevice: String?,
    val screenItems: List<ScreenItem>,
    val screenIntel: List<Pair<String, List<String>>>,
    val codes: List<CodeItem>,
    val alerts: List<String>,
    val privacy: List<String>,
)

object Analyzer {
    private val CATEGORIES = linkedMapOf(
        "Browser" to listOf("chrome", "edge", "firefox", "brave", "opera", "safari", "tor browser"),
        "Security / network tool" to listOf("wireshark", "nmap", "burp", "metasploit", "kali", "packet tracer", "vmware", "virtualbox", "gns3", "putty", "zenmap", "owasp", "hashcat", "aircrack", "vulnscan", "stellar file eraser"),
        "AI tool" to listOf("chatgpt", "claude", "gemini", "copilot", "perplexity", "deepseek"),
        "Developer tool" to listOf("visual studio", "vs code", "docker", "git", "android studio", "intellij", "pycharm", "xampp", "arduino", "kicad", "node", "python", "postman", "unity"),
        "Messaging" to listOf("telegram", "whatsapp", "signal", "viber", "messenger", "discord", "zoom", "teams", "skype"),
        "Design / media" to listOf("photoshop", "illustrator", "figma", "canva", "premiere", "after effects", "acrylic", "vlc", "obs", "capcut", "lightroom"),
        "Office / document" to listOf("word", "excel", "powerpoint", "presentation", ".docx", ".doc", ".pdf", ".pptx", ".xlsx", "chapter", "report", "notepad", "acrobat"),
        "Archive" to listOf("winrar", "7-zip", "7z", ".zip", ".rar", "zip"),
        "System" to listOf("recycle bin", "this pc", "control panel", "file explorer", "settings", "task manager", "driver booster", "backup", "recovery", "easeus", "ashampoo"),
        "Game" to listOf("steam", "epic games", "gta", "grand theft", "zombie", "minecraft", "valorant", "pubg"),
    )
    private val SENSITIVE = listOf("password", "passwd", "otp", "pin code", "cvv", "card number", "bank", "account no", "private key", "secret", "api key", "token", "login", "username")

    fun categorize(text: String): String {
        val t = text.lowercase(Locale.ROOT)
        for ((cat, keys) in CATEGORIES) if (keys.any { t.contains(it) }) return cat
        return "Folder / file / other"
    }

    private suspend fun <T> Task<T>.awaitSafe(): T? = try { await() } catch (_: Exception) { null }

    private fun crop(src: Bitmap, r: RectF, pad: Float = 0.04f): Bitmap {
        val px = r.width() * pad; val py = r.height() * pad
        val rect = Rect(max(0, (r.left - px).toInt()), max(0, (r.top - py).toInt()),
            min(src.width, (r.right + px).toInt()), min(src.height, (r.bottom + py).toInt()))
        return Bitmap.createBitmap(src, rect.left, rect.top, max(1, rect.width()), max(1, rect.height()))
    }

    private suspend fun ocrLines(ocr: TextRecognizer, b: Bitmap): List<String> =
        ocr.process(InputImage.fromBitmap(b, 0)).awaitSafe()?.textBlocks?.flatMap { bl -> bl.lines.map { it.text.trim() } }?.filter { it.length >= 2 } ?: emptyList()

    /** Reads small screen text: whole crop plus 2×2 enlarged tiles. */
    private suspend fun ocrDeep(ocr: TextRecognizer, src: Bitmap): List<String> {
        val out = LinkedHashMap<String, String>()
        fun add(l: List<String>) = l.forEach { out.putIfAbsent(it.lowercase(Locale.ROOT), it) }
        val whole = if (src.width < 2000) Bitmap.createScaledBitmap(src, 2000, (src.height * 2000f / src.width).toInt().coerceAtLeast(1), true) else src.maxSide(2600)
        add(ocrLines(ocr, whole))
        if (src.width >= 500 && src.height >= 300) {
            val tw = (src.width * 0.58f).toInt(); val th = (src.height * 0.58f).toInt()
            for (ty in 0..1) for (tx in 0..1) {
                val x = if (tx == 0) 0 else src.width - tw; val y = if (ty == 0) 0 else src.height - th
                var t = Bitmap.createBitmap(src, x, y, tw, th)
                if (t.width < 1600) t = Bitmap.createScaledBitmap(t, 1600, (t.height * 1600f / t.width).toInt().coerceAtLeast(1), true)
                add(ocrLines(ocr, t))
            }
        }
        return out.values.toList()
    }

    suspend fun analyze(ctx: Context, input: Bitmap, progress: (String) -> Unit): Report {
        val det = Detector.get(ctx)
        val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val base = input.maxSide(3600).let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, false) else it }

        // 0) Find the upright orientation: try 0/90/270 and keep the one with most confident objects + readable text.
        progress("Finding the right orientation…")
        val probe = base.maxSide(1000)
        var bestRot = 0; var bestScore = -1f
        for (r in listOf(0, 90, 270)) {
            val b = probe.rotated(r)
            val ds = det.detect(b, 0.25f, maxDet = 10).take(5).sumOf { it.score.toDouble() }.toFloat()
            val chars = ocrLines(ocr, b).sumOf { it.length }
            val score = ds + min(chars, 2500) / 500f + if (r == 0) 0.15f else 0f
            if (score > bestScore) { bestScore = score; bestRot = r }
        }
        val full = base.rotated(bestRot)
        val img = full.maxSide(1600)
        val k = full.width.toFloat() / img.width
        val inImg = InputImage.fromBitmap(img, 0)
        val found = ArrayList<Found>()

        // 1) Main detector: 601 object types (Open Images V7)
        progress("Detecting objects (601 types)…")
        for (d in det.detect(img, 0.2f, maxDet = 60)) {
            if (!Classes.ok(d.label, d.score, 0.22f)) continue
            found += Found(d.label, d.score, d.rect, "detector", d.label in Classes.WEAPONS)
        }

        // 2) Anything else: generic object finder + 400-label classifier on each crop
        progress("Finding other objects…")
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
        val mlObjs = ObjectDetection.getClient(MlObjOptions.Builder().setDetectorMode(MlObjOptions.SINGLE_IMAGE_MODE).enableMultipleObjects().build())
            .process(inImg).awaitSafe() ?: emptyList()
        for (o in mlObjs) {
            val r = RectF(o.boundingBox)
            if (r.width() < 24 || r.height() < 24) continue
            if (found.any { Detector.iou(it.rect, r) > 0.4f }) continue
            val top = labeler.process(InputImage.fromBitmap(crop(img, r, 0f), 0)).awaitSafe()?.firstOrNull() ?: continue
            val name = top.text.lowercase(Locale.ROOT)
            found += Found(name, top.confidence, r, "classifier", name in Classes.SUSPICIOUS_LABELS)
        }

        // 2b) Your taught objects (Teach AI) override generic names
        if (!CustomObjects.isEmpty(ctx)) {
            progress("Checking your taught objects…")
            for (i in found.indices.take(20)) {
                val m = try { CustomObjects.matchCrop(ctx, img, found[i].rect) } catch (_: Throwable) { null } ?: continue
                found[i] = Found("★ ${m.name}", m.score, found[i].rect, "taught (was ${found[i].label})", false)
            }
        }
        val wholeCustom = if (!CustomObjects.isEmpty(ctx)) try { CustomObjects.match(Embedder.get(ctx).embed(img)) } catch (_: Throwable) { null } else null

        progress("Understanding the scene…")
        val scene = (listOfNotNull(wholeCustom?.let { "★ ${it.name}" to it.score }) +
            (labeler.process(inImg).awaitSafe()?.filter { it.confidence >= 0.7f }?.map { it.text to it.confidence }?.take(12) ?: emptyList()))

        // 3) Text everywhere
        progress("Reading text…")
        val allLines = ocrLines(ocr, full.maxSide(3000)).distinct()

        // 4) Screen: crop the laptop/monitor/TV/phone and read it deeply
        progress("Reading the screen…")
        val screen = found.filter { it.label in Classes.SCREENS }.maxByOrNull { it.rect.width() * it.rect.height() }
        val screenLines = if (screen != null) {
            val fr = RectF(screen.rect.left * k, screen.rect.top * k, screen.rect.right * k, screen.rect.bottom * k)
            ocrDeep(ocr, crop(full, fr, 0.02f))
        } else if (allLines.size >= 8) ocrDeep(ocr, full.maxSide(2400)) else allLines
        val items = screenLines.filter { it.length <= 32 && it.split(" ").size <= 4 }
            .distinctBy { it.lowercase(Locale.ROOT) }.map { ScreenItem(it, categorize(it)) }
        val intel = ScreenIntel.analyse((screenLines + allLines).distinct())

        // 5) QR codes / barcodes
        progress("Scanning codes…")
        val codes = BarcodeScanning.getClient().process(inImg).awaitSafe()?.mapNotNull { b ->
            val v = b.rawValue ?: return@mapNotNull null
            CodeItem(if (b.valueType == Barcode.TYPE_URL) "Link (QR)" else if (b.format == Barcode.FORMAT_QR_CODE) "QR code" else "Barcode", v, ScreenIntel.linkRisk(v))
        } ?: emptyList()

        // 6) Alerts and privacy
        val alerts = ArrayList<String>()
        found.filter { it.suspicious }.map { it.label }.distinct().forEach { alerts += "Suspicious object: ${it.uppercase(Locale.ROOT)}" }
        scene.map { it.first.lowercase(Locale.ROOT) }.filter { it in Classes.SUSPICIOUS_LABELS }.forEach { alerts += "Suspicious scene element: ${it.uppercase(Locale.ROOT)}" }
        codes.filter { it.warning != null }.forEach { alerts += "Risky QR/link: ${it.value.take(60)} (${it.warning})" }
        intel.firstOrNull { it.first.contains("URLs") }?.second?.filter { it.contains("⚠") }?.forEach { alerts += "Risky link on screen: $it" }
        val privacy = (allLines + screenLines).distinct().filter { l -> SENSITIVE.any { l.lowercase(Locale.ROOT).contains(it) } }
            .map { "Sensitive-looking text is visible: \"${it.take(50)}\"" }.take(8)

        labeler.close(); ocr.close()
        return Report(System.currentTimeMillis(), img.width, img.height, bestRot,
            found.sortedByDescending { it.score }, scene, allLines, screen?.label, items, intel, codes, alerts, privacy)
    }

    /** Draws numbered boxes on the (re-oriented) image. */
    fun annotate(src: Bitmap, r: Report): Bitmap {
        val out = src.maxSide(3600).rotated(r.rotation).maxSide(1600).copy(Bitmap.Config.ARGB_8888, true)
        val sx = out.width.toFloat() / r.width
        val c = Canvas(out)
        val stroke = max(3f, out.width / 300f)
        val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = stroke; isAntiAlias = true }
        val fill = Paint()
        val txt = Paint().apply { color = Color.WHITE; textSize = max(22f, out.width / 45f); isAntiAlias = true; isFakeBoldText = true }
        r.objects.forEachIndexed { i, f ->
            val col = when { f.suspicious -> Color.parseColor("#EF4444"); f.source.startsWith("taught") -> Color.parseColor("#FACC15"); f.source == "detector" -> Color.parseColor("#38BDF8"); else -> Color.parseColor("#A78BFA") }
            box.color = col; fill.color = col
            val rr = RectF(f.rect.left * sx, f.rect.top * sx, f.rect.right * sx, f.rect.bottom * sx)
            c.drawRect(rr, box)
            val label = "${i + 1}. ${f.label}"
            val tw = txt.measureText(label)
            val top = max(0f, rr.top - txt.textSize - 8)
            c.drawRect(rr.left, top, rr.left + tw + 12, top + txt.textSize + 8, fill)
            c.drawText(label, rr.left + 6, top + txt.textSize, txt)
        }
        return out
    }
}
