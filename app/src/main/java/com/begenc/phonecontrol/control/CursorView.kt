package com.begenc.phonecontrol.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

enum class CursorState { NORMAL, PRESSING, DRAGGING, PAUSED, LOCKED }

/** Ekranda gezen ok. Okun ucu, görünümün (pad, pad) noktasıdır. */
class CursorView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    val pad = 10f * d
    private val arrow = Path().apply {
        val s = d * 1.15f
        moveTo(0f, 0f); lineTo(0f, 30f * s); lineTo(7.5f * s, 23f * s); lineTo(12.5f * s, 34f * s)
        lineTo(17f * s, 32f * s); lineTo(12f * s, 21f * s); lineTo(22f * s, 21f * s); close()
        offset(pad, pad)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.BLACK; strokeJoin = Paint.Join.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.5f * d; strokeCap = Paint.Cap.ROUND
    }
    private val ringRect = RectF(pad - 9f * d, pad - 9f * d, pad + 9f * d, pad + 9f * d)

    var state = CursorState.NORMAL
        set(v) { if (field != v) { field = v; invalidate() } }
    var progress = 0f
        set(v) { if (field != v) { field = v; invalidate() } }

    val sizePx = (pad + 40f * d).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(sizePx, sizePx)

    override fun onDraw(c: Canvas) {
        fill.color = when (state) {
            CursorState.NORMAL -> Color.WHITE
            CursorState.PRESSING -> Color.rgb(255, 200, 61)
            CursorState.DRAGGING -> Color.rgb(255, 90, 70)
            CursorState.PAUSED -> Color.argb(150, 160, 160, 160)
            CursorState.LOCKED -> Color.argb(150, 120, 40, 40)
        }
        stroke.alpha = if (state == CursorState.PAUSED || state == CursorState.LOCKED) 120 else 255
        c.drawPath(arrow, fill)
        c.drawPath(arrow, stroke)
        if (state == CursorState.PRESSING && progress > 0f) {
            ring.color = Color.rgb(255, 90, 70)
            c.drawArc(ringRect, -90f, 360f * progress, false, ring)
        }
    }
}
