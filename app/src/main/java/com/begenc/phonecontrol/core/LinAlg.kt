package com.begenc.phonecontrol.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Standartlaştırılmış özelliklerle iki çıktılı (x, y) doğrusal model. */
class LinearModel(
    val mean: DoubleArray,
    val std: DoubleArray,
    val wx: DoubleArray,
    val wy: DoubleArray,
) {
    val dim get() = mean.size

    fun predict(f: DoubleArray, out: DoubleArray = DoubleArray(2)): DoubleArray {
        var x = wx[dim]; var y = wy[dim]
        for (i in 0 until dim) {
            val z = (f[i] - mean[i]) / std[i]
            x += wx[i] * z; y += wy[i] * z
        }
        out[0] = x; out[1] = y
        return out
    }

    fun encode(): String = listOf(mean, std, wx, wy).joinToString("|") { a -> a.joinToString(",") }

    companion object {
        fun decode(s: String): LinearModel {
            val p = s.split("|").map { part -> part.split(",").map { it.toDouble() }.toDoubleArray() }
            return LinearModel(p[0], p[1], p[2], p[3])
        }
    }
}

object Ridge {
    /**
     * Sırt (ridge) regresyonu. [minStd] çok az değişen özelliklerin gürültüyü büyütmesini engeller.
     * Sabit terim cezalandırılmaz. Ceza örnek sayısıyla ölçeklenir.
     */
    fun fit(
        x: List<DoubleArray>,
        y: List<DoubleArray>,
        lambda: Double,
        minStd: DoubleArray? = null,
        weights: DoubleArray? = null,
    ): LinearModel {
        require(x.isNotEmpty() && x.size == y.size)
        val k = x[0].size
        val n = x.size
        val wsum = weights?.sum() ?: n.toDouble()
        val mean = DoubleArray(k) { j -> x.indices.sumOf { i -> (weights?.get(i) ?: 1.0) * x[i][j] } / wsum }
        val std = DoubleArray(k) { j ->
            val v = x.indices.sumOf { i -> (weights?.get(i) ?: 1.0) * (x[i][j] - mean[j]).let { it * it } } / wsum
            max(sqrt(v), minStd?.getOrNull(j) ?: 1e-9)
        }
        val d = k + 1
        val ata = Array(d) { DoubleArray(d) }
        val atx = DoubleArray(d)
        val aty = DoubleArray(d)
        val row = DoubleArray(d)
        for (s in 0 until n) {
            val w = weights?.get(s) ?: 1.0
            for (j in 0 until k) row[j] = (x[s][j] - mean[j]) / std[j]
            row[k] = 1.0
            for (a in 0 until d) {
                val ra = row[a] * w
                for (b in 0 until d) ata[a][b] += ra * row[b]
                atx[a] += ra * y[s][0]
                aty[a] += ra * y[s][1]
            }
        }
        for (j in 0 until k) ata[j][j] += lambda * wsum
        val wx = solve(Array(d) { ata[it].clone() }, atx.clone())
        val wy = solve(Array(d) { ata[it].clone() }, aty.clone())
        return LinearModel(mean, std, wx, wy)
    }

