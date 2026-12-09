package com.begenc.phonecontrol.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bakış özelliklerinden ([FaceObs.gazeFeatures]) ekran koordinatına doğrusal (ridge) regresyon.
 * Kalibrasyonda kullanıcının baktığı noktalar ile o anki özellikler eşlenerek öğrenilir.
 */
class GazeModel(
    val mean: DoubleArray,
    val std: DoubleArray,
    val wx: DoubleArray,
    val wy: DoubleArray,
    val screenW: Int,
    val screenH: Int,
) {
    fun predict(f: DoubleArray): DoubleArray {
        var x = wx[f.size]; var y = wy[f.size]
        for (i in f.indices) {
            val z = (f[i] - mean[i]) / std[i]
            x += wx[i] * z; y += wy[i] * z
        }
        return doubleArrayOf(x, y)
    }

    fun serialize(): String = listOf(
        mean.joinToString(","), std.joinToString(","), wx.joinToString(","), wy.joinToString(","),
        "$screenW,$screenH",
    ).joinToString(";")

    companion object {
        /**
         * Özelliklerin fiziksel olarak anlamlı en küçük yayılımı. Kalibrasyonda neredeyse hiç
         * değişmeyen bir özelliğin (ör. baş hiç oynatılmadıysa) aşırı büyütülüp gürültüyü
         * imlece taşımasını engeller.
         */
        private val MIN_STD = doubleArrayOf(0.02, 0.012, 0.03, 0.03)

        fun deserialize(s: String?): GazeModel? = try {
            val p = s!!.split(";")
            fun arr(i: Int) = p[i].split(",").map { it.toDouble() }.toDoubleArray()
            val wh = p[4].split(",").map { it.toInt() }
            GazeModel(arr(0), arr(1), arr(2), arr(3), wh[0], wh[1])
        } catch (_: Exception) { null }

        fun fit(
            features: List<DoubleArray>,
            targets: List<DoubleArray>,
            screenW: Int,
            screenH: Int,
            lambda: Double = 0.5,
        ): GazeModel {
            require(features.size == targets.size && features.size >= 5) { "Yetersiz kalibrasyon verisi" }
            val k = features[0].size
            val n = features.size
            val mean = DoubleArray(k) { j -> features.sumOf { it[j] } / n }
            val std = DoubleArray(k) { j ->
                val v = features.sumOf { (it[j] - mean[j]).let { d -> d * d } } / n
                max(sqrt(v), MIN_STD.getOrElse(j) { 1e-3 })
            }
            // Tasarım matrisi: standartlaştırılmış özellikler + sabit terim
            val d = k + 1
            val ata = Array(d) { DoubleArray(d) }
            val atx = DoubleArray(d)
            val aty = DoubleArray(d)
            val row = DoubleArray(d)
            for (s in 0 until n) {
                for (j in 0 until k) row[j] = (features[s][j] - mean[j]) / std[j]
                row[k] = 1.0
                for (a in 0 until d) {
                    for (b in 0 until d) ata[a][b] += row[a] * row[b]
                    atx[a] += row[a] * targets[s][0]
                    aty[a] += row[a] * targets[s][1]
                }
            }
            for (j in 0 until k) ata[j][j] += lambda * n / 100.0 // sabit terim cezalandırılmaz
            val wx = solve(ata.map { it.clone() }.toTypedArray(), atx.clone())
            val wy = solve(ata.map { it.clone() }.toTypedArray(), aty.clone())
            return GazeModel(mean, std, wx, wy, screenW, screenH)
        }

        /** Bir kalibrasyon noktasındaki örneklerden medyana en uzak %25'i atar (göz kırpma, sıçrama). */
        fun trimOutliers(samples: List<DoubleArray>, keep: Double = 0.75): List<DoubleArray> {
            if (samples.size < 4) return samples
            val k = samples[0].size
            val med = DoubleArray(k) { j -> samples.map { it[j] }.sorted()[samples.size / 2] }
            val scored = samples.sortedBy { s -> (0 until k).sumOf { j -> abs(s[j] - med[j]) / (MIN_STD.getOrElse(j) { 0.01 }) } }
            return scored.take(max(3, (samples.size * keep).toInt()))
        }

        /** Kısmi pivotlamalı Gauss eliminasyonu. */
        fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray {
            val n = b.size
            for (c in 0 until n) {
                var p = c
                for (r in c + 1 until n) if (abs(a[r][c]) > abs(a[p][c])) p = r
                if (p != c) { val t = a[p]; a[p] = a[c]; a[c] = t; val tb = b[p]; b[p] = b[c]; b[c] = tb }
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
}

/**
 * Modeli çalışma anındaki ekrana uygular: ekran boyutu ölçekleme, hassasiyet (merkezden büyütme),
 * One Euro yumuşatma ve ekrana sığdırma.
 */
class CursorMapper(private val model: GazeModel) {
    private val fx = OneEuroFilter()
    private val fy = OneEuroFilter()
    var gain = 1.0
    var x = 0f; private set
    var y = 0f; private set

    /** smoothing 0 (çevik) .. 1 (çok yumuşak) */
    fun setSmoothing(smoothing: Float) {
        val minCut = 3.0 - 2.7 * smoothing.coerceIn(0f, 1f) // 3.0 Hz .. 0.3 Hz
        fx.minCutoff = minCut; fy.minCutoff = minCut
    }

    fun reset() { fx.reset(); fy.reset() }

    fun update(features: DoubleArray, tMs: Long, screenW: Int, screenH: Int): FloatArray {
        val p = model.predict(features)
        var rx = p[0] * screenW / model.screenW
        var ry = p[1] * screenH / model.screenH
        val cx = screenW / 2.0; val cy = screenH / 2.0
        rx = cx + (rx - cx) * gain
        ry = cy + (ry - cy) * gain
        x = fx.filter(rx, tMs).coerceIn(0.0, screenW - 1.0).toFloat()
        y = fy.filter(ry, tMs).coerceIn(0.0, screenH - 1.0).toFloat()
        return floatArrayOf(x, y)
    }
}
