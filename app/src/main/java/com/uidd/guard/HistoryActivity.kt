package com.uidd.guard

import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class HistoryActivity : BaseActivity() {
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_history)
        title = "Saved reports"
        list = findViewById(R.id.list); empty = findViewById(R.id.empty)
        list.layoutManager = LinearLayoutManager(this)
    }

    override fun onResume() { super.onResume(); load() }

    private fun load() {
        val dirs = ReportActivity.reportsDir(this).listFiles()?.filter { it.isDirectory && pdfOf(it) != null }?.sortedByDescending { it.name } ?: emptyList()
        empty.visibility = if (dirs.isEmpty()) View.VISIBLE else View.GONE
        if (Prefs.anonymous(this)) empty.text = "Anonymous mode is ON, so new reports are not saved here." 
        list.adapter = Adapter(dirs)
    }

    private fun pdfOf(d: File) = d.listFiles()?.firstOrNull { it.extension == "pdf" }

    inner class Adapter(private val dirs: List<File>) : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val title: TextView = v.findViewById(R.id.title)
            val detail: TextView = v.findViewById(R.id.detail)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_report, p, false))
        override fun getItemCount() = dirs.size
        override fun onBindViewHolder(h: VH, i: Int) {
            val d = dirs[i]
            val n = d.name
            val parts = File(d, "summary.txt").takeIf { it.exists() }?.readText()?.split("|", limit = 2)
            h.title.text = "${parts?.getOrNull(0) ?: "Report"} · ${n.substring(0, 4)}-${n.substring(4, 6)}-${n.substring(6, 8)} ${n.substring(9, 11)}:${n.substring(11, 13)}"
            h.detail.text = parts?.getOrNull(1) ?: ""
            h.thumb.setImageBitmap(BitmapFactory.decodeFile(File(d, "annotated.jpg").path, BitmapFactory.Options().apply { inSampleSize = 8 }))
            h.itemView.setOnClickListener { pdfOf(d)?.let { openPdf(this@HistoryActivity, it) } }
            h.itemView.setOnLongClickListener {
                AlertDialog.Builder(this@HistoryActivity).setTitle("Report")
                    .setItems(arrayOf("Share PDF", "Delete")) { _, w ->
                        if (w == 0) pdfOf(d)?.let { sharePdf(this@HistoryActivity, it) } else { d.deleteRecursively(); load() }
                    }.show(); true
            }
        }
    }
}
