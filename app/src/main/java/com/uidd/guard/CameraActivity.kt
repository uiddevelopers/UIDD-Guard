package com.uidd.guard

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.view.OrientationEventListener
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraActivity : BaseActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var labelsText: TextView
    private lateinit var banner: TextView
    private lateinit var intruder: MaterialSwitch
    private lateinit var analyzeBtn: Button

    private lateinit var executor: ExecutorService
    private var detector: Detector? = null
    private var labeler: ImageLabeler? = null
    private var imageCapture: ImageCapture? = null
    private var useFront = false
    @Volatile private var extraRot = 0          // physical phone rotation, so sideways shots still detect
    private var orientationListener: OrientationEventListener? = null
    private var lastLabelTime = 0L
    private var lastAlertTime = 0L
    @Volatile private var sceneLabels: List<String> = emptyList()
    @Volatile private var labelingBusy = false
    @Volatile private var lastFrame: Bitmap? = null
    private var sensOffset = 0f
    private var lastCustomTime = 0L
    @Volatile private var frameCustom: String? = null
    private val tone by lazy { ToneGenerator(AudioManager.STREAM_ALARM, 90) }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else { Toast.makeText(this, "Camera permission is needed", Toast.LENGTH_LONG).show(); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (licenceRedirected) return
        setContentView(R.layout.activity_camera)
        previewView = findViewById(R.id.preview)
        overlay = findViewById(R.id.overlay)
        labelsText = findViewById(R.id.labels)
        banner = findViewById(R.id.alertBanner)
        intruder = findViewById(R.id.intruder)
        analyzeBtn = findViewById(R.id.analyze)
        findViewById<Button>(R.id.flip).setOnClickListener { useFront = !useFront; startCamera() }
        analyzeBtn.setOnClickListener { capture() }
        intruder.isChecked = Prefs.intruderDefault(this)
        sensOffset = Prefs.thresholdOffset(this)

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val displayRot = when (o) { in 45 until 135 -> 270; in 135 until 225 -> 180; in 225 until 315 -> 90; else -> 0 }
                extraRot = if (useFront) displayRot else (360 - displayRot) % 360
            }
        }

        executor = Executors.newSingleThreadExecutor()
        labelsText.text = "Loading AI model (601 object types)…"
        executor.execute {
            try { detector = Detector.get(this) } catch (e: Throwable) { runOnUiThread { labelsText.text = "Model failed to load: ${e.message}" } }
            labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.72f).build())
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else askCamera.launch(Manifest.permission.CAMERA)
    }

    override fun onResume() { super.onResume(); orientationListener?.enable() }
    override fun onPause() { super.onPause(); orientationListener?.disable() }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(executor) { analyze(it) }
            val cap = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
            imageCapture = cap
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try {
                provider.unbindAll()
                try { provider.bindToLifecycle(this, selector, preview, analysis, cap) }
                catch (e: Exception) { imageCapture = null; provider.unbindAll(); provider.bindToLifecycle(this, selector, preview, analysis) }
            } catch (e: Exception) { labelsText.text = "Camera error: ${e.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        val det = detector
        if (det == null) { proxy.close(); return }
        val portrait: Bitmap
        try { portrait = proxy.toBitmap().rotated(proxy.imageInfo.rotationDegrees) } finally { proxy.close() }
        lastFrame = portrait

        // Rotate to how the phone is physically held, detect, then map boxes back onto the portrait preview.
        val rot = extraRot
        val m = rotateMatrix(portrait.width, portrait.height, rot)
        val upright = if (rot == 0) portrait else Bitmap.createBitmap(portrait, 0, 0, portrait.width, portrait.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
        val inv = Matrix(); m.invert(inv)

        val dets = try { det.detect(upright, conf = (0.28f + sensOffset).coerceAtLeast(0.15f), maxDet = 25) } catch (e: Throwable) { emptyList() }
        val custom = !CustomObjects.isEmpty(this)
        var budget = 4
        val boxes = dets.mapNotNull { d ->
            if (!Classes.ok(d.label, d.score, 0.3f, sensOffset)) return@mapNotNull null
            val m = if (custom && budget-- > 0) try { CustomObjects.matchCrop(this, upright, d.rect) } catch (_: Throwable) { null } else null
            if (m != null) { val r = RectF(d.rect); if (rot != 0) inv.mapRect(r); return@mapNotNull Box(r, "★ ${m.name}", m.score, false) }
            val r = RectF(d.rect); if (rot != 0) inv.mapRect(r)
            val sus = d.label in Classes.WEAPONS || (intruder.isChecked && (d.label in Classes.PEOPLE || d.label in Classes.BAGS))
            Box(r, d.label, d.score, sus)
        }

        val now = SystemClock.uptimeMillis()
        if (custom && now - lastCustomTime > 1000) {
            lastCustomTime = now
            frameCustom = try { CustomObjects.match(Embedder.get(this).embed(CustomObjects.centerCrop(upright, 0.7f)))?.name } catch (_: Throwable) { null }
        }
        val lab = labeler
        if (lab != null && !labelingBusy && now - lastLabelTime > 1200) {
            lastLabelTime = now; labelingBusy = true
            lab.process(InputImage.fromBitmap(upright, 0))
                .addOnSuccessListener { labels -> sceneLabels = labels.take(5).map { it.text } }
                .addOnCompleteListener { labelingBusy = false }
        }

        val alerts = boxes.filter { it.suspicious }.map { it.label }.distinct() +
            sceneLabels.filter { it.lowercase(Locale.ROOT) in Classes.SUSPICIOUS_LABELS }
        runOnUiThread {
            overlay.setResults(boxes, portrait.width, portrait.height, useFront)
            val objs = boxes.map { it.label }.distinct().joinToString(", ").ifEmpty { "nothing yet" }
            labelsText.text = (frameCustom?.let { "Recognized: ★ $it\n" } ?: "") + "Objects: $objs\nScene: ${sceneLabels.joinToString(", ").ifEmpty { "…" }}"
            if (alerts.isNotEmpty()) { banner.text = "⚠ SUSPICIOUS: ${alerts.joinToString(", ").uppercase(Locale.ROOT)}"; banner.visibility = View.VISIBLE }
            else banner.visibility = View.GONE
        }
        if (alerts.isNotEmpty() && now - lastAlertTime > 4000) { lastAlertTime = now; raiseAlert(upright, alerts) }
    }

    private fun resetBtn() = runOnUiThread { analyzeBtn.isEnabled = true; analyzeBtn.text = "🔍  Analyze & make report" }

    private fun capture() {
        analyzeBtn.isEnabled = false; analyzeBtn.text = "Capturing…"
        val rot = extraRot
        fun open(b: Bitmap) {
            val f = saveForAnalysis(this, b.rotated(rot).maxSide(3000))
            resetBtn()
            runOnUiThread {
                startActivity(Intent(this, ReportActivity::class.java)
                    .putExtra(ReportActivity.EXTRA_IMAGE, f.path).putExtra(ReportActivity.EXTRA_SOURCE, "Camera"))
            }
        }
        val cap = imageCapture
        if (cap == null) { lastFrame?.let { b -> executor.execute { open(b) } } ?: resetBtn(); return }
        cap.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val b = try { image.toBitmap().rotated(image.imageInfo.rotationDegrees) } finally { image.close() }
                open(b.maxSide(3600))
            }
            override fun onError(e: ImageCaptureException) { lastFrame?.let { open(it) } ?: resetBtn() }
        })
    }

    private fun raiseAlert(bitmap: Bitmap, alerts: List<String>) {
        if (Prefs.alarmSound(this)) try { tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600) } catch (_: Exception) {}
        if (Prefs.vibrate(this)) {
            val vib = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= 26) vib?.vibrate(VibrationEffect.createOneShot(400, 255)) else @Suppress("DEPRECATION") vib?.vibrate(400)
        }
        if (!Prefs.saveAlertPhotos(this)) return
        val name = "UIDDGuard_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "_" + alerts.first().replace(" ", "-") + ".jpg"
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/UIDD Guard")
                }
                contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                    contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                }
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "alerts").apply { mkdirs() }
                FileOutputStream(File(dir, name)).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            }
            runOnUiThread { Toast.makeText(this, "Alert photo saved to Pictures/UIDD Guard", Toast.LENGTH_SHORT).show() }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.execute { labeler?.close() }
        executor.shutdown()
        try { tone.release() } catch (_: Exception) {}
    }
}
