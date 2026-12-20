package com.uidd.guard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

data class Box(val rect: RectF, val label: String, val score: Float, val suspicious: Boolean)

class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var boxes: List<Box> = emptyList()
    private var imgW = 1
    private var imgH = 1
    private var mirror = false

    private val d = resources.displayMetrics.density
    private val boxPaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; isAntiAlias = true }
    private val bgPaint = Paint().apply { style = Paint.Style.FILL }
    private val textPaint = Paint().apply { color = Color.WHITE; textSize = 15 * d; isAntiAlias = true; isFakeBoldText = true }

    fun setResults(list: List<Box>, w: Int, h: Int, mirrored: Boolean) {
        boxes = list; imgW = w; imgH = h; mirror = mirrored
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // PreviewView uses FILL_CENTER: scale to cover, then centre-crop.
        val scale = max(width.toFloat() / imgW, height.toFloat() / imgH)
        val dx = (width - imgW * scale) / 2f
        val dy = (height - imgH * scale) / 2f
        for (b in boxes) {
            var l = b.rect.left * scale + dx
            var r = b.rect.right * scale + dx
            if (mirror) { val nl = width - r; r = width - l; l = nl }
            val t = b.rect.top * scale + dy
            val bt = b.rect.bottom * scale + dy
            val color = if (b.suspicious) Color.parseColor("#EF4444") else Color.parseColor("#22D3EE")
            boxPaint.color = color
            canvas.drawRoundRect(l, t, r, bt, 8 * d, 8 * d, boxPaint)
            val text = "${b.label} ${(b.score * 100).toInt()}%"
            val tw = textPaint.measureText(text)
            bgPaint.color = color
            val top = max(0f, t - 22 * d)
            canvas.drawRect(l, top, l + tw + 12 * d, top + 22 * d, bgPaint)
            canvas.drawText(text, l + 6 * d, top + 16 * d, textPaint)
        }
    }
}
