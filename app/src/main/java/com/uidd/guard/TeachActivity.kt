package com.uidd.guard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** List of objects the user has taught the AI. */
class TeachActivity : BaseActivity() {
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_teach)
        title = "Teach AI"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        list = findViewById(R.id.list); empty = findViewById(R.id.empty)
        list.layoutManager = LinearLayoutManager(this)
        findViewById<Button>(R.id.add).setOnClickListener { askName(null) { n -> startActivity(Intent(this, TeachCaptureActivity::class.java).putExtra("name", n)) } }
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }
    override fun onResume() { super.onResume(); load() }

    private fun load() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { CustomObjects.list(this@TeachActivity) }
            empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            list.adapter = Adapter(items)
        }
    }

    private fun askName(current: String?, done: (String) -> Unit) {
        val input = EditText(this).apply { hint = "e.g. My bag, Water dispenser, Madara's phone"; inputType = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; setText(current ?: "") }
        AlertDialog.Builder(this).setTitle(if (current == null) "What is the object called?" else "Rename").setView(input)
            .setPositiveButton("OK") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).show()
    }

    inner class Adapter(private val items: List<CustomObjects.Item>) : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb); val title: TextView = v.findViewById(R.id.title); val detail: TextView = v.findViewById(R.id.detail)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(LayoutInflater.from(p.context).inflate(R.layout.item_report, p, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, i: Int) {
            val it = items[i]
            h.title.text = "★ ${it.name}"
            h.detail.text = "${it.examples.size / 2} training photos · tap for options"
            h.thumb.setImageBitmap(BitmapFactory.decodeFile(File(it.dir, "thumb.jpg").path))
            h.itemView.setOnClickListener { _ ->
                AlertDialog.Builder(this@TeachActivity).setTitle(it.name)
                    .setItems(arrayOf("Add more photos (improves accuracy)", "Rename", "Delete")) { _, w ->
                        when (w) {
                            0 -> startActivity(Intent(this@TeachActivity, TeachCaptureActivity::class.java).putExtra("name", it.name))
                            1 -> askName(it.name) { n -> CustomObjects.rename(this@TeachActivity, it.id, n); load() }
                            2 -> { CustomObjects.delete(this@TeachActivity, it.id); load() }
                        }
                    }.show()
            }
        }
    }
}

/** Camera screen that captures training photos of one object. */
class TeachCaptureActivity : BaseActivity() {
    private val photos = ArrayList<Bitmap>()
    private var capture: ImageCapture? = null
    private lateinit var count: TextView
    private lateinit var save: Button
    private lateinit var name: String

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) start() else finish() }
    private val pickMany = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { u -> try { BitmapFactory.decodeFile(importImage(this@TeachCaptureActivity, u).path)?.maxSide(800) } catch (_: Exception) { null } }
            }
            photos += added; update()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_teach_capture)
        name = intent.getStringExtra("name") ?: return finish()
        title = "Teach: $name"
        count = findViewById(R.id.count); save = findViewById(R.id.save)
        findViewById<Button>(R.id.shoot).setOnClickListener { shoot() }
        findViewById<Button>(R.id.gallery).setOnClickListener { pickMany.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        save.setOnClickListener { train() }
        update()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start() else askCamera.launch(Manifest.permission.CAMERA)
    }

    private fun update() {
        count.text = "${photos.size} photo(s). Take 5–10 from different angles and distances, with the object filling the square."
        save.isEnabled = photos.size >= 3
        save.text = if (photos.size >= 3) "Train AI with ${photos.size} photos" else "Need at least 3 photos"
    }

    private fun start() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            val p = f.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(findViewById<PreviewView>(R.id.preview).surfaceProvider) }
            val cap = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            capture = cap
            p.unbindAll(); p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, cap)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun shoot() {
        val cap = capture ?: return
        cap.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val b = try { image.toBitmap().rotated(image.imageInfo.rotationDegrees) } finally { image.close() }
                photos += CustomObjects.centerCrop(b.maxSide(1200), 0.75f).maxSide(600); update()
            }
            override fun onError(e: ImageCaptureException) { Toast.makeText(this@TeachCaptureActivity, "Capture failed", Toast.LENGTH_SHORT).show() }
        })
    }

    private fun train() {
        save.isEnabled = false; save.text = "Training…"
        lifecycleScope.launch {
            val n = withContext(Dispatchers.Default) { CustomObjects.teach(this@TeachCaptureActivity, name, photos) }
            Toast.makeText(this@TeachCaptureActivity, "Learned \"$name\" ($n photos). The camera and reports will now recognise it.", Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
