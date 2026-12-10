package com.begenc.phonecontrol.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/** One Euro filtresi (Casiez 2012). Birimler: değer birimi; beta = 1/(değer birimi). */
class OneEuroFilter(var minCutoff: Double = 1.0, var beta: Double = 0.0, var dCutoff: Double = 1.0) {
    private var init = false
    private var xPrev = 0.0
    private var dxPrev = 0.0
    private var tPrev = 0L

    fun reset() { init = false }

    fun filter(x: Double, tMs: Long): Double {
        if (!init) { init = true; xPrev = x; dxPrev = 0.0; tPrev = tMs; return x }
        val dt = (tMs - tPrev).coerceIn(1L, 500L) / 1000.0
        tPrev = tMs
        val dx = (x - xPrev) / dt
        val aD = alpha(dCutoff, dt)
        dxPrev = aD * dx + (1 - aD) * dxPrev
        val a = alpha(minCutoff + beta * abs(dxPrev), dt)
        xPrev = a * x + (1 - a) * xPrev
        return xPrev
    }

    private fun alpha(cutoff: Double, dt: Double): Double = 1.0 / (1.0 + 1.0 / (2 * PI * cutoff * dt))
}

/**
 * Bakış için fiksasyon filtresi.
 *
 * Göz, bakış noktaları arasında sıçrar (sakkad) ve arada sabit durur (fiksasyon).
 * Fiksasyon sırasında en iyi tahmin, o fiksasyondaki örneklerin ortalamasıdır: baktıkça
 * imleç daha da kararlı hale gelir ve titreme kaybolur. Yeni bir noktaya bakıldığında
 * (istatistiksel olarak anlamlı sıçrama) ortalama sıfırlanır ve imleç hemen oraya geçer.
 *
 * Eşikler gürültü standart sapması [sigmaX]/[sigmaY] cinsindendir; gürültü çalışma sırasında
 * da güncellenir (ışık değişirse eşikler kendini ayarlar).
 */
class FixationFilter(
    sigmaX: Double,
    sigmaY: Double,
    var windowMs: Long = 900,
    /** Büyük sıçrama eşiği (kısa pencere ortalamasının σ'sı cinsinden) */
    var bigThreshold: Double = 3.6,
    /** Küçük ama kalıcı kayma eşiği */
    var smallThreshold: Double = 2.0,
    var smallFrames: Int = 7,
) {
    private class S(val t: Long, val x: Double, val y: Double)

    private companion object { const val CLIP = 3.0 }

    private val sigma0x = sigmaX
    private val sigma0y = sigmaY
    var sigmaX = sigmaX; private set
    var sigmaY = sigmaY; private set
    private val fix = ArrayDeque<S>()
    private val recent = ArrayDeque<S>()
    private var bigCount = 0
    private var smallCount = 0
    private var fixStart = 0L
    var x = 0.0; private set
    var y = 0.0; private set
    var initialized = false; private set
    /** Son güncellemede yeni fiksasyon başladı mı. */
    var saccade = false; private set

    fun reset() { fix.clear(); recent.clear(); initialized = false; bigCount = 0; smallCount = 0 }

    fun fixationAgeMs(t: Long) = if (initialized) t - fixStart else 0L

    fun update(t: Long, rx: Double, ry: Double) {
        saccade = false
        val s = S(t, rx, ry)
        recent.addLast(s); while (recent.size > 3) recent.removeFirst()
        if (!initialized) {
            initialized = true; fix.clear(); fix.addLast(s); fixStart = t
            x = rx; y = ry; return
        }
        val mx = fix.sumOf { it.x } / fix.size
        val my = fix.sumOf { it.y } / fix.size
        // Kısa pencere: son 3 örneğin medyanı (tek karelik aykırı değerlere duyarsız)
        val n = recent.size
        val sx = med3(recent.map { it.x }); val sy = med3(recent.map { it.y })
        val eff = if (n >= 3) 1.0 / 2.2 else 1.0 / n // 3 örneğin medyanının varyans çarpanı ≈ 1/2.2
        val vx = sigmaX * sigmaX * (eff + 1.0 / fix.size)
        val vy = sigmaY * sigmaY * (eff + 1.0 / fix.size)
        val d = sqrt((sx - mx) * (sx - mx) / vx + (sy - my) * (sy - my) / vy)
        bigCount = if (d > bigThreshold) bigCount + 1 else 0
        smallCount = if (d > smallThreshold) smallCount + 1 else 0
        if (bigCount >= 2 || smallCount >= smallFrames) {
            // Yeni fiksasyon: son iki örnekle başla
            fix.clear()
            recent.toList().takeLast(2).forEach { fix.addLast(it) }
            fixStart = t; bigCount = 0; smallCount = 0; saccade = true
        } else {
            // Fiksasyon içi aykırı örneği 3σ sınırına kırp (ortalamayı çekmesin)
            val zx = (rx - mx) / sigmaX; val zy = (ry - my) / sigmaY
            val z = sqrt(zx * zx + zy * zy)
            val c = if (z > CLIP) CLIP / z else 1.0
            fix.addLast(S(t, mx + (rx - mx) * c, my + (ry - my) * c))
            while (fix.size > 2 && t - fix.first().t > windowMs) fix.removeFirst()
            adaptNoise()
        }
        x = fix.sumOf { it.x } / fix.size
        y = fix.sumOf { it.y } / fix.size
    }

    private fun med3(v: List<Double>): Double = when (v.size) {
        1 -> v[0]
        2 -> (v[0] + v[1]) / 2
        else -> maxOf(minOf(v[0], v[1]), minOf(maxOf(v[0], v[1]), v[2]))
    }

    /** Uzun fiksasyonlarda gözlenen saçılmaya göre gürültü tahminini yavaşça güncelle. */
    private fun adaptNoise() {
        if (fix.size < 12) return
        val mx = fix.sumOf { it.x } / fix.size
        val my = fix.sumOf { it.y } / fix.size
        val ex = sqrt(fix.sumOf { (it.x - mx) * (it.x - mx) } / (fix.size - 1))
        val ey = sqrt(fix.sumOf { (it.y - my) * (it.y - my) } / (fix.size - 1))
        sigmaX = (0.97 * sigmaX + 0.03 * ex * 1.1).coerceIn(sigma0x * 0.6, sigma0x * 2.5)
        sigmaY = (0.97 * sigmaY + 0.03 * ey * 1.1).coerceIn(sigma0y * 0.6, sigma0y * 2.5)
    }

    /** Sabit bir ofset kaydırması (ör. sol göz kapanınca model değişimi) — ortalamayı bozmadan. */
    fun shift(dx: Double, dy: Double) {
        if (!initialized) return
        val moved = fix.map { S(it.t, it.x + dx, it.y + dy) }
        fix.clear(); fix.addAll(moved)
        val r = recent.map { S(it.t, it.x + dx, it.y + dy) }
        recent.clear(); recent.addAll(r)
        x += dx; y += dy
    }
}

