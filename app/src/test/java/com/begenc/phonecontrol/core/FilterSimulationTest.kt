package com.begenc.phonecontrol.core

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Ölçülen MediaPipe gürültüsüyle (iris ≈ 4–5 mm σ / kare) bakış imlecinin davranışı.
 * Ekran: 70×150 mm, 16 px/mm, 30 fps; ekrana çizim 60 Hz animatörle (τ = 45 ms).
 */
class FilterSimulationTest {
    private val pxPerMm = 16.0
    private val sigmaX = 4.0 * pxPerMm
    private val sigmaY = 5.0 * pxPerMm

    private fun gauss(r: Random): Double {
        val u1 = r.nextDouble().coerceAtLeast(1e-12); val u2 = r.nextDouble()
        return sqrt(-2 * kotlin.math.ln(u1)) * kotlin.math.cos(2 * Math.PI * u2)
    }

    class Metrics(val jitterMm: Double, val errMm: Double, val settleMs: Double)

    private fun simulate(useFilter: Boolean, seed: Int = 7): Metrics {
        val r = Random(seed)
        val f = FixationFilter(sigmaX, sigmaY)
        var dispX = 0.0; var dispY = 0.0
        var tx = 35.0 * pxPerMm; var ty = 75.0 * pxPerMm
        var fixStart = 0L
        val jit = ArrayList<Double>(); val err = ArrayList<Double>(); val settle = ArrayList<Double>()
        var settled = false
        var prevDx = 0.0; var prevDy = 0.0
        var t = 0L
        var nextSaccade = 1200L
        var frameDue = 0L
        var rawX = tx; var rawY = ty
        while (t < 120_000) {
            if (t >= nextSaccade) {
                tx = r.nextDouble(5.0, 65.0) * pxPerMm; ty = r.nextDouble(8.0, 142.0) * pxPerMm
                fixStart = t; settled = false; nextSaccade = t + r.nextLong(700, 2200)
            }
            if (t >= frameDue) { // kamera karesi
                frameDue += 33
                rawX = tx + gauss(r) * sigmaX; rawY = ty + gauss(r) * sigmaY
                if (useFilter) f.update(t, rawX, rawY)
            }
            val tgtX = if (useFilter) f.x else rawX
            val tgtY = if (useFilter) f.y else rawY
            val k = 1 - exp(-16.0 / 45.0)
            dispX += (tgtX - dispX) * k; dispY += (tgtY - dispY) * k
            val age = t - fixStart
            val e = hypot(dispX - tx, dispY - ty) / pxPerMm
            if (!settled && e < 6.0) { settled = true; settle += age.toDouble() }
            if (age > 450) {
                jit += hypot(dispX - prevDx, dispY - prevDy) / pxPerMm
                err += e
            }
            prevDx = dispX; prevDy = dispY
            t += 16
        }
        fun rms(v: List<Double>) = sqrt(v.sumOf { it * it } / v.size)
        return Metrics(rms(jit) * 60, rms(err), settle.average())
    }

    @Test
    fun fixationFilterRemovesJitterWithLowLatency() {
        val raw = simulate(false)
        val filt = simulate(true)
        println("HAM     : titreme %.1f mm/s, hata %.2f mm, oturma %.0f ms".format(raw.jitterMm, raw.errMm, raw.settleMs))
        println("FİLTRELİ: titreme %.1f mm/s, hata %.2f mm, oturma %.0f ms".format(filt.jitterMm, filt.errMm, filt.settleMs))
        assertTrue("titreme", filt.jitterMm < raw.jitterMm / 8)
        assertTrue("hata", filt.errMm < 2.2)
        assertTrue("gecikme", filt.settleMs < 260)
    }

    @Test
    fun handSmootherIsStableAndResponsive() {
        val r = Random(3)
        val s = PointerSmoother(pxPerMm)
        var t = 0L
        // durağan el: 0.5 mm gürültü
        val outs = ArrayList<Double>()
        repeat(150) { s.update(t, (30 + gauss(r) * 0.5) * pxPerMm, (60 + gauss(r) * 0.5) * pxPerMm); if (it > 30) outs += s.x / pxPerMm; t += 33 }
        val mean = outs.average()
        val sd = sqrt(outs.sumOf { (it - mean) * (it - mean) } / outs.size)
        // hızlı hareket: 40 mm 250 ms'de
        var reachedAt = -1L
        val t0 = t
        repeat(30) { i ->
            val x = 30 + 40.0 * (i * 33 / 250.0).coerceAtMost(1.0)
            s.update(t, x * pxPerMm, 60 * pxPerMm); t += 33
            if (reachedAt < 0 && s.x / pxPerMm > 67) reachedAt = t - t0
        }
        println("El: durağan σ %.3f mm, 40 mm hareket %d ms'de varış".format(sd, reachedAt))
        assertTrue(sd < 0.12)
        assertTrue(reachedAt in 1..420)
    }
}
