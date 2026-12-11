package com.begenc.phonecontrol.control

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.exp

/**
 * Tam ekran, dokunulmaz imleç katmanı. Kamera ~30 fps hedef verir; imleç ekran yenileme hızında
 * (60/90/120 Hz) hedefe doğru akıcı biçimde süzülür.
 */
class CursorOverlayView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    private val d = resources.displayMetrics.density
    private val arrow = Path().apply {
        val s = d * 1.1f
        moveTo(0f, 0f); lineTo(0f, 26f * s)
        quadTo(0.4f * s, 27.2f * s, 1.5f * s, 26.2f * s)
        lineTo(7f * s, 20.6f * s); lineTo(11.4f * s, 30.4f * s)
        quadTo(12f * s, 31.4f * s, 13.2f * s, 31f * s)
        lineTo(16.2f * s, 29.6f * s)
        quadTo(17.2f * s, 29f * s, 16.8f * s, 27.9f * s)
        lineTo(12.6f * s, 18.4f * s); lineTo(19.8f * s, 18.4f * s)
        quadTo(21.2f * s, 18.1f * s, 20.4f * s, 17f * s)
        close()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.6f * d; strokeJoin = Paint.Join.ROUND; color = Color.rgb(15, 18, 30)
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(90, 0, 0, 0); maskFilter = BlurMaskFilter(3.5f * d, BlurMaskFilter.Blur.NORMAL)
    }
    private val ringBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = Color.argb(70, 255, 255, 255) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND }
    private val hlFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(38, 124, 140, 255) }
    private val hlStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.argb(200, 124, 140, 255) }
    private val ripple = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
    private val ringRect = RectF()
    private val hlRect = RectF()
    private val loc = IntArray(2)

    private var tx = -1f; private var ty = -1f
    private var x = -1f; private var y = -1f
    private var lastFrameNs = 0L
    private var running = false
    var tauMs = 55f
    var state = CursorState.NORMAL
    var progress = 0f
    private var highlight: Rect? = null
    private var rippleX = 0f; private var rippleY = 0f; private var rippleStartNs = 0L

    fun setTarget(nx: Float, ny: Float) {
        if (x < 0) { x = nx; y = ny }
        tx = nx; ty = ny
        visibility = VISIBLE
        kick()
    }

    fun setHighlight(r: Rect?) { if (r != highlight) { highlight = r; invalidate() } }

    fun showRipple(px: Float, py: Float) {
        rippleX = px; rippleY = py; rippleStartNs = System.nanoTime(); kick()
    }

    fun hide() { visibility = INVISIBLE; x = -1f; highlight = null; hud = null }

    private var hud: com.begenc.phonecontrol.core.Hud? = null
    fun setHud(h: com.begenc.phonecontrol.core.Hud?) { if (h != hud) { hud = h; invalidate() } }

    private val hudBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(150, 9, 12, 20) }
    private val hudLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = Color.argb(120, 255, 255, 255) }
    private val hudActive = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(110, 142, 155, 255) }
    private val hudDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hudRect = RectF()

    /** Sağ alt köşede: kamera çerçevesi, bölgeler ve izlenen nokta (ayna görüntü). */
    private fun drawHud(c: Canvas, h: com.begenc.phonecontrol.core.Hud) {
        val hh = 120f * d
        val ww = (hh * h.aspect).coerceIn(56f * d, 140f * d)
        val right = width - 14f * d; val bottom = height - 96f * d
        hudRect.set(right - ww, bottom - hh, right, bottom)
        val r = 12f * d
        c.drawRoundRect(hudRect, r, r, hudBg)
        val l = hudRect.left; val t = hudRect.top
        when (h.kind) {
            0 -> {
                // Ekrana eşlenen bölge; içi hafif dolgulu
                c.drawRect(l + h.boxL * ww, t + h.boxT * hh, l + h.boxR * ww, t + h.boxB * hh, hudActive)
                c.drawRect(l + h.boxL * ww, t + h.boxT * hh, l + h.boxR * ww, t + h.boxB * hh, hudLine)
            }
            2 -> {
                val lo = 0.5f - h.zone / 2; val hi = 0.5f + h.zone / 2
                val xs = floatArrayOf(0f, lo, hi, 1f)
                // Aktif hücre
                val ix = (h.dirX.let { if (it > 0.3f) 2 else if (it < -0.3f) 0 else 1 })
                val iy = (h.dirY.let { if (it > 0.3f) 2 else if (it < -0.3f) 0 else 1 })
                c.drawRect(l + xs[ix] * ww, t + xs[iy] * hh, l + xs[ix + 1] * ww, t + xs[iy + 1] * hh, hudActive)
                for (v in floatArrayOf(lo, hi)) {
                    c.drawLine(l + v * ww, t, l + v * ww, t + hh, hudLine)
                    c.drawLine(l, t + v * hh, l + ww, t + v * hh, hudLine)
                }
            }
            1 -> {
                if (h.dirX != 0f || h.dirY != 0f) {
                    c.drawLine(l + ww / 2, t + hh / 2, l + ww / 2 + h.dirX * ww * 0.45f, t + hh / 2 + h.dirY * ww * 0.45f, hudLine)
                }
                c.drawCircle(l + ww / 2, t + hh / 2, h.zone * ww, hudLine)
            }
        }
        hudDot.color = if (h.frozen) Color.rgb(255, 196, 92) else Color.rgb(61, 220, 196)
        c.drawCircle(l + h.x.coerceIn(0f, 1f) * ww, t + h.y.coerceIn(0f, 1f) * hh, 5f * d, hudDot)
    }

    private fun kick() {
        if (!running) { running = true; lastFrameNs = 0L; Choreographer.getInstance().postFrameCallback(this) }
        invalidate()
    }

    override fun doFrame(frameTimeNanos: Long) {
        val dt = if (lastFrameNs == 0L) 16f else ((frameTimeNanos - lastFrameNs) / 1e6f).coerceIn(1f, 50f)
        lastFrameNs = frameTimeNanos
        val k = 1f - exp(-dt / tauMs)
        x += (tx - x) * k; y += (ty - y) * k
        val moving = abs(tx - x) > 0.3f || abs(ty - y) > 0.3f
        val rippling = System.nanoTime() - rippleStartNs < RIPPLE_NS
        invalidate()
        if (moving || rippling) Choreographer.getInstance().postFrameCallback(this) else { running = false; x = tx; y = ty }
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this); running = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        hud?.let { drawHud(c, it) }
        if (x < 0) return
        getLocationOnScreen(loc)
        c.save()
        c.translate(-loc[0].toFloat(), -loc[1].toFloat())
        highlight?.let {
            hlRect.set(it); hlRect.inset(-3f * d, -3f * d)
            val r = 10f * d
            c.drawRoundRect(hlRect, r, r, hlFill); c.drawRoundRect(hlRect, r, r, hlStroke)
        }
        val age = System.nanoTime() - rippleStartNs
        if (age in 0 until RIPPLE_NS) {
            val f = age.toFloat() / RIPPLE_NS
            ripple.color = Color.argb((200 * (1 - f)).toInt(), 124, 140, 255)
            c.drawCircle(rippleX, rippleY, (8f + 26f * f) * d, ripple)
        }
        if (progress > 0f && state == CursorState.PRESSING) {
            ringRect.set(x - 13f * d, y - 13f * d, x + 13f * d, y + 13f * d)
            ring.color = Color.rgb(255, 181, 71)
            c.drawOval(ringRect, ringBg)
            c.drawArc(ringRect, -90f, 360f * progress, false, ring)
        }
        fill.color = when (state) {
            CursorState.NORMAL -> Color.WHITE
            CursorState.PRESSING -> Color.rgb(255, 196, 92)
            CursorState.DRAGGING -> Color.rgb(124, 140, 255)
            CursorState.PAUSED -> Color.argb(140, 170, 176, 190)
        }
        c.translate(x, y)
        c.save(); c.translate(1.2f * d, 2f * d); c.drawPath(arrow, shadow); c.restore()
        c.drawPath(arrow, fill)
        c.drawPath(arrow, stroke)
        c.restore()
    }

    private companion object { const val RIPPLE_NS = 380_000_000L }
}