/**
 * Baş veya el ile imleç için yumuşatıcı (mm cinsinden ayarlanmış One Euro + küçük "tasma" ölü bölgesi).
 * Tasma: imleç, ham konum [leash] yarıçapından fazla uzaklaşmadıkça kıpırdamaz; durduğunda yavaşça ortalanır.
 */
class PointerSmoother(
    private val pxPerMm: Double,
    var minCutoff: Double = 1.4,
    /** 1/mm/s */
    var beta: Double = 0.012,
    var leashMm: Double = 0.6,
) {
    private val fx = OneEuroFilter(); private val fy = OneEuroFilter()
    var x = 0.0; private set
    var y = 0.0; private set
    private var init = false
    private var tPrev = 0L

    fun reset() { fx.reset(); fy.reset(); init = false }

    fun update(t: Long, rx: Double, ry: Double) {
        fx.minCutoff = minCutoff; fy.minCutoff = minCutoff
        fx.beta = beta; fy.beta = beta
        val mmX = fx.filter(rx / pxPerMm, t)
        val mmY = fy.filter(ry / pxPerMm, t)
        if (!init) { init = true; x = mmX * pxPerMm; y = mmY * pxPerMm; tPrev = t; return }
        val dt = (t - tPrev).coerceIn(1, 200) / 1000.0
        tPrev = t
        val cx = x / pxPerMm; val cy = y / pxPerMm
        val dx = mmX - cx; val dy = mmY - cy
        val d = hypot(dx, dy)
        var nx = cx; var ny = cy
        if (d > leashMm) { nx += dx * (1 - leashMm / d); ny += dy * (1 - leashMm / d) }
        // Durunca yavaşça tam ortaya yerleş (τ = 0.5 sn)
        val k = 1 - exp(-dt / 0.5)
        nx += (mmX - nx) * k; ny += (mmY - ny) * k
        x = nx * pxPerMm; y = ny * pxPerMm
    }

    fun set(px: Double, py: Double) {
        x = px; y = py
    }
}
