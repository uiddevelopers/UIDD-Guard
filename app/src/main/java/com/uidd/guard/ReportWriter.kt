package com.uidd.guard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

typealias Sections = List<Pair<String, List<String>>>

object ReportWriter {
    private fun pct(f: Float) = "${(f * 100).toInt()}%"
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    fun stamp(t: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))

    fun summary(r: Report): String {
        val counts = r.objects.groupingBy { it.label }.eachCount().entries.sortedByDescending { it.value }
            .joinToString(", ") { if (it.value > 1) "${it.value} × ${it.key}" else it.key }
        val ai = r.screenIntel.firstOrNull { it.first.contains("AI tools") }?.second
        return buildString {
            append(if (r.alerts.isEmpty()) "No suspicious items found. " else "⚠ ${r.alerts.size} alert(s). ")
            append("${r.objects.size} objects detected")
            if (counts.isNotEmpty()) append(": $counts")
            append(". ")
            if (r.screenDevice != null) append("A ${r.screenDevice} screen was read (${r.screenItems.size} items). ")
            if (ai != null) append("AI in use: ${ai.joinToString(", ")}. ")
            if (r.textLines.isNotEmpty()) append("${r.textLines.size} lines of text read. ")
            if (r.codes.isNotEmpty()) append("${r.codes.size} QR/barcode(s). ")
        }.trim()
    }

    fun sections(r: Report): Sections {
        val s = ArrayList<Pair<String, List<String>>>()
        s += "Summary" to listOf(summary(r))
        if (r.alerts.isNotEmpty()) s += "⚠ Alerts" to r.alerts
        if (r.privacy.isNotEmpty()) s += "Privacy warnings" to r.privacy
        s += "Objects (${r.objects.size})" to r.objects.mapIndexed { i, f ->
            "${i + 1}. ${f.label}: ${pct(f.score)}${if (f.source == "classifier") " (classifier)" else if (f.source.startsWith("taught")) " (${f.source})" else ""}${if (f.suspicious) " ⚠" else ""}"
        }.ifEmpty { listOf("None detected") }
        s += "Scene" to listOf(r.scene.joinToString(", ") { "${it.first} ${pct(it.second)}" }.ifEmpty { "No confident scene labels" })
        if (r.screenIntel.isNotEmpty()) s += r.screenIntel
        if (r.screenItems.isNotEmpty()) {
            val title = if (r.screenDevice != null) "Icons / labels on the ${r.screenDevice} screen (${r.screenItems.size})" else "Icons / labels found (${r.screenItems.size})"
            s += title to r.screenItems.groupBy { it.category }.entries.sortedBy { it.key == "Folder / file / other" }
                .map { (cat, list) -> "$cat: " + list.joinToString(", ") { it.text } }
        }
        if (r.codes.isNotEmpty()) s += "QR codes / barcodes" to r.codes.map { "${it.type}: ${it.value}${it.warning?.let { w -> "  ⚠ $w" } ?: ""}" }
        if (r.textLines.isNotEmpty()) s += "All text read (${r.textLines.size} lines)" to listOf(r.textLines.joinToString(" · "))
        return s
    }

    fun toText(title: String, time: Long, s: Sections): String = buildString {
        append("$title\n${stamp(time)}\n\n")
        for ((h, lines) in s) { append("== $h ==\n"); lines.forEach { append(it).append('\n') }; append('\n') }
        append("Generated on-device by UIDD Guard · Developed by UIDD (uiddevelopers.com)\n")
    }

    fun toHtml(s: Sections): String = buildString {
        for ((h, lines) in s) {
            val color = when {
                h.startsWith("⚠") || h.startsWith("Verdict: DANGER") -> "#EF4444"
                h.startsWith("Privacy") -> "#F59E0B"
                else -> "#38BDF8"
            }
            append("<br><b><font color='$color'>${esc(h)}</font></b><br>")
            lines.forEach { append(esc(it)).append("<br>") }
        }
    }

    fun writePdf(ctx: Context, title: String, time: Long, image: Bitmap?, s: Sections, out: File) {
        val doc = PdfDocument()
        val W = 595; val H = 842; val M = 36f; val cw = (W - 2 * M).toInt()
        var pageNo = 0
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++pageNo).create())
        var y = M
        fun newPage() { doc.finishPage(page); page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++pageNo).create()); y = M }

        val titleP = TextPaint().apply { color = Color.parseColor("#19244A"); textSize = 19f; isFakeBoldText = true; isAntiAlias = true }
        val head = TextPaint().apply { color = Color.parseColor("#0A82C2"); textSize = 13f; isFakeBoldText = true; isAntiAlias = true }
        val alertHead = TextPaint(head).apply { color = Color.parseColor("#DC2626") }
        val body = TextPaint().apply { color = Color.parseColor("#1F2937"); textSize = 10.5f; isAntiAlias = true }

        try {
            BitmapFactory.decodeResource(ctx.resources, R.drawable.uidd_logo)?.let { page.canvas.drawBitmap(it, null, RectF(M, y, M + 34, y + 34), Paint(Paint.FILTER_BITMAP_FLAG)) }
        } catch (_: Exception) {}
        page.canvas.drawText(title, M + 44, y + 16, titleP)
        page.canvas.drawText("${stamp(time)} · UIDD Guard by UIDD", M + 44, y + 31, body)
        y += 48

        if (image != null) {
            val ih = (cw.toFloat() * image.height / image.width).coerceAtMost(400f)
            val iw = ih * image.width / image.height
            page.canvas.drawBitmap(image, null, RectF(M, y, M + iw, y + ih), Paint(Paint.FILTER_BITMAP_FLAG)); y += ih + 14
        }

        fun block(text: String, p: TextPaint, gap: Float) {
            val lay = StaticLayout.Builder.obtain(text, 0, text.length, p, cw).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            for (i in 0 until lay.lineCount) {
                val lh = (lay.getLineBottom(i) - lay.getLineTop(i)).toFloat()
                if (y + lh > H - M) newPage()
                page.canvas.drawText(text, lay.getLineStart(i), lay.getLineEnd(i), M, y - lay.getLineTop(i) + lay.getLineBaseline(i), p)
                y += lh
            }
            y += gap
        }
        for ((h, lines) in s) {
            if (y > H - M - 40) newPage()
            block(h, if (h.startsWith("⚠") || h.startsWith("Verdict: DANGER")) alertHead else head, 3f)
            lines.forEach { block(it, body, 2f) }
            y += 8
        }
        block("Generated on-device by UIDD Guard · Developed by UIDD — UI Designers and Developers · uiddevelopers.com", body, 0f)
        doc.finishPage(page)
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
    }

    /** Saves a report folder (thumbnail, txt, pdf, summary) and returns the PDF. */
    fun saveReport(ctx: Context, kind: String, title: String, time: Long, image: Bitmap?, s: Sections, summary: String): File {
        // Anonymous mode: keep the report only in a temporary folder that is wiped, never in Saved Reports.
        val root = if (Prefs.anonymous(ctx)) File(ctx.cacheDir, "anon") else ReportActivity.reportsDir(ctx)
        val dir = File(root, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(time))).apply { mkdirs() }
        image?.let { b -> FileOutputStream(File(dir, "annotated.jpg")).use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
        File(dir, "report.txt").writeText(toText(title, time, s))
        File(dir, "summary.txt").writeText("$kind|$summary")
        val pdf = File(dir, "UIDD-Guard-${kind.replace(' ', '-')}-${dir.name}.pdf")
        writePdf(ctx, title, time, image, s, pdf)
        return pdf
    }
}
