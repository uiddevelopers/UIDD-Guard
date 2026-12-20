package com.uidd.guard

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/** MobileNetV3 image embedder (960-d, L2-normalised). Same object → similar vectors. */
class Embedder private constructor(ctx: Context) {
    companion object {
        @Volatile private var inst: Embedder? = null
        fun get(ctx: Context): Embedder = inst ?: synchronized(this) { inst ?: Embedder(ctx.applicationContext).also { inst = it } }
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f); private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(ctx.assets.open("embedder.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) })

    fun embed(src: Bitmap): FloatArray {
        val b = Bitmap.createScaledBitmap(src, 224, 224, true)
        val n = 224 * 224; val px = IntArray(n); b.getPixels(px, 0, 224, 0, 0, 224, 224)
        val input = FloatArray(3 * n)
        for (i in 0 until n) {
            val p = px[i]
            input[i] = (((p shr 16) and 255) / 255f - MEAN[0]) / STD[0]
            input[n + i] = (((p shr 8) and 255) / 255f - MEAN[1]) / STD[1]
            input[2 * n + i] = ((p and 255) / 255f - MEAN[2]) / STD[2]
        }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, 224, 224)).use { t ->
            session.run(mapOf("input" to t)).use { r ->
                val fb = (r[0] as OnnxTensor).floatBuffer
                return FloatArray(fb.remaining()).also { fb.get(it) }
            }
        }
    }
}

/** Objects the user has taught the app. Stored on the phone, matched by nearest example. */
object CustomObjects {
    data class Item(val id: String, val name: String, val examples: MutableList<FloatArray>, val dir: File)
    data class Match(val name: String, val score: Float)

    private val items = ArrayList<Item>()
    @Volatile private var loaded = false
    const val THRESHOLD = 0.62f
    private const val MARGIN = 0.05f

    private fun root(ctx: Context) = File(ctx.filesDir, "custom").apply { mkdirs() }

    @Synchronized fun load(ctx: Context) {
        if (loaded) return
        items.clear()
        root(ctx).listFiles()?.filter { it.isDirectory }?.forEach { d ->
            val name = File(d, "name.txt").takeIf { it.exists() }?.readText()?.trim() ?: return@forEach
            val ex = ArrayList<FloatArray>()
            File(d, "emb.bin").takeIf { it.exists() }?.let { f ->
                DataInputStream(f.inputStream().buffered()).use { s ->
                    val count = s.readInt(); val dim = s.readInt()
                    repeat(count) { ex += FloatArray(dim) { s.readFloat() } }
                }
            }
            items += Item(d.name, name, ex, d)
        }
        loaded = true
    }

    @Synchronized fun list(ctx: Context): List<Item> { load(ctx); return items.toList() }
    @Synchronized fun isEmpty(ctx: Context): Boolean { load(ctx); return items.isEmpty() }

    private fun save(it: Item) {
        DataOutputStream(FileOutputStream(File(it.dir, "emb.bin")).buffered()).use { s ->
            s.writeInt(it.examples.size); s.writeInt(it.examples.firstOrNull()?.size ?: 960)
            it.examples.forEach { e -> e.forEach { v -> s.writeFloat(v) } }
        }
    }

    /** Adds photos of an object (with a mirrored copy of each, so it learns both sides). */
    fun teach(ctx: Context, name: String, photos: List<Bitmap>): Int {
        val emb = Embedder.get(ctx)
        val vecs = photos.flatMap { b ->
            val flip = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { preScale(-1f, 1f) }, true)
            listOf(emb.embed(b), emb.embed(flip))
        }
        synchronized(this) {
            load(ctx)
            val item = items.firstOrNull { it.name.equals(name.trim(), true) } ?: run {
                val id = "obj_" + System.currentTimeMillis()
                val d = File(root(ctx), id).apply { mkdirs() }
                File(d, "name.txt").writeText(name.trim())
                Item(id, name.trim(), ArrayList(), d).also { items += it }
            }
            item.examples += vecs
            while (item.examples.size > 200) item.examples.removeAt(0)
            save(item)
            photos.firstOrNull()?.let { b -> FileOutputStream(File(item.dir, "thumb.jpg")).use { b.maxSide(256).compress(Bitmap.CompressFormat.JPEG, 85, it) } }
            return item.examples.size / 2
        }
    }

    @Synchronized fun delete(ctx: Context, id: String) { load(ctx); items.removeAll { it.id == id }; File(root(ctx), id).deleteRecursively() }
    @Synchronized fun rename(ctx: Context, id: String, newName: String) {
        load(ctx); val i = items.indexOfFirst { it.id == id }; if (i < 0) return
        File(items[i].dir, "name.txt").writeText(newName.trim()); items[i] = items[i].copy(name = newName.trim())
    }

    @Synchronized fun match(v: FloatArray): Match? {
        if (items.isEmpty()) return null
        var best: Match? = null; var second = 0f
        for (it in items) {
            var s = -1f
            for (e in it.examples) { var d = 0f; for (k in v.indices) d += v[k] * e[k]; if (d > s) s = d }
            if (best == null || s > best.score) { if (best != null) second = max(second, best.score); best = Match(it.name, s) }
            else second = max(second, s)
        }
        return best?.takeIf { it.score >= THRESHOLD && it.score - second >= MARGIN }
    }

    fun matchCrop(ctx: Context, src: Bitmap, r: RectF): Match? {
        val pad = 0.05f
        val rect = Rect(max(0, (r.left - r.width() * pad).toInt()), max(0, (r.top - r.height() * pad).toInt()),
            min(src.width, (r.right + r.width() * pad).toInt()), min(src.height, (r.bottom + r.height() * pad).toInt()))
        if (rect.width() < 16 || rect.height() < 16) return null
        return match(Embedder.get(ctx).embed(Bitmap.createBitmap(src, rect.left, rect.top, rect.width(), rect.height())))
    }

    fun centerCrop(b: Bitmap, frac: Float = 0.7f): Bitmap {
        val s = (min(b.width, b.height) * frac).toInt()
        return Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s)
    }
}
