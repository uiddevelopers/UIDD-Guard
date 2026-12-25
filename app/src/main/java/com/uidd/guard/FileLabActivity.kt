package com.uidd.guard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class FileLabActivity : BaseActivity() {
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var thumb: ImageView
    private lateinit var actions: View
    private val adapter = ResultAdapter { showDetail(it) }
    private var result: FileLab.Result? = null
    private var pdf: File? = null

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) run(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_filelab)
        title = "Files Lab"
        status = findViewById(R.id.status); progress = findViewById(R.id.progress)
        thumb = findViewById(R.id.thumb); actions = findViewById(R.id.actions)
        findViewById<RecyclerView>(R.id.list).apply { layoutManager = LinearLayoutManager(this@FileLabActivity); adapter = this@FileLabActivity.adapter }
        findViewById<Button>(R.id.pick).setOnClickListener { pick.launch(arrayOf("*/*")) }
        findViewById<Button>(R.id.share).setOnClickListener { pdf?.let { openPdf(this, it) } }
        findViewById<Button>(R.id.ai).setOnClickListener {
            val r = result ?: return@setOnClickListener
            val b = r.thumb ?: return@setOnClickListener
            val f = if (r.isImage && r.localCopy != null) importImage(this, Uri.fromFile(r.localCopy)) else saveForAnalysis(this, b)
            startActivity(Intent(this, ReportActivity::class.java).putExtra(ReportActivity.EXTRA_IMAGE, f.path).putExtra(ReportActivity.EXTRA_SOURCE, "Files Lab image"))
        }
        findViewById<Button>(R.id.clean).setOnClickListener {
            val r = result ?: return@setOnClickListener
            val f = r.localCopy ?: return@setOnClickListener
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) { try { FileLab.cleanImage(this@FileLabActivity, f, r.name) } catch (_: Exception) { null } }
                Toast.makeText(this@FileLabActivity, saved?.let { "Clean copy saved: $it (no GPS, no metadata, no hidden data)" } ?: "Could not save a clean copy", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun run(uri: Uri) {
        status.text = "Analyzing…"; progress.visibility = View.VISIBLE; actions.visibility = View.GONE; thumb.visibility = View.GONE
        adapter.submit(emptyList())
        lifecycleScope.launch {
            val res = try {
                withContext(Dispatchers.IO) {
                    val r = FileLab.analyze(this@FileLabActivity, uri) { m -> runOnUiThread { status.text = m } }
                    val sec: Sections = r.findings.map { it.title to it.detail.lines() }
                    val summary = "${r.name}: ${r.findings.first().title.removePrefix("Verdict: ")} (${r.kind})"
                    pdf = ReportWriter.saveReport(this@FileLabActivity, "Files Lab", "UIDD Guard — File Analysis Report", System.currentTimeMillis(), r.thumb?.maxSide(1400), sec, summary)
                    r
                }
            } catch (e: Throwable) {
                status.text = "Analysis failed: ${e.message}"; progress.visibility = View.GONE; return@launch
            }
            result = res
            adapter.submit(res.findings)
            progress.visibility = View.GONE
            status.text = "${res.name} · ${res.kind}. " + (if (Prefs.anonymous(this@FileLabActivity)) "Anonymous: report not saved." else "Report saved.") + " Tap a result for details."
            res.thumb?.let { thumb.setImageBitmap(it); thumb.visibility = View.VISIBLE }
            actions.visibility = View.VISIBLE
            findViewById<Button>(R.id.ai).visibility = if (res.thumb != null) View.VISIBLE else View.GONE
            findViewById<Button>(R.id.clean).visibility = if (res.isImage) View.VISIBLE else View.GONE
        }
    }

    private fun showDetail(r: ScanResult) {
        val b = AlertDialog.Builder(this).setTitle(r.title).setMessage(r.detail).setNegativeButton("Close", null)
        r.sha256?.let { sha -> b.setPositiveButton("Check on VirusTotal") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.virustotal.com/gui/file/$sha"))) } }
        Regex("""https://maps\.google\.com/\?q=[\d.,-]+""").find(r.detail)?.let { m ->
            b.setNeutralButton("Show on map") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.value))) }
        }
        b.show()
    }
}
