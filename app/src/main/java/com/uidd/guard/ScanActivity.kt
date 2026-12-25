package com.uidd.guard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ScanActivity : BaseActivity() {
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val adapter = ResultAdapter { showActions(it) }
    private var busy = false

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runScan("Scanning folder…") { FileScanner.scan(this, uri) { n -> post("Scanning folder… $n files") } }
    }
    private val pickHashes = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val n = withContext(Dispatchers.IO) { HashDb.load(this@ScanActivity); HashDb.import(this@ScanActivity, uri) }
            Toast.makeText(this@ScanActivity, "Imported $n hashes (total ${HashDb.size()})", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_scan)
        title = "Malware & Spyware Scanner"
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        findViewById<RecyclerView>(R.id.list).apply { layoutManager = LinearLayoutManager(this@ScanActivity); adapter = this@ScanActivity.adapter }

        findViewById<Button>(R.id.btnApps).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Scan apps")
                .setItems(arrayOf("My installed apps (recommended)", "Include system apps")) { _, which ->
                    runScan("Scanning apps…") {
                        val list = AppScanner.scan(this, which == 1) { i, n -> post("Scanning apps… $i / $n") }
                        val bad = list.count { it.level == Level.DANGER }; val rev = list.count { it.level == Level.REVIEW }
                        listOf(ScanResult("App scan finished",
                            if (bad > 0) Level.DANGER else if (rev > 0) Level.REVIEW else Level.SAFE,
                            "${list.size} apps checked against malware warning signs and ${Stalkerware.families()} known spyware families: $bad high risk, $rev to review.\nA warning means 'check this app', not proof of malware.")) + list
                    }
                }.show()
        }
        findViewById<Button>(R.id.btnFolder).setOnClickListener { pickFolder.launch(null) }
        findViewById<Button>(R.id.btnDevice).setOnClickListener { runScan("Checking device…") { DeviceCheck.run(this) } }
        findViewById<Button>(R.id.btnHashes).setOnClickListener {
            AlertDialog.Builder(this).setTitle("Import malware hash list")
                .setMessage("Pick a .txt or .csv file containing SHA-256 hashes of known malware (for example an export from MalwareBazaar or your own research). Any line with a 64-character hash is added.")
                .setPositiveButton("Choose file") { _, _ -> pickHashes.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun post(text: String) = runOnUiThread { status.text = text }

    private fun runScan(label: String, work: () -> List<ScanResult>) {
        if (busy) return
        busy = true
        status.text = label; progress.visibility = View.VISIBLE; adapter.submit(emptyList())
        lifecycleScope.launch {
            val res = try { withContext(Dispatchers.IO) { work() } } catch (e: Exception) {
                listOf(ScanResult("Scan error", Level.REVIEW, e.message ?: e.toString()))
            }
            adapter.submit(res)
            progress.visibility = View.GONE
            status.text = "Done. Tap any result for actions."
            busy = false
        }
    }

    private fun showActions(r: ScanResult) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        r.sha256?.let { sha ->
            actions += "Check on VirusTotal" to { open("https://www.virustotal.com/gui/file/$sha") }
            actions += "Copy SHA-256" to {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("sha256", sha))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
        r.packageName?.let { pkg ->
            actions += "Open app info (permissions, force stop)" to {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
            }
            actions += "Uninstall" to {
                @Suppress("DEPRECATION")
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
            }
            if (r.detail.contains("Device admin")) actions += "Open device admin settings" to {
                try { startActivity(Intent().setClassName("com.android.settings", "com.android.settings.DeviceAdminSettings")) }
                catch (_: Exception) { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            }
            if (r.detail.contains("Accessibility")) actions += "Open accessibility settings" to {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        AlertDialog.Builder(this).setTitle(r.title).setMessage(r.detail)
            .apply { if (actions.isNotEmpty()) setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() } }
            .setNegativeButton("Close", null).show()
    }

    private fun open(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}

class ResultAdapter(private val onClick: (ScanResult) -> Unit) : RecyclerView.Adapter<ResultAdapter.VH>() {
    private var items: List<ScanResult> = emptyList()
    fun submit(list: List<ScanResult>) { items = list; notifyDataSetChanged() }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val bar: View = v.findViewById(R.id.bar)
        val title: TextView = v.findViewById(R.id.title)
        val level: TextView = v.findViewById(R.id.level)
        val detail: TextView = v.findViewById(R.id.detail)
    }
    override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_result, p, false))
    override fun getItemCount() = items.size
    override fun onBindViewHolder(h: VH, i: Int) {
        val r = items[i]
        val c = ContextCompat.getColor(h.itemView.context, when (r.level) {
            Level.SAFE -> R.color.safe; Level.INFO -> R.color.accent; Level.REVIEW -> R.color.warn; Level.DANGER -> R.color.danger
        })
        h.bar.setBackgroundColor(c)
        h.title.text = r.title
        h.level.text = r.level.label; h.level.setTextColor(c)
        h.detail.text = r.detail
        h.detail.maxLines = 6
        h.itemView.setOnClickListener { onClick(r) }
    }
}
