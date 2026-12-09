package com.begenc.phonecontrol.core

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filtresi (Casiez ve ark., 2012): yavaş harekette titremeyi bastırır,
 * hızlı harekette gecikmeyi azaltır. İmleç yumuşatma için kullanılır.
 */
class OneEuroFilter(
    var minCutoff: Double = 1.0,
    var beta: Double = 0.007,
    var dCutoff: Double = 1.0,
) {
    private var initialized = false
    private var xPrev = 0.0
    private var dxPrev = 0.0
    private var tPrev = 0L

    fun reset() { initialized = false }

    fun filter(x: Double, tMs: Long): Double {
        if (!initialized) {
            initialized = true
            xPrev = x; dxPrev = 0.0; tPrev = tMs
            return x
        }
        val dt = (tMs - tPrev).coerceAtLeast(1L) / 1000.0
        tPrev = tMs
        val dx = (x - xPrev) / dt
        val aD = alpha(dCutoff, dt)
        val edx = aD * dx + (1 - aD) * dxPrev
        dxPrev = edx
        val cutoff = minCutoff + beta * abs(edx)
        val a = alpha(cutoff, dt)
        xPrev = a * x + (1 - a) * xPrev
        return xPrev
    }

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }
}
