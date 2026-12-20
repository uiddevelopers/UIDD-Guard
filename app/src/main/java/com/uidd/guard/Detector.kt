package com.uidd.guard

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import org.json.JSONArray
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Det(val label: String, val score: Float, val rect: RectF)

/**
 * YOLOv8-s trained on Google Open Images V7 (about 1.9M internet photos, 601 object types),
 * run on-device with ONNX Runtime.
 */
class Detector private constructor(ctx: Context) {
    companion object {
        @Volatile private var inst: Detector? = null
        fun get(ctx: Context): Detector = inst ?: synchronized(this) { inst ?: Detector(ctx.applicationContext).also { inst = it } }
        /** Called after a model update so the next use loads the new file. */
        fun reset() { synchronized(this) { inst = null } }

        fun iou(a: RectF, b: RectF): Float {
            val l = max(a.left, b.left); val t = max(a.top, b.top); val r = min(a.right, b.right); val bt = min(a.bottom, b.bottom)
            if (r <= l || bt <= t) return 0f
            val inter = (r - l) * (bt - t)
            return inter / (a.width() * a.height() + b.width() * b.height() - inter + 1e-6f)
        }
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    val labels: List<String>
    private val size = 640

    init {
        val updated = java.io.File(ctx.filesDir, "models/detector.onnx")
        val bytes = if (updated.exists()) updated.readBytes() else ctx.assets.open("detector.onnx").use { it.readBytes() }
        session = try {
            env.createSession(bytes, OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                addXnnpack(mapOf("intra_op_num_threads" to "4"))
                setIntraOpNumThreads(1)
            })
        } catch (e: Exception) {
            env.createSession(bytes, OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) })
        }
        val updLabels = java.io.File(ctx.filesDir, "models/labels.json")
        val arr = JSONArray(if (updated.exists() && updLabels.exists()) updLabels.readText() else ctx.assets.open("labels.json").bufferedReader().readText())
        labels = List(arr.length()) { arr.getString(it).lowercase(Locale.ROOT) }
    }

    fun detect(bmp: Bitmap, conf: Float = 0.25f, iouT: Float = 0.5f, maxDet: Int = 60): List<Det> {
        val s = size.toFloat() / max(bmp.width, bmp.height)
        val nw = (bmp.width * s).roundToInt().coerceAtLeast(1)
        val nh = (bmp.height * s).roundToInt().coerceAtLeast(1)
        val px = (size - nw) / 2; val py = (size - nh) / 2
        val lb = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(lb).apply {
            drawColor(Color.rgb(114, 114, 114))
            drawBitmap(bmp, null, Rect(px, py, px + nw, py + nh), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val area = size * size
        val pixels = IntArray(area); lb.getPixels(pixels, 0, size, 0, 0, size, size)
        lb.recycle()
        val input = FloatArray(3 * area)
        for (i in 0 until area) {
            val p = pixels[i]
            input[i] = ((p shr 16) and 0xFF) / 255f
            input[area + i] = ((p shr 8) and 0xFF) / 255f
            input[2 * area + i] = (p and 0xFF) / 255f
        }

        val raw = ArrayList<Det>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong())).use { t ->
            session.run(mapOf(session.inputNames.first() to t)).use { res ->
                val out = res[0] as OnnxTensor
                val shape = out.info.shape            // [1, 4 + classes, anchors]
                val ch = shape[1].toInt(); val n = shape[2].toInt(); val nc = ch - 4
                val fb = out.floatBuffer
                val data = FloatArray(fb.remaining()); fb.get(data)
                val best = FloatArray(n); val bestC = IntArray(n) { -1 }
                for (c in 0 until nc) {           // class-major loop: sequential memory reads
                    val off = (4 + c) * n
                    for (i in 0 until n) { val v = data[off + i]; if (v > best[i]) { best[i] = v; bestC[i] = c } }
                }
                for (i in 0 until n) {
                    if (best[i] < conf) continue
                    val cx = data[i]; val cy = data[n + i]; val w = data[2 * n + i]; val h = data[3 * n + i]
                    val l = ((cx - w / 2 - px) / s).coerceIn(0f, bmp.width.toFloat())
                    val tp = ((cy - h / 2 - py) / s).coerceIn(0f, bmp.height.toFloat())
                    val r = ((cx + w / 2 - px) / s).coerceIn(0f, bmp.width.toFloat())
                    val b = ((cy + h / 2 - py) / s).coerceIn(0f, bmp.height.toFloat())
                    if (r - l < 2 || b - tp < 2) continue
                    raw += Det(labels.getOrElse(bestC[i]) { "object" }, best[i], RectF(l, tp, r, b))
                }
            }
        }
        raw.sortByDescending { it.score }
        val keep = ArrayList<Det>()
        for (d in raw) {
            if (keep.size >= maxDet) break
            // Same-class NMS, plus removing near-identical boxes from overlapping classes.
            if (keep.none { (it.label == d.label && iou(it.rect, d.rect) > iouT) || iou(it.rect, d.rect) > 0.88f }) keep += d
        }
        return keep
    }
}

fun rotateMatrix(w: Int, h: Int, deg: Int): Matrix {
    val m = Matrix(); m.postRotate(deg.toFloat())
    val r = RectF(0f, 0f, w.toFloat(), h.toFloat()); m.mapRect(r)
    m.postTranslate(-r.left, -r.top)
    return m
}

fun Bitmap.rotated(deg: Int): Bitmap =
    if (deg % 360 == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(deg.toFloat()) }, true)

fun Bitmap.maxSide(n: Int): Bitmap {
    val s = n.toFloat() / max(width, height)
    return if (s >= 1f) this else Bitmap.createScaledBitmap(this, (width * s).toInt().coerceAtLeast(1), (height * s).toInt().coerceAtLeast(1), true)
}

/** Shared labels, thresholds and suspicious lists for the 601 Open Images classes. */
object Classes {
    val WEAPONS = setOf("knife", "kitchen knife", "dagger", "sword", "handgun", "rifle", "shotgun", "weapon", "axe", "chainsaw", "baseball bat", "bomb")
    val PEOPLE = setOf("person", "man", "woman", "boy", "girl", "human face", "human body", "human head")
    val BAGS = setOf("backpack", "suitcase", "handbag", "luggage and bags", "briefcase")
    val SCREENS = setOf("laptop", "computer monitor", "television", "mobile phone", "tablet computer", "computer")
    val SUSPICIOUS_LABELS = setOf("knife", "weapon", "gun", "fire", "flame", "smoke", "mask", "balaclava")

    private val special = HashMap<String, Float>().apply {
        PEOPLE.forEach { put(it, 0.42f) }
        WEAPONS.forEach { put(it, 0.38f) }
    }
    fun ok(label: String, score: Float, base: Float, offset: Float = 0f) = score >= (special[label] ?: base) + offset
}
