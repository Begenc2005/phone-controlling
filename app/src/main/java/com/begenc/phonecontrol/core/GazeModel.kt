package com.begenc.phonecontrol.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bakış → ekran modeli. Fiziksel olarak anlamlı doğrusal özellikler kullanır:
 *   ekran ≈ göz konumu + mesafe × (baş yönü + göz-içi dönüş)
 * yani [tx, ty, u·fx, u·fy, u·ex, u·ey] (u = mesafe / kalibrasyon mesafesi), isteğe bağlı karesel göz terimleri.
 * Böylece telefon elde biraz oynasa ya da baş hareket etse bile tahmin kararlı kalır.
 */
class GazeModel(
    val both: Boolean,
    val rightIsMeshRight: Boolean,
    val quadratic: Boolean,
    val tzRef: Double,
    val lin: LinearModel,
) {
    private val buf = DoubleArray(if (quadratic) 9 else 6)

    fun features(g: GazeRaw, out: DoubleArray = buf): DoubleArray {
        val u = g.tz / tzRef
        val ex = g.eyeX(both, rightIsMeshRight) * u
        val ey = g.eyeY(both, rightIsMeshRight) * u
        out[0] = g.tx; out[1] = g.ty
        out[2] = g.fx * u; out[3] = g.fy * u
        out[4] = ex; out[5] = ey
        if (quadratic) { out[6] = ex * ex; out[7] = ey * ey; out[8] = ex * ey }
        return out
    }

    fun predict(g: GazeRaw, out: DoubleArray = DoubleArray(2)): DoubleArray = lin.predict(features(g), out)

    fun encode() = "$both;$rightIsMeshRight;$quadratic;$tzRef;${lin.encode()}"

    companion object {
        fun decode(s: String): GazeModel {
            val p = s.split(";", limit = 5)
            return GazeModel(p[0].toBooleanStrict(), p[1].toBooleanStrict(), p[2].toBooleanStrict(), p[3].toDouble(), LinearModel.decode(p[4]))
        }

        /** Özelliklerin anlamlı en küçük yayılımı (gürültünün büyütülmesini engeller). */
        private fun minStd(quadratic: Boolean) = doubleArrayOf(0.4, 0.4, 0.012, 0.012, 0.004, 0.006).let {
            if (quadratic) it + doubleArrayOf(0.0004, 0.0006, 0.0003) else it
        }

        fun fit(
            raws: List<GazeRaw>, targets: List<DoubleArray>, both: Boolean, rightIsMeshRight: Boolean,
            quadratic: Boolean, lambda: Double, tzRef: Double,
        ): GazeModel {
            val proto = GazeModel(both, rightIsMeshRight, quadratic, tzRef, LinearModel(DoubleArray(0), DoubleArray(0), DoubleArray(1), DoubleArray(1)))
            val x = raws.map { proto.features(it, DoubleArray(if (quadratic) 9 else 6)) }
            return GazeModel(both, rightIsMeshRight, quadratic, tzRef, Ridge.fit(x, targets, lambda, minStd(quadratic)))
        }
    }
}

/** Kalibrasyon noktası: hedef (doğal yönelimde ekran pikseli) ve o noktaya bakarken alınan örnekler. */
class CalibPoint(val tx: Double, val ty: Double, val samples: List<GazeRaw>)

/**
 * Kalibrasyon sonucu: iki gözlü model (normal kullanım), yalnız sağ göz modeli (sol göz kapalıyken sürükleme),
 * gürültü düzeyleri (piksel) ve düzeltme dönüşümü.
 */
