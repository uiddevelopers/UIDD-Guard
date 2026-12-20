package com.uidd.guard

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) { try { importImage(this@MainActivity, uri) } catch (_: Exception) { null } }
            if (f == null) Toast.makeText(this@MainActivity, "Could not open that image", Toast.LENGTH_LONG).show()
            else startActivity(Intent(this@MainActivity, ReportActivity::class.java)
                .putExtra(ReportActivity.EXTRA_IMAGE, f.path).putExtra(ReportActivity.EXTRA_SOURCE, "Gallery image"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<android.view.View>(R.id.cardCamera).setOnClickListener { startActivity(Intent(this, CameraActivity::class.java)) }
        findViewById<android.view.View>(R.id.cardScan).setOnClickListener { startActivity(Intent(this, ScanActivity::class.java)) }
        findViewById<android.view.View>(R.id.cardPhoto).setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<android.view.View>(R.id.cardHistory).setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        findViewById<android.view.View>(R.id.cardFiles).setOnClickListener { startActivity(Intent(this, FileLabActivity::class.java)) }
        findViewById<android.view.View>(R.id.footer).setOnClickListener { about() }
        findViewById<android.view.View>(R.id.byline).setOnClickListener { about() }
        // Warm up the AI model in the background so the camera opens faster.
        lifecycleScope.launch(Dispatchers.Default) { try { Detector.get(this@MainActivity) } catch (_: Throwable) {} }
    }

    private fun about() {
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setIcon(R.drawable.uidd_logo)
            .setTitle("UIDD Guard $v")
            .setMessage("Developed by UIDD — UI Designers and Developers, Galewela, Sri Lanka.\nuiddevelopers.com\n\n" +
                "All analysis runs on your phone. No photos or files are uploaded.\n\n" +
                "Built with:\n• YOLOv8 object detector trained on Google Open Images V7 (601 classes), by Ultralytics (AGPL-3.0)\n" +
                "• Google ML Kit (text, labels, objects, barcodes)\n• Stalkerware indicators by Echap (CC BY 4.0)\n• ONNX Runtime, CameraX")
            .setPositiveButton("Visit website") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://uiddevelopers.com"))) }
            .setNegativeButton("Close", null).show()
    }
}

/** Decodes an image (max ~3000px, EXIF rotation applied) into a cache JPEG for analysis. */
fun importImage(ctx: Context, uri: Uri): File {
    val cr = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 3000) sample *= 2
    var bmp = cr.openInputStream(uri)!!.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
    }!!
    val deg = try {
        cr.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees }
    } catch (_: Exception) { 0 }
    if (deg != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    return saveForAnalysis(ctx, bmp)
}

fun saveForAnalysis(ctx: Context, bmp: Bitmap): File {
    val f = File(ctx.cacheDir, "analyze_${System.currentTimeMillis()}.jpg")
    ctx.cacheDir.listFiles()?.filter { it.name.startsWith("analyze_") }?.forEach { it.delete() }
    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    return f
}