    /** Kısmi pivotlamalı Gauss eliminasyonu. */
    fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray {
        val n = b.size
        for (c in 0 until n) {
            var p = c
            for (r in c + 1 until n) if (abs(a[r][c]) > abs(a[p][c])) p = r
            if (p != c) {
                val t = a[p]; a[p] = a[c]; a[c] = t
                val tb = b[p]; b[p] = b[c]; b[c] = tb
            }
            val piv = a[c][c].let { if (abs(it) < 1e-12) 1e-12 else it }
            for (r in c + 1 until n) {
                val f = a[r][c] / piv
                if (f == 0.0) continue
                for (cc in c until n) a[r][cc] -= f * a[c][cc]
                b[r] -= f * b[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = b[r]
            for (cc in r + 1 until n) s -= a[r][cc] * x[cc]
            x[r] = s / a[r][r].let { if (abs(it) < 1e-12) 1e-12 else it }
        }
        return x
    }
}

/** 2B afin dönüşüm: x' = a·x + b·y + c,  y' = d·x + e·y + f */
data class Affine2D(
    val a: Double = 1.0, val b: Double = 0.0, val c: Double = 0.0,
    val d: Double = 0.0, val e: Double = 1.0, val f: Double = 0.0,
) {
    fun apply(p: DoubleArray): DoubleArray {
        val x = a * p[0] + b * p[1] + c
        val y = d * p[0] + e * p[1] + f
        p[0] = x; p[1] = y
        return p
    }

    /** Önce [inner], sonra bu dönüşüm. */
    fun after(inner: Affine2D) = Affine2D(
        a * inner.a + b * inner.d, a * inner.b + b * inner.e, a * inner.c + b * inner.f + c,
        d * inner.a + e * inner.d, d * inner.b + e * inner.e, d * inner.c + e * inner.f + f,
    )

    fun encode() = listOf(a, b, c, d, e, f).joinToString(",")

    companion object {
        val IDENTITY = Affine2D()

        fun decode(s: String): Affine2D {
            val v = s.split(",").map { it.toDouble() }
            return Affine2D(v[0], v[1], v[2], v[3], v[4], v[5])
        }

        /**
         * src → dst afin uydurma. [shrink] > 0 ise doğrusal kısım birim dönüşüme doğru çekilir
         * (az nokta ile kararlı düzeltme için). shrink'in birimi: src koordinat varyansı.
         */
        fun fit(src: List<DoubleArray>, dst: List<DoubleArray>, shrink: Double = 0.0, toIdentity: Boolean = true): Affine2D {
            require(src.size == dst.size && src.size >= 3)
            val n = src.size
            val mx = src.sumOf { it[0] } / n; val my = src.sumOf { it[1] } / n
            val nx = dst.sumOf { it[0] } / n; val ny = dst.sumOf { it[1] } / n
            // Merkezlenmiş en küçük kareler: [sxx sxy; sxy syy] w = rhs
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            var rx1 = 0.0; var rx2 = 0.0; var ry1 = 0.0; var ry2 = 0.0
            for (i in 0 until n) {
                val u = src[i][0] - mx; val v = src[i][1] - my
                val tx = dst[i][0] - nx; val ty = dst[i][1] - ny
                sxx += u * u; sxy += u * v; syy += v * v
                rx1 += u * tx; rx2 += v * tx; ry1 += u * ty; ry2 += v * ty
            }
            val lam = shrink * n
            val p0 = if (toIdentity) 1.0 else 0.0
            // (S + λI) w = r + λ w0
            fun solve2(r1: Double, r2: Double, w01: Double, w02: Double): DoubleArray =
                Ridge.solve(arrayOf(doubleArrayOf(sxx + lam, sxy), doubleArrayOf(sxy, syy + lam)), doubleArrayOf(r1 + lam * w01, r2 + lam * w02))
            val wx = solve2(rx1, rx2, p0, 0.0)
            val wy = solve2(ry1, ry2, 0.0, p0)
            return Affine2D(
                wx[0], wx[1], nx - wx[0] * mx - wx[1] * my,
                wy[0], wy[1], ny - wy[0] * mx - wy[1] * my,
            )
        }
    }
}

fun l2normalize(v: FloatArray): FloatArray {
    var s = 0.0
    for (x in v) s += x * x
    val n = sqrt(s).toFloat().coerceAtLeast(1e-9f)
    return FloatArray(v.size) { v[it] / n }
}

fun dot(a: FloatArray, b: FloatArray): Float {
    var s = 0f
    for (i in a.indices) s += a[i] * b[i]
    return s
}

fun median(v: DoubleArray): Double {
    if (v.isEmpty()) return 0.0
    val s = v.sortedArray()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}