class GazeCalibration(
    val modelBoth: GazeModel,
    val modelRight: GazeModel,
    val noiseBoth: DoubleArray,
    val noiseRight: DoubleArray,
    val screenW: Int,
    val screenH: Int,
    val cvErrorPx: Double,
    val correction: Affine2D = Affine2D.IDENTITY,
) {
    fun predict(g: GazeRaw, rightOnly: Boolean, out: DoubleArray = DoubleArray(2)): DoubleArray {
        (if (rightOnly) modelRight else modelBoth).predict(g, out)
        return correction.apply(out)
    }

    fun withCorrection(c: Affine2D) = GazeCalibration(modelBoth, modelRight, noiseBoth, noiseRight, screenW, screenH, cvErrorPx, c)

    fun encode() = listOf(
        modelBoth.encode(), modelRight.encode(), noiseBoth.joinToString(","), noiseRight.joinToString(","),
        "$screenW,$screenH,$cvErrorPx", correction.encode(),
    ).joinToString("\n")

    companion object {
        fun decode(s: String?): GazeCalibration? = try {
            val p = s!!.split("\n")
            val wh = p[4].split(",")
            GazeCalibration(
                GazeModel.decode(p[0]), GazeModel.decode(p[1]),
                p[2].split(",").map { it.toDouble() }.toDoubleArray(), p[3].split(",").map { it.toDouble() }.toDoubleArray(),
                wh[0].toInt(), wh[1].toInt(), wh[2].toDouble(), Affine2D.decode(p[5]),
            )
        } catch (_: Exception) { null }

        private val LAMBDAS = doubleArrayOf(0.001, 0.004, 0.015, 0.05, 0.15, 0.5)

        /**
         * Bir noktadaki örneklerden tutarsız olanları (sıçrama, kırpma) atar:
         * medyana uzaklığı en büyük %30'u çıkarır.
         */
        fun trim(samples: List<GazeRaw>, keep: Double = 0.7): List<GazeRaw> {
            if (samples.size < 5) return samples
            val mx = median(samples.map { it.rx + it.lx }.toDoubleArray())
            val my = median(samples.map { it.ry + it.ly }.toDoubleArray())
            val mfx = median(samples.map { it.fx }.toDoubleArray())
            val mfy = median(samples.map { it.fy }.toDoubleArray())
            return samples.sortedBy { s ->
                hypot((s.rx + s.lx - mx) / 0.006, (s.ry + s.ly - my) / 0.008) + hypot((s.fx - mfx) / 0.01, (s.fy - mfy) / 0.01)
            }.take(max(4, (samples.size * keep).toInt()))
        }

        private class Fitted(val model: GazeModel, val cvErr: Double)

        /** Bir-noktayı-dışarıda-bırak çapraz doğrulama ile λ ve karesel terim seçimi. */
        private fun select(points: List<CalibPoint>, both: Boolean, rightIsMeshRight: Boolean, tzRef: Double): Fitted {
            var best: Pair<Boolean, Double>? = null
            var bestErr = Double.MAX_VALUE
            for (quad in booleanArrayOf(false, true)) {
                if (quad && points.size < 12) continue
                for (lam in LAMBDAS) {
                    var errSum = 0.0; var cnt = 0
                    for (hold in points.indices) {
                        val trX = ArrayList<GazeRaw>(); val trY = ArrayList<DoubleArray>()
                        points.forEachIndexed { i, p -> if (i != hold) p.samples.forEach { s -> trX += s; trY += doubleArrayOf(p.tx, p.ty) } }
                        val m = GazeModel.fit(trX, trY, both, rightIsMeshRight, quad, lam, tzRef)
                        val hp = points[hold]
                        // Noktanın ortalama tahmini (kullanımda fiksasyon filtresi de ortalama alır)
                        var sx = 0.0; var sy = 0.0
                        val o = DoubleArray(2)
                        for (s in hp.samples) { m.predict(s, o); sx += o[0]; sy += o[1] }
                        sx /= hp.samples.size; sy /= hp.samples.size
                        errSum += hypot(sx - hp.tx, sy - hp.ty); cnt++
                    }
                    val err = errSum / cnt * (if (quad) 1.04 else 1.0) // basit modeli hafifçe tercih et
                    if (err < bestErr) { bestErr = err; best = quad to lam }
                }
            }
            val (quad, lam) = best!!
            val allX = points.flatMap { it.samples }
            val allY = points.flatMap { p -> p.samples.map { doubleArrayOf(p.tx, p.ty) } }
            return Fitted(GazeModel.fit(allX, allY, both, rightIsMeshRight, quad, lam, tzRef), bestErr)
        }

        /** Nokta içi tahmin saçılması → kullanımda beklenen kare başı gürültü (piksel). */
        private fun noise(model: GazeModel, points: List<CalibPoint>): DoubleArray {
            val sx = ArrayList<Double>(); val sy = ArrayList<Double>()
            val o = DoubleArray(2)
            for (p in points) {
                if (p.samples.size < 4) continue
                val preds = p.samples.map { model.predict(it, o).clone() }
                val mx = preds.sumOf { it[0] } / preds.size; val my = preds.sumOf { it[1] } / preds.size
                sx += sqrt(preds.sumOf { (it[0] - mx).let { d -> d * d } } / (preds.size - 1))
                sy += sqrt(preds.sumOf { (it[1] - my).let { d -> d * d } } / (preds.size - 1))
            }
            return doubleArrayOf(median(sx.toDoubleArray()), median(sy.toDoubleArray()))
        }

        fun fit(points: List<CalibPoint>, rightIsMeshRight: Boolean, screenW: Int, screenH: Int): GazeCalibration {
            require(points.size >= 6) { "En az 6 kalibrasyon noktası gerekli" }
            val trimmed = points.map { CalibPoint(it.tx, it.ty, trim(it.samples)) }
            val tzRef = median(trimmed.flatMap { p -> p.samples.map { it.tz } }.toDoubleArray())
            val b = select(trimmed, true, rightIsMeshRight, tzRef)
            val r = select(trimmed, false, rightIsMeshRight, tzRef)
            // Gürültü tahmini kırpılmamış örneklerle (gerçek kullanım koşulu)
            val minNoise = doubleArrayOf(screenW * 0.006, screenH * 0.004)
            val nb = noise(b.model, points).let { doubleArrayOf(max(it[0], minNoise[0]), max(it[1], minNoise[1])) }
            val nr = noise(r.model, points).let { doubleArrayOf(max(it[0], minNoise[0]), max(it[1], minNoise[1])) }
            return GazeCalibration(b.model, r.model, nb, nr, screenW, screenH, b.cvErr)
        }
    }
}
