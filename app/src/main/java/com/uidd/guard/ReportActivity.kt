package com.uidd.guard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.Html
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ReportActivity : BaseActivity() {
    companion object {
        const val EXTRA_IMAGE = "image"
        const val EXTRA_SOURCE = "source"
        fun reportsDir(ctx: Context) = File(ctx.filesDir, "reports").apply { mkdirs() }
    }

    private var pdf: File? = null
    private var report: Report? = null
    private var oriented: Bitmap? = null
    private var text: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_report)
        title = "Analysis report"
        val image = findViewById<ImageView>(R.id.image)
        val body = findViewById<TextView>(R.id.body)
        val status = findViewById<TextView>(R.id.status)
        val progress = findViewById<ProgressBar>(R.id.progress)
        val share = findViewById<Button>(R.id.share)
        val copy = findViewById<Button>(R.id.copy)
        val teach = findViewById<Button>(R.id.teach)
        share.isEnabled = false; copy.isEnabled = false; teach.isEnabled = false

        val path = intent.getStringExtra(EXTRA_IMAGE) ?: return finish()
        val src = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: run { Toast.makeText(this, "Could not open image", Toast.LENGTH_LONG).show(); finish(); return }
        image.setImageBitmap(src)

        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.Default) {
                    val r = Analyzer.analyze(this@ReportActivity, src) { msg -> runOnUiThread { status.text = msg } }
                    val annotated = Analyzer.annotate(src, r)
                    val sec = ReportWriter.sections(r)
                    val pdfFile = ReportWriter.saveReport(this@ReportActivity, intent.getStringExtra(EXTRA_SOURCE) ?: "Photo",
                        "UIDD Guard — Image Analysis Report", r.time, annotated, sec, ReportWriter.summary(r))
                    report = r
                    oriented = src.maxSide(3600).rotated(r.rotation).maxSide(1600)
                    Triple(sec, annotated, pdfFile to ReportWriter.toText("UIDD Guard — Image Analysis Report", r.time, sec))
                }
            } catch (e: Throwable) {
                status.text = "Analysis failed: ${e.message}"; progress.visibility = View.GONE; return@launch
            }
            val (sec, annotated, files) = result
            pdf = files.first; text = files.second
            image.setImageBitmap(annotated)
            body.text = Html.fromHtml(ReportWriter.toHtml(sec), Html.FROM_HTML_MODE_COMPACT)
            status.text = (if (Prefs.anonymous(this@ReportActivity)) "Anonymous mode: not saved (temporary only). " else "Saved to reports. ") + "Colours: blue = detector, purple = classifier, red = suspicious."
            progress.visibility = View.GONE
            share.isEnabled = true; copy.isEnabled = true; teach.isEnabled = true
        }
        teach.setOnClickListener { correct() }

        share.setOnClickListener { pdf?.let { sharePdf(this, it) } }
        copy.setOnClickListener {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("report", text))
            Toast.makeText(this, "Report text copied", Toast.LENGTH_SHORT).show()
        }
    }

    /** Lets the user fix a wrong label; the crop becomes a training example (Teach AI). */
    private fun correct() {
        val r = report ?: return; val img = oriented ?: return
        val opts = r.objects.take(30).mapIndexed { i, f -> "${i + 1}. ${f.label}" } + "The whole photo is…"
        android.app.AlertDialog.Builder(this).setTitle("Which one is wrong or should be learned?")
            .setItems(opts.toTypedArray()) { _, which ->
                val known = CustomObjects.list(this).map { it.name }
                val input = android.widget.AutoCompleteTextView(this).apply {
                    hint = "Correct name, e.g. Water dispenser"
                    setAdapter(android.widget.ArrayAdapter(this@ReportActivity, android.R.layout.simple_dropdown_item_1line, known))
                    threshold = 1
                }
                android.app.AlertDialog.Builder(this).setTitle("What is it really?").setView(input)
                    .setPositiveButton("Teach") { _, _ ->
                        val name = input.text.toString().trim(); if (name.isEmpty()) return@setPositiveButton
                        val crop = if (which < r.objects.size.coerceAtMost(30)) {
                            val f = r.objects[which].rect; val k = img.width.toFloat() / r.width
                            val rr = android.graphics.Rect((f.left * k).toInt().coerceAtLeast(0), (f.top * k).toInt().coerceAtLeast(0),
                                (f.right * k).toInt().coerceAtMost(img.width), (f.bottom * k).toInt().coerceAtMost(img.height))
                            Bitmap.createBitmap(img, rr.left, rr.top, rr.width().coerceAtLeast(1), rr.height().coerceAtLeast(1))
                        } else img
                        lifecycleScope.launch {
                            val n = withContext(Dispatchers.Default) { CustomObjects.teach(this@ReportActivity, name, listOf(crop)) }
                            Toast.makeText(this@ReportActivity, "Learned: \"$name\" ($n example${if (n > 1) "s" else ""}). Teach 3+ times for best accuracy.", Toast.LENGTH_LONG).show()
                        }
                    }.setNegativeButton("Cancel", null).show()
            }.show()
    }
}

fun sharePdf(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Share report"))
}

fun openPdf(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: Exception) { sharePdf(ctx, f) }
}
